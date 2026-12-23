package main

import (
	"embed"
	"io"
	"log"
	"os"
	"path/filepath"

	"github.com/wailsapp/wails/v2"
	"github.com/wailsapp/wails/v2/pkg/options"
	"github.com/wailsapp/wails/v2/pkg/options/assetserver"
	"github.com/wailsapp/wails/v2/pkg/options/windows"
)

//go:embed frontend/*
var assets embed.FS

func main() {
	// Setup log file — try next to exe first, fallback to AppData
	exe, _ := os.Executable()
	logPath := filepath.Join(filepath.Dir(exe), "log.txt")
	logFile, err := os.OpenFile(logPath, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0644)
	if err != nil {
		// Fallback: write to AppData
		appData := os.Getenv("APPDATA")
		if appData == "" {
			appData = os.Getenv("TEMP")
		}
		if appData != "" {
			logDir := filepath.Join(appData, "IranUnlocked")
			os.MkdirAll(logDir, 0755)
			logPath = filepath.Join(logDir, "log.txt")
			logFile, err = os.OpenFile(logPath, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0644)
		}
	}
	if err == nil {
		log.SetOutput(io.MultiWriter(os.Stderr, logFile))
		log.SetFlags(log.LstdFlags | log.Lshortfile)
		defer logFile.Close()
		log.Printf("IranUnlocked starting... (log at %s)", logPath)
	} else {
		log.Printf("IranUnlocked starting... (log file failed: %v)", err)
	}

	app := NewApp()

	err = wails.Run(&options.App{
		Title:            "IranUnlocked",
		Width:            420,
		Height:           740,
		DisableResize:    true,
		AssetServer: &assetserver.Options{
			Assets: assets,
		},
		OnStartup:     app.startup,
		OnShutdown:    app.shutdown,
		OnBeforeClose: app.beforeClose,
		Bind: []interface{}{
			app,
		},
		Windows: &windows.Options{
			WebviewIsTransparent: false,
			WindowIsTranslucent:  false,
			DisableWindowIcon:    false,
		},
	})
	if err != nil {
		panic(err)
	}
}
