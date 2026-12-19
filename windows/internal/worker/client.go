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
	for _, url := range []string{workerURLFile, workerURLMirror} {
		resp, err := httpClient.Get(url)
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
func FetchSubscription(url string) ([]struct {
	ID     string
	Name   string
	Engine string
	Config string
	SubID  string
}, error) {
	// This is a simplified version — real implementation needs to:
	// 1. Fetch the URL
	// 2. Base64 decode the response
	// 3. Parse each line as a share link (vless://, vmess://, trojan://, ss://)
	// 4. Convert to Profile structs
	return nil, fmt.Errorf("not yet implemented")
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
func DownloadFile(url, dir, filename string) error {
	resp, err := httpClient.Get(url)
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
