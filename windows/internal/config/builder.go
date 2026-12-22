package config

import (
	"encoding/json"
	"fmt"
	"os"
	"strconv"
	"strings"
)

// geoFilesAvailable checks if geoip.dat and geosite.dat exist in the XRAY_LOCATION_ASSET directory.
func geoFilesAvailable() bool {
	dir := os.Getenv("XRAY_LOCATION_ASSET")
	if dir == "" {
		return false
	}
	for _, name := range []string{"geoip.dat", "geosite.dat"} {
		if _, err := os.Stat(dir + string(os.PathSeparator) + name); err != nil {
			return false
		}
	}
	return true
}

// Build creates a full xray-core JSON config for VPN connection.
func Build(p ParsedConfig, o CoreOptions) ([]byte, error) {
	root := map[string]interface{}{
		"log": map[string]interface{}{"loglevel": o.LogLevel},
		"policy": map[string]interface{}{
			"levels": map[string]interface{}{
				"8": map[string]interface{}{
					"handshake": 4, "connIdle": 300,
					"uplinkOnly": 1, "downlinkOnly": 1,
				},
			},
			"system": map[string]interface{}{
				"statsOutboundUplink": true, "statsOutboundDownlink": true,
			},
		},
		"stats": map[string]interface{}{},
	}

	sniffing := map[string]interface{}{
		"enabled":      true,
		"destOverride": []string{"http", "tls", "quic"},
	}

	inbounds := []interface{}{
		map[string]interface{}{
			"tag": "socks", "listen": "127.0.0.1", "port": o.SocksPort,
			"protocol": "socks",
			"settings": map[string]interface{}{"auth": "noauth", "udp": true, "userLevel": 8},
			"sniffing": sniffing,
		},
		map[string]interface{}{
			"tag": "http-in", "listen": "127.0.0.1", "port": o.SocksPort + 1,
			"protocol": "http",
		},
	}
	root["inbounds"] = inbounds

	proxyOut, err := outbound(p)
	if err != nil {
		return nil, err
	}

	domainStrategy := "UseIPv4"
	if o.IPv6 {
		domainStrategy = "UseIP"
	}

	outbounds := []interface{}{
		proxyOut,
		map[string]interface{}{
			"tag": "direct", "protocol": "freedom",
			"settings": map[string]interface{}{"domainStrategy": domainStrategy},
		},
		map[string]interface{}{
			"tag": "block", "protocol": "blackhole",
			"settings": map[string]interface{}{"response": map[string]interface{}{"type": "http"}},
		},
		map[string]interface{}{
			"tag": "dns-out", "protocol": "dns",
		},
	}
	root["outbounds"] = outbounds

	// DNS
	var dnsServers []interface{}
	for _, s := range o.DNSServers {
		s = strings.TrimSpace(s)
		if s != "" {
			dnsServers = append(dnsServers, s)
		}
	}
	if len(dnsServers) == 0 {
		dnsServers = []interface{}{"1.1.1.1"}
	}
	queryStrategy := "UseIPv4"
	if o.IPv6 {
		queryStrategy = "UseIP"
	}
	root["dns"] = map[string]interface{}{
		"servers":       dnsServers,
		"queryStrategy": queryStrategy,
	}

	// Routing rules — only use geoip/geosite rules if asset files exist
	hasGeoFiles := geoFilesAvailable()
	var rules []interface{}
	if o.BlockQuic {
		rules = append(rules, rule("network", "udp", "port", "443", "outboundTag", "block"))
	}
	if o.BlockAds && hasGeoFiles {
		rules = append(rules, map[string]interface{}{
			"type": "field", "domain": []string{"geosite:category-ads-all"}, "outboundTag": "block",
		})
	}
	if hasGeoFiles {
		rules = append(rules, map[string]interface{}{
			"type": "field", "ip": []string{"geoip:private"}, "outboundTag": "direct",
		})
	}
	// Always bypass private IPs via plain CIDR (no geo file needed)
	rules = append(rules, map[string]interface{}{
		"type": "field", "ip": []string{
			"10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",
			"127.0.0.0/8", "169.254.0.0/16",
		}, "outboundTag": "direct",
	})
	if o.BypassIran && hasGeoFiles {
		rules = append(rules, map[string]interface{}{
			"type": "field", "domain": []string{"domain:ir", "geosite:category-ir"}, "outboundTag": "direct",
		})
		rules = append(rules, map[string]interface{}{
			"type": "field", "ip": []string{"geoip:ir"}, "outboundTag": "direct",
		})
	}

	routingStrategy := "AsIs"
	if o.BypassIran {
		routingStrategy = "IPIfNonMatch"
	}
	root["routing"] = map[string]interface{}{
		"domainStrategy": routingStrategy,
		"rules":          rules,
	}

	return json.Marshal(root)
}

// BuildForTest creates a minimal config for measuring server delay.
func BuildForTest(p ParsedConfig) ([]byte, error) {
	proxyOut, err := outbound(p)
	if err != nil {
		return nil, err
	}
	root := map[string]interface{}{
		"log":       map[string]interface{}{"loglevel": "none"},
		"outbounds": []interface{}{proxyOut},
	}
	return json.Marshal(root)
}

