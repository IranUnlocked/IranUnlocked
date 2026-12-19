package main

import (
	"context"
	"fmt"
	"log"
	"os/exec"
	"time"

	"github.com/IranUnlocked/IranUnlocked/windows/internal/activation"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/engine"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/store"
	"github.com/IranUnlocked/IranUnlocked/windows/internal/worker"
	"github.com/wailsapp/wails/v2/pkg/runtime"
)

// App is the main application struct exposed to the frontend via Wails bindings.
type App struct {
	ctx   context.Context
	store *store.Store
	xray  *engine.XrayEngine
	ovpn  *engine.OpenVPNEngine
}

func NewApp() *App {
	return &App{}
}

func (a *App) startup(ctx context.Context) {
	a.ctx = ctx
	a.store = store.Load()
	a.xray = engine.NewXrayEngine()
	a.ovpn = engine.NewOpenVPNEngine()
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

func (a *App) Connect(profileID string) VPNStatus {
	if !a.IsActivated() {
		return VPNStatus{Error: "لطفاً ابتدا برنامه را فعال کنید"}
	}

	p := a.store.GetProfile(profileID)
	if p == nil {
		return VPNStatus{Error: "سرور انتخاب نشده"}
	}

	// Emit connecting event
	runtime.EventsEmit(a.ctx, "vpn:status", VPNStatus{Connecting: true, ServerName: p.Name, Engine: p.Engine})

	var err error
	if p.Engine == "openvpn" {
		err = a.ovpn.Start(p, a.store.DataDir())
	} else {
		err = a.xray.Start(p, a.store.DataDir())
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

// ---------- Profiles / Servers ----------

func (a *App) GetProfiles() []store.Profile {
	return a.store.Profiles
}

func (a *App) GetSelectedID() string {
	return a.store.SelectedID
}

func (a *App) DeleteProfile(id string) bool {
	return a.store.DeleteProfile(id)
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
	profiles, err := worker.FetchSubscription(sub.URL)
	if err != nil {
		return SubResult{OK: false, Message: err.Error()}
	}
	// tag profiles with subscription ID
	for i := range profiles {
		profiles[i].SubID = subID
	}
	// remove old profiles from this sub, add new ones
	a.store.ReplaceSubProfiles(subID, profiles)
	a.store.Save()
	return SubResult{OK: true, Count: len(profiles)}
}

func (a *App) DeleteSubscription(subID string) bool {
	return a.store.DeleteSubscription(subID)
}

// ---------- Settings ----------

type Settings struct {
	KillSwitch    bool   `json:"killSwitch"`
	AutoReconnect bool   `json:"autoReconnect"`
	AutoStart     bool   `json:"autoStart"`
	Engine        string `json:"engine"` // "xray" or "openvpn"
	Language      string `json:"language"`
}

func (a *App) GetSettings() Settings {
	return Settings{
		KillSwitch:    a.store.KillSwitch,
		AutoReconnect: a.store.AutoReconnect,
		AutoStart:     a.store.AutoStart,
		Engine:        a.store.Engine,
		Language:      a.store.Language,
	}
}

func (a *App) SaveSettings(s Settings) {
	a.store.KillSwitch = s.KillSwitch
	a.store.AutoReconnect = s.AutoReconnect
	a.store.AutoStart = s.AutoStart
	a.store.Engine = s.Engine
	a.store.Language = s.Language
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
	dir := a.store.DataDir()
	return worker.DownloadFile(url, dir, filename)
}

// ---------- Server Health Check ----------

type HealthResult struct {
	ID     string `json:"id"`
	Name   string `json:"name"`
	OK     bool   `json:"ok"`
	Ping   int    `json:"ping"`
	Error  string `json:"error"`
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

// beforeClose intercepts the window close button — hides to tray instead of quitting.
func (a *App) beforeClose(ctx context.Context) (prevent bool) {
	runtime.WindowHide(a.ctx)
	return true // prevent actual close
}

// ShowWindow is called from systray "Show" action or from JS
func (a *App) ShowWindow() {
	runtime.WindowShow(a.ctx)
}

// QuitApp actually quits
func (a *App) QuitApp() {
	a.Disconnect()
	runtime.Quit(a.ctx)
}

// ---------- Telegram Desktop ----------

// OpenTelegramBot tries Telegram Desktop first (tg:// URI), falls back to browser
func (a *App) OpenTelegramBot() {
	deviceCode := activation.DeviceCode()
	tgURI := fmt.Sprintf("tg://resolve?domain=%s&start=%s", "IranUnlocked_bot", deviceCode)
	webURL := fmt.Sprintf("https://t.me/%s?start=%s", "IranUnlocked_bot", deviceCode)

	// Try tg:// URI first (opens Telegram Desktop if installed)
	err := exec.Command("cmd", "/c", "start", "", tgURI).Start()
	if err != nil {
		// Fallback to browser
		runtime.BrowserOpenURL(a.ctx, webURL)
	}
}

// OpenTelegramChannel opens the channel in Telegram Desktop or browser
func (a *App) OpenTelegramChannel() {
	tgURI := "tg://resolve?domain=IranUnlocked_channel"
	webURL := "https://t.me/IranUnlocked_channel"

	err := exec.Command("cmd", "/c", "start", "", tgURI).Start()
	if err != nil {
		runtime.BrowserOpenURL(a.ctx, webURL)
	}
}

// OpenURL opens a URL in the default browser
func (a *App) OpenURL(url string) {
	runtime.BrowserOpenURL(a.ctx, url)
}
