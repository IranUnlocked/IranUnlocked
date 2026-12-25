package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"github.com/IranUnlocked/IranUnlocked/windows/internal/activation"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/backup"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/cfgcrypt"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/config"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/engine"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/geoip"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/store"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/worker"
	"github.com/wailsapp/wails/v2/pkg/runtime"
)

// Version is set by the build workflow via -ldflags.
var Version = "dev"

// App is the main application struct exposed to the frontend via Wails bindings.
type App struct {
	ctx   context.Context
	store *store.Store
	xray  *engine.XrayEngine
	ovpn  *engine.OpenVPNEngine

	// traffic rate tracking
}

func NewApp() *App {
	return &App{}
}

func (a *App) startup(ctx context.Context) {
	a.ctx = ctx
	a.store = store.Load()
	seeded := a.store.SeedDefaults()
	a.xray = engine.NewXrayEngine()
	a.ovpn = engine.NewOpenVPNEngine()
	a.startTray()
	// If first run with fresh default subs, fetch them in background
	if seeded {
		go a.refreshAllSubs()
	}
	// Background GeoIP classification
	a.ClassifyServers()
}

// refreshAllSubs fetches all subscriptions and emits update event.
func (a *App) refreshAllSubs() {
	for _, sub := range a.store.Subscriptions {
		oldProfiles := a.store.SubProfiles(sub.ID)
		profiles, err := worker.FetchSubscription(sub.URL, oldProfiles)
		if err != nil {
			continue
		}
		for i := range profiles {
			profiles[i].SubID = sub.ID
		}
		a.store.ReplaceSubProfiles(sub.ID, profiles)
	}
	a.store.Save()
	if a.ctx != nil {
		runtime.EventsEmit(a.ctx, "profiles:updated", true)
	}
}

func (a *App) shutdown(ctx context.Context) {
	a.Disconnect()
}

// ---------- Activation ----------

type ActivationResult struct {
	OK      bool   `json:"ok"`
	Message string `json:"message"`
	Days    int    `json:"days"`
	Expiry  string `json:"expiry"`
}

func (a *App) Activate(code string) ActivationResult {
	info, err := activation.Verify(code)
	if err != nil {
		return ActivationResult{OK: false, Message: err.Error()}
	}
	a.store.ActivationExpiry = info.Expiry
	a.store.ActivationDeviceID = info.DeviceID
	a.store.Save()
	return ActivationResult{
		OK:     true,
		Days:   info.Days,
		Expiry: info.Expiry.Format("2006/01/02"),
	}
}

func (a *App) IsActivated() bool {
	return a.store.ActivationExpiry.After(time.Now())
}

func (a *App) GetActivationInfo() map[string]interface{} {
	return map[string]interface{}{
		"activated": a.IsActivated(),
		"expiry":    a.store.ActivationExpiry.Format("2006/01/02"),
		"remaining": int(time.Until(a.store.ActivationExpiry).Hours() / 24),
	}
}

// ---------- VPN Connection ----------

type VPNStatus struct {
	Connected  bool   `json:"connected"`
	Connecting bool   `json:"connecting"`
	ServerName string `json:"serverName"`
	Engine     string `json:"engine"` // "xray" or "openvpn"
	Duration   int64  `json:"duration"`
	Error      string `json:"error"`
}

func (a *App) Connect(profileID string) (result VPNStatus) {
	// Recover from any panic in xray-core (e.g. unsupported protocol like hysteria2)
	defer func() {
		if r := recover(); r != nil {
			log.Printf("[PANIC] Connect recovered: %v", r)
			errMsg := fmt.Sprintf("خطای داخلی: %v", r)
			result = VPNStatus{Error: errMsg, ServerName: "", Engine: ""}
			if a.ctx != nil {
				runtime.EventsEmit(a.ctx, "vpn:status", result)
			}
		}
	}()

	if !a.IsActivated() {
		return VPNStatus{Error: "لطفاً ابتدا برنامه را فعال کنید"}
	}

	p := a.store.GetProfile(profileID)
	if p == nil {
		return VPNStatus{Error: "سرور انتخاب نشده"}
	}

	// hysteria2 is not supported by xray-core
	if p.Protocol == "hysteria2" {
		return VPNStatus{Error: "پروتکل Hysteria2 در نسخه ویندوز پشتیبانی نمی‌شود", ServerName: p.Name}
	}

	// Emit connecting event
	runtime.EventsEmit(a.ctx, "vpn:status", VPNStatus{Connecting: true, ServerName: p.Name, Engine: p.Engine})

	// Stop any currently running engine first to release wintun adapter
	a.xray.Stop()
	a.ovpn.Stop()

	var err error
	if p.Engine == "openvpn" {
		err = a.ovpn.Start(p, a.store.DataDir(), a.ctx)
	} else {
		err = a.xray.Start(p, a.store)
	}

	if err != nil {
		status := VPNStatus{Error: err.Error(), ServerName: p.Name, Engine: p.Engine}
		runtime.EventsEmit(a.ctx, "vpn:status", status)
		return status
	}

	a.store.SelectedID = profileID
	a.store.Save()

	status := VPNStatus{Connected: true, ServerName: p.Name, Engine: p.Engine}
	runtime.EventsEmit(a.ctx, "vpn:status", status)
	return status
}

