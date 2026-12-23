package engine

import (
	"bufio"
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

	// Persistent management connection — avoids win32.c assertion crash
	mgmtConn net.Conn
	mgmtMu   sync.Mutex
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

	// Strip deprecated/removed directives that cause fatal errors in OpenVPN 2.6+
	configText = stripDeprecatedDirectives(configText)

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

	// Install wintun/TAP network drivers if not already installed (first-time setup)
	installNetworkDrivers()

	// Kill any stale OpenVPN processes that might hold wintun adapters
	cleanupStaleOpenVPN()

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

	// Keep connection alive — but skip if config already has ping directives
	hasPing := strings.Contains(cfgLower, "keepalive") ||
		strings.Contains(cfgLower, "\nping ") || strings.Contains(cfgLower, "\nping-restart") || strings.Contains(cfgLower, "\nping-exit")
	if !hasPing {
		args = append(args, "--keepalive", "10", "60")
	}

	// Prevent OpenVPN from exiting on signal
	args = append(args, "--persist-tun", "--persist-key")

	// Log full command for debugging
	log.Printf("[openvpn] command: %s %s", ovpnBin, strings.Join(args, " "))

	// First: quick version check to make sure openvpn.exe actually works
	exePath, _ := os.Executable()
	appDir := filepath.Dir(exePath)
	verCmd := exec.Command(ovpnBin, "--version")
	verCmd.Dir = appDir
	verCmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	if verOut, verErr := verCmd.CombinedOutput(); verErr != nil {
		// --version exits with code 1 on OpenVPN, that's normal
		log.Printf("[openvpn] version output: %s", strings.TrimSpace(string(verOut)))
	} else {
		log.Printf("[openvpn] version output: %s", strings.TrimSpace(string(verOut)))
	}

	o.cmd = exec.CommandContext(ctx, ovpnBin, args...)
	o.cmd.Dir = appDir
	o.cmd.SysProcAttr = &syscall.SysProcAttr{
		HideWindow:    true,
		CreationFlags: 0x08000000, // CREATE_NO_WINDOW
	}

	// Capture stdout+stderr via pipes — this is the ONLY way to get output
	// on Windows where --log may fail if the path has permission issues.
	stderrPipe, err := o.cmd.StderrPipe()
	if err != nil {
		cancel()
		return fmt.Errorf("failed to create stderr pipe: %w", err)
	}
	stdoutPipe, err := o.cmd.StdoutPipe()
	if err != nil {
		cancel()
		return fmt.Errorf("failed to create stdout pipe: %w", err)
	}

	if err := o.cmd.Start(); err != nil {
		cancel()
		log.Printf("[openvpn] FAILED to start: %v", err)
		return fmt.Errorf("failed to start openvpn: %w", err)
	}
	log.Printf("[openvpn] process started, PID=%d", o.cmd.Process.Pid)

	o.serverName = profile.Name
	o.startTime = time.Now()
	o.running = true

	profileID := profile.ID
	connectedCh := make(chan bool, 1)

	// Also write openvpn log to file for user inspection
	ovpnLogPath := filepath.Join(configDir, "openvpn.log")
	logFile, _ := os.Create(ovpnLogPath)
	log.Printf("[openvpn] writing combined log to: %s", ovpnLogPath)

	// lineCh collects lines from stdout and stderr concurrently
	lineCh := make(chan string, 100)
	var pipeWg sync.WaitGroup

	// Read stdout in its own goroutine
	pipeWg.Add(1)
	go func() {
		defer pipeWg.Done()
		scanner := bufio.NewScanner(stdoutPipe)
		scanner.Buffer(make([]byte, 64*1024), 64*1024)
		for scanner.Scan() {
			lineCh <- scanner.Text()
		}
	}()

	// Read stderr in its own goroutine
	pipeWg.Add(1)
	go func() {
		defer pipeWg.Done()
		scanner := bufio.NewScanner(stderrPipe)
		scanner.Buffer(make([]byte, 64*1024), 64*1024)
		for scanner.Scan() {
			lineCh <- scanner.Text()
		}
	}()

	// Close lineCh when both pipes are done
	go func() {
		pipeWg.Wait()
		close(lineCh)
	}()

	// Process lines from both pipes
	go func() {
		defer func() {
			if logFile != nil {
				logFile.Close()
			}
		}()

		connected := false

		for line := range lineCh {
			log.Printf("[openvpn] %s", line)
			if logFile != nil {
				fmt.Fprintln(logFile, line)
			}

			if strings.Contains(line, "Initialization Sequence Completed") && !connected {
				connected = true
				o.mu.Lock()
				o.running = true
				o.mu.Unlock()
				connectedCh <- true

				// Open a persistent management connection for traffic polling.
				// Rapid connect/disconnect causes Assertion failed at win32.c:330.
				go o.openMgmtConn()

				if wailsCtx != nil {
					wailsRuntime.EventsEmit(wailsCtx, "vpn:status", map[string]interface{}{
						"connected":  true,
						"engine":     "openvpn",
						"serverName": profile.Name,
					})
				}
			}

			if strings.Contains(line, "AUTH_FAILED") || strings.Contains(line, "auth-failure") {
				log.Println("[openvpn] auth failed — credentials may be wrong")
				if wailsCtx != nil {
					wailsRuntime.EventsEmit(wailsCtx, "ovpn:auth-failed", map[string]string{
						"profileId": profileID,
						"error":     "AUTH_FAILED",
					})
				}
			}
		}

		// Process ended — wait for it
		exitErr := o.cmd.Wait()
		if exitErr != nil {
			log.Printf("[openvpn] process exited with error: %v", exitErr)
		} else {
			log.Println("[openvpn] process exited normally")
		}

		wasConnected := connected
		o.mu.Lock()
		o.running = false
		o.mu.Unlock()

		if !connected {
			connectedCh <- false
		}

		if wailsCtx != nil && wasConnected {
			wailsRuntime.EventsEmit(wailsCtx, "vpn:status", map[string]interface{}{
				"connected": false,
			})
		}
	}()

	// Timeout watcher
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
		case <-time.After(45 * time.Second):
			o.mu.Lock()
			r := o.running
			o.mu.Unlock()
			if r {
				// Still "connecting" after 45s — might be stuck
				log.Println("[openvpn] WARNING: 45s timeout, still not fully connected")
			}
		case <-ctx.Done():
		}
	}()

	log.Printf("[openvpn] connecting: %s", profile.Name)
	return nil
}

