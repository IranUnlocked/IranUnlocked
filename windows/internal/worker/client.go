package worker

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"

	"github.com/IranUnlocked/IranUnlocked/windows/internal/cfgcrypt"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/config"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/store"
)

const (
	defaultWorkerURL = "https://iranunlocked-bot.dev-team-820674.workers.dev"
	workerURLFile    = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/worker-url.txt"
	workerURLMirror  = "https://cdn.jsdelivr.net/gh/IranUnlocked/Sub@main/worker-url.txt"
	TgProxyURL       = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/telegram-proxies.txt"
)

var httpClient = &http.Client{Timeout: 20 * time.Second}

// mirrorURL maps a raw.githubusercontent.com URL → jsDelivr CDN mirror.
var ghRawRe = regexp.MustCompile(`^https://raw\.githubusercontent\.com/([^/]+)/([^/]+)/(?:refs/heads/)?([^/]+)/(.+)$`)

func mirrorOf(rawURL string) string {
	m := ghRawRe.FindStringSubmatch(rawURL)
	if m == nil {
		return ""
	}
	return fmt.Sprintf("https://cdn.jsdelivr.net/gh/%s/%s@%s/%s", m[1], m[2], m[3], m[4])
}

// Fetch downloads a URL body. If a GitHub raw URL fails, retries via jsDelivr mirror.
func Fetch(u string) (string, error) {
	body, err := fetchWithRetry(u, 3)
	if err != nil {
		if m := mirrorOf(u); m != "" {
			body2, err2 := fetchWithRetry(m, 2)
			if err2 == nil {
				return body2, nil
			}
		}
		return "", err
	}
	return body, nil
}

func fetchWithRetry(u string, maxRetries int) (string, error) {
	var last error
	for attempt := 1; attempt <= maxRetries; attempt++ {
		body, err := fetchOnce(u)
		if err == nil {
			return body, nil
		}
		last = err
		if attempt < maxRetries {
			time.Sleep(time.Duration(attempt) * 500 * time.Millisecond)
		}
	}
	return "", last
}

func fetchOnce(u string) (string, error) {
	req, err := http.NewRequest("GET", u, nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("User-Agent", "v2rayNG/1.10.0")
	req.Header.Set("Accept", "*/*")

	resp, err := httpClient.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return "", fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		return "", err
	}
	return string(body), nil
}

// resolveURL resolves an entry (possibly relative filename) against the base subscription URL.
func resolveURL(base, entry string) string {
	if strings.HasPrefix(entry, "http://") || strings.HasPrefix(entry, "https://") {
		return entry
	}
	encoded := url.PathEscape(entry)
	idx := strings.LastIndex(base, "/")
	if idx < 0 {
		return entry
	}
	return base[:idx+1] + encoded
}

type Download struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Filename    string `json:"filename"`
	Title       string `json:"title"`
	Description string `json:"description"`
	Folder      string `json:"folder"`
	Size        int64  `json:"size"`
	URL         string `json:"url"`
	Date        string `json:"date"`
}

// FetchWorkerURL retrieves the current worker URL from the Sub repo.
func FetchWorkerURL() (string, error) {
	for _, u := range []string{workerURLFile, workerURLMirror} {
		resp, err := httpClient.Get(u)
		if err != nil {
			continue
		}
		body, _ := io.ReadAll(resp.Body)
		resp.Body.Close()
		txt := strings.TrimSpace(string(body))
		if strings.HasPrefix(txt, "http") {
			return strings.TrimRight(txt, "/"), nil
		}
	}
	return defaultWorkerURL, nil
}

