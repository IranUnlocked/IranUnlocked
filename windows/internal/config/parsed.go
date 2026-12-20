package config

// ParsedConfig holds all fields parsed from a share link, matching the Android Profile structure.
type ParsedConfig struct {
	Protocol string // vless, vmess, trojan, shadowsocks, hysteria2, wireguard
	Name     string
	Address  string
	Port     int
	Secret   string // UUID / password / private key
	Method   string // encryption method (auto, aes-128-gcm, etc.)
	Flow     string // xtls-rprx-vision etc.
	AlterID  int

	// Transport
	Network    string // tcp, ws, grpc, xhttp, httpupgrade, kcp, hysteria
	HeaderType string // none, http
	Host       string
	Path       string
	Mode       string
	Extra      string

	// Security
	Security      string // none, tls, reality
	SNI           string
	ALPN          string
	Fingerprint   string
	PublicKey     string
	ShortID       string
	SpiderX       string
	AllowInsecure bool

	// WireGuard specific
	InterfaceAddr string // e.g. "172.16.0.2/32"
	PresharedKey  string
	Reserved      []int  // 3-byte reserved for WARP

	// Hysteria2
	ObfsPassword string

	// Original link
	Link string
}

// CoreOptions mirrors Android's CoreOptions — settings that shape the generated xray config.
type CoreOptions struct {
	BypassIran bool
	BlockAds   bool
	BlockQuic  bool
	DNSServers []string
	MTU        int
	IPv6       bool
	SocksPort  int
	LogLevel   string
}

func DefaultOptions() CoreOptions {
	return CoreOptions{
		BypassIran: true,
		BlockQuic:  true,
		DNSServers: []string{"1.1.1.1", "8.8.8.8"},
		MTU:        1500,
		SocksPort:  10808,
		LogLevel:   "warning",
	}
}
