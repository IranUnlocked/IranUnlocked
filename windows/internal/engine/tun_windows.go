package engine

import (
	"context"
	"fmt"
	"log"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"
)

func findTun2Socks() string {
	exe, _ := os.Executable()
	beside := filepath.Join(filepath.Dir(exe), "tun2socks.exe")
	if _, err := os.Stat(beside); err == nil {
		return beside
	}
	if p, err := exec.LookPath("tun2socks.exe"); err == nil {
		return p
	}
	return ""
}

// TUN management using wintun for full traffic capture on Windows.
// Architecture:
//   App → Xray-core (SOCKS5 on :10808) → Remote Server
//   wintun TUN adapter → tun2socks → routes all traffic to SOCKS5

var tunMu sync.Mutex
var tunProcess *exec.Cmd
var tunCancel context.CancelFunc
var tunServerIP string   // VPN server IP to bypass
var tunAdapterName string // actual TUN adapter name detected

// startTUN creates a TUN adapter using wintun and starts tun2socks
// to route all system traffic through the xray SOCKS5 proxy.
// serverAddr is the VPN server's address (host or IP) to bypass routing.
func startTUN(ctx context.Context, socksPort int, serverAddr string) error {
	tunMu.Lock()
	defer tunMu.Unlock()

	// Use tun2socks to create TUN and route traffic
	tunCtx, cancel := context.WithCancel(ctx)
	tunCancel = cancel

	// Find tun2socks binary — bundled next to exe or in PATH
	tun2socksPath := findTun2Socks()
	if tun2socksPath == "" {
		cancel()
		return fmt.Errorf("tun2socks.exe not found — it should be in the same folder as IranUnlocked.exe")
	}

	// Resolve server address to IP for route bypass
	tunServerIP = ""
	if serverAddr != "" {
		if ip := net.ParseIP(serverAddr); ip != nil {
			tunServerIP = ip.String()
		} else if ips, err := net.LookupIP(serverAddr); err == nil && len(ips) > 0 {
			tunServerIP = ips[0].String()
		}
		log.Printf("VPN server address: %s → IP: %s", serverAddr, tunServerIP)
	}

	cmd := exec.CommandContext(tunCtx, tun2socksPath,
		"-device", "tun://IranUnlocked",
		"-proxy", fmt.Sprintf("socks5://127.0.0.1:%d", socksPort),
		"-interface", "auto",
		"-loglevel", "warn",
	)
	cmd.SysProcAttr = &syscall.SysProcAttr{
		HideWindow:    true,
		CreationFlags: 0x08000000, // CREATE_NO_WINDOW
	}

	if err := cmd.Start(); err != nil {
		cancel()
		return fmt.Errorf("failed to start tun2socks: %w", err)
	}

	tunProcess = cmd

	go func() {
		err := cmd.Wait()
		if err != nil && tunCtx.Err() == nil {
			log.Printf("tun2socks exited: %v", err)
		}
	}()

	// Wait for TUN adapter to be created by tun2socks
	log.Println("waiting for TUN adapter to come up...")
	tunAdapterName = "IranUnlocked" // default — Go interface name
	adapterReady := false
	// Log all interfaces for debugging
	if ifaces, err := net.Interfaces(); err == nil {
		for _, iface := range ifaces {
			log.Printf("  existing iface: %s (flags=%v)", iface.Name, iface.Flags)
		}
	}
	for i := 0; i < 30; i++ { // up to 6 seconds
		time.Sleep(200 * time.Millisecond)
		ifaces, _ := net.Interfaces()
		for _, iface := range ifaces {
			nameLower := strings.ToLower(iface.Name)
			if strings.Contains(nameLower, "iranunlocked") || strings.Contains(nameLower, "tun") || strings.Contains(nameLower, "wintun") {
				log.Printf("TUN adapter found (Go name): %s (flags=%v)", iface.Name, iface.Flags)
				tunAdapterName = iface.Name
				adapterReady = true
				break
			}
		}
		if adapterReady {
			break
		}
	}
	if !adapterReady {
		log.Println("WARNING: TUN adapter not detected yet, listing all interfaces:")
		if ifaces, err := net.Interfaces(); err == nil {
			for _, iface := range ifaces {
				log.Printf("  iface: %s (flags=%v)", iface.Name, iface.Flags)
			}
		}
	}

	// On Windows, netsh needs the **connection name** (e.g. "Ethernet 3"),
	// not the Go adapter name (e.g. "IranUnlocked"). Use netsh to find it.
	winConnName := getWinConnectionName(tunAdapterName)
	if winConnName != "" {
		log.Printf("Windows connection name for '%s': '%s'", tunAdapterName, winConnName)
		tunAdapterName = winConnName
	} else {
		log.Printf("WARNING: could not find Windows connection name, using Go name: %s", tunAdapterName)
	}
	log.Printf("using adapter name for netsh: %s", tunAdapterName)

	// Configure routing: set the TUN adapter as default gateway
	if err := configureRoutes(); err != nil {
		cancel()
		return fmt.Errorf("failed to configure routes: %w", err)
	}

	log.Println("TUN started: IranUnlocked adapter")
	return nil
}

func stopTUN() {
	tunMu.Lock()
	defer tunMu.Unlock()

	// Restore original routes first
	restoreRoutes()

	if tunCancel != nil {
		tunCancel()
		tunCancel = nil
	}
	if tunProcess != nil {
		tunProcess.Process.Kill()
		tunProcess = nil
	}

	log.Println("TUN stopped")
}