func (o *OpenVPNEngine) Stop() {
	o.mu.Lock()
	defer o.mu.Unlock()

	if !o.running {
		return
	}

	// Send SIGTERM via persistent management connection if open
	o.mgmtMu.Lock()
	if o.mgmtConn != nil {
		o.mgmtConn.SetDeadline(time.Now().Add(2 * time.Second))
		o.mgmtConn.Write([]byte("signal SIGTERM\n"))
		buf := make([]byte, 256)
		o.mgmtConn.Read(buf)
		o.mgmtConn.Close()
		o.mgmtConn = nil
		o.mgmtMu.Unlock()
		// Wait for graceful exit
		time.Sleep(1 * time.Second)
	} else {
		o.mgmtMu.Unlock()
	}

	if o.cancel != nil {
		o.cancel()
	}
	if o.cmd != nil && o.cmd.Process != nil {
		// Force kill if still alive
		o.cmd.Process.Kill()
	}
	o.running = false
	o.serverName = ""
	o.dlBytes = 0
	o.ulBytes = 0
	log.Println("openvpn disconnected")
}

// openMgmtConn opens a persistent TCP connection to the OpenVPN management interface.
// This avoids the rapid connect/disconnect that crashes OpenVPN (Assertion at win32.c:330).
func (o *OpenVPNEngine) openMgmtConn() {
	o.mgmtMu.Lock()
	defer o.mgmtMu.Unlock()

	if o.mgmtConn != nil {
		return // already open
	}

	addr := fmt.Sprintf("127.0.0.1:%d", o.mgmtPort)
	conn, err := net.DialTimeout("tcp", addr, 5*time.Second)
	if err != nil {
		log.Printf("[openvpn] mgmt connect failed: %v", err)
		return
	}

	// Read and discard the welcome banner
	conn.SetDeadline(time.Now().Add(3 * time.Second))
	buf := make([]byte, 4096)
	conn.Read(buf)
	conn.SetDeadline(time.Time{}) // clear deadline

	o.mgmtConn = conn
	log.Println("[openvpn] persistent management connection opened")
}

// closeMgmtConn closes the persistent management connection.
func (o *OpenVPNEngine) closeMgmtConn() {
	o.mgmtMu.Lock()
	defer o.mgmtMu.Unlock()
	if o.mgmtConn != nil {
		o.mgmtConn.Close()
		o.mgmtConn = nil
	}
}