// SendFeedback sends a user feedback message to the worker.
func SendFeedback(workerURL, message string) error {
	payload := map[string]interface{}{
		"message":     message,
		"app_version": "windows-1.0",
		"device":      "Windows",
		"android":     0,
	}
	data, _ := json.Marshal(payload)

	resp, err := httpClient.Post(workerURL+"/feedback", "application/json", strings.NewReader(string(data)))
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 300 {
		return fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	return nil
}

// FetchResult holds the result of a subscription fetch with stats.
type FetchResult struct {
	Profiles []store.Profile
	Total    int // total entries attempted
	Loaded   int // successfully loaded
	Failed   int // failed to load
}

// FetchSubscription downloads a subscription URL and parses server configs.
// oldProfiles is used to preserve authUser/authPass credentials across updates.
func FetchSubscription(subURL string, oldProfiles []store.Profile) ([]store.Profile, error) {
	body, err := Fetch(subURL)
	if err != nil {
		return nil, err
	}

	text := cfgcrypt.Open(body)

	// Check for OpenVPN index (list of .ovpn file names/URLs)
	if entries := ovpnIndex(text); entries != nil {
		return fetchOvpnProfiles(subURL, entries, oldProfiles)
	}

	// Single .ovpn file
	if looksLikeOvpn(text) {
		return fetchOvpnProfiles(subURL, nil, oldProfiles, text)
	}

	// Check for nested subscription list (list of other sub URLs)
	if urls := subList(text); urls != nil {
		var allParsed []config.ParsedConfig
		seen := map[string]bool{}
		for _, u := range urls {
			subBody, err := Fetch(u)
			if err != nil {
				continue
			}
			for _, pc := range config.ParseMany(subBody) {
				if !seen[pc.Link] {
					seen[pc.Link] = true
					allParsed = append(allParsed, pc)
				}
			}
		}
		if len(allParsed) == 0 {
			return nil, fmt.Errorf("no servers found in subscription")
		}
		return v2rayProfiles(allParsed, oldProfiles), nil
	}

	// V2Ray/WG/Hy2 subscription
	parsed := config.ParseMany(text)
	if len(parsed) == 0 {
		return nil, fmt.Errorf("no servers found in subscription")
	}
	return v2rayProfiles(parsed, oldProfiles), nil
}

// FetchSubscriptionWithStats is like FetchSubscription but returns detailed stats
// about how many configs were attempted/loaded/failed (useful for OpenVPN index subs).
func FetchSubscriptionWithStats(subURL string, oldProfiles []store.Profile) (*FetchResult, error) {
	body, err := Fetch(subURL)
	if err != nil {
		return nil, err
	}

	text := cfgcrypt.Open(body)

	// OpenVPN index
	if entries := ovpnIndex(text); entries != nil {
		profiles, loaded, failed := fetchOvpnProfilesWithStats(subURL, entries, oldProfiles)
		if len(profiles) == 0 && len(entries) > 0 {
			return nil, fmt.Errorf("no OpenVPN servers found")
		}
		return &FetchResult{Profiles: profiles, Total: len(entries), Loaded: loaded, Failed: failed}, nil
	}

	// Single .ovpn
	if looksLikeOvpn(text) {
		profiles, err := fetchOvpnProfiles(subURL, nil, oldProfiles, text)
		if err != nil {
			return nil, err
		}
		return &FetchResult{Profiles: profiles, Total: 1, Loaded: len(profiles), Failed: 0}, nil
	}

	// Nested sub list
	if urls := subList(text); urls != nil {
		var allParsed []config.ParsedConfig
		seen := map[string]bool{}
		for _, u := range urls {
			subBody, err := Fetch(u)
			if err != nil {
				continue
			}
			for _, pc := range config.ParseMany(subBody) {
				if !seen[pc.Link] {
					seen[pc.Link] = true
					allParsed = append(allParsed, pc)
				}
			}
		}
		if len(allParsed) == 0 {
			return nil, fmt.Errorf("no servers found")
		}
		p := v2rayProfiles(allParsed, oldProfiles)
		return &FetchResult{Profiles: p, Total: len(p), Loaded: len(p), Failed: 0}, nil
	}

	// V2Ray/WG/Hy2
	parsed := config.ParseMany(text)
	if len(parsed) == 0 {
		return nil, fmt.Errorf("no servers found")
	}
	p := v2rayProfiles(parsed, oldProfiles)
	return &FetchResult{Profiles: p, Total: len(p), Loaded: len(p), Failed: 0}, nil
}

func v2rayProfiles(parsed []config.ParsedConfig, oldProfiles []store.Profile) []store.Profile {
	oldByLink := map[string]*store.Profile{}
	for i := range oldProfiles {
		oldByLink[oldProfiles[i].Config] = &oldProfiles[i]
	}

	var profiles []store.Profile
	for i, pc := range parsed {
		eng := "xray"
		country := detectCountry(pc.Name)
		p := store.Profile{
			ID:       fmt.Sprintf("sub_%d_%d", time.Now().UnixMilli(), i),
			Config:   pc.Link,
			Engine:   eng,
			Name:     pc.Name,
			Protocol: pc.Protocol,
			Country:  country,
		}
		// Preserve country from old profile with same link
		if old, ok := oldByLink[pc.Link]; ok && old.Country != "" {
			p.Country = old.Country
		}
		profiles = append(profiles, p)
	}
	return profiles
}

// ovpnIndex checks if the text is a list of .ovpn file names (one per line).
func ovpnIndex(text string) []string {
	lines := strings.Split(text, "\n")
	var entries []string
	for _, line := range lines {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		low := strings.ToLower(line)
		if !strings.HasSuffix(low, ".ovpn") && !strings.HasSuffix(low, ".conf") {
			return nil // not an index — has non-ovpn lines
		}
		entries = append(entries, line)
	}
	return entries
}

// subList checks if the text is a list of subscription URLs (all http/https).
func subList(text string) []string {
	lines := strings.Split(text, "\n")
	var urls []string
	for _, line := range lines {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, "//") {
			continue
		}
		if !strings.HasPrefix(line, "http://") && !strings.HasPrefix(line, "https://") {
			return nil
		}
		urls = append(urls, line)
	}
	if len(urls) == 0 {
		return nil
	}
	return urls
}

