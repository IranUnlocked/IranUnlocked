package engine

import (
	gocontext "context"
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

	"github.com/IranUnlocked/IranUnlocked/windows/internal/cfgcrypt"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/store"
	wailsRuntime "github.com/wailsapp/wails/v2/pkg/runtime"
)

// OpenVPNEngine manages an OpenVPN subprocess on Windows.
type OpenVPNEngine struct {
	mu         sync.Mutex
	cmd        *exec.Cmd
	cancel     gocontext.CancelFunc
	running    bool
	serverName string
	startTime  time.Time
	dlBytes    int64
	ulBytes    int64
	mgmtPort   int
}

func NewOpenVPNEngine() *OpenVPNEngine {
	return &OpenVPNEngine{}
}

func (o *OpenVPNEngine) Running() bool {
	return o.running
}

func (o *OpenVPNEngine) ServerName() string {
	return o.serverName
}

func (o *OpenVPNEngine) Duration() int64 {
	if !o.running {
		return 0
	}
	return int64(time.Since(o.startTime).Seconds())
}

// Start runs openvpn.exe with the given profile's config.
// wailsCtx is the Wails app context, used to emit auth-failure events to the frontend.
func (o *OpenVPNEngine) Start(profile *store.Profile, dataDir string, wailsCtx gocontext.Context) error {
	o.mu.Lock()
	defer o.mu.Unlock()

	if o.running {
		return fmt.Errorf("already connected")
	}

	// Decrypt config if needed
	configText := cfgcrypt.Open(profile.Config)

	// Write config to temp file
	configDir := filepath.Join(dataDir, "configs")
	os.MkdirAll(configDir, 0755)
	configPath := filepath.Join(configDir, profile.ID+".ovpn")
	if err := os.WriteFile(configPath, []byte(configText), 0644); err != nil {
		return fmt.Errorf("failed to write config: %w", err)
	}

	// Write auth file if needed
	authPath := ""
	if profile.AuthUser != "" && profile.AuthPass != "" {
		authPath = filepath.Join(configDir, profile.ID+".auth")
		auth := profile.AuthUser + "\n" + profile.AuthPass + "\n"
		os.WriteFile(authPath, []byte(auth), 0600)
	}

	// Find openvpn.exe — bundled with the app or in PATH
	ovpnBin := findOpenVPN(dataDir)
	if ovpnBin == "" {
		return fmt.Errorf("openvpn.exe not found — please install OpenVPN")
	}
	log.Printf("openvpn binary: %s", ovpnBin)
	log.Printf("openvpn config written to: %s", configPath)

	// Ensure wintun.dll is beside openvpn.exe (copy from app dir if needed)
	ensureWintunDLL(ovpnBin)

	ctx, cancel := gocontext.WithCancel(gocontext.Background())
	o.cancel = cancel

	// Use management interface on a random high port for traffic stats
	mgmtPort := 17384 + (time.Now().UnixNano() % 100)
	o.mgmtPort = int(mgmtPort)

	args := []string{
		"--config", configPath,
		"--verb", "3",
		"--connect-retry-max", "3",
		"--management", "127.0.0.1", fmt.Sprintf("%d", mgmtPort),
	}
	if authPath != "" {
		args = append(args, "--auth-user-pass", authPath)
	}

	cfgLower := strings.ToLower(configText)

	// Ensure dev tun is set if config doesn't specify dev
	if !strings.Contains(cfgLower, "dev ") {
		args = append(args, "--dev", "tun")
	}

	// Ensure all traffic is routed through VPN — if the config doesn't
	// already contain redirect-gateway, add it so the IP actually changes.
	if !strings.Contains(cfgLower, "redirect-gateway") {
		args = append(args, "--redirect-gateway", "def1", "bypass-dhcp")
	}
	// Force DNS through VPN to prevent leaks
	if !strings.Contains(cfgLower, "block-outside-dns") {
		args = append(args, "--block-outside-dns")
	}
	// Set DNS servers if not in config — prevents DNS leaks
	if !strings.Contains(cfgLower, "dhcp-option") {
		args = append(args, "--dhcp-option", "DNS", "1.1.1.1")
		args = append(args, "--dhcp-option", "DNS", "8.8.8.8")
	}
	// register-dns forces Windows to use VPN DNS
	args = append(args, "--register-dns")

	// Use wintun driver if config uses TUN mode (dev tun).
	// If config uses TAP mode (dev tap), wintun won't work — skip it.
	// OpenVPN 2.6.x supports --windows-driver wintun for TUN configs.
	isTAP := strings.Contains(cfgLower, "dev tap")
	if !isTAP {
		args = append(args, "--windows-driver", "wintun")
	} else {
		log.Println("[openvpn] config uses dev tap — skipping wintun driver, needs TAP adapter")
		ensureTAPAdapter()
	}

	// Keep connection alive
	if !strings.Contains(cfgLower, "keepalive") {
		args = append(args, "--keepalive", "10", "60")
	}

	// Prevent OpenVPN from exiting on signal
	args = append(args, "--persist-tun", "--persist-key")

	// Write OpenVPN log to file so we can debug — stdout doesn't work on Windows
	ovpnLogPath := filepath.Join(configDir, "openvpn.log")
	args = append(args, "--log", ovpnLogPath)
	log.Printf("openvpn log file: %s", ovpnLogPath)

	o.cmd = exec.CommandContext(ctx, ovpnBin, args...)
	// Set working dir to where wintun.dll lives (beside our exe)
	exePath, _ := os.Executable()
	o.cmd.Dir = filepath.Dir(exePath)
	// Hide the CMD window on Windows — both flags needed
	o.cmd.SysProcAttr = &syscall.SysProcAttr{
		HideWindow:    true,
		CreationFlags: 0x08000000, // CREATE_NO_WINDOW
	}

	// Capture both stdout and stderr for logging
	stdout, err := o.cmd.StdoutPipe()
	if err != nil {
		cancel()
		return fmt.Errorf("failed to create stdout pipe: %w", err)
	}
	stderr, err := o.cmd.StderrPipe()
	if err != nil {
		cancel()
		return fmt.Errorf("failed to create stderr pipe: %w", err)
	}

	if err := o.cmd.Start(); err != nil {
		cancel()
		return fmt.Errorf("failed to start openvpn: %w", err)
	}

	o.serverName = profile.Name
	o.startTime = time.Now()

	// Wait for connection in background — don't block
	profileID := profile.ID
	connectedCh := make(chan bool, 1)

	// Capture stdout/stderr — openvpn may write errors here even with --log
	go func() {
		buf := make([]byte, 4096)
		for {
			n, err := stderr.Read(buf)
			if n > 0 {
				log.Printf("[openvpn-stderr] %s", strings.TrimSpace(string(buf[:n])))
			}
			if err != nil {
				break
			}
		}
	}()
	go func() {
		buf := make([]byte, 4096)
		for {
			n, err := stdout.Read(buf)
			if n > 0 {
				log.Printf("[openvpn-stdout] %s", strings.TrimSpace(string(buf[:n])))
			}
			if err != nil {
				break
			}
		}
	}()

	// Tail the openvpn log file for connection status
	go func() {
		// Wait for openvpn to create the log file
		time.Sleep(time.Second)

		connected := false
		lastLen := 0
		// Poll the log file — openvpn writes to file, not stdout on Windows
		for i := 0; i < 60; i++ { // check for up to 60 seconds
			data, err := os.ReadFile(ovpnLogPath)
			if err != nil {
				log.Printf("[openvpn] waiting for log file (attempt %d)...", i+1)
				time.Sleep(time.Second)
				continue
			}
			content := string(data)

			// Log new lines since last read
			if len(content) > lastLen {
				newPart := content[lastLen:]
				for _, line := range strings.Split(newPart, "\n") {
					line = strings.TrimSpace(line)
					if line != "" {
						log.Printf("[openvpn] %s", line)
					}
				}
				lastLen = len(content)
			}

			if strings.Contains(content, "Initialization Sequence Completed") && !connected {
				connected = true
				o.mu.Lock()
				o.running = true
				o.mu.Unlock()
				connectedCh <- true
				if wailsCtx != nil {
					wailsRuntime.EventsEmit(wailsCtx, "vpn:status", map[string]interface{}{
						"connected":  true,
						"engine":     "openvpn",
						"serverName": profile.Name,
					})
				}
				break
			}

			if strings.Contains(content, "AUTH_FAILED") || strings.Contains(content, "auth-failure") {
				log.Println("openvpn auth failed — credentials may be wrong")
				if wailsCtx != nil {
					wailsRuntime.EventsEmit(wailsCtx, "ovpn:auth-failed", map[string]string{
						"profileId": profileID,
						"error":     "AUTH_FAILED",
					})
				}
				break
			}

			if strings.Contains(content, "There are no TAP") || strings.Contains(content, "no TAP-Windows") {
				log.Println("[openvpn] ERROR: TAP adapter not installed")
				break
			}

			if strings.Contains(content, "process exiting") || strings.Contains(content, "SIGTERM") {
				break
			}

			time.Sleep(time.Second)
		}

		// Wait for process to finish
		o.cmd.Wait()

		// Log final openvpn output
		if !connected {
			if data, err := os.ReadFile(ovpnLogPath); err == nil {
				log.Printf("[openvpn] FINAL LOG:\n%s", string(data))
			}
		}

		wasConnected := connected
		o.mu.Lock()
		o.running = false
		o.mu.Unlock()

		if !connected {
			connectedCh <- false
		}

		if wailsCtx != nil {
			if wasConnected {
				wailsRuntime.EventsEmit(wailsCtx, "vpn:status", map[string]interface{}{
					"connected": false,
				})
			}
		}
	}()

	// Set running=true optimistically so UI shows connecting state
	// The goroutine will update when actually connected or failed
	o.running = true

	// Wait up to 30 seconds for initial connection result
	go func() {
		select {
		case success := <-connectedCh:
			if !success {
				o.mu.Lock()
				o.running = false
				o.mu.Unlock()
				if wailsCtx != nil {
					wailsRuntime.EventsEmit(wailsCtx, "vpn:status", map[string]interface{}{
						"connected": false,
						"error":     "OpenVPN connection failed",
					})
				}
			}
		case <-time.After(30 * time.Second):
			// Timeout — check if still not truly connected
			if !o.running {
				if wailsCtx != nil {
					wailsRuntime.EventsEmit(wailsCtx, "vpn:status", map[string]interface{}{
						"connected": false,
						"error":     "OpenVPN connection timeout",
					})
				}
			}
		case <-ctx.Done():
			// Cancelled
		}
	}()

	log.Printf("openvpn connecting: %s", profile.Name)
	return nil
}

