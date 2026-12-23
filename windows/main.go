package main

import (
	"embed"
	"fmt"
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

// flushWriter wraps a file and flushes after every write so logs appear immediately.
type flushWriter struct {
	f *os.File
}

func (fw *flushWriter) Write(p []byte) (int, error) {
	n, err := fw.f.Write(p)
	fw.f.Sync()
	return n, err
}

func main() {
	// Setup log file — try multiple paths, flush after every write
	exe, _ := os.Executable()
	exeDir := filepath.Dir(exe)

	candidates := []string{
		filepath.Join(exeDir, "log.txt"),
	}
	// AppData\Local is always writable, even as admin
	if localAppData := os.Getenv("LOCALAPPDATA"); localAppData != "" {
		dir := filepath.Join(localAppData, "IranUnlocked")
		os.MkdirAll(dir, 0755)
		candidates = append(candidates, filepath.Join(dir, "log.txt"))
	}
	if userProfile := os.Getenv("USERPROFILE"); userProfile != "" {
		candidates = append(candidates, filepath.Join(userProfile, "Desktop", "IranUnlocked-log.txt"))
	}
	if tmp := os.Getenv("TEMP"); tmp != "" {
		candidates = append(candidates, filepath.Join(tmp, "IranUnlocked-log.txt"))
	}

	var logFile *os.File
	var logPath string
	for _, candidate := range candidates {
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
		fw := &flushWriter{f: logFile}
		log.SetOutput(io.MultiWriter(os.Stderr, fw))
		log.SetFlags(log.LstdFlags | log.Lshortfile)
		defer logFile.Close()
		log.Printf("===== IranUnlocked starting... =====")
		log.Printf("log file: %s", logPath)
		log.Printf("exe: %s", exe)
	} else {
		// Last resort: write directly to a known path
		os.WriteFile(`C:\IranUnlocked-log.txt`, []byte("could not open any log file\n"), 0644)
		log.SetFlags(log.LstdFlags | log.Lshortfile)
		log.Printf("IranUnlocked starting... (could not open any log file)")
	}

	// Also write log path to a marker file next to exe so user can find it
	os.WriteFile(filepath.Join(exeDir, "log-location.txt"),
		[]byte(fmt.Sprintf("Log file is at:\n%s\n", logPath)), 0644)

	app := NewApp()

	err := wails.Run(&options.App{
		Title:         "IranUnlocked",
		Width:         420,
		Height:        740,
		DisableResize: true,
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
