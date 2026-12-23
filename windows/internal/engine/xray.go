package engine

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"sync"
	"strings"
	"time"

	"github.com/IranUnlocked/IranUnlocked/windows/internal/cfgcrypt"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/config"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/store"

	xcore "github.com/xtls/xray-core/core"
	xstats "github.com/xtls/xray-core/features/stats"
	_ "github.com/xtls/xray-core/main/distro/all" // register all xray features
)

const (
	socksPort = 10808
	httpPort  = 10809
)

// XrayEngine manages an xray-core instance for V2Ray/VLESS/VMess/Trojan/SS/WG/Hy2 connections.
type XrayEngine struct {
	mu         sync.Mutex
	instance   *xcore.Instance
	cancel     context.CancelFunc
	running    bool
	serverName string
	startTime  time.Time
}

func NewXrayEngine() *XrayEngine {
	return &XrayEngine{}
}

func (x *XrayEngine) Running() bool {
	return x.running
}

// GetTraffic returns cumulative download and upload bytes from xray stats.
func (x *XrayEngine) GetTraffic() (download, upload int64) {
	x.mu.Lock()
	inst := x.instance
	x.mu.Unlock()
	if inst == nil {
		return 0, 0
	}

	sm := inst.GetFeature(xstats.ManagerType())
	if sm == nil {
		return 0, 0
	}
	mgr, ok := sm.(xstats.Manager)
	if !ok {
		return 0, 0
	}

	// Query outbound stats counters that xray populates when
	// policy.system.statsOutbound{Uplink,Downlink} are true.
	if c := mgr.GetCounter("outbound>>>proxy>>>traffic>>>downlink"); c != nil {
		download = c.Value()
	}
	if c := mgr.GetCounter("outbound>>>proxy>>>traffic>>>uplink"); c != nil {
		upload = c.Value()
	}
	return download, upload
}

func (x *XrayEngine) ServerName() string {
	return x.serverName
}

func (x *XrayEngine) Duration() int64 {
	if !x.running {
		return 0
	}
	return int64(time.Since(x.startTime).Seconds())
}

// Start begins a VPN connection using xray-core with TUN (wintun).
func (x *XrayEngine) Start(profile *store.Profile, st *store.Store) error {
	x.mu.Lock()
	defer x.mu.Unlock()

	if x.running {
		return fmt.Errorf("already connected")
	}

	// Ensure geo data files exist
	ensureGeoFiles(st.DataDir())

	// Parse config and build xray JSON
	xrayJSON, err := buildXrayConfig(profile, st)
	if err != nil {
		return fmt.Errorf("config error: %w", err)
	}

	// Load xray-core config
	xconfig, err := xcore.LoadConfig("json", bytes.NewReader(xrayJSON))
	if err != nil {
		return fmt.Errorf("xray config load error: %w", err)
	}

	// Create and start xray instance
	instance, err := xcore.New(xconfig)
	if err != nil {
		return fmt.Errorf("xray init error: %w", err)
	}
	if err := instance.Start(); err != nil {
		instance.Close()
		return fmt.Errorf("xray start error: %w", err)
	}

	ctx, cancel := context.WithCancel(context.Background())
	x.instance = instance
	x.cancel = cancel

	// Verify SOCKS5 proxy is listening before starting TUN
	log.Printf("verifying SOCKS5 proxy on 127.0.0.1:%d ...", socksPort)
	for i := 0; i < 10; i++ {
		conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", socksPort), time.Second)
		if err == nil {
			conn.Close()
			log.Printf("SOCKS5 proxy is ready")
			break
		}
		if i == 9 {
			log.Printf("WARNING: SOCKS5 proxy not responding after 5s: %v", err)
		}
		time.Sleep(500 * time.Millisecond)
	}

	// Extract server address for route bypass
	serverAddr := extractServerAddress(profile)
	log.Printf("server address for bypass: %s", serverAddr)

	// Start TUN (wintun) to capture all traffic
	if err := startTUN(ctx, socksPort, serverAddr); err != nil {
		instance.Close()
		cancel()
		return fmt.Errorf("TUN error: %w", err)
	}

	x.running = true
	x.serverName = profile.Name
	x.startTime = time.Now()

	log.Printf("xray connected: %s", profile.Name)
	return nil
}

func (x *XrayEngine) Stop() {
	x.mu.Lock()
	defer x.mu.Unlock()

	if !x.running {
		return
	}

	stopTUN()

	if x.instance != nil {
		x.instance.Close()
		x.instance = nil
	}
	if x.cancel != nil {
		x.cancel()
	}

	x.running = false
	x.serverName = ""
	log.Println("xray disconnected")
}

// buildXrayConfig converts a profile's config (share link or JSON) into xray-core JSON config.
func buildXrayConfig(profile *store.Profile, st *store.Store) ([]byte, error) {
	cfg := cfgcrypt.Open(profile.Config)

	opts := config.CoreOptions{
		BypassIran: st.BypassIran,
		BlockAds:   st.BlockAds,
		BlockQuic:  st.BlockQuic,
		IPv6:       st.IPv6,
		MTU:        st.MTU,
		SocksPort:  socksPort,
		LogLevel:   "warning",
	}
	if st.DNS != "" {
		for _, d := range splitCSV(st.DNS) {
			opts.DNSServers = append(opts.DNSServers, d)
		}
	}
	if len(opts.DNSServers) == 0 {
		opts.DNSServers = []string{"1.1.1.1", "8.8.8.8"}
	}

	// If it's a share link, parse and build
	if config.IsShareLink(cfg) {
		parsed, err := config.Parse(cfg)
		if err != nil {
			return nil, fmt.Errorf("link parse error: %w", err)
		}
		return config.Build(parsed, opts)
	}

	// Check for WireGuard .conf format
	if config.LooksLikeWireGuard(cfg) {
		parsed, err := config.ParseWireGuardConf(cfg, profile.Name)
		if err != nil {
			return nil, fmt.Errorf("wireguard parse error: %w", err)
		}
		return config.Build(parsed, opts)
	}

	// Already JSON — validate and return
	var js json.RawMessage
	if err := json.Unmarshal([]byte(cfg), &js); err != nil {
		return nil, fmt.Errorf("invalid JSON config: %w", err)
	}
	return []byte(cfg), nil
}

