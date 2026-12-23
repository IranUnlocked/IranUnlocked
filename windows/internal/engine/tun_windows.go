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
var tunServerIP string    // VPN server IP to bypass
var tunAdapterName string // actual TUN adapter name detected
var tunIfIndex int        // Windows interface index (most reliable for netsh)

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

	// Ensure wintun.dll is beside tun2socks.exe (required by tun2socks)
	tun2socksDir := filepath.Dir(tun2socksPath)
	wintunPath := filepath.Join(tun2socksDir, "wintun.dll")
	if _, err := os.Stat(wintunPath); err != nil {
		log.Printf("WARNING: wintun.dll not found at %s", wintunPath)
		// Try to find it beside our exe and copy it
		exePath, _ := os.Executable()
		exeDir := filepath.Dir(exePath)
		srcWintun := filepath.Join(exeDir, "wintun.dll")
		if _, err2 := os.Stat(srcWintun); err2 == nil && exeDir != tun2socksDir {
			data, _ := os.ReadFile(srcWintun)
			if data != nil {
				os.WriteFile(wintunPath, data, 0644)
				log.Printf("copied wintun.dll to %s", wintunPath)
			}
		}
	} else {
		log.Printf("wintun.dll found at %s", wintunPath)
	}

	cmd := exec.CommandContext(tunCtx, tun2socksPath,
		"-device", "tun://IranUnlocked",
		"-proxy", fmt.Sprintf("socks5://127.0.0.1:%d", socksPort),
		"-interface", "auto",
		"-loglevel", "info",
	)
	// Set working directory to where tun2socks.exe is so it finds wintun.dll
	cmd.Dir = tun2socksDir
	cmd.SysProcAttr = &syscall.SysProcAttr{
		HideWindow:    true,
		CreationFlags: 0x08000000, // CREATE_NO_WINDOW
	}

	// Capture tun2socks output for debugging
	cmd.Stdout = log.Writer()
	cmd.Stderr = log.Writer()

	log.Printf("starting tun2socks: %s (dir: %s)", tun2socksPath, tun2socksDir)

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
	// Log interfaces BEFORE tun2socks creates the adapter
	ifacesBefore := map[int]bool{}
	if ifaces, err := net.Interfaces(); err == nil {
		for _, iface := range ifaces {
			ifacesBefore[iface.Index] = true
			log.Printf("  pre-TUN iface[%d]: %s (flags=%v)", iface.Index, iface.Name, iface.Flags)
		}
	}

	tunAdapterName = ""
	tunIfIndex = 0
	adapterReady := false
	for i := 0; i < 40; i++ { // up to 8 seconds
		time.Sleep(200 * time.Millisecond)
		ifaces, _ := net.Interfaces()
		for _, iface := range ifaces {
			// Find NEW interface that wasn't there before
			if !ifacesBefore[iface.Index] {
				log.Printf("NEW adapter detected: [%d] %s (flags=%v)", iface.Index, iface.Name, iface.Flags)
				tunAdapterName = iface.Name
				tunIfIndex = iface.Index
				adapterReady = true
				break
			}
		}
		if adapterReady {
			break
		}
	}
	if !adapterReady {
		log.Println("WARNING: TUN adapter not detected, listing ALL interfaces:")
		if ifaces, err := net.Interfaces(); err == nil {
			for _, iface := range ifaces {
				log.Printf("  iface[%d]: %s (flags=%v)", iface.Index, iface.Name, iface.Flags)
			}
		}
		// Fallback: try "IranUnlocked" name
		tunAdapterName = "IranUnlocked"
	}
	log.Printf("TUN adapter: name=%s index=%d", tunAdapterName, tunIfIndex)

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

	// Use interface index for netsh — MUCH more reliable than name on Windows.
	// netsh accepts "interface=N" where N is the integer index.
	ifStr := tunAdapterName
	if tunIfIndex > 0 {
		ifStr = fmt.Sprintf("%d", tunIfIndex)
		log.Printf("using interface index %s for netsh", ifStr)
	} else {
		log.Printf("WARNING: no interface index, using name: %s", ifStr)
	}

	cmds := [][]string{
		// Set IP address on TUN adapter using interface index
		{"netsh", "interface", "ip", "set", "address", ifStr, "static", "10.0.0.2", "255.255.255.0", "10.0.0.1"},
		// Set DNS on TUN adapter
		{"netsh", "interface", "ip", "set", "dns", ifStr, "static", "1.1.1.1"},
		{"netsh", "interface", "ip", "add", "dns", ifStr, "8.8.8.8", "index=2"},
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

	// Flush DNS cache
	cmds = append(cmds, []string{"ipconfig", "/flushdns"})

	allOK := true
	for _, args := range cmds {
		cmd := exec.Command(args[0], args[1:]...)
		cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
		out, err := cmd.CombinedOutput()
		if err != nil {
			log.Printf("route cmd FAILED %v: %s | %v", args, strings.TrimSpace(string(out)), err)
			allOK = false
		} else {
			log.Printf("route cmd OK %v", args)
		}
	}

	// Verify: test connectivity through SOCKS5 proxy directly
	log.Println("verifying internet through SOCKS5...")
	go func() {
		time.Sleep(2 * time.Second)
		conn, err := net.DialTimeout("tcp", "1.1.1.1:443", 5*time.Second)
		if err != nil {
			log.Printf("CONNECTIVITY TEST FAILED: %v", err)
		} else {
			conn.Close()
			log.Println("CONNECTIVITY TEST OK: can reach 1.1.1.1:443")
		}
	}()

	if !allOK {
		log.Println("WARNING: some route commands failed — VPN may not work")
	}
	return nil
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
