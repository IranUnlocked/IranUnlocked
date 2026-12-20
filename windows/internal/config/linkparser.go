package config

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net/url"
	"regexp"
	"strconv"
	"strings"
)

var schemes = []string{"vless://", "vmess://", "trojan://", "ss://", "hy2://", "hysteria2://"}
var linkStartRe = regexp.MustCompile(`(?i)(?:^|[^a-z0-9])(vless|vmess|trojan|ss|hy2|hysteria2)://`)

// ParseMany extracts every config link found in text (subscription body, clipboard, etc.).
func ParseMany(text string) []ParsedConfig {
	body := DecodeSubscriptionBody(text)
	var result []ParsedConfig
	for _, line := range strings.Split(body, "\n") {
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		matches := linkStartRe.FindAllStringIndex(line, -1)
		if len(matches) == 0 {
			continue
		}
		for i, m := range matches {
			// find the actual start of the scheme
			start := m[0]
			sub := line[start:]
			if len(sub) > 0 && !isSchemeChar(sub[0]) {
				start++
			}
			end := len(line)
			if i+1 < len(matches) {
				end = matches[i+1][0]
				sub2 := line[end:]
				if len(sub2) > 0 && !isSchemeChar(sub2[0]) {
					end++
				}
			}
			candidate := strings.TrimSpace(line[start:end])
			if p, err := Parse(candidate); err == nil {
				result = append(result, p)
			}
		}
	}
	return result
}

func isSchemeChar(c byte) bool {
	return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
}

// DecodeSubscriptionBody handles base64-encoded subscription bodies.
func DecodeSubscriptionBody(text string) string {
	trimmed := strings.TrimSpace(text)
	for _, s := range schemes {
		if strings.Contains(strings.ToLower(trimmed), s) {
			return trimmed
		}
	}
	cleaned := strings.ReplaceAll(strings.ReplaceAll(trimmed, "\n", ""), "\r", "")
	decoded := b64Decode(cleaned)
	if decoded != "" {
		for _, s := range schemes {
			if strings.Contains(strings.ToLower(decoded), s) {
				return decoded
			}
		}
	}
	return trimmed
}

// Parse parses a single share link into a ParsedConfig.
func Parse(link string) (ParsedConfig, error) {
	l := strings.TrimSpace(link)
	// remove text after space that is not part of #name
	hash := strings.Index(l, "#")
	head := l
	if hash >= 0 {
		head = l[:hash]
	}
	if ws := strings.IndexFunc(head, func(r rune) bool { return r == ' ' || r == '\t' }); ws >= 0 {
		l = head[:ws]
		if hash >= 0 {
			l += link[hash:]
		}
	}

	lower := strings.ToLower(l)
	var p ParsedConfig
	var err error
	switch {
	case strings.HasPrefix(lower, "vmess://"):
		p, err = parseVmess(l)
	case strings.HasPrefix(lower, "vless://"):
		p, err = parseStandard(l, "vless")
	case strings.HasPrefix(lower, "trojan://"):
		p, err = parseStandard(l, "trojan")
	case strings.HasPrefix(lower, "ss://"):
		p, err = parseShadowsocks(l)
	case strings.HasPrefix(lower, "hy2://"), strings.HasPrefix(lower, "hysteria2://"):
		p, err = parseHysteria2(l)
	default:
		return p, fmt.Errorf("unsupported scheme")
	}
	if err == nil {
		p.Link = l
	}
	return p, err
}

// ---------- URI helpers ----------

type uriParts struct {
	UserInfo string
	Host     string
	Port     int
	Query    map[string]string
	Fragment string
}

func splitURI(link string) uriParts {
	rest := link
	if idx := strings.Index(rest, "://"); idx >= 0 {
		rest = rest[idx+3:]
	}
	var fragment string
	if hi := strings.Index(rest, "#"); hi >= 0 {
		fragment = urlDec(rest[hi+1:])
		rest = rest[:hi]
	}
	var queryStr string
	if qi := strings.Index(rest, "?"); qi >= 0 {
		queryStr = rest[qi+1:]
		rest = rest[:qi]
	}
	rest = strings.TrimRight(rest, "/")

	at := strings.LastIndex(rest, "@")
	userInfo := ""
	if at >= 0 {
		userInfo = urlDec(rest[:at])
		rest = rest[at+1:]
	}
	// strip path
	if sl := strings.Index(rest, "/"); sl >= 0 {
		rest = rest[:sl]
	}

	host, port := parseHostPort(rest)
	query := parseQuery(queryStr)

	return uriParts{userInfo, host, port, query, fragment}
}