func (a *App) Disconnect() VPNStatus {
	a.xray.Stop()
	a.ovpn.Stop()
	status := VPNStatus{Connected: false}
	if a.ctx != nil {
		runtime.EventsEmit(a.ctx, "vpn:status", status)
	}
	return status
}

func (a *App) GetStatus() VPNStatus {
	if a.xray.Running() {
		return VPNStatus{Connected: true, Engine: "xray", ServerName: a.xray.ServerName(), Duration: a.xray.Duration()}
	}
	if a.ovpn.Running() {
		return VPNStatus{Connected: true, Engine: "openvpn", ServerName: a.ovpn.ServerName(), Duration: a.ovpn.Duration()}
	}
	return VPNStatus{Connected: false}
}

// ---------- Traffic Stats ----------

// TrafficStats holds cumulative download/upload bytes and ping.
type TrafficStats struct {
	Download int64 `json:"download"` // total bytes downloaded
	Upload   int64 `json:"upload"`   // total bytes uploaded
	Ping     int   `json:"ping"`     // ms
}

// GetTrafficStats returns current traffic stats from the active engine.
func (a *App) GetTrafficStats() TrafficStats {
	if a.xray.Running() {
		dl, ul := a.xray.GetTraffic()
		ping := quickPing()
		return TrafficStats{Download: dl, Upload: ul, Ping: ping}
	}
	if a.ovpn.Running() {
		dl, ul := a.ovpn.GetTraffic()
		ping := quickPing()
		return TrafficStats{Download: dl, Upload: ul, Ping: ping}
	}
	return TrafficStats{}
}

// quickPing measures TCP connect latency to 1.1.1.1:443 as a rough ping.
func quickPing() int {
	start := time.Now()
	conn, err := net.DialTimeout("tcp", "1.1.1.1:443", 3*time.Second)
	if err != nil {
		return -1
	}
	conn.Close()
	return int(time.Since(start).Milliseconds())
}

// PingProfile pings a single profile/server and returns latency in ms, or -1 on failure.
func (a *App) PingProfile(profileID string) int {
	p := a.store.GetProfile(profileID)
	if p == nil {
		return -1
	}
	ping, err := engine.PingServer(p)
	if err != nil {
		return -1
	}
	return ping
}

// ---------- Free Subs ----------

// ToggleFreeSubs toggles showing free (hidden/default) subscriptions (legacy).
func (a *App) ToggleFreeSubs() bool {
	return a.store.ToggleFreeSubs()
}

// GetShowFreeSubs returns whether free subs are currently visible (legacy).
func (a *App) GetShowFreeSubs() bool {
	return a.store.ShowFreeSubs
}

// GetFreeSubs returns the list of individual free subscriptions with their enabled state.
func (a *App) GetFreeSubs() []store.FreeSub {
	return a.store.GetFreeSubs()
}

// ToggleFreeSub toggles a specific free subscription on/off by URL.
// Returns true if now enabled, false if now disabled.
func (a *App) ToggleFreeSub(url string) bool {
	enabled := a.store.ToggleFreeSub(url)
	if enabled {
		// Fetch profiles for the newly enabled sub in background
		go func() {
			for _, sub := range a.store.Subscriptions {
				if sub.URL == url {
					oldProfiles := a.store.SubProfiles(sub.ID)
					profiles, err := worker.FetchSubscription(sub.URL, oldProfiles)
					if err == nil {
						for i := range profiles {
							profiles[i].SubID = sub.ID
						}
						a.store.ReplaceSubProfiles(sub.ID, profiles)
						a.store.Save()
					}
					break
				}
			}
		}()
	}
	return enabled
}

// ---------- Profiles / Servers ----------

// unsupportedProtocols lists protocols not supported by xray-core on Windows.
var unsupportedProtocols = map[string]bool{"hysteria2": true}

func (a *App) GetProfiles() []store.Profile {
	out := make([]store.Profile, 0, len(a.store.Profiles))
	for _, p := range a.store.Profiles {
		if unsupportedProtocols[p.Protocol] {
			continue
		}
		out = append(out, p)
	}
	return out
}

func (a *App) GetSelectedID() string {
	return a.store.SelectedID
}

func (a *App) DeleteProfile(id string) bool {
	return a.store.DeleteProfile(id)
}

// DeleteFailedProfiles removes all profiles that had a failed ping (-2 delay).
func (a *App) DeleteFailedProfiles(failedIDs []string) int {
	count := 0
	for _, id := range failedIDs {
		if a.store.DeleteProfile(id) {
			count++
		}
	}
	if count > 0 {
		runtime.EventsEmit(a.ctx, "profiles:updated", true)
	}
	return count
}