// looksLikeOvpn returns true if the text appears to be a single .ovpn config.
func looksLikeOvpn(text string) bool {
	lower := strings.ToLower(text)
	return strings.Contains(lower, "remote ") && strings.Contains(lower, "dev ")
}

// NeedsAuth returns true if an .ovpn config requires auth-user-pass but doesn't have inline credentials.
func NeedsAuth(ovpnText string) bool {
	hasDirective := false
	for _, line := range strings.Split(ovpnText, "\n") {
		line = strings.TrimSpace(line)
		if line == "auth-user-pass" || strings.HasPrefix(line, "auth-user-pass ") {
			hasDirective = true
			break
		}
	}
	if !hasDirective {
		return false
	}
	return !strings.Contains(ovpnText, "<auth-user-pass>")
}

// fetchOvpnProfiles downloads .ovpn files from the index entries, with CfgCrypt, retries,
// and URL resolution. If singleBody is provided, it's used as a direct single .ovpn config.
func fetchOvpnProfiles(baseURL string, entries []string, oldProfiles []store.Profile, singleBody ...string) ([]store.Profile, error) {
	oldByName := map[string]*store.Profile{}
	for i := range oldProfiles {
		oldByName[oldProfiles[i].Name] = &oldProfiles[i]
	}

	var profiles []store.Profile

	// Handle single .ovpn body
	for _, body := range singleBody {
		name := extractOvpnName(baseURL, 0)
		proto := detectOvpnProto(body)
		country := detectCountry(name)
		p := store.Profile{
			ID:       fmt.Sprintf("ovpn_%d_0", time.Now().UnixMilli()),
			Config:   body,
			Engine:   "openvpn",
			Name:     name,
			Protocol: proto,
			Country:  country,
		}
		if old, ok := oldByName[name]; ok {
			p.AuthUser = old.AuthUser
			p.AuthPass = old.AuthPass
			if old.Country != "" {
				p.Country = old.Country
			}
		}
		profiles = append(profiles, p)
	}

	// Download each index entry
	for i, entry := range entries {
		entryURL := resolveURL(baseURL, entry)
		body, err := fetchWithRetry(entryURL, 3)
		if err != nil {
			continue
		}
		body = cfgcrypt.Open(body)
		if !looksLikeOvpn(body) {
			continue
		}

		name := extractOvpnName(entry, i)
		proto := detectOvpnProto(body)
		country := detectCountry(name)
		p := store.Profile{
			ID:       fmt.Sprintf("ovpn_%d_%d", time.Now().UnixMilli(), i),
			Config:   body,
			Engine:   "openvpn",
			Name:     name,
			Protocol: proto,
			Country:  country,
		}
		// Preserve credentials from old profile with same name
		if old, ok := oldByName[name]; ok {
			p.AuthUser = old.AuthUser
			p.AuthPass = old.AuthPass
			if old.Country != "" {
				p.Country = old.Country
			}
		}
		profiles = append(profiles, p)
	}

	if len(profiles) == 0 {
		return nil, fmt.Errorf("no OpenVPN servers found")
	}
	return profiles, nil
}

