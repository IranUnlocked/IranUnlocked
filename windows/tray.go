package main

import (
	_ "embed"

	"github.com/energye/systray"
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
// Uses RunWithExternalLoop so the Wails event loop is not blocked.
func (a *App) startTray() {
	start, _ := systray.RunWithExternalLoop(a.onTrayReady, nil)
	start()
}

func (a *App) onTrayReady() {
	systray.SetIcon(trayIconBytes)
	systray.SetTitle("IranUnlocked")
	systray.SetTooltip("IranUnlocked VPN")

	// Add menu items FIRST
	mShow := systray.AddMenuItem("باز کردن / Open", "Show Window")
	systray.AddSeparator()
	mConnect = systray.AddMenuItem("اتصال / Connect", "Connect VPN")
	mDisconnect = systray.AddMenuItem("قطع / Disconnect", "Disconnect VPN")
	mDisconnect.Hide()
	mAbout := systray.AddMenuItem("درباره / About", "About IranUnlocked")
	systray.AddSeparator()
	mQuit := systray.AddMenuItem("خروج / Quit", "Quit Application")

	// Click handlers — set after menu items are added
	// Left click: show window. Right click: default behavior shows menu automatically.
	systray.SetOnClick(func(menu systray.IMenu) {
		runtime.WindowShow(a.ctx)
	})
	// Do NOT set SetOnRClick — the default right-click behavior shows the menu.
	// Setting it overrides the default and menu.ShowMenu() has issues with RunWithExternalLoop.
	systray.SetOnDClick(func(menu systray.IMenu) {
		runtime.WindowShow(a.ctx)
	})

	mShow.Click(func() {
		runtime.WindowShow(a.ctx)
	})
	mConnect.Click(func() {
		a.trayToggleConnect()
	})
	mDisconnect.Click(func() {
		a.trayToggleConnect()
	})
	mAbout.Click(func() {
		runtime.WindowShow(a.ctx)
		runtime.EventsEmit(a.ctx, "navigate", "activationPage")
	})
	mQuit.Click(func() {
		a.Disconnect()
		systray.Quit()
		runtime.Quit(a.ctx)
	})
}

// trayToggleConnect connects or disconnects from tray menu.
func (a *App) trayToggleConnect() {
	if a.xray.Running() || a.ovpn.Running() {
		a.Disconnect()
		a.updateTrayConnectLabel(false)
	} else {
		// Auto-select first available server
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