func (o *OpenVPNEngine) Stop() {
	o.mu.Lock()
	defer o.mu.Unlock()

	if !o.running {
		return
	}

	// Try graceful shutdown via management interface first
	if o.mgmtPort > 0 {
		if conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", o.mgmtPort), 2*time.Second); err == nil {
			conn.SetDeadline(time.Now().Add(3 * time.Second))
			buf := make([]byte, 1024)
			conn.Read(buf) // read banner
			conn.Write([]byte("signal SIGTERM\n"))
			conn.Read(buf)
			conn.Close()
			// Give it a moment to shut down cleanly
			time.Sleep(500 * time.Millisecond)
		}
	}

	if o.cancel != nil {
		o.cancel()
	}
	if o.cmd != nil && o.cmd.Process != nil {
		o.cmd.Process.Kill()
	}
	o.running = false
	o.serverName = ""
	o.dlBytes = 0
	o.ulBytes = 0
	log.Println("openvpn disconnected")
}

// GetTraffic returns download/upload bytes via the OpenVPN management interface.
func (o *OpenVPNEngine) GetTraffic() (download, upload int64) {
	o.mu.Lock()
	port := o.mgmtPort
	running := o.running
	o.mu.Unlock()

	if !running || port == 0 {
		return 0, 0
	}

	// Query management interface for bytecount
	conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", port), 2*time.Second)
	if err != nil {
		return o.dlBytes, o.ulBytes
	}
	defer conn.Close()

	conn.SetDeadline(time.Now().Add(3 * time.Second))

	// Read the welcome banner
	buf := make([]byte, 4096)
	conn.Read(buf)

	// Send status command
	conn.Write([]byte("status\n"))
	time.Sleep(100 * time.Millisecond)
	n, err := conn.Read(buf)
	if err != nil || n == 0 {
		return o.dlBytes, o.ulBytes
	}

	// Parse "TCP/UDP read bytes,NNN" and "TCP/UDP write bytes,NNN"
	for _, line := range strings.Split(string(buf[:n]), "\n") {
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "TCP/UDP read bytes,") || strings.HasPrefix(line, "TUN/TAP read bytes,") {
			parts := strings.Split(line, ",")
			if len(parts) >= 2 {
				var val int64
				fmt.Sscanf(strings.TrimSpace(parts[1]), "%d", &val)
				if strings.HasPrefix(line, "TCP/UDP read") {
					o.dlBytes = val
				}
			}
		}
		if strings.HasPrefix(line, "TCP/UDP write bytes,") || strings.HasPrefix(line, "TUN/TAP write bytes,") {
			parts := strings.Split(line, ",")
			if len(parts) >= 2 {
				var val int64
				fmt.Sscanf(strings.TrimSpace(parts[1]), "%d", &val)
				if strings.HasPrefix(line, "TCP/UDP write") {
					o.ulBytes = val
				}
			}
		}
	}

	return o.dlBytes, o.ulBytes
}