// extractServerAddress gets the VPN server host from a profile config.
func extractServerAddress(profile *store.Profile) string {
	cfg := cfgcrypt.Open(profile.Config)
	if config.IsShareLink(cfg) {
		parsed, err := config.Parse(cfg)
		if err == nil {
			return parsed.Address
		}
	}
	if config.LooksLikeWireGuard(cfg) {
		parsed, err := config.ParseWireGuardConf(cfg, profile.Name)
		if err == nil {
			return parsed.Address
		}
	}
	host, _, err := config.ExtractServerAddr(cfg)
	if err == nil {
		return host
	}
	return ""
}

// PingServer checks if a server is reachable and returns latency in ms.
func PingServer(profile *store.Profile) (int, error) {
	cfg := cfgcrypt.Open(profile.Config)

	var host string
	var port int
	var err error

	// Handle OpenVPN configs — parse "remote host port" directive
	if profile.Engine == "openvpn" {
		host, port, err = extractOvpnRemote(cfg)
		if err != nil {
			return 0, err
		}
	} else if config.IsShareLink(cfg) {
		parsed, e := config.Parse(cfg)
		if e != nil {
			return 0, e
		}
		host = parsed.Address
		port = parsed.Port
	} else {
		host, port, err = config.ExtractServerAddr(cfg)
		if err != nil {
			return 0, err
		}
	}

	start := time.Now()
	conn, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", host, port), 5*time.Second)
	if err != nil {
		return 0, err
	}
	conn.Close()

	return int(time.Since(start).Milliseconds()), nil
}

// extractOvpnRemote parses an OpenVPN config to find the "remote host port" directive.
func extractOvpnRemote(cfg string) (string, int, error) {
	for _, line := range strings.Split(cfg, "\n") {
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "remote ") {
			parts := strings.Fields(line)
			if len(parts) >= 3 {
				p := 1194 // default OpenVPN port
				fmt.Sscanf(parts[2], "%d", &p)
				return parts[1], p, nil
			}
			if len(parts) == 2 {
				return parts[1], 1194, nil
			}
		}
	}
	return "", 0, fmt.Errorf("no remote directive found in OpenVPN config")
}

// ensureGeoFiles copies geoip.dat and geosite.dat to data dir if not present.
// Downloads them from GitHub if not found next to executable.
func ensureGeoFiles(dataDir string) {
	os.MkdirAll(dataDir, 0755)
	// Marker file to track if we've switched to Loyalsoldier geo files
	marker := filepath.Join(dataDir, ".loyalsoldier")
	needReplace := false
	if _, err := os.Stat(marker); err != nil {
		needReplace = true
	}
	for _, name := range []string{"geoip.dat", "geosite.dat"} {
		dst := filepath.Join(dataDir, name)
		if !needReplace {
			if _, err := os.Stat(dst); err == nil {
				continue
			}
		}
		// Remove old file if replacing
		os.Remove(dst)
		// Try to find next to executable
		exe, _ := os.Executable()
		src := filepath.Join(filepath.Dir(exe), name)
		if data, err := os.ReadFile(src); err == nil {
			os.WriteFile(dst, data, 0644)
			continue
		}
		// Download from Loyalsoldier (includes private, ir, and ads categories)
		dlURL := "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/" + name
		log.Printf("downloading %s from %s", name, dlURL)
		if err := downloadFile(dst, dlURL); err != nil {
			log.Printf("failed to download %s: %v", name, err)
		}
	}
	// Mark that we've switched to Loyalsoldier geo files
	if needReplace {
		os.WriteFile(marker, []byte("1"), 0644)
	}
	// Set xray asset dir
	os.Setenv("XRAY_LOCATION_ASSET", dataDir)
}

// downloadFile downloads a URL to a local file path, following redirects.
func downloadFile(dst, url string) error {
	client := &http.Client{Timeout: 60 * time.Second}
	resp, err := client.Get(url)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	f, err := os.Create(dst)
	if err != nil {
		return err
	}
	defer f.Close()
	_, err = io.Copy(f, resp.Body)
	return err
}

func splitCSV(s string) []string {
	var result []string
	for _, part := range splitBy(s, ',') {
		part = trimSpace(part)
		if part != "" {
			result = append(result, part)
		}
	}
	return result
}

func splitBy(s string, sep byte) []string {
	var parts []string
	start := 0
	for i := 0; i < len(s); i++ {
		if s[i] == sep {
			parts = append(parts, s[start:i])
			start = i + 1
		}
	}
	parts = append(parts, s[start:])
	return parts
}

func trimSpace(s string) string {
	i, j := 0, len(s)
	for i < j && (s[i] == ' ' || s[i] == '\t') {
		i++
	}
	for j > i && (s[j-1] == ' ' || s[j-1] == '\t') {
		j--
	}
	return s[i:j]
}