// RefreshAllSubscriptions re-fetches all subscriptions and classifies servers.
func (a *App) RefreshAllSubscriptions() SubResult {
	a.refreshAllSubs()
	a.ClassifyServers()
	return SubResult{OK: true, Message: "بروزرسانی انجام شد"}
}

// defaultOvpnSubURL is the built-in OpenVPN subscription URL.
const defaultOvpnSubURL = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/ovpn/index.txt"

// engineOf determines whether a subscription is "openvpn" or "v2ray".
func (a *App) engineOf(sub store.Subscription) string {
	if sub.URL == defaultOvpnSubURL || sub.ID == "default_ovpn" {
		return "openvpn"
	}
	for _, p := range a.store.SubProfiles(sub.ID) {
		if p.Engine == "openvpn" {
			return "openvpn"
		}
	}
	return "v2ray"
}

// UpdateEngineSubs updates only subscriptions belonging to the given engine ("v2ray" or "openvpn").
func (a *App) UpdateEngineSubs(eng string) SubResult {
	totalLoaded := 0
	totalFailed := 0
	for _, sub := range a.store.Subscriptions {
		if (sub.Enabled != nil && !*sub.Enabled) || sub.URL == "" {
			continue
		}
		if a.engineOf(sub) != eng {
			continue
		}
		oldProfiles := a.store.SubProfiles(sub.ID)
		result, err := worker.FetchSubscriptionWithStats(sub.URL, oldProfiles)
		if err != nil {
			log.Printf("[SUB] %s: fetch error: %v", sub.Name, err)
			continue
		}
		for i := range result.Profiles {
			result.Profiles[i].SubID = sub.ID
		}
		a.store.ReplaceSubProfiles(sub.ID, result.Profiles)
		totalLoaded += result.Loaded
		totalFailed += result.Failed
		log.Printf("[SUB] %s: %d loaded, %d failed (of %d total)", sub.Name, result.Loaded, result.Failed, result.Total)
	}
	a.store.Save()
	a.ClassifyServers()
	if a.ctx != nil {
		runtime.EventsEmit(a.ctx, "profiles:updated", true)
	}
	msg := fmt.Sprintf("%d سرور لود شد", totalLoaded)
	if totalFailed > 0 {
		msg += fmt.Sprintf(" (%d ناموفق)", totalFailed)
	}
	return SubResult{OK: true, Count: totalLoaded, Message: msg}
}

// ---------- Subscriptions ----------

type SubResult struct {
	OK      bool   `json:"ok"`
	Message string `json:"message"`
	Count   int    `json:"count"`
}

func (a *App) GetSubscriptions() []store.Subscription {
	return a.store.Subscriptions
}

func (a *App) AddSubscription(name, url string) SubResult {
	if name == "" || url == "" {
		return SubResult{OK: false, Message: "نام و لینک را وارد کنید"}
	}
	sub := store.Subscription{
		ID:   fmt.Sprintf("sub_%d", time.Now().UnixMilli()),
		Name: name,
		URL:  url,
	}
	a.store.Subscriptions = append(a.store.Subscriptions, sub)
	a.store.Save()
	return SubResult{OK: true, Count: len(a.store.Subscriptions)}
}

func (a *App) UpdateSubscription(subID string) SubResult {
	sub := a.store.GetSubscription(subID)
	if sub == nil {
		return SubResult{OK: false, Message: "ساب پیدا نشد"}
	}
	oldProfiles := a.store.SubProfiles(subID)
	result, err := worker.FetchSubscriptionWithStats(sub.URL, oldProfiles)
	if err != nil {
		return SubResult{OK: false, Message: err.Error()}
	}
	for i := range result.Profiles {
		result.Profiles[i].SubID = subID
	}
	a.store.ReplaceSubProfiles(subID, result.Profiles)
	a.store.Save()
	a.ClassifyServers()
	msg := fmt.Sprintf("%d سرور لود شد", result.Loaded)
	if result.Failed > 0 {
		msg += fmt.Sprintf(" (%d ناموفق)", result.Failed)
	}
	log.Printf("[SUB] %s: %d loaded, %d failed (of %d)", sub.Name, result.Loaded, result.Failed, result.Total)
	return SubResult{OK: true, Count: result.Loaded, Message: msg}
}

func (a *App) DeleteSubscription(subID string) bool {
	return a.store.DeleteSubscription(subID)
}

// ToggleSubscription toggles a default subscription on/off. Returns new enabled state.
func (a *App) ToggleSubscription(subID string) bool {
	enabled := a.store.ToggleSubscription(subID)
	if enabled {
		// Re-fetch profiles in background
		go func() {
			a.refreshAllSubs()
		}()
	}
	return enabled
}

