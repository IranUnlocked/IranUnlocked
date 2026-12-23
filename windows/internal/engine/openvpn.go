package engine

import (
	gocontext "context"
	"fmt"
	"io"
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

	// Ensure all traffic is routed through VPN — if the config doesn't
	// already contain redirect-gateway, add it so the IP actually changes.
	cfgLower := strings.ToLower(configText)
	if !strings.Contains(cfgLower, "redirect-gateway") {
		args = append(args, "--redirect-gateway", "def1")
	}
	// Force DNS through VPN to prevent leaks
	if !strings.Contains(cfgLower, "block-outside-dns") {
		args = append(args, "--block-outside-dns")
	}

	// NOTE: OpenVPN 2.7+ removed wintun driver support.
	// Since we extract openvpn.exe without installing drivers,
	// dco-win may not be available. Disable DCO to use tap-windows6 or IP helper.
	args = append(args, "--disable-dco")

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
	o.cmd.Dir = filepath.Dir(ovpnBin) // so it finds its own DLLs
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

	// Drain stdout/stderr (mostly empty with --log flag)
	go func() { io.Copy(io.Discard, stderr) }()
	go func() { io.Copy(io.Discard, stdout) }()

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

	if o.cancel != nil {
		o.cancel()
	}
	if o.cmd != nil && o.cmd.Process != nil {
		o.cmd.Process.Kill()
	}
	o.running = false
	o.serverName = ""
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
	// 1. Bundled with app
	bundled := filepath.Join(dataDir, "openvpn", "openvpn.exe")
	if fileExists(bundled) {
		return bundled
	}
	// 2. Next to executable
	exe, _ := os.Executable()
	beside := filepath.Join(filepath.Dir(exe), "openvpn.exe")
	if fileExists(beside) {
		return beside
	}
	// 3. Common install paths
	paths := []string{
		`C:\Program Files\OpenVPN\bin\openvpn.exe`,
		`C:\Program Files (x86)\OpenVPN\bin\openvpn.exe`,
		`C:\Program Files\OpenVPN Connect\core\openvpn.exe`,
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