func findOpenVPN(dataDir string) string {
	// 1. Bundled with app (OpenVPN 2.6.x + wintun.dll)
	exe, _ := os.Executable()
	beside := filepath.Join(filepath.Dir(exe), "openvpn.exe")
	if fileExists(beside) {
		return beside
	}
	// 2. Bundled in data dir
	bundled := filepath.Join(dataDir, "openvpn", "openvpn.exe")
	if fileExists(bundled) {
		return bundled
	}
	// 3. System install
	paths := []string{
		`C:\Program Files\OpenVPN\bin\openvpn.exe`,
		`C:\Program Files (x86)\OpenVPN\bin\openvpn.exe`,
	}
	for _, p := range paths {
		if fileExists(p) {
			return p
		}
	}
	// 4. PATH
	p, err := exec.LookPath("openvpn.exe")
	if err == nil {
		return p
	}
	return ""
}

func fileExists(path string) bool {
	_, err := os.Stat(path)
	return err == nil
}

// ensureWintunDLL copies wintun.dll beside openvpn.exe if it's not already there.
// wintun.dll is bundled beside our own exe; openvpn needs it in its working dir.
func ensureWintunDLL(ovpnBin string) {
	ovpnDir := filepath.Dir(ovpnBin)
	dst := filepath.Join(ovpnDir, "wintun.dll")
	if fileExists(dst) {
		return
	}
	// Copy from beside our own exe
	exePath, _ := os.Executable()
	src := filepath.Join(filepath.Dir(exePath), "wintun.dll")
	if !fileExists(src) {
		log.Println("[openvpn] WARNING: wintun.dll not found beside app exe")
		return
	}
	data, err := os.ReadFile(src)
	if err != nil {
		log.Printf("[openvpn] WARNING: cannot read wintun.dll: %v", err)
		return
	}
	if err := os.WriteFile(dst, data, 0644); err != nil {
		log.Printf("[openvpn] WARNING: cannot copy wintun.dll to %s: %v", ovpnDir, err)
	} else {
		log.Printf("[openvpn] copied wintun.dll to %s", ovpnDir)
	}
}

