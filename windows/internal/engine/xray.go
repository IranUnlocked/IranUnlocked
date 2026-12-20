package engine

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"log"
	"net"
	"os"
	"path/filepath"
	"sync"
	"time"

	"github.com/IranUnlocked/IranUnlocked/windows/internal/cfgcrypt"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/config"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/store"

	xcore "github.com/xtls/xray-core/core"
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

// GetTraffic returns download and upload bytes per second.
// TODO: integrate xray stats service for real traffic data.
func (x *XrayEngine) GetTraffic() (download, upload int64) {
	return 0, 0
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

	// Start TUN (wintun) to capture all traffic
	if err := startTUN(ctx, socksPort); err != nil {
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

// PingServer checks if a server is reachable and returns latency in ms.
func PingServer(profile *store.Profile) (int, error) {
	cfg := cfgcrypt.Open(profile.Config)

	var host string
	var port int
	var err error

	if config.IsShareLink(cfg) {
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

// ensureGeoFiles copies geoip.dat and geosite.dat to data dir if not present.
func ensureGeoFiles(dataDir string) {
	for _, name := range []string{"geoip.dat", "geosite.dat"} {
		dst := filepath.Join(dataDir, name)
		if _, err := os.Stat(dst); err == nil {
			continue
		}
		// Try to find next to executable
		exe, _ := os.Executable()
		src := filepath.Join(filepath.Dir(exe), name)
		if data, err := os.ReadFile(src); err == nil {
			os.WriteFile(dst, data, 0644)
		}
	}
	// Set xray asset dir
	os.Setenv("XRAY_LOCATION_ASSET", dataDir)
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