// BuildProbe creates a config with only a SOCKS inbound for server probing.
func BuildProbe(p ParsedConfig, socksPort int) ([]byte, error) {
	proxyOut, err := outbound(p)
	if err != nil {
		return nil, err
	}
	root := map[string]interface{}{
		"log": map[string]interface{}{"loglevel": "none"},
		"inbounds": []interface{}{
			map[string]interface{}{
				"tag": "probe", "listen": "127.0.0.1", "port": socksPort,
				"protocol": "socks",
				"settings": map[string]interface{}{"auth": "noauth", "udp": false},
			},
		},
		"outbounds": []interface{}{proxyOut},
	}
	return json.Marshal(root)
}

func rule(kvs ...string) map[string]interface{} {
	m := map[string]interface{}{"type": "field"}
	for i := 0; i+1 < len(kvs); i += 2 {
		m[kvs[i]] = kvs[i+1]
	}
	return m
}

func outbound(p ParsedConfig) (map[string]interface{}, error) {
	out := map[string]interface{}{"tag": "proxy"}

	if p.Protocol == "wireguard" {
		return wireguardOutbound(p, out), nil
	}

	var settings map[string]interface{}

	switch p.Protocol {
	case "vless":
		out["protocol"] = "vless"
		user := map[string]interface{}{
			"id":    p.Secret,
			"level": 8,
		}
		enc := p.Method
		if enc == "" {
			enc = "none"
		}
		user["encryption"] = enc
		if p.Flow != "" {
			user["flow"] = p.Flow
		}
		settings = map[string]interface{}{
			"vnext": []interface{}{
				map[string]interface{}{
					"address": p.Address,
					"port":    p.Port,
					"users":   []interface{}{user},
				},
			},
		}
	case "vmess":
		out["protocol"] = "vmess"
		user := map[string]interface{}{
			"id":    p.Secret,
			"level": 8,
		}
		sec := p.Method
		if sec == "" {
			sec = "auto"
		}
		user["security"] = sec
		settings = map[string]interface{}{
			"vnext": []interface{}{
				map[string]interface{}{
					"address": p.Address,
					"port":    p.Port,
					"users":   []interface{}{user},
				},
			},
		}
	case "trojan":
		out["protocol"] = "trojan"
		settings = map[string]interface{}{
			"servers": []interface{}{
				map[string]interface{}{
					"address":  p.Address,
					"port":     p.Port,
					"password": p.Secret,
					"level":    8,
				},
			},
		}
	case "shadowsocks":
		out["protocol"] = "shadowsocks"
		settings = map[string]interface{}{
			"servers": []interface{}{
				map[string]interface{}{
					"address":  p.Address,
					"port":     p.Port,
					"method":   p.Method,
					"password": p.Secret,
					"level":    8,
				},
			},
		}
	case "hysteria2":
		out["protocol"] = "hysteria"
		settings = map[string]interface{}{
			"version": 2,
		}
	default:
		return nil, fmt.Errorf("unsupported protocol: %s", p.Protocol)
	}

	out["settings"] = settings
	out["streamSettings"] = streamSettings(p)
	if p.Protocol != "hysteria2" {
		out["mux"] = map[string]interface{}{"enabled": false}
	}
	return out, nil
}

func wireguardOutbound(p ParsedConfig, out map[string]interface{}) map[string]interface{} {
	out["protocol"] = "wireguard"
	peer := map[string]interface{}{
		"publicKey":  p.PublicKey,
		"endpoint":   fmt.Sprintf("%s:%d", p.Address, p.Port),
		"allowedIPs": []string{"0.0.0.0/0", "::/0"},
	}
	if p.PresharedKey != "" {
		peer["preSharedKey"] = p.PresharedKey
	}
	addr := p.InterfaceAddr
	if addr == "" {
		addr = "172.16.0.2/32"
	}
	mtu := p.AlterID
	if mtu < 1200 || mtu > 1500 {
		mtu = 1420
	}
	settings := map[string]interface{}{
		"secretKey": p.Secret,
		"address":   csvToArray(addr),
		"peers":     []interface{}{peer},
		"mtu":       mtu,
	}
	if len(p.Reserved) == 3 {
		settings["reserved"] = p.Reserved
	}
	out["settings"] = settings
	return out
}