func parseHostPort(hp string) (string, int) {
	if strings.HasPrefix(hp, "[") {
		end := strings.Index(hp, "]")
		if end < 0 {
			return hp, 443
		}
		host := hp[1:end]
		portStr := strings.TrimPrefix(hp[end+1:], ":")
		port, _ := strconv.Atoi(portStr)
		if port == 0 {
			port = 443
		}
		return host, port
	}
	c := strings.LastIndex(hp, ":")
	if c >= 0 {
		host := hp[:c]
		port, _ := strconv.Atoi(hp[c+1:])
		if port == 0 {
			port = 443
		}
		return host, port
	}
	return hp, 443
}

func parseQuery(qs string) map[string]string {
	m := make(map[string]string)
	if qs == "" {
		return m
	}
	for _, pair := range strings.Split(qs, "&") {
		if pair == "" {
			continue
		}
		eq := strings.Index(pair, "=")
		if eq < 0 {
			m[strings.ToLower(pair)] = ""
		} else {
			m[strings.ToLower(pair[:eq])] = urlDec(pair[eq+1:])
		}
	}
	return m
}

func urlDec(s string) string {
	s = strings.ReplaceAll(s, "+", "%2B")
	d, err := url.QueryUnescape(s)
	if err != nil {
		return s
	}
	return d
}

func b64Decode(s string) string {
	t := strings.TrimSpace(s)
	t = strings.ReplaceAll(t, "-", "+")
	t = strings.ReplaceAll(t, "_", "/")
	for len(t)%4 != 0 {
		t += "="
	}
	b, err := base64.StdEncoding.DecodeString(t)
	if err != nil {
		return ""
	}
	return string(b)
}

func isTrue(v string) bool {
	return v == "1" || strings.EqualFold(v, "true")
}

func normalizeNetwork(n string) string {
	switch strings.ToLower(n) {
	case "", "raw", "tcp":
		return "tcp"
	case "websocket", "ws":
		return "ws"
	case "splithttp", "xhttp":
		return "xhttp"
	case "h2", "http":
		return "xhttp"
	case "mkcp", "kcp":
		return "kcp"
	default:
		return strings.ToLower(n)
	}
}

func applyQuery(p *ParsedConfig, q map[string]string) {
	p.Network = normalizeNetwork(qget(q, "type", "tcp"))
	p.HeaderType = qget(q, "headertype", "none")
	p.Host = qget(q, "host", "")
	switch p.Network {
	case "grpc":
		p.Path = qgetFirst(q, "servicename", "path")
	case "kcp":
		p.Path = qgetFirst(q, "seed", "path")
	default:
		p.Path = qget(q, "path", "")
	}
	p.Mode = qget(q, "mode", "")
	p.Extra = qget(q, "extra", "")
	sec := strings.ToLower(qget(q, "security", p.Security))
	if sec == "" {
		sec = "none"
	}
	if sec == "xtls" {
		sec = "tls"
	}
	p.Security = sec
	p.SNI = qgetFirst(q, "sni", "peer")
	p.ALPN = qget(q, "alpn", "")
	p.Fingerprint = qget(q, "fp", "")
	p.PublicKey = qget(q, "pbk", "")
	p.ShortID = qget(q, "sid", "")
	p.SpiderX = qget(q, "spx", "")
	p.Flow = qget(q, "flow", "")
	p.AllowInsecure = isTrue(q["allowinsecure"]) || isTrue(q["insecure"])
}

func qget(q map[string]string, key, def string) string {
	if v, ok := q[key]; ok {
		return v
	}
	return def
}

