package engine

import (
	"bytes"
	gocontext "context"
	"fmt"
	"log"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"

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

	// Write config to temp file
	configDir := filepath.Join(dataDir, "configs")
	os.MkdirAll(configDir, 0755)
	configPath := filepath.Join(configDir, profile.ID+".ovpn")
	if err := os.WriteFile(configPath, []byte(profile.Config), 0644); err != nil {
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
		return fmt.Errorf("openvpn.exe not found")
	}

	ctx, cancel := gocontext.WithCancel(gocontext.Background())
	o.cancel = cancel

	args := []string{
		"--config", configPath,
		"--verb", "3",
		"--connect-retry-max", "3",
	}
	if authPath != "" {
		args = append(args, "--auth-user-pass", authPath)
	}

	o.cmd = exec.CommandContext(ctx, ovpnBin, args...)
	o.cmd.Dir = dataDir
	// Hide the CMD window on Windows
	o.cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}

	// Capture output for auth-failure detection
	var outputBuf bytes.Buffer
	o.cmd.Stdout = &outputBuf
	o.cmd.Stderr = &outputBuf

	if err := o.cmd.Start(); err != nil {
		cancel()
		return fmt.Errorf("failed to start openvpn: %w", err)
	}

	o.running = true
	o.serverName = profile.Name
	o.startTime = time.Now()

	profileID := profile.ID
	go func() {
		err := o.cmd.Wait()
		if err != nil && ctx.Err() == nil {
			outStr := outputBuf.String()
			log.Printf("openvpn exited: %v\noutput: %s", err, outStr)
			// Report AUTH_FAILED to the frontend
			if strings.Contains(outStr, "AUTH_FAILED") || strings.Contains(outStr, "auth-failure") {
				log.Println("openvpn auth failed — credentials may be wrong")
				if wailsCtx != nil {
					wailsRuntime.EventsEmit(wailsCtx, "ovpn:auth-failed", map[string]string{
						"profileId": profileID,
						"error":     "AUTH_FAILED",
					})
				}
			}
		}
		o.mu.Lock()
		o.running = false
		o.mu.Unlock()
		// Emit disconnected status
		if wailsCtx != nil {
			wailsRuntime.EventsEmit(wailsCtx, "vpn:status", map[string]interface{}{
				"connected": false,
			})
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
