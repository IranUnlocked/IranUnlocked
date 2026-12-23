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
	// Setup log file — try multiple paths
	exe, _ := os.Executable()
	exeDir := filepath.Dir(exe)
	var logFile *os.File
	var logPath string
	for _, candidate := range []string{
		filepath.Join(exeDir, "log.txt"),
		filepath.Join(os.Getenv("USERPROFILE"), "Desktop", "IranUnlocked-log.txt"),
		filepath.Join(os.Getenv("TEMP"), "IranUnlocked-log.txt"),
	} {
		if candidate == "" {
			continue
		}
		f, e := os.OpenFile(candidate, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0644)
		if e == nil {
			logFile = f
			logPath = candidate
			break
		}
	}
	if logFile != nil {
		log.SetOutput(io.MultiWriter(os.Stderr, logFile))
		log.SetFlags(log.LstdFlags | log.Lshortfile)
		defer logFile.Close()
		log.Printf("===== IranUnlocked starting... (log at %s) =====", logPath)
		log.Printf("exe dir: %s", exeDir)
	} else {
		log.Printf("IranUnlocked starting... (could not open any log file)")
	}

	app := NewApp()

	err := wails.Run(&options.App{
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
