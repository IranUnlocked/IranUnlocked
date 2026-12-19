package engine

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"net"
	"sync"
	"time"

	"github.com/IranUnlocked/IranUnlocked/windows/internal/store"
)

const (
	socksPort = 10808
	httpPort  = 10809
)

// XrayEngine manages an xray-core instance for V2Ray/VLESS/VMess/Trojan connections.
type XrayEngine struct {
	mu         sync.Mutex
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
func (x *XrayEngine) Start(profile *store.Profile, dataDir string) error {
	x.mu.Lock()
	defer x.mu.Unlock()

	if x.running {
		return fmt.Errorf("already connected")
	}

	// Parse the config (V2Ray/VLESS/VMess/Trojan share link or JSON)
	xrayConfig, err := buildXrayConfig(profile)
	if err != nil {
		return fmt.Errorf("config error: %w", err)
	}

	ctx, cancel := context.WithCancel(context.Background())
	x.cancel = cancel

	// Start xray-core instance
	if err := startXrayCore(ctx, xrayConfig, dataDir); err != nil {
		cancel()
		return err
	}

	// Start TUN (wintun) to capture all traffic
	if err := startTUN(ctx, socksPort); err != nil {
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

	if x.cancel != nil {
		x.cancel()
	}

	stopTUN()
	x.running = false
	x.serverName = ""
	log.Println("xray disconnected")
}

// buildXrayConfig converts a profile's config (share link or JSON) into xray-core JSON config.
func buildXrayConfig(profile *store.Profile) ([]byte, error) {
	config := profile.Config

	// If it's a share link (vless://, vmess://, trojan://), parse it
	if len(config) > 0 && (config[0] != '{') {
		return parseShareLink(config)
	}

	// Already JSON — validate and return
	var js json.RawMessage
	if err := json.Unmarshal([]byte(config), &js); err != nil {
		return nil, fmt.Errorf("invalid JSON config: %w", err)
	}
	return []byte(config), nil
}

// parseShareLink converts a V2Ray share link to xray-core JSON config.
func parseShareLink(link string) ([]byte, error) {
	// Build a full xray-core config with:
	// - inbound: SOCKS5 on 127.0.0.1:10808, HTTP on 127.0.0.1:10809
	// - outbound: parsed from the share link
	// - routing: default rules

	outbound, err := linkToOutbound(link)
	if err != nil {
		return nil, err
	}

	fullConfig := map[string]interface{}{
		"log": map[string]interface{}{
			"loglevel": "warning",
		},
		"inbounds": []interface{}{
			map[string]interface{}{
				"tag":      "socks-in",
				"port":     socksPort,
				"listen":   "127.0.0.1",
				"protocol": "socks",
				"settings": map[string]interface{}{
					"udp": true,
				},
			},
			map[string]interface{}{
				"tag":      "http-in",
				"port":     httpPort,
				"listen":   "127.0.0.1",
				"protocol": "http",
			},
		},
		"outbounds": []interface{}{
			outbound,
			map[string]interface{}{
				"tag":      "direct",
				"protocol": "freedom",
			},
			map[string]interface{}{
				"tag":      "block",
				"protocol": "blackhole",
			},
		},
		"routing": map[string]interface{}{
			"domainStrategy": "AsIs",
			"rules": []interface{}{
				map[string]interface{}{
					"type":        "field",
					"ip":          []string{"geoip:private"},
					"outboundTag": "direct",
				},
			},
		},
	}

	return json.Marshal(fullConfig)
}

// linkToOutbound parses a share link and returns an xray outbound config.
func linkToOutbound(link string) (map[string]interface{}, error) {
	// TODO: implement full parsing for vless://, vmess://, trojan://, ss://
	// For now, return a placeholder that will be implemented
	return nil, fmt.Errorf("share link parsing not yet implemented for: %s", truncate(link, 20))
}

func truncate(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n] + "..."
}

// startXrayCore starts the xray-core engine with the given config.
func startXrayCore(ctx context.Context, config []byte, dataDir string) error {
	// TODO: Import and start xray-core programmatically
	// This will use github.com/xtls/xray-core/core
	//
	// instance, err := core.StartInstance("json", config)
	// if err != nil { return err }
	//
	// go func() {
	//     <-ctx.Done()
	//     instance.Close()
	// }()

	// For now, verify the SOCKS port is not already in use
	ln, err := net.Listen("tcp", fmt.Sprintf("127.0.0.1:%d", socksPort))
	if err != nil {
		return fmt.Errorf("port %d already in use", socksPort)
	}
	ln.Close()

	return nil
}

// PingServer checks if a server is reachable and returns latency in ms.
func PingServer(profile *store.Profile) (int, error) {
	start := time.Now()

	// Extract host:port from config
	host, port, err := extractServerAddr(profile.Config)
	if err != nil {
		return 0, err
	}

	conn, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", host, port), 5*time.Second)
	if err != nil {
		return 0, err
	}
	conn.Close()

	return int(time.Since(start).Milliseconds()), nil
}

func extractServerAddr(config string) (string, int, error) {
	// TODO: parse address from config/share link
	return "", 0, fmt.Errorf("not implemented")
}