// ---------- Settings ----------

type Settings struct {
	// Appearance
	Language string `json:"language"`
	Theme    string `json:"theme"`

	// Connection
	BypassIran    bool `json:"bypassIran"`
	BlockQuic     bool `json:"blockQuic"`
	BlockAds      bool `json:"blockAds"`
	IPv6          bool `json:"ipv6"`
	AutoReconnect bool `json:"autoReconnect"`
	KillSwitch    bool `json:"killSwitch"`
	AutoStart     bool `json:"autoStart"`

	// Subscriptions
	AutoUpdateSubs bool `json:"autoUpdateSubs"`

	// Advanced
	DNS     string `json:"dns"`
	MTU     int    `json:"mtu"`
	PingURL string `json:"pingUrl"`

	// Misc
	Engine          string `json:"engine"` // "xray" or "openvpn"
	AutoUpdateCheck bool   `json:"autoUpdateCheck"`
}

func (a *App) GetSettings() Settings {
	return Settings{
		Language:        a.store.Language,
		Theme:           a.store.Theme,
		BypassIran:      a.store.BypassIran,
		BlockQuic:       a.store.BlockQuic,
		BlockAds:        a.store.BlockAds,
		IPv6:            a.store.IPv6,
		AutoReconnect:   a.store.AutoReconnect,
		KillSwitch:      a.store.KillSwitch,
		AutoStart:       a.store.AutoStart,
		AutoUpdateSubs:  a.store.AutoUpdateSubs,
		DNS:             a.store.DNS,
		MTU:             a.store.MTU,
		PingURL:         a.store.PingURL,
		Engine:          a.store.Engine,
		AutoUpdateCheck: a.store.AutoUpdateCheck,
	}
}

func (a *App) SaveSettings(s Settings) {
	a.store.Language = s.Language
	a.store.Theme = s.Theme
	a.store.BypassIran = s.BypassIran
	a.store.BlockQuic = s.BlockQuic
	a.store.BlockAds = s.BlockAds
	a.store.IPv6 = s.IPv6
	a.store.AutoReconnect = s.AutoReconnect
	a.store.KillSwitch = s.KillSwitch
	a.store.AutoStart = s.AutoStart
	a.store.AutoUpdateSubs = s.AutoUpdateSubs
	a.store.DNS = s.DNS
	a.store.MTU = s.MTU
	a.store.PingURL = s.PingURL
	a.store.Engine = s.Engine
	a.store.AutoUpdateCheck = s.AutoUpdateCheck
	a.store.Save()
}

// ---------- Feedback ----------

func (a *App) SendFeedback(message string) SubResult {
	if message == "" {
		return SubResult{OK: false, Message: "پیام خالی است"}
	}
	err := worker.SendFeedback(a.store.WorkerURL(), message)
	if err != nil {
		return SubResult{OK: false, Message: err.Error()}
	}
	return SubResult{OK: true, Message: "بازخورد ارسال شد"}
}

// ---------- Downloads ----------

func (a *App) GetDownloads() ([]worker.Download, error) {
	return worker.FetchDownloads(a.store.WorkerURL())
}

func (a *App) DownloadFile(url, filename string) error {
	path, err := runtime.SaveFileDialog(a.ctx, runtime.SaveDialogOptions{
		Title:           "ذخیره فایل",
		DefaultFilename: filename,
	})
	if err != nil || path == "" {
		return fmt.Errorf("لغو شد")
	}
	dir := filepath.Dir(path)
	base := filepath.Base(path)
	return worker.DownloadFile(url, dir, base)
}

// ---------- Server Health Check ----------

type HealthResult struct {
	ID    string `json:"id"`
	Name  string `json:"name"`
	OK    bool   `json:"ok"`
	Ping  int    `json:"ping"`
	Error string `json:"error"`
}

func (a *App) CheckServerHealth(ids []string) {
	go func() {
		for _, id := range ids {
			p := a.store.GetProfile(id)
			if p == nil {
				continue
			}
			result := HealthResult{ID: id, Name: p.Name}
			ping, err := engine.PingServer(p)
			if err != nil {
				result.Error = err.Error()
			} else {
				result.OK = true
				result.Ping = ping
			}
			runtime.EventsEmit(a.ctx, "health:result", result)
		}
		runtime.EventsEmit(a.ctx, "health:done", true)
	}()
}

// ---------- Worker URL ----------

func (a *App) GetDeviceCode() string {
	return activation.FormatDeviceCode()
}

func (a *App) FetchWorkerURL() string {
	url, err := worker.FetchWorkerURL()
	if err != nil {
		log.Println("failed to fetch worker URL:", err)
		return ""
	}
	a.store.SetWorkerURL(url)
	return url
}

// ---------- Tray / Window ----------

