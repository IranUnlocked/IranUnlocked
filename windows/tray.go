package main

import (
	_ "embed"

	"github.com/getlantern/systray"
	"github.com/wailsapp/wails/v2/pkg/runtime"
)

//go:embed build/windows/icon.ico
var trayIconBytes []byte

// tray menu items (kept so we can update labels)
var (
	mConnect    *systray.MenuItem
	mDisconnect *systray.MenuItem
)

// startTray initialises the system-tray icon without blocking.
// Run systray.Run in a goroutine so it doesn't block Wails main thread.
func (a *App) startTray() {
	go systray.Run(a.onTrayReady, func() {})
}

func (a *App) onTrayReady() {
	systray.SetIcon(trayIconBytes)
	systray.SetTitle("IranUnlocked")
	systray.SetTooltip("IranUnlocked VPN")

	// Menu items
	mShow := systray.AddMenuItem("باز کردن / Open", "Show Window")
	systray.AddSeparator()
	mConnect = systray.AddMenuItem("اتصال / Connect", "Connect VPN")
	mDisconnect = systray.AddMenuItem("قطع / Disconnect", "Disconnect VPN")
	mDisconnect.Hide()
	mAbout := systray.AddMenuItem("درباره / About", "About IranUnlocked")
	systray.AddSeparator()
	mQuit := systray.AddMenuItem("خروج / Quit", "Quit Application")

	// goroutine-based click handlers (getlantern/systray uses channels)
	go func() {
		for {
			select {
			case <-mShow.ClickedCh:
				runtime.WindowShow(a.ctx)
			case <-mConnect.ClickedCh:
				a.trayToggleConnect()
			case <-mDisconnect.ClickedCh:
				a.trayToggleConnect()
			case <-mAbout.ClickedCh:
				runtime.WindowShow(a.ctx)
				runtime.EventsEmit(a.ctx, "navigate", "activationPage")
			case <-mQuit.ClickedCh:
				a.Disconnect()
				systray.Quit()
				runtime.Quit(a.ctx)
			}
		}
	}()
}

// trayToggleConnect connects or disconnects from tray menu.
func (a *App) trayToggleConnect() {
	if a.xray.Running() || a.ovpn.Running() {
		a.Disconnect()
		a.updateTrayConnectLabel(false)
	} else {
		if a.store.SelectedID != "" {
			a.Connect(a.store.SelectedID)
		} else if len(a.store.Profiles) > 0 {
			a.Connect(a.store.Profiles[0].ID)
		}
		a.updateTrayConnectLabel(true)
	}
}

// updateTrayConnectLabel updates the tray connect/disconnect label.
func (a *App) updateTrayConnectLabel(connected bool) {
	if mConnect == nil || mDisconnect == nil {
		return
	}
	if connected {
		mConnect.Hide()
		mDisconnect.Show()
	} else {
		mDisconnect.Hide()
		mConnect.Show()
	}
}