func qgetFirst(q map[string]string, keys ...string) string {
	for _, k := range keys {
		if v, ok := q[k]; ok {
			return v
		}
	}
	return ""
}

// ---------- Protocol parsers ----------

func parseStandard(link, protocol string) (ParsedConfig, error) {
	parts := splitURI(link)
	p := ParsedConfig{Protocol: protocol}
	p.Secret = parts.UserInfo
	p.Address = parts.Host
	p.Port = parts.Port
	if protocol == "trojan" {
		p.Security = "tls"
	} else {
		p.Security = "none"
	}
	applyQuery(&p, parts.Query)
	if protocol == "vless" {
		p.Method = qget(parts.Query, "encryption", "none")
	}
	p.Name = parts.Fragment
	if p.Name == "" {
		p.Name = fmt.Sprintf("%s:%d", parts.Host, parts.Port)
	}
	return p, nil
}

func parseVmess(link string) (ParsedConfig, error) {
	payload := link[len("vmess://"):]
	if hi := strings.Index(payload, "#"); hi >= 0 {
		payload = payload[:hi]
	}
	decoded := b64Decode(payload)
	if decoded == "" || !strings.HasPrefix(strings.TrimSpace(decoded), "{") {
		// Try as standard URI format
		p, err := parseStandard(link, "vmess")
		if err == nil {
			p.Method = "auto"
		}
		return p, err
	}

	var o map[string]interface{}
	if err := json.Unmarshal([]byte(decoded), &o); err != nil {
		return ParsedConfig{}, err
	}
	p := ParsedConfig{Protocol: "vmess"}
	p.Name = jstr(o, "ps")
	if p.Name == "" {
		p.Name = jstr(o, "add")
	}
	p.Address = jstr(o, "add")
	p.Port = jint(o, "port", 443)
	p.Secret = jstr(o, "id")
	p.AlterID = jint(o, "aid", 0)
	p.Method = jstr(o, "scy")
	if p.Method == "" {
		p.Method = "auto"
	}
	p.Network = normalizeNetwork(jstr(o, "net"))
	p.HeaderType = jstr(o, "type")
	if p.HeaderType == "" {
		p.HeaderType = "none"
	}
	p.Host = jstr(o, "host")
	p.Path = jstr(o, "path")
	if p.Network == "grpc" {
		if p.HeaderType == "multi" {
			p.Mode = "multi"
		}
		p.HeaderType = "none"
	}
	if p.Network == "xhttp" && p.HeaderType != "none" {
		p.Mode = p.HeaderType
		p.HeaderType = "none"
	}
	sec := strings.ToLower(jstr(o, "tls"))
	if sec == "" {
		sec = "none"
	}
	p.Security = sec
	p.SNI = jstr(o, "sni")
	p.ALPN = jstr(o, "alpn")
	p.Fingerprint = jstr(o, "fp")
	p.AllowInsecure = isTrue(jstr(o, "allowInsecure")) || isTrue(jstr(o, "insecure"))
	return p, nil
}

func parseShadowsocks(link string) (ParsedConfig, error) {
	p := ParsedConfig{Protocol: "shadowsocks"}
	body := link[len("ss://"):]
	name := ""
	if strings.Contains(body, "#") {
		name = urlDec(body[strings.Index(body, "#")+1:])
		body = body[:strings.Index(body, "#")]
	}

	if !strings.Contains(body, "@") {
		// legacy: ss://base64(method:password@host:port)
		decoded := b64Decode(strings.SplitN(body, "?", 2)[0])
		if decoded == "" {
			return p, fmt.Errorf("invalid ss link")
		}
		at := strings.LastIndex(decoded, "@")
		if at < 0 {
			return p, fmt.Errorf("invalid ss link")
		}
		cred := decoded[:at]
		hp := splitURI("ss://" + decoded[at+1:])
		p.Method = strings.SplitN(cred, ":", 2)[0]
		if strings.Contains(cred, ":") {
			p.Secret = cred[strings.Index(cred, ":")+1:]
		}
		p.Address = hp.Host
		p.Port = hp.Port
	} else {
		// SIP002: ss://base64(method:password)@host:port
		parts := splitURI("ss://" + body)
		rawUser := body[:strings.LastIndex(body, "@")]
		var cred string
		if strings.Contains(rawUser, ":") {
			cred = urlDec(rawUser)
		} else {
			cred = b64Decode(urlDec(rawUser))
			if cred == "" {
				return p, fmt.Errorf("invalid ss link")
			}
		}
		p.Method = strings.SplitN(cred, ":", 2)[0]
		if strings.Contains(cred, ":") {
			p.Secret = cred[strings.Index(cred, ":")+1:]
		}
		p.Address = parts.Host
		p.Port = parts.Port
	}
	p.Network = "tcp"
	p.Name = name
	if p.Name == "" {
		p.Name = fmt.Sprintf("%s:%d", p.Address, p.Port)
	}
	return p, nil
}