// fetchOvpnProfilesWithStats is like fetchOvpnProfiles but also returns loaded/failed counts.
func fetchOvpnProfilesWithStats(baseURL string, entries []string, oldProfiles []store.Profile) (profiles []store.Profile, loaded, failed int) {
	oldByName := map[string]*store.Profile{}
	for i := range oldProfiles {
		oldByName[oldProfiles[i].Name] = &oldProfiles[i]
	}

	for i, entry := range entries {
		entryURL := resolveURL(baseURL, entry)
		body, err := fetchWithRetry(entryURL, 3)
		if err != nil {
			failed++
			continue
		}
		body = cfgcrypt.Open(body)
		if !looksLikeOvpn(body) {
			failed++
			continue
		}

		name := extractOvpnName(entry, i)
		proto := detectOvpnProto(body)
		country := detectCountry(name)
		p := store.Profile{
			ID:       fmt.Sprintf("ovpn_%d_%d", time.Now().UnixMilli(), i),
			Config:   body,
			Engine:   "openvpn",
			Name:     name,
			Protocol: proto,
			Country:  country,
		}
		if old, ok := oldByName[name]; ok {
			p.AuthUser = old.AuthUser
			p.AuthPass = old.AuthPass
			if old.Country != "" {
				p.Country = old.Country
			}
		}
		profiles = append(profiles, p)
		loaded++
	}
	return
}

func extractOvpnName(urlStr string, index int) string {
	parts := strings.Split(urlStr, "/")
	if len(parts) > 0 {
		name := parts[len(parts)-1]
		name = strings.TrimSuffix(name, ".ovpn")
		name = strings.TrimSuffix(name, ".conf")
		if name != "" {
			return name
		}
	}
	return fmt.Sprintf("OpenVPN %d", index+1)
}

// detectOvpnProto parses the OpenVPN config to determine TCP or UDP.
func detectOvpnProto(body string) string {
	for _, line := range strings.Split(body, "\n") {
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "proto ") {
			p := strings.ToLower(strings.TrimSpace(strings.TrimPrefix(line, "proto ")))
			if strings.Contains(p, "tcp") {
				return "openvpn-tcp"
			}
			return "openvpn-udp"
		}
	}
	return "openvpn-udp" // default
}