// GetTraffic returns download/upload bytes via the persistent management connection.
func (o *OpenVPNEngine) GetTraffic() (download, upload int64) {
	o.mu.Lock()
	running := o.running
	o.mu.Unlock()

	if !running {
		return 0, 0
	}

	o.mgmtMu.Lock()
	conn := o.mgmtConn
	o.mgmtMu.Unlock()

	if conn == nil {
		return o.dlBytes, o.ulBytes
	}

	o.mgmtMu.Lock()
	defer o.mgmtMu.Unlock()

	conn.SetDeadline(time.Now().Add(3 * time.Second))

	// Send status command on the persistent connection
	_, err := conn.Write([]byte("status\n"))
	if err != nil {
		// Connection broken — close and try to reopen
		log.Printf("[openvpn] mgmt write failed, reconnecting: %v", err)
		conn.Close()
		o.mgmtConn = nil
		go o.openMgmtConn()
		return o.dlBytes, o.ulBytes
	}

	time.Sleep(100 * time.Millisecond)
	buf := make([]byte, 8192)
	n, err := conn.Read(buf)
	if err != nil || n == 0 {
		log.Printf("[openvpn] mgmt read failed, reconnecting: %v", err)
		conn.Close()
		o.mgmtConn = nil
		go o.openMgmtConn()
		return o.dlBytes, o.ulBytes
	}

	conn.SetDeadline(time.Time{}) // clear deadline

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

// installNetworkDrivers ensures wintun and/or TAP drivers are available.
// Strategy:
// 1. Try loading wintun.dll to trigger its auto-driver-install (needs admin)
// 2. If a drivers/ folder with .inf files exists, install via pnputil
// 3. If openvpn.msi exists, install only the driver components via msiexec
func installNetworkDrivers() {
	exePath, _ := os.Executable()
	appDir := filepath.Dir(exePath)

	// Diagnostic: check wintun driver service status
	scCmd := exec.Command("sc", "query", "wintun")
	scCmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	if scOut, scErr := scCmd.CombinedOutput(); scErr != nil {
		log.Printf("[openvpn] wintun service not found: %v — %s", scErr, strings.TrimSpace(string(scOut)))
	} else {
		log.Printf("[openvpn] wintun service: %s", strings.TrimSpace(string(scOut)))
	}

	// Step 1: Pre-load wintun.dll to trigger auto-install of kernel driver
	wintunPath := filepath.Join(appDir, "wintun.dll")
	if fileExists(wintunPath) {
		log.Println("[openvpn] pre-loading wintun.dll to trigger driver installation...")
		dll, err := syscall.LoadDLL(wintunPath)
		if err != nil {
			log.Printf("[openvpn] WARNING: failed to load wintun.dll: %v", err)
		} else {
			log.Println("[openvpn] wintun.dll loaded successfully — driver should be installing")
			dll.Release()
			// Give the driver a moment to initialize
			time.Sleep(2 * time.Second)
		}

		// Re-check service status
		scCmd2 := exec.Command("sc", "query", "wintun")
		scCmd2.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
		if scOut2, scErr2 := scCmd2.CombinedOutput(); scErr2 != nil {
			log.Printf("[openvpn] wintun service still not found after DLL load: %v", scErr2)
		} else {
			log.Printf("[openvpn] wintun service after DLL load: %s", strings.TrimSpace(string(scOut2)))
		}
	}

	// Step 2: If drivers/ folder with .inf files, install via pnputil
	driversDir := filepath.Join(appDir, "drivers")
	if _, err := os.Stat(driversDir); err == nil {
		entries, _ := os.ReadDir(driversDir)
		for _, e := range entries {
			if !strings.HasSuffix(strings.ToLower(e.Name()), ".inf") {
				continue
			}
			infPath := filepath.Join(driversDir, e.Name())
			log.Printf("[openvpn] installing driver via pnputil: %s", e.Name())
			cmd := exec.Command("pnputil", "/add-driver", infPath, "/install")
			cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
			out, err := cmd.CombinedOutput()
			if err != nil {
				log.Printf("[openvpn] pnputil %s: %v — %s", e.Name(), err, strings.TrimSpace(string(out)))
			} else {
				log.Printf("[openvpn] pnputil %s: OK — %s", e.Name(), strings.TrimSpace(string(out)))
			}
		}
	}

	// Step 3: If openvpn.msi exists beside app, install only drivers silently
	msiPath := filepath.Join(appDir, "openvpn.msi")
	if fileExists(msiPath) {
		// Check if TAP adapter already exists — skip if so
		netshOut, _ := exec.Command("netsh", "interface", "show", "interface").CombinedOutput()
		hasTAP := strings.Contains(string(netshOut), "TAP-") || strings.Contains(string(netshOut), "OpenVPN")
		if !hasTAP {
			log.Println("[openvpn] installing TAP driver from OpenVPN MSI...")
			msiCmd := exec.Command("msiexec", "/i", msiPath, "/quiet", "/norestart",
				"ADDLOCAL=Drivers,Drivers.TAPWindows6,Drivers.Wintun")
			msiCmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
			msiOut, msiErr := msiCmd.CombinedOutput()
			if msiErr != nil {
				log.Printf("[openvpn] MSI driver install: %v — %s", msiErr, strings.TrimSpace(string(msiOut)))
			} else {
				log.Printf("[openvpn] MSI driver install: OK")
				time.Sleep(2 * time.Second) // let driver initialize
			}
		}
	}
}

// cleanupStaleOpenVPN kills any orphaned openvpn.exe processes from previous crashes
// that may be holding wintun adapters.
func cleanupStaleOpenVPN() {
	killed := false

	// Kill stale openvpn.exe
	cmd := exec.Command("taskkill", "/F", "/IM", "openvpn.exe")
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	if out, err := cmd.CombinedOutput(); err == nil {
		log.Printf("[openvpn] killed stale openvpn processes: %s", strings.TrimSpace(string(out)))
		killed = true
	}

	// Kill stale tun2socks.exe — it also holds wintun adapters
	cmd2 := exec.Command("taskkill", "/F", "/IM", "tun2socks.exe")
	cmd2.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: 0x08000000}
	if out, err := cmd2.CombinedOutput(); err == nil {
		log.Printf("[openvpn] killed stale tun2socks processes: %s", strings.TrimSpace(string(out)))
		killed = true
	}

	if killed {
		// Wait for wintun adapter to fully release after process kill
		time.Sleep(2 * time.Second)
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

// stripDeprecatedDirectives removes directives that were removed in OpenVPN 2.6+
// and cause fatal errors. These are common in older .ovpn configs.
// Also strips orphan cert/key directives that point to nonexistent local files,
// and fixes bad protocol values like udp-client / tcp-client.
func stripDeprecatedDirectives(config string) string {
	deprecated := []string{
		"client-cert-not-required",
		"ns-cert-type",
		"ncp-disable",
		"key-method",
		"redirect-private",
	}

	// Always strip standalone cert/key directives (single-line, not inline blocks).
	// These reference local files that don't exist and cause "must use them both" errors.
	// Inline <cert>...</cert> and <key>...</key> blocks are kept.
	deprecated = append(deprecated, "cert ", "key ")

	var lines []string
	inBlock := false // track inline <cert> / <key> blocks — SKIP them
	for _, line := range strings.Split(config, "\n") {
		trimmed := strings.TrimSpace(line)

		// Strip inline <cert>...</cert> and <key>...</key> blocks entirely.
		// Many free configs have only one of the two, causing
		// "If you use one of --cert or --key, you must use them both".
		// These configs authenticate via auth-user-pass, not client certs.
		if strings.HasPrefix(trimmed, "<cert>") || strings.HasPrefix(trimmed, "<key>") {
			inBlock = true
			log.Printf("[openvpn] stripping inline block: %s", trimmed)
			continue
		}
		if strings.HasPrefix(trimmed, "</cert>") || strings.HasPrefix(trimmed, "</key>") {
			inBlock = false
			continue
		}
		if inBlock {
			continue
		}

		// Fix bad protocol values: udp-client → udp, tcp-client → tcp
		// Can appear in both "proto" and "remote host port proto" directives
		if strings.HasPrefix(trimmed, "proto ") {
			proto := strings.TrimSpace(strings.TrimPrefix(trimmed, "proto"))
			switch strings.ToLower(proto) {
			case "udp-client":
				log.Printf("[openvpn] fixing proto: udp-client → udp")
				lines = append(lines, "proto udp")
				continue
			case "tcp-client":
				log.Printf("[openvpn] fixing proto: tcp-client → tcp")
				lines = append(lines, "proto tcp")
				continue
			}
		}
		// Fix "remote host port udp-client" → "remote host port udp"
		if strings.HasPrefix(trimmed, "remote ") {
			if strings.HasSuffix(trimmed, " udp-client") {
				fixed := strings.TrimSuffix(trimmed, " udp-client") + " udp"
				log.Printf("[openvpn] fixing remote proto: udp-client → udp")
				lines = append(lines, fixed)
				continue
			}
			if strings.HasSuffix(trimmed, " tcp-client") {
				fixed := strings.TrimSuffix(trimmed, " tcp-client") + " tcp"
				log.Printf("[openvpn] fixing remote proto: tcp-client → tcp")
				lines = append(lines, fixed)
				continue
			}
		}

		skip := false
		for _, d := range deprecated {
			if strings.HasPrefix(trimmed, d) {
				log.Printf("[openvpn] stripped directive: %s", trimmed)
				skip = true
				break
			}
		}
		if !skip {
			lines = append(lines, line)
		}
	}
	return strings.Join(lines, "\n")
}
