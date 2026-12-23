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
	exe, _ := os.Executable()
	exeDir := filepath.Dir(exe)

	// Write to Desktop directly — guaranteed visible
	desktop := ""
	if up := os.Getenv("USERPROFILE"); up != "" {
		desktop = filepath.Join(up, "Desktop")
	}

	// Open log files in multiple places
	paths := []string{
		filepath.Join(exeDir, "log.txt"),
	}
	if desktop != "" {
		paths = append(paths, filepath.Join(desktop, "IranUnlocked-log.txt"))
	}
	paths = append(paths, filepath.Join(os.TempDir(), "IranUnlocked-log.txt"))

	var files []*os.File
	var primaryPath string
	for _, p := range paths {
		f, err := os.OpenFile(p, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0644)
		if err == nil {
			// Immediately write something
			f.WriteString(fmt.Sprintf("=== IranUnlocked log ===\nexe: %s\nlog: %s\n\n", exe, p))
			f.Sync()
			files = append(files, f)
			if primaryPath == "" {
				primaryPath = p
			}
		}
	}

	if len(files) > 0 {
		writers := make([]io.Writer, len(files))
		for i, f := range files {
			writers[i] = &flushWriter{f: f}
		}
		log.SetOutput(io.MultiWriter(writers...))
		log.SetFlags(log.LstdFlags | log.Lshortfile)
		for _, f := range files {
			defer f.Close()
		}
	}

	log.Printf("===== IranUnlocked starting =====")
	log.Printf("opened %d log files", len(files))

	os.WriteFile(filepath.Join(exeDir, "log-location.txt"),
		[]byte(fmt.Sprintf("Log file is at:\n%s\nAlso check Desktop for: IranUnlocked-log.txt\n", primaryPath)), 0644)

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