// detectCountry tries to detect country code from the profile name.
// Works for both V2Ray and OpenVPN profile names.
func detectCountry(name string) string {
	n := strings.ToLower(name)
	// Try to match 2-letter country code at the start of the name
	countryMap := map[string]string{
		"us": "US", "uk": "GB", "gb": "GB", "nl": "NL", "de": "DE", "fr": "FR",
		"ca": "CA", "jp": "JP", "sg": "SG", "au": "AU", "se": "SE", "ch": "CH",
		"fi": "FI", "no": "NO", "dk": "DK", "it": "IT", "es": "ES", "br": "BR",
		"in": "IN", "kr": "KR", "hk": "HK", "tr": "TR", "ru": "RU", "pl": "PL",
		"at": "AT", "be": "BE", "cz": "CZ", "ie": "IE", "ro": "RO", "hu": "HU",
		"bg": "BG", "lu": "LU", "pt": "PT", "mx": "MX", "ar": "AR", "za": "ZA",
		"nz": "NZ", "tw": "TW", "th": "TH", "my": "MY", "ph": "PH", "id": "ID",
		"vn": "VN", "il": "IL", "ae": "AE", "ua": "UA", "kz": "KZ",
	}
	// Check first 2-3 chars for country code (e.g. "nl-amsterdam-01")
	for _, sep := range []string{"-", "_", " ", "."} {
		parts := strings.SplitN(n, sep, 2)
		if len(parts) >= 2 {
			if cc, ok := countryMap[parts[0]]; ok {
				return cc
			}
		}
	}
	// Fallback: check if name contains known country names
	nameMap := map[string]string{
		"netherlands": "NL", "germany": "DE", "france": "FR", "japan": "JP",
		"singapore": "SG", "australia": "AU", "sweden": "SE", "switzerland": "CH",
		"finland": "FI", "norway": "NO", "denmark": "DK", "italy": "IT",
		"spain": "ES", "brazil": "BR", "india": "IN", "korea": "KR",
		"canada": "CA", "america": "US", "turkey": "TR", "russia": "RU",
		"poland": "PL", "austria": "AT", "belgium": "BE", "ireland": "IE",
		"portugal": "PT", "mexico": "MX", "israel": "IL", "ukraine": "UA",
		"amsterdam": "NL", "frankfurt": "DE", "london": "GB", "paris": "FR",
		"tokyo": "JP", "sydney": "AU", "stockholm": "SE", "zurich": "CH",
		"helsinki": "FI", "oslo": "NO", "copenhagen": "DK", "milan": "IT",
		"madrid": "ES", "mumbai": "IN", "toronto": "CA", "istanbul": "TR",
		"moscow": "RU", "warsaw": "PL", "vienna": "AT", "brussels": "BE",
		"dublin": "IE", "lisbon": "PT", "dallas": "US", "newyork": "US",
		"losangeles": "US", "chicago": "US", "seattle": "US", "miami": "US",
	}
	for k, v := range nameMap {
		if strings.Contains(n, k) {
			return v
		}
	}
	return ""
}

// FetchDownloads retrieves download items from the Sub repo's downloads/index.json
// (same source the Android user app uses — files uploaded by admin via admin app).
func FetchDownloads(_ string) ([]Download, error) {
	const indexURL = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/downloads/index.json"
	const baseURL = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/downloads/"

	body, err := Fetch(indexURL)
	if err != nil {
		// If the index.json doesn't exist yet (admin hasn't uploaded files), return empty list
		if strings.Contains(err.Error(), "404") || strings.Contains(err.Error(), "Not Found") {
			return []Download{}, nil
		}
		return nil, err
	}

	var items []struct {
		FileName    string `json:"fileName"`
		Title       string `json:"title"`
		Description string `json:"description"`
		Size        int64  `json:"size"`
		Date        string `json:"date"`
		Folder      string `json:"folder"`
	}
	if err := json.Unmarshal([]byte(body), &items); err != nil {
		return nil, err
	}

	var downloads []Download
	for _, it := range items {
		title := it.Title
		if title == "" {
			title = it.FileName
		}
		downloads = append(downloads, Download{
			ID:          it.FileName,
			Name:        title,
			Filename:    it.FileName,
			Title:       title,
			Description: it.Description,
			Folder:      it.Folder,
			Size:        it.Size,
			URL:         baseURL + it.FileName,
			Date:        it.Date,
		})
	}
	return downloads, nil
}