// beforeClose intercepts the window close button — asks user what to do.
func (a *App) beforeClose(ctx context.Context) (prevent bool) {
	// Emit event so frontend shows a dialog
	runtime.EventsEmit(a.ctx, "close-requested")
	return true // always prevent — frontend decides
}

// HideToTray hides the window to system tray
func (a *App) HideToTray() {
	runtime.WindowHide(a.ctx)
}

// ShowWindow is called from systray "Show" action or from JS
func (a *App) ShowWindow() {
	runtime.WindowShow(a.ctx)
}

// QuitApp actually quits
func (a *App) QuitApp() {
	log.Println("QuitApp called — exiting")
	a.Disconnect()
	os.Exit(0)
}

// GetLogPath returns the path to the log file
func (a *App) GetLogPath() string {
	exe, _ := os.Executable()
	return filepath.Join(filepath.Dir(exe), "log.txt")
}

// ---------- OpenVPN Credentials ----------

// CheckNeedsAuth returns true if the profile is OpenVPN and needs auth-user-pass but has no saved credentials.
func (a *App) CheckNeedsAuth(profileID string) bool {
	p := a.store.GetProfile(profileID)
	if p == nil || p.Engine != "openvpn" {
		return false
	}
	if p.AuthUser != "" {
		return false // already has credentials
	}
	return worker.NeedsAuth(p.Config)
}

// SaveCredentials saves auth-user-pass credentials for an OpenVPN profile.
func (a *App) SaveCredentials(profileID, username, password string) bool {
	p := a.store.GetProfile(profileID)
	if p == nil {
		return false
	}
	p.AuthUser = username
	p.AuthPass = password
	a.store.Save()
	return true
}

// GetCredentials returns saved credentials for a profile.
func (a *App) GetCredentials(profileID string) map[string]string {
	p := a.store.GetProfile(profileID)
	if p == nil {
		return map[string]string{}
	}
	return map[string]string{
		"username": p.AuthUser,
		"password": p.AuthPass,
	}
}

// ---------- Telegram Proxy ----------

// TgProxyDTO wraps TgProxy with computed JSON fields for the frontend.
type TgProxyDTO struct {
	Server  string `json:"server"`
	Port    int    `json:"port"`
	Secret  string `json:"secret"`
	Web     bool   `json:"web"`
	Delay   int    `json:"delay"`
	TgLink  string `json:"tgLink"`
	WebLink string `json:"webLink"`
}

// FetchTelegramProxies loads and returns Telegram MTProto proxies with computed links.
func (a *App) FetchTelegramProxies() []TgProxyDTO {
	proxies, err := worker.FetchTgProxies()
	if err != nil {
		return nil
	}
	out := make([]TgProxyDTO, len(proxies))
	for i, p := range proxies {
		out[i] = TgProxyDTO{
			Server:  p.Server,
			Port:    p.PingPort(),
			Secret:  p.Secret,
			Web:     p.Web,
			Delay:   p.Delay,
			TgLink:  p.TgLink(),
			WebLink: fmt.Sprintf("https://t.me/proxy?server=%s&port=%d&secret=%s", p.Server, p.PingPort(), url.QueryEscape(p.Secret)),
		}
	}
	return out
}

// PingTelegramProxy tests TCP connectivity to a Telegram proxy. Returns latency in ms, or -1 on failure.
func (a *App) PingTelegramProxy(server string, port int) int {
	start := time.Now()
	conn, err := net.DialTimeout("tcp", fmt.Sprintf("%s:%d", server, port), 4*time.Second)
	if err != nil {
		return -1
	}
	conn.Close()
	ms := int(time.Since(start).Milliseconds())
	if ms < 1 {
		ms = 1
	}
	return ms
}

// OpenTelegramProxy opens a proxy link. Tries tg:// scheme first (opens in Telegram app),
// falls back to t.me web link in browser.
func (a *App) OpenTelegramProxy(tgLink, webLink string) {
	// Try tg:// first — opens in Telegram Desktop if installed
	if err := openExternal(tgLink); err == nil {
		return
	}
	// Fallback: open t.me link in browser
	if webLink != "" {
		runtime.BrowserOpenURL(a.ctx, webLink)
	}
}

// ---------- Telegram Desktop ----------

// openExternal opens a URL using the Windows shell, hiding the CMD window.
func openExternal(url string) error {
	cmd := exec.Command("rundll32", "url.dll,FileProtocolHandler", url)
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	return cmd.Start()
}

// OpenTelegramBot tries Telegram Desktop first (tg:// URI), falls back to browser
func (a *App) OpenTelegramBot() {
	deviceCode := activation.DeviceCode()
	tgURI := fmt.Sprintf("tg://resolve?domain=%s&start=%s", "IranUnlocked_bot", deviceCode)
	webURL := fmt.Sprintf("https://t.me/%s?start=%s", "IranUnlocked_bot", deviceCode)

	err := openExternal(tgURI)
	if err != nil {
		runtime.BrowserOpenURL(a.ctx, webURL)
	}
}

