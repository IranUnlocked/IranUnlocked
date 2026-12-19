package worker

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"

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

	// Base64 decode
	decoded, err := base64Decode(string(body))
	if err != nil {
		decoded = string(body) // might not be base64
	}

	// Parse each line as a share link
	lines := strings.Split(strings.TrimSpace(decoded), "\n")
	var profiles []store.Profile
	for i, line := range lines {
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		p := store.Profile{
			ID:     fmt.Sprintf("sub_%d_%d", time.Now().UnixMilli(), i),
			Config: line,
			Engine: detectEngine(line),
			Name:   extractName(line, i),
		}
		profiles = append(profiles, p)
	}

	if len(profiles) == 0 {
		return nil, fmt.Errorf("no servers found in subscription")
	}
	return profiles, nil
}

func base64Decode(s string) (string, error) {
	s = strings.TrimSpace(s)
	// try standard
	b, err := base64.StdEncoding.DecodeString(s)
	if err == nil {
		return string(b), nil
	}
	// try URL-safe
	b, err = base64.URLEncoding.DecodeString(s)
	if err == nil {
		return string(b), nil
	}
	// try raw
	b, err = base64.RawStdEncoding.DecodeString(s)
	if err == nil {
		return string(b), nil
	}
	return "", fmt.Errorf("not base64")
}

func detectEngine(link string) string {
	if strings.HasPrefix(link, "openvpn://") || strings.HasSuffix(link, ".ovpn") {
		return "openvpn"
	}
	return "xray"
}

func extractName(link string, index int) string {
	// Try to extract remark/name from share link fragment
	if idx := strings.LastIndex(link, "#"); idx >= 0 {
		name := link[idx+1:]
		if decoded, err := url.QueryUnescape(name); err == nil && decoded != "" {
			return decoded
		}
	}
	return fmt.Sprintf("Server %d", index+1)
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