// getDefaultGateway finds the current default gateway IP.
func getDefaultGateway() string {
	cmd := exec.Command("route", "print", "0.0.0.0")
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	out, err := cmd.Output()
	if err != nil {
		return ""
	}
	// Parse "route print 0.0.0.0" output to find default gateway
	for _, line := range strings.Split(string(out), "\n") {
		line = strings.TrimSpace(line)
		// Look for lines like: 0.0.0.0  0.0.0.0  192.168.1.1  192.168.1.100  25
		fields := strings.Fields(line)
		if len(fields) >= 4 && fields[0] == "0.0.0.0" && fields[1] == "0.0.0.0" {
			gw := fields[2]
			if net.ParseIP(gw) != nil && gw != "0.0.0.0" {
				return gw
			}
		}
	}
	return ""
}

var origGateway string

// configureRoutes sets up Windows routing table to send traffic through TUN.
func configureRoutes() error {
	// Get original default gateway BEFORE adding TUN routes
	origGateway = getDefaultGateway()
	log.Printf("original gateway: %s", origGateway)

	adp := tunAdapterName
	log.Printf("configuring routes on adapter: %s", adp)
	cmds := [][]string{
		// Set IP address on TUN adapter
		{"netsh", "interface", "ip", "set", "address", adp, "static", "10.0.0.2", "255.255.255.0", "10.0.0.1"},
		// Set DNS on TUN adapter so DNS queries go through the tunnel
		{"netsh", "interface", "ip", "set", "dns", adp, "static", "1.1.1.1"},
		{"netsh", "interface", "ip", "add", "dns", adp, "8.8.8.8", "index=2"},
	}

	// Bypass VPN server through original gateway (CRITICAL — prevents routing loop)
	if tunServerIP != "" && origGateway != "" {
		cmds = append(cmds, []string{"route", "add", tunServerIP, "mask", "255.255.255.255", origGateway, "metric", "5"})
	}

	// Route all traffic through TUN (split into two /1 routes to override default)
	cmds = append(cmds,
		[]string{"route", "add", "0.0.0.0", "mask", "128.0.0.0", "10.0.0.1", "metric", "5"},
		[]string{"route", "add", "128.0.0.0", "mask", "128.0.0.0", "10.0.0.1", "metric", "5"},
	)

	// Flush DNS cache so system uses new DNS through tunnel
	cmds = append(cmds, []string{"ipconfig", "/flushdns"})

	for _, args := range cmds {
		cmd := exec.Command(args[0], args[1:]...)
		cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
		out, err := cmd.CombinedOutput()
		if err != nil {
			log.Printf("route cmd FAILED %v: %s %v", args, string(out), err)
		} else {
			log.Printf("route cmd OK %v", args)
		}
	}
	return nil
}

// getWinConnectionName uses netsh to find the Windows connection name for a
// network adapter. On Windows, Go's net.Interfaces() returns the adapter name
// (e.g. "IranUnlocked") but netsh commands need the connection name
// (e.g. "Ethernet 3" or "Local Area Connection 2").
func getWinConnectionName(goName string) string {
	cmd := exec.Command("netsh", "interface", "show", "interface")
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	out, err := cmd.CombinedOutput()
	if err != nil {
		log.Printf("netsh show interface failed: %v", err)
		return ""
	}
	log.Printf("netsh interface list:\n%s", string(out))

	// Also try PowerShell to get adapter-to-connection mapping
	psCmd := exec.Command("powershell", "-Command",
		"Get-NetAdapter | Format-Table -Property Name,InterfaceDescription,ifIndex -AutoSize")
	psCmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	psOut, psErr := psCmd.CombinedOutput()
	if psErr == nil {
		log.Printf("PowerShell Get-NetAdapter:\n%s", string(psOut))
		// Parse: Name column = connection name, InterfaceDescription = adapter name
		for _, line := range strings.Split(string(psOut), "\n") {
			line = strings.TrimSpace(line)
			if line == "" || strings.HasPrefix(line, "Name") || strings.HasPrefix(line, "----") {
				continue
			}
			fields := strings.Fields(line)
			if len(fields) >= 2 {
				// Check if any field contains our Go adapter name
				for i := 1; i < len(fields); i++ {
					if strings.EqualFold(fields[i], goName) ||
						strings.Contains(strings.ToLower(fields[i]), strings.ToLower(goName)) {
						return fields[0] // Connection name is first field
					}
				}
				// Also check joined description fields
				desc := strings.Join(fields[1:], " ")
				if strings.Contains(strings.ToLower(desc), strings.ToLower(goName)) {
					return fields[0]
				}
			}
		}
	} else {
		log.Printf("PowerShell Get-NetAdapter failed: %v", psErr)
	}

	// Fallback: try the Go name directly — it may work if Windows uses it as connection name too
	return ""
}

func restoreRoutes() {
	cmds := [][]string{
		{"route", "delete", "0.0.0.0", "mask", "128.0.0.0"},
		{"route", "delete", "128.0.0.0", "mask", "128.0.0.0"},
	}
	// Remove VPN server bypass route
	if tunServerIP != "" {
		cmds = append(cmds, []string{"route", "delete", tunServerIP, "mask", "255.255.255.255"})
	}
	for _, args := range cmds {
		cmd := exec.Command(args[0], args[1:]...)
		cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
		cmd.Run()
	}
	tunServerIP = ""
}