// OpenTelegramChannel opens the channel in Telegram Desktop or browser
func (a *App) OpenTelegramChannel() {
	tgURI := "tg://resolve?domain=IranUnlocked"
	webURL := "https://t.me/IranUnlocked"

	err := openExternal(tgURI)
	if err != nil {
		runtime.BrowserOpenURL(a.ctx, webURL)
	}
}

// OpenURL opens a URL in the default browser
func (a *App) OpenURL(url string) {
	runtime.BrowserOpenURL(a.ctx, url)
}

// ---------- Version / Update ----------

// GetVersion returns the app version string.
func (a *App) GetVersion() string {
	return Version
}

// CheckForUpdate checks the latest GitHub release and returns update info.
func (a *App) CheckForUpdate() map[string]interface{} {
	result := map[string]interface{}{
		"hasUpdate": false,
		"current":   Version,
	}

	client := &http.Client{Timeout: 10 * time.Second}
	req, _ := http.NewRequest("GET", "https://api.github.com/repos/IranUnlocked/IranUnlocked/releases?per_page=10", nil)
	req.Header.Set("Accept", "application/vnd.github+json")
	resp, err := client.Do(req)
	if err != nil {
		result["error"] = err.Error()
		return result
	}
	defer resp.Body.Close()

	if resp.StatusCode != 200 {
		result["error"] = fmt.Sprintf("GitHub API: %d", resp.StatusCode)
		return result
	}

	body, _ := io.ReadAll(resp.Body)
	var releases []struct {
		TagName string `json:"tag_name"`
		Name    string `json:"name"`
		HTMLURL string `json:"html_url"`
		Assets  []struct {
			Name               string `json:"name"`
			BrowserDownloadURL string `json:"browser_download_url"`
		} `json:"assets"`
	}
	if err := json.Unmarshal(body, &releases); err != nil {
		result["error"] = "parse error"
		return result
	}

	// Find first release with a Windows tag
	for _, rel := range releases {
		if len(rel.TagName) < 8 || rel.TagName[:8] != "windows-" {
			continue
		}
		for _, asset := range rel.Assets {
			if len(asset.Name) > 4 && asset.Name[len(asset.Name)-4:] == ".exe" {
				result["latest"] = rel.Name
				result["tag"] = rel.TagName
				result["downloadURL"] = asset.BrowserDownloadURL
				result["pageURL"] = rel.HTMLURL
				if rel.TagName != "windows-"+Version {
					result["hasUpdate"] = true
				}
				return result
			}
		}
	}
	return result
}

// ShareApp copies the share text to the clipboard and returns it.
func (a *App) ShareApp() string {
	text := "IranUnlocked VPN\nhttps://t.me/IranUnlocked"
	runtime.ClipboardSetText(a.ctx, text)
	return text
}

// ---------- Backup / Restore ----------

type BackupResult struct {
	OK      bool   `json:"ok"`
	Message string `json:"message"`
	Count   int    `json:"count"` // profiles added on import
}

// ExportBackup creates an encrypted backup file.
func (a *App) ExportBackup(password string) BackupResult {
	if password == "" {
		return BackupResult{OK: false, Message: "رمز عبور را وارد کنید"}
	}
	data, err := backup.Export(a.store, password)
	if err != nil {
		return BackupResult{OK: false, Message: err.Error()}
	}
	// Let user choose save path
	path, err := runtime.SaveFileDialog(a.ctx, runtime.SaveDialogOptions{
		Title:           "ذخیره بکاپ",
		DefaultFilename: "IranUnlocked-backup.iubk",
		Filters: []runtime.FileFilter{
			{DisplayName: "IranUnlocked Backup", Pattern: "*.iubk"},
		},
	})
	if err != nil || path == "" {
		return BackupResult{OK: false, Message: "لغو شد"}
	}
	if err := os.WriteFile(path, data, 0600); err != nil {
		return BackupResult{OK: false, Message: err.Error()}
	}
	return BackupResult{OK: true, Message: "بکاپ ذخیره شد"}
}

// ImportBackup restores from an encrypted backup file.
func (a *App) ImportBackup(password string) BackupResult {
	if password == "" {
		return BackupResult{OK: false, Message: "رمز عبور را وارد کنید"}
	}
	path, err := runtime.OpenFileDialog(a.ctx, runtime.OpenDialogOptions{
		Title: "انتخاب فایل بکاپ",
		Filters: []runtime.FileFilter{
			{DisplayName: "IranUnlocked Backup", Pattern: "*.iubk"},
		},
	})
	if err != nil || path == "" {
		return BackupResult{OK: false, Message: "لغو شد"}
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return BackupResult{OK: false, Message: err.Error()}
	}
	count, err := backup.Import(a.store, data, password)
	if err != nil {
		return BackupResult{OK: false, Message: err.Error()}
	}
	return BackupResult{OK: true, Count: count, Message: fmt.Sprintf("%d سرور جدید اضافه شد", count)}
}

