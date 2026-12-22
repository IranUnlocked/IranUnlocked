package store

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"sync"
	"time"
)

type Profile struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	Engine   string `json:"engine"`   // "xray" or "openvpn"
	Protocol string `json:"protocol"` // vless, vmess, trojan, shadowsocks, hysteria2, wireguard, openvpn
	Config   string `json:"config"`   // raw config content (share link or JSON or .ovpn)
	SubID    string `json:"subId"`
	AuthUser string `json:"authUser"`
	AuthPass string `json:"authPass"`
	Country  string `json:"country"` // country code from GeoIP
}

type Subscription struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	URL     string `json:"url"`
	Hidden  bool   `json:"hidden"`
	Enabled *bool  `json:"enabled,omitempty"` // nil or true = enabled, false = disabled
}

type Store struct {
	mu sync.Mutex

	// Activation
	ActivationExpiry   time.Time `json:"activationExpiry"`
	ActivationDeviceID string    `json:"activationDeviceId"`

	// Profiles & subscriptions
	Profiles      []Profile      `json:"profiles"`
	Subscriptions []Subscription `json:"subscriptions"`
	SelectedID    string         `json:"selectedId"`

	// Settings — Appearance
	Language string `json:"language"`
	Theme    string `json:"theme"` // "dark" | "light"

	// Settings — Connection
	BypassIran    bool `json:"bypassIran"`
	BlockQuic     bool `json:"blockQuic"`
	BlockAds      bool `json:"blockAds"`
	IPv6          bool `json:"ipv6"`
	AutoReconnect bool `json:"autoReconnect"`
	KillSwitch    bool `json:"killSwitch"`
	AutoStart     bool `json:"autoStart"`

	// Settings — Subscriptions
	AutoUpdateSubs bool `json:"autoUpdateSubs"`
	ShowFreeSubs   bool `json:"showFreeSubs"`

	// Settings — Advanced
	DNS     string `json:"dns"`
	MTU     int    `json:"mtu"`
	PingURL string `json:"pingUrl"`

	// Settings — Misc
	Engine          string `json:"engine"`
	AutoUpdateCheck bool   `json:"autoUpdateCheck"`

	// Internal
	workerURL string `json:"-"`
	dataDir   string `json:"-"`
}

func configDir() string {
	dir, _ := os.UserConfigDir()
	p := filepath.Join(dir, "IranUnlocked")
	os.MkdirAll(p, 0755)
	return p
}

func configPath() string {
	return filepath.Join(configDir(), "config.json")
}

func Load() *Store {
	s := &Store{
		Engine:          "openvpn",
		Language:        "fa",
		Theme:           "dark",
		BypassIran:      true,
		AutoUpdateSubs:  true,
		AutoUpdateCheck: true,
		MTU:             1500,
		DNS:             "1.1.1.1,8.8.8.8",
		PingURL:         "https://www.gstatic.com/generate_204",
		dataDir:         configDir(),
	}
	data, err := os.ReadFile(configPath())
	if err == nil {
		json.Unmarshal(data, s)
	}
	s.dataDir = configDir()
	return s
}

func (s *Store) Save() {
	s.mu.Lock()
	defer s.mu.Unlock()
	data, _ := json.MarshalIndent(s, "", "  ")
	os.WriteFile(configPath(), data, 0644)
}

func (s *Store) DataDir() string {
	return s.dataDir
}

func (s *Store) WorkerURL() string {
	if s.workerURL != "" {
		return s.workerURL
	}
	return "https://iranunlocked-bot.dev-team-820674.workers.dev"
}

func (s *Store) SetWorkerURL(url string) {
	s.workerURL = url
}

func (s *Store) GetProfile(id string) *Profile {
	for i := range s.Profiles {
		if s.Profiles[i].ID == id {
			return &s.Profiles[i]
		}
	}
	return nil
}

func (s *Store) DeleteProfile(id string) bool {
	for i, p := range s.Profiles {
		if p.ID == id {
			s.Profiles = append(s.Profiles[:i], s.Profiles[i+1:]...)
			if s.SelectedID == id {
				s.SelectedID = ""
			}
			s.Save()
			// delete config file
			os.Remove(filepath.Join(s.dataDir, "configs", id+".conf"))
			return true
		}
	}
	return false
}

func (s *Store) GetSubscription(id string) *Subscription {
	for i := range s.Subscriptions {
		if s.Subscriptions[i].ID == id {
			return &s.Subscriptions[i]
		}
	}
	return nil
}

func (s *Store) DeleteSubscription(id string) bool {
	for i, sub := range s.Subscriptions {
		if sub.ID == id {
			s.Subscriptions = append(s.Subscriptions[:i], s.Subscriptions[i+1:]...)
			// also remove profiles belonging to this sub
			s.ReplaceSubProfiles(id, nil)
			s.Save()
			return true
		}
	}
	return false
}

