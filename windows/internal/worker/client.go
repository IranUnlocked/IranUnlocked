package worker

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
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
)

var httpClient = &http.Client{Timeout: 15 * time.Second}

type Download struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	Filename string `json:"filename"`
	Size     int64  `json:"size"`
	URL      string `json:"url"`
	Date     string `json:"date"`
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

// FetchSubscription downloads a subscription URL and parses server configs.
func FetchSubscription(subURL string) ([]store.Profile, error) {
	resp, err := httpClient.Get(subURL)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(resp.Body)
	if err != nil {
		return nil, err
	}

	text := string(body)

	// Decrypt if the subscription body is CfgCrypt-encrypted
	text = cfgcrypt.Open(text)

	// Check for OpenVPN index (list of .ovpn URLs)
	if isOvpnIndex(text) {
		return fetchOvpnProfiles(text)
	}

	// Use config package to parse V2Ray/WG/Hy2 subscription
	parsed := config.ParseMany(text)
	if len(parsed) == 0 {
		return nil, fmt.Errorf("no servers found in subscription")
	}

	var profiles []store.Profile
	for i, pc := range parsed {
		eng := "xray"
		if pc.Protocol == "wireguard" {
			eng = "xray" // WireGuard via xray-core outbound
		}
		profiles = append(profiles, store.Profile{
			ID:       fmt.Sprintf("sub_%d_%d", time.Now().UnixMilli(), i),
			Config:   pc.Link,
			Engine:   eng,
			Name:     pc.Name,
			Protocol: pc.Protocol,
		})
	}
	return profiles, nil
}

func isOvpnIndex(text string) bool {
	for _, line := range strings.Split(text, "\n") {
		line = strings.TrimSpace(line)
		if line != "" {
			return strings.HasSuffix(strings.ToLower(line), ".ovpn") ||
				strings.Contains(strings.ToLower(line), "openvpn")
		}
	}
	return false
}

func fetchOvpnProfiles(text string) ([]store.Profile, error) {
	var profiles []store.Profile
	for i, line := range strings.Split(text, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		// Each line is a URL to an .ovpn file
		ovpnResp, err := httpClient.Get(line)
		if err != nil {
			continue
		}
		ovpnBody, _ := io.ReadAll(ovpnResp.Body)
		ovpnResp.Body.Close()

		name := extractOvpnName(line, i)
		profiles = append(profiles, store.Profile{
			ID:       fmt.Sprintf("ovpn_%d_%d", time.Now().UnixMilli(), i),
			Config:   string(ovpnBody),
			Engine:   "openvpn",
			Name:     name,
			Protocol: "openvpn",
		})
	}
	if len(profiles) == 0 {
		return nil, fmt.Errorf("no OpenVPN servers found")
	}
	return profiles, nil
}

func extractOvpnName(urlStr string, index int) string {
	parts := strings.Split(urlStr, "/")
	if len(parts) > 0 {
		name := parts[len(parts)-1]
		name = strings.TrimSuffix(name, ".ovpn")
		if name != "" {
			return name
		}
	}
	return fmt.Sprintf("OpenVPN %d", index+1)
}

// FetchDownloads retrieves the downloads list from the worker.
func FetchDownloads(workerURL string) ([]Download, error) {
	resp, err := httpClient.Get(workerURL + "/downloads")
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()

	var result struct {
		OK    bool       `json:"ok"`
		Items []Download `json:"items"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&result); err != nil {
		return nil, err
	}
	return result.Items, nil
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