// ---------- Import config (matching Android) ----------

type ImportResult struct {
	OK      bool   `json:"ok"`
	Message string `json:"message"`
	Count   int    `json:"count"`
}

// looksLikeOvpn checks whether text is an OpenVPN config.
func looksLikeOvpn(text string) bool {
	lower := strings.ToLower(text)
	return strings.Contains(lower, "remote ") && (strings.Contains(lower, "client") || strings.Contains(lower, "dev ") || strings.Contains(lower, "<ca>"))
}

// ImportConfigText imports config(s) from pasted text — supports share links, OpenVPN, WireGuard, JSON.
func (a *App) ImportConfigText(text string) ImportResult {
	text = strings.TrimSpace(text)
	if text == "" {
		return ImportResult{OK: false, Message: "متنی وارد نشده"}
	}

	// 1. OpenVPN config
	if looksLikeOvpn(text) {
		return a.addOvpnProfiles([]struct{ text, name string }{{text, ""}})
	}

	// 2. WireGuard .conf
	if config.LooksLikeWireGuard(text) {
		pc, err := config.ParseWireGuardConf(text, "")
		if err == nil {
			p := configToProfile(pc, "")
			a.store.Profiles = append(a.store.Profiles, p)
			a.store.Save()
			a.ClassifyServers()
			runtime.EventsEmit(a.ctx, "profiles:updated", true)
			return ImportResult{OK: true, Count: 1, Message: "۱ سرور اضافه شد"}
		}
	}

	// 3. JSON xray config
	if strings.HasPrefix(text, "{") || strings.HasPrefix(text, "[") {
		// Try parsing as full xray JSON config
		var obj map[string]interface{}
		if json.Unmarshal([]byte(text), &obj) == nil {
			if _, hasOut := obj["outbounds"]; hasOut {
				p := store.Profile{
					ID:       fmt.Sprintf("manual_%d", time.Now().UnixMilli()),
					Name:     "JSON Config",
					Engine:   "xray",
					Protocol: "custom",
					Config:   text,
				}
				a.store.Profiles = append(a.store.Profiles, p)
				a.store.Save()
				runtime.EventsEmit(a.ctx, "profiles:updated", true)
				return ImportResult{OK: true, Count: 1, Message: "۱ سرور اضافه شد"}
			}
		}
	}

	// 4. V2Ray/Xray share links
	parsed := config.ParseMany(text)
	if len(parsed) > 0 {
		count := 0
		for i, pc := range parsed {
			p := configToProfile(pc, fmt.Sprintf("manual_%d_%d", time.Now().UnixMilli(), i))
			a.store.Profiles = append(a.store.Profiles, p)
			count++
		}
		a.store.Save()
		a.ClassifyServers()
		runtime.EventsEmit(a.ctx, "profiles:updated", true)
		return ImportResult{OK: true, Count: count, Message: fmt.Sprintf("%d سرور اضافه شد", count)}
	}

	// 5. Maybe a subscription URL
	if strings.HasPrefix(text, "http://") || strings.HasPrefix(text, "https://") {
		host := text
		if u, err := url.Parse(text); err == nil && u.Host != "" {
			host = u.Host
		}
		r := a.AddSubscription(host, text)
		return ImportResult{OK: r.OK, Message: r.Message, Count: r.Count}
	}

	return ImportResult{OK: false, Message: "فرمت پشتیبانی نمی‌شود"}
}

// BrowseAndImportFile opens a file dialog to pick config file(s).
func (a *App) BrowseAndImportFile() ImportResult {
	path, err := runtime.OpenFileDialog(a.ctx, runtime.OpenDialogOptions{
		Title: "انتخاب فایل کانفیگ",
		Filters: []runtime.FileFilter{
			{DisplayName: "Config files", Pattern: "*.ovpn;*.conf;*.json;*.txt"},
			{DisplayName: "All files", Pattern: "*.*"},
		},
	})
	if err != nil || path == "" {
		return ImportResult{OK: false, Message: "لغو شد"}
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return ImportResult{OK: false, Message: err.Error()}
	}
	text := string(data)
	name := strings.TrimSuffix(filepath.Base(path), filepath.Ext(path))

	// OpenVPN
	if looksLikeOvpn(text) || strings.HasSuffix(strings.ToLower(path), ".ovpn") {
		return a.addOvpnProfiles([]struct{ text, name string }{{text, name}})
	}
	// WireGuard
	if config.LooksLikeWireGuard(text) || strings.HasSuffix(strings.ToLower(path), ".conf") {
		pc, err := config.ParseWireGuardConf(text, name)
		if err == nil {
			p := configToProfile(pc, "")
			a.store.Profiles = append(a.store.Profiles, p)
			a.store.Save()
			a.ClassifyServers()
			runtime.EventsEmit(a.ctx, "profiles:updated", true)
			return ImportResult{OK: true, Count: 1, Message: "۱ سرور اضافه شد"}
		}
	}
	// Try as text (links, JSON, etc.)
	return a.ImportConfigText(text)
}