// DownloadFile downloads a file from the given URL to the specified directory.
func DownloadFile(dlURL, dir, filename string) error {
	resp, err := httpClient.Get(dlURL)
	if err != nil {
		return err
	}
	defer resp.Body.Close()

	path := filepath.Join(dir, "downloads", filename)
	os.MkdirAll(filepath.Dir(path), 0755)

	f, err := os.Create(path)
	if err != nil {
		return err
	}
	defer f.Close()

	_, err = io.Copy(f, resp.Body)
	return err
}

// ---------- Telegram Proxy ----------

// TgProxy represents a Telegram MTProto proxy.
type TgProxy struct {
	Server string `json:"server"`
	Port   int    `json:"port"`
	Secret string `json:"secret"`
	Raw    string `json:"raw"`
	Web    bool   `json:"web"`
	Delay  int    `json:"delay"` // -2=untested, -1=failed, >=0 = ms
}

func (p *TgProxy) PingPort() int {
	if p.Port > 0 {
		return p.Port
	}
	return 443
}

func (p *TgProxy) TgLink() string {
	return fmt.Sprintf("tg://proxy?server=%s&port=%d&secret=%s",
		p.Server, p.PingPort(), url.QueryEscape(p.Secret))
}

func (p *TgProxy) ID() string {
	return fmt.Sprintf("%s:%d:%s", p.Server, p.Port, p.Secret)
}

// ParseTgProxy parses a tg://proxy or t.me/proxy link into a TgProxy.
func ParseTgProxy(raw string) *TgProxy {
	line := strings.TrimSpace(raw)
	lower := strings.ToLower(line)
	web := strings.Contains(lower, "webproxy")
	if !strings.Contains(lower, "proxy?") {
		return nil
	}
	q := ""
	if idx := strings.Index(line, "?"); idx >= 0 {
		q = line[idx+1:]
	}
	if q == "" {
		return nil
	}
	var server, secret string
	var port int
	for _, kv := range strings.Split(q, "&") {
		idx := strings.Index(kv, "=")
		if idx < 0 {
			continue
		}
		k := strings.ToLower(kv[:idx])
		v, _ := url.QueryUnescape(kv[idx+1:])
		switch k {
		case "server":
			server = strings.TrimRight(strings.TrimSpace(v), ".")
		case "port":
			fmt.Sscanf(v, "%d", &port)
		case "secret":
			secret = v
		}
	}
	if server == "" || secret == "" {
		return nil
	}
	if !web && port <= 0 {
		return nil
	}
	return &TgProxy{Server: server, Port: port, Secret: secret, Raw: line, Web: web, Delay: -2}
}

// FetchTgProxies loads Telegram MTProto proxies from the remote list.
// Direct proxy links are used as-is; http(s) lines are fetched and their content parsed.
func FetchTgProxies() ([]TgProxy, error) {
	body, err := Fetch(TgProxyURL)
	if err != nil {
		return nil, err
	}
	seen := map[string]bool{}
	var out []TgProxy
	for _, raw := range strings.Split(body, "\n") {
		line := strings.TrimSpace(raw)
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		// Try parsing as a direct proxy link
		if p := ParseTgProxy(line); p != nil {
			id := p.ID()
			if !seen[id] {
				seen[id] = true
				out = append(out, *p)
			}
			continue
		}
		// If it's an http URL, fetch and parse its content
		if strings.HasPrefix(line, "http") {
			subBody, err := Fetch(line)
			if err != nil {
				continue
			}
			for _, subLine := range strings.Split(subBody, "\n") {
				if p := ParseTgProxy(subLine); p != nil {
					id := p.ID()
					if !seen[id] {
						seen[id] = true
						out = append(out, *p)
					}
				}
			}
		}
	}
	if len(out) > 120 {
		out = out[:120]
	}
	return out, nil
}