func streamSettings(p ParsedConfig) map[string]interface{} {
	s := map[string]interface{}{}

	if p.Protocol == "shadowsocks" {
		s["network"] = "tcp"
		return s
	}

	if p.Protocol == "hysteria2" {
		s["network"] = "hysteria"
		s["hysteriaSettings"] = map[string]interface{}{"version": 2, "auth": p.Secret}
		s["security"] = "tls"
		s["tlsSettings"] = tlsSettings(p, "h3")
		if p.ObfsPassword != "" {
			s["finalmask"] = map[string]interface{}{
				"udp": []interface{}{
					map[string]interface{}{
						"type":     "salamander",
						"settings": map[string]interface{}{"password": p.ObfsPassword},
					},
				},
			}
		}
		return s
	}

	switch p.Network {
	case "tcp":
		s["network"] = "tcp"
		if p.HeaderType == "http" {
			headers := map[string]interface{}{}
			if p.Host != "" {
				headers["Host"] = csvToArray(p.Host)
			}
			path := p.Path
			if path == "" {
				path = "/"
			}
			s["tcpSettings"] = map[string]interface{}{
				"header": map[string]interface{}{
					"type": "http",
					"request": map[string]interface{}{
						"path":    csvToArray(path),
						"headers": headers,
					},
				},
			}
		}
	case "ws":
		s["network"] = "ws"
		path := p.Path
		if path == "" {
			path = "/"
		}
		s["wsSettings"] = map[string]interface{}{"path": path, "host": p.Host}
	case "httpupgrade":
		s["network"] = "httpupgrade"
		path := p.Path
		if path == "" {
			path = "/"
		}
		s["httpupgradeSettings"] = map[string]interface{}{"path": path, "host": p.Host}
	case "grpc":
		s["network"] = "grpc"
		g := map[string]interface{}{
			"serviceName": p.Path,
			"multiMode":   p.Mode == "multi",
		}
		if p.Host != "" {
			g["authority"] = p.Host
		}
		s["grpcSettings"] = g
	case "xhttp":
		s["network"] = "xhttp"
		path := p.Path
		if path == "" {
			path = "/"
		}
		mode := p.Mode
		if mode == "" {
			mode = "auto"
		}
		x := map[string]interface{}{"path": path, "host": p.Host, "mode": mode}
		if p.Extra != "" {
			var extra map[string]interface{}
			if json.Unmarshal([]byte(p.Extra), &extra) == nil {
				x["extra"] = extra
			}
		}
		s["xhttpSettings"] = x
	case "kcp":
		s["network"] = "kcp"
	default:
		s["network"] = p.Network
	}

	switch p.Security {
	case "tls":
		s["security"] = "tls"
		s["tlsSettings"] = tlsSettings(p, "")
	case "reality":
		s["security"] = "reality"
		sni := p.SNI
		if sni == "" {
			sni = p.Address
		}
		fp := p.Fingerprint
		if fp == "" {
			fp = "chrome"
		}
		s["realitySettings"] = map[string]interface{}{
			"serverName":  sni,
			"fingerprint": fp,
			"publicKey":   p.PublicKey,
			"shortId":     p.ShortID,
			"spiderX":     p.SpiderX,
		}
	default:
		s["security"] = "none"
	}

	return s
}

func tlsSettings(p ParsedConfig, defaultALPN string) map[string]interface{} {
	t := map[string]interface{}{}
	sni := p.SNI
	if sni == "" {
		parts := strings.Split(p.Host, ",")
		h := strings.TrimSpace(parts[0])
		if h != "" {
			sni = h
		} else if !isIP(p.Address) {
			sni = p.Address
		}
	}
	if sni != "" {
		t["serverName"] = sni
	}
	alpn := p.ALPN
	if alpn == "" {
		alpn = defaultALPN
	}
	if alpn != "" {
		t["alpn"] = csvToArray(alpn)
	}
	if p.Fingerprint != "" {
		t["fingerprint"] = p.Fingerprint
	} else if p.Protocol != "hysteria2" {
		t["fingerprint"] = "chrome"
	}
	if p.AllowInsecure {
		t["allowInsecure"] = true
	}
	return t
}

func csvToArray(s string) []string {
	var result []string
	for _, part := range strings.Split(s, ",") {
		part = strings.TrimSpace(part)
		if part != "" {
			result = append(result, part)
		}
	}
	return result
}

func isIP(s string) bool {
	for _, c := range s {
		if c != '.' && !(c >= '0' && c <= '9') && c != ':' {
			return false
		}
	}
	return true
}

// ExtractServerAddr extracts host and port from a parsed config's address.
func ExtractServerAddr(configStr string) (string, int, error) {
	p, err := Parse(configStr)
	if err != nil {
		// Try as JSON
		var obj map[string]interface{}
		if json.Unmarshal([]byte(configStr), &obj) == nil {
			if outbounds, ok := obj["outbounds"].([]interface{}); ok && len(outbounds) > 0 {
				if ob, ok := outbounds[0].(map[string]interface{}); ok {
					if settings, ok := ob["settings"].(map[string]interface{}); ok {
						addr, _ := settings["address"].(string)
						port, _ := settings["port"].(float64)
						if addr != "" {
							return addr, int(port), nil
						}
					}
				}
			}
		}
		return "", 0, fmt.Errorf("cannot extract server address")
	}
	if p.Address == "" {
		return "", 0, fmt.Errorf("no address in config")
	}
	return p.Address, p.Port, nil
}

// IsShareLink checks if the config string is a share link (vs raw JSON).
func IsShareLink(config string) bool {
	config = strings.TrimSpace(config)
	for _, s := range schemes {
		if strings.HasPrefix(strings.ToLower(config), s) {
			return true
		}
	}
	return false
}

// helper for displaying port in names
func portStr(port int) string {
	return strconv.Itoa(port)
}
