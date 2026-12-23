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

	// Determine log path — prefer beside exe, fallback to AppData
	logPath := filepath.Join(exeDir, "log.txt")

	// Test if we can actually write beside exe
	testErr := os.WriteFile(filepath.Join(exeDir, "write-test.tmp"), []byte("test"), 0644)
	if testErr != nil {
		// Can't write beside exe, use AppData
		if localAppData := os.Getenv("LOCALAPPDATA"); localAppData != "" {
			dir := filepath.Join(localAppData, "IranUnlocked")
			os.MkdirAll(dir, 0755)
			logPath = filepath.Join(dir, "log.txt")
		} else if tmp := os.Getenv("TEMP"); tmp != "" {
			logPath = filepath.Join(tmp, "IranUnlocked-log.txt")
		}
	} else {
		os.Remove(filepath.Join(exeDir, "write-test.tmp"))
	}

	// Open log file — truncate on each run so old logs don't pile up
	logFile, logErr := os.OpenFile(logPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0644)
	if logErr != nil {
		// Absolute last resort
		logPath = filepath.Join(os.TempDir(), "IranUnlocked-log.txt")
		logFile, logErr = os.OpenFile(logPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0644)
	}

	if logFile != nil {
		// Write directly to file first to prove it works
		logFile.WriteString("===== IranUnlocked starting (direct write) =====\n")
		logFile.WriteString(fmt.Sprintf("log file: %s\n", logPath))
		logFile.WriteString(fmt.Sprintf("exe: %s\n", exe))
		logFile.Sync()

		fw := &flushWriter{f: logFile}
		log.SetOutput(fw)
		log.SetFlags(log.LstdFlags | log.Lshortfile)
		defer logFile.Close()
	} else {
		log.SetFlags(log.LstdFlags | log.Lshortfile)
	}

	log.Printf("===== log.Printf test =====")
	log.Printf("exeDir writable: %v, logErr: %v", testErr == nil, logErr)

	// Write log path to marker file next to exe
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