// ensureTAPAdapter checks if a TAP-Windows6 adapter exists, creates one if not.
func ensureTAPAdapter() {
	// Check if any TAP adapter already exists
	out, err := exec.Command("netsh", "interface", "show", "interface").CombinedOutput()
	if err == nil && (strings.Contains(string(out), "TAP-") || strings.Contains(string(out), "OpenVPN")) {
		log.Println("[openvpn] TAP adapter found")
		return
	}

	// Try tapctl.exe from OpenVPN install
	tapctlPaths := []string{
		`C:\Program Files\OpenVPN\bin\tapctl.exe`,
		`C:\Program Files (x86)\OpenVPN\bin\tapctl.exe`,
	}
	for _, tp := range tapctlPaths {
		if fileExists(tp) {
			log.Printf("[openvpn] creating TAP adapter with %s", tp)
			cmd := exec.Command(tp, "create", "--hwid", "tap0901")
			cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
			if out, err := cmd.CombinedOutput(); err != nil {
				log.Printf("[openvpn] tapctl create failed: %v — %s", err, string(out))
				// Try without hwid
				cmd2 := exec.Command(tp, "create")
				cmd2.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
				if out2, err2 := cmd2.CombinedOutput(); err2 != nil {
					log.Printf("[openvpn] tapctl create (no hwid) failed: %v — %s", err2, string(out2))
				} else {
					log.Printf("[openvpn] TAP adapter created: %s", strings.TrimSpace(string(out2)))
				}
			} else {
				log.Printf("[openvpn] TAP adapter created: %s", strings.TrimSpace(string(out)))
			}
			return
		}
	}

	// Try addtap.bat from OpenVPN
	addtapPaths := []string{
		`C:\Program Files\OpenVPN\bin\addtap.bat`,
		`C:\Program Files (x86)\OpenVPN\bin\addtap.bat`,
	}
	for _, ap := range addtapPaths {
		if fileExists(ap) {
			log.Printf("[openvpn] running addtap.bat: %s", ap)
			cmd := exec.Command("cmd", "/c", ap)
			cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
			out, err := cmd.CombinedOutput()
			log.Printf("[openvpn] addtap result: %v — %s", err, string(out))
			return
		}
	}

	log.Println("[openvpn] WARNING: no TAP adapter found and cannot create one — OpenVPN may not work")
}