// ToggleSubscription toggles a subscription's enabled state. Returns the new enabled state.
func (s *Store) ToggleSubscription(id string) bool {
	for i, sub := range s.Subscriptions {
		if sub.ID == id {
			wasEnabled := sub.Enabled == nil || *sub.Enabled
			newEnabled := !wasEnabled
			s.Subscriptions[i].Enabled = &newEnabled
			if !newEnabled {
				// Remove profiles when disabled
				s.ReplaceSubProfiles(id, nil)
			}
			s.Save()
			return newEnabled
		}
	}
	return false
}

// SeedDefaults adds default subscriptions on first run if none exist.
// Returns true if defaults were added (first run).
func (s *Store) SeedDefaults() bool {
	if len(s.Subscriptions) > 0 {
		return false
	}
	s.Subscriptions = []Subscription{
		{ID: "default_v2ray", Name: "IranUnlocked V2Ray", URL: "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/Sub-IranUnlocked.txt", Hidden: true},
		{ID: "default_ovpn", Name: "IranUnlocked OpenVPN", URL: "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/ovpn/index.txt", Hidden: true},
	}
	s.Save()
	return true
}

// SubProfiles returns all profiles belonging to a subscription.
func (s *Store) SubProfiles(subID string) []Profile {
	var out []Profile
	for _, p := range s.Profiles {
		if p.SubID == subID {
			out = append(out, p)
		}
	}
	return out
}

func (s *Store) ReplaceSubProfiles(subID string, newProfiles []Profile) {
	var keep []Profile
	for _, p := range s.Profiles {
		if p.SubID != subID {
			keep = append(keep, p)
		}
	}
	s.Profiles = append(keep, newProfiles...)
}

// FreeSub represents a built-in free subscription with its own toggle.
type FreeSub struct {
	Name    string `json:"name"`
	URL     string `json:"url"`
	Enabled bool   `json:"enabled"`
}

// BuiltinFreeSubs is the hardcoded list of free subscriptions (matching Android app).
var BuiltinFreeSubs = []FreeSub{
	{Name: "VPN-cat", URL: "https://raw.githubusercontent.com/ShadowException/VPN/refs/heads/main/configs/VPN-cat"},
	{Name: "پترنیها", URL: "https://raw.githubusercontent.com/patterniha/Free-Configs/main/configs.txt"},
	{Name: "AzadNet", URL: "https://raw.githubusercontent.com/AzadNetCH/Clash/main/AzadNet.txt"},
	{Name: "hamedp71", URL: "https://zaya.link/hamedp71"},
	{Name: "Lantern", URL: "https://lantern.darkpx.workers.dev/sub"},
	{Name: "مهسا", URL: "https://raw.githubusercontent.com/hiddify/hiddify-app/refs/heads/main/test.configs/mahsa"},
	{Name: "انانیموس", URL: "https://raw.githubusercontent.com/4n0nymou3/multi-proxy-config-fetcher/refs/heads/main/configs/proxy_configs.txt"},
}

// GetFreeSubs returns the list of free subs with their enabled state.
func (s *Store) GetFreeSubs() []FreeSub {
	result := make([]FreeSub, len(BuiltinFreeSubs))
	for i, fs := range BuiltinFreeSubs {
		result[i] = FreeSub{Name: fs.Name, URL: fs.URL, Enabled: false}
		// Check if this free sub exists as a subscription and is not deleted
		for _, sub := range s.Subscriptions {
			if sub.URL == fs.URL {
				result[i].Enabled = true
				break
			}
		}
	}
	return result
}

// ToggleFreeSub toggles a specific free subscription on/off by URL.
// When enabled, it creates a hidden subscription entry. When disabled, it removes it and its profiles.
func (s *Store) ToggleFreeSub(freeSubURL string) bool {
	// Check if already exists
	for i, sub := range s.Subscriptions {
		if sub.URL == freeSubURL {
			// Remove it and its profiles
			s.ReplaceSubProfiles(sub.ID, nil)
			s.Subscriptions = append(s.Subscriptions[:i], s.Subscriptions[i+1:]...)
			s.Save()
			return false
		}
	}
	// Add it
	name := ""
	for _, fs := range BuiltinFreeSubs {
		if fs.URL == freeSubURL {
			name = fs.Name
			break
		}
	}
	if name == "" {
		name = "Free Sub"
	}
	newSub := Subscription{
		ID:     fmt.Sprintf("free_%d", time.Now().UnixMilli()),
		Name:   name,
		URL:    freeSubURL,
		Hidden: true,
	}
	s.Subscriptions = append(s.Subscriptions, newSub)
	s.Save()
	return true
}

// ToggleFreeSubs is kept for backward compatibility — toggles the ShowFreeSubs flag.
func (s *Store) ToggleFreeSubs() bool {
	s.ShowFreeSubs = !s.ShowFreeSubs
	s.Save()
	return s.ShowFreeSubs
}