func parseHysteria2(link string) (ParsedConfig, error) {
	parts := splitURI(link)
	q := parts.Query
	p := ParsedConfig{Protocol: "hysteria2"}
	p.Secret = parts.UserInfo
	p.Address = parts.Host
	p.Port = parts.Port
	p.Security = "tls"
	p.Network = "hysteria"
	p.SNI = qgetFirst(q, "sni", "peer")
	p.ALPN = qget(q, "alpn", "h3")
	p.AllowInsecure = isTrue(q["insecure"]) || isTrue(q["allowinsecure"])
	if strings.EqualFold(qget(q, "obfs", ""), "salamander") {
		p.ObfsPassword = qget(q, "obfs-password", "")
	}
	p.Name = parts.Fragment
	if p.Name == "" {
		p.Name = fmt.Sprintf("%s:%d", parts.Host, parts.Port)
	}
	return p, nil
}

// ParseWireGuardConf parses a WireGuard .conf (INI) into a ParsedConfig.
func ParseWireGuardConf(text, name string) (ParsedConfig, error) {
	m := make(map[string]string)
	section := ""
	for _, raw := range strings.Split(text, "\n") {
		line := strings.TrimSpace(strings.SplitN(raw, "#", 2)[0])
		if line == "" {
			continue
		}
		if strings.HasPrefix(line, "[") {
			section = strings.ToLower(strings.Trim(line, "[] "))
			continue
		}
		eq := strings.Index(line, "=")
		if eq < 0 {
			continue
		}
		key := section + "." + strings.ToLower(strings.TrimSpace(line[:eq]))
		m[key] = strings.TrimSpace(line[eq+1:])
	}

	priv := m["interface.privatekey"]
	pub := m["peer.publickey"]
	endpoint := m["peer.endpoint"]
	if priv == "" || pub == "" || endpoint == "" {
		return ParsedConfig{}, fmt.Errorf("invalid wireguard config")
	}

	host, port := parseHostPort(endpoint)
	p := ParsedConfig{
		Protocol:      "wireguard",
		Secret:        priv,
		PublicKey:     pub,
		Address:       host,
		Port:          port,
		InterfaceAddr: m["interface.address"],
		PresharedKey:  m["peer.presharedkey"],
	}
	if name != "" {
		p.Name = name
	} else {
		p.Name = fmt.Sprintf("WG %s:%d", host, port)
	}
	return p, nil
}

// LooksLikeWireGuard checks if text looks like a WireGuard .conf file.
func LooksLikeWireGuard(text string) bool {
	lower := strings.ToLower(text)
	return strings.Contains(lower, "[interface]") &&
		strings.Contains(lower, "privatekey") &&
		strings.Contains(lower, "[peer]")
}

// ---------- JSON helpers ----------

func jstr(o map[string]interface{}, key string) string {
	if v, ok := o[key]; ok {
		switch t := v.(type) {
		case string:
			return t
		case float64:
			return strconv.FormatFloat(t, 'f', -1, 64)
		}
	}
	return ""
}

func jint(o map[string]interface{}, key string, def int) int {
	if v, ok := o[key]; ok {
		switch t := v.(type) {
		case float64:
			return int(t)
		case string:
			if n, err := strconv.Atoi(strings.TrimSpace(t)); err == nil {
				return n
			}
		}
	}
	return def
}
