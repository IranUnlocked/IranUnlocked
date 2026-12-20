package main

import (
	_ "embed"

	"github.com/getlantern/systray"
	"github.com/wailsapp/wails/v2/pkg/runtime"
)

//go:embed build/windows/icon.ico
var trayIconBytes []byte

// startTray initialises the system-tray icon without blocking.
// Register() is used instead of Run() so that Wails keeps the main thread.
func (a *App) startTray() {
	systray.Register(a.onTrayReady, nil)
}

func (a *App) onTrayReady() {
	systray.SetIcon(trayIconBytes)
	systray.SetTitle("IranUnlocked")
	systray.SetTooltip("IranUnlocked VPN")

	mShow := systray.AddMenuItem("نمایش / Show", "Show Window")
	systray.AddSeparator()
	mQuit := systray.AddMenuItem("خروج / Quit", "Quit Application")

	go func() {
		for {
			select {
			case <-mShow.ClickedCh:
				runtime.WindowShow(a.ctx)
			case <-mQuit.ClickedCh:
				a.Disconnect()
				systray.Quit()
				runtime.Quit(a.ctx)
				return
			}
		}
	}()
}