// BrowseAndImportFolder opens a folder dialog to import all .ovpn files from it.
func (a *App) BrowseAndImportFolder() ImportResult {
	dir, err := runtime.OpenDirectoryDialog(a.ctx, runtime.OpenDialogOptions{
		Title: "انتخاب پوشه فایل‌های OpenVPN",
	})
	if err != nil || dir == "" {
		return ImportResult{OK: false, Message: "لغو شد"}
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		return ImportResult{OK: false, Message: err.Error()}
	}
	var items []struct{ text, name string }
	for _, e := range entries {
		if e.IsDir() {
			continue
		}
		lower := strings.ToLower(e.Name())
		if !strings.HasSuffix(lower, ".ovpn") && !strings.HasSuffix(lower, ".conf") {
			continue
		}
		data, err := os.ReadFile(filepath.Join(dir, e.Name()))
		if err != nil {
			continue
		}
		n := strings.TrimSuffix(e.Name(), filepath.Ext(e.Name()))
		items = append(items, struct{ text, name string }{string(data), n})
	}
	if len(items) == 0 {
		return ImportResult{OK: false, Message: "فایل کانفیگی یافت نشد"}
	}
	return a.addOvpnProfiles(items)
}

// addOvpnProfiles adds OpenVPN profiles from text+name pairs.
func (a *App) addOvpnProfiles(items []struct{ text, name string }) ImportResult {
	count := 0
	for i, item := range items {
		if !looksLikeOvpn(item.text) {
			continue
		}
		n := item.name
		if n == "" {
			n = fmt.Sprintf("OpenVPN %d", i+1)
		}
		// Skip duplicates
		dup := false
		for _, existing := range a.store.Profiles {
			if existing.Engine == "openvpn" && existing.Config == item.text {
				dup = true
				break
			}
		}
		if dup {
			continue
		}
		p := store.Profile{
			ID:       fmt.Sprintf("ovpn_%d_%d", time.Now().UnixMilli(), i),
			Name:     n,
			Engine:   "openvpn",
			Protocol: "openvpn",
			Config:   item.text,
		}
		a.store.Profiles = append(a.store.Profiles, p)
		count++
	}
	if count > 0 {
		a.store.Save()
		a.ClassifyServers()
		runtime.EventsEmit(a.ctx, "profiles:updated", true)
	}
	return ImportResult{OK: true, Count: count, Message: fmt.Sprintf("%d سرور اضافه شد", count)}
}

// configToProfile converts a ParsedConfig to a store.Profile.
func configToProfile(pc config.ParsedConfig, idOverride string) store.Profile {
	id := idOverride
	if id == "" {
		id = fmt.Sprintf("manual_%d", time.Now().UnixMilli())
	}
	eng := "xray"
	proto := pc.Protocol
	if proto == "" {
		proto = "unknown"
	}
	return store.Profile{
		ID:       id,
		Name:     pc.Name,
		Engine:   eng,
		Protocol: proto,
		Config:   pc.Link,
	}
}

// ---------- GeoIP ----------

// ClassifyServers does offline country detection for all profiles.
func (a *App) ClassifyServers() {
	go func() {
		geo := geoip.Get(a.store.DataDir())
		if geo == nil {
			return
		}
		changed := false
		for i := range a.store.Profiles {
			p := &a.store.Profiles[i]
			if p.Country != "" {
				continue
			}
			// Extract host from config
			host := extractHost(p)
			if host == "" {
				continue
			}
			code := geo.CountryForHost(host)
			if code != "" {
				p.Country = code
				changed = true
			}
		}
		if changed {
			a.store.Save()
			runtime.EventsEmit(a.ctx, "profiles:updated", true)
		}
	}()
}

func extractHost(p *store.Profile) string {
	cfg := cfgcrypt.Open(p.Config)
	if config.IsShareLink(cfg) {
		parsed, err := config.Parse(cfg)
		if err == nil {
			return parsed.Address
		}
	}
	host, _, err := config.ExtractServerAddr(cfg)
	if err == nil {
		return host
	}
	// OpenVPN: parse "remote <host> <port>" line
	if p.Engine == "openvpn" || strings.Contains(strings.ToLower(cfg), "remote ") {
		for _, line := range strings.Split(cfg, "\n") {
			line = strings.TrimSpace(line)
			if strings.HasPrefix(line, "remote ") {
				parts := strings.Fields(line)
				if len(parts) >= 2 {
					return parts[1]
				}
			}
		}
	}
	return ""
}

// ---------- CfgCrypt ----------

// DecryptConfig decrypts an encrypted config string.
func (a *App) DecryptConfig(s string) string {
	return cfgcrypt.Open(s)
}
