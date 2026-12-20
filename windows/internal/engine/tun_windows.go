package engine

import (
	"context"
	"fmt"
	"log"
	"os"
	"os/exec"
	"path/filepath"
	"sync"
)

func findTun2Socks() string {
	exe, _ := os.Executable()
	beside := filepath.Join(filepath.Dir(exe), "tun2socks.exe")
	if _, err := os.Stat(beside); err == nil {
		return beside
	}
	if p, err := exec.LookPath("tun2socks.exe"); err == nil {
		return p
	}
	return ""
}

// TUN management using wintun for full traffic capture on Windows.
// Architecture:
//   App → Xray-core (SOCKS5 on :10808) → Remote Server
//   wintun TUN adapter → tun2socks → routes all traffic to SOCKS5

var tunMu sync.Mutex
var tunProcess *exec.Cmd
var tunCancel context.CancelFunc

// startTUN creates a TUN adapter using wintun and starts tun2socks
// to route all system traffic through the xray SOCKS5 proxy.
func startTUN(ctx context.Context, socksPort int) error {
	tunMu.Lock()
	defer tunMu.Unlock()

	// Use tun2socks to create TUN and route traffic
	tunCtx, cancel := context.WithCancel(ctx)
	tunCancel = cancel

	// Find tun2socks binary — bundled next to exe or in PATH
	tun2socksPath := findTun2Socks()
	if tun2socksPath == "" {
		cancel()
		return fmt.Errorf("tun2socks.exe not found — it should be in the same folder as IranUnlocked.exe")
	}

	cmd := exec.CommandContext(tunCtx, tun2socksPath,
		"-device", "tun://IranUnlocked",
		"-proxy", fmt.Sprintf("socks5://127.0.0.1:%d", socksPort),
		"-interface", "auto",
		"-loglevel", "warn",
	)

	if err := cmd.Start(); err != nil {
		cancel()
		return fmt.Errorf("failed to start tun2socks: %w", err)
	}

	tunProcess = cmd

	go func() {
		err := cmd.Wait()
		if err != nil && tunCtx.Err() == nil {
			log.Printf("tun2socks exited: %v", err)
		}
	}()

	// Configure routing: set the TUN adapter as default gateway
	if err := configureRoutes(); err != nil {
		cancel()
		return fmt.Errorf("failed to configure routes: %w", err)
	}

	log.Println("TUN started: IranUnlocked adapter")
	return nil
}

func stopTUN() {
	tunMu.Lock()
	defer tunMu.Unlock()

	// Restore original routes first
	restoreRoutes()

	if tunCancel != nil {
		tunCancel()
		tunCancel = nil
	}
	if tunProcess != nil {
		tunProcess.Process.Kill()
		tunProcess = nil
	}

	log.Println("TUN stopped")
}

// configureRoutes sets up Windows routing table to send traffic through TUN.
func configureRoutes() error {
	// Add routes via netsh:
	// 1. Route the VPN server IP directly through the original gateway (bypass)
	// 2. Set TUN adapter as default gateway for everything else

	// Get original default gateway
	// netsh interface ip show route | find "0.0.0.0/0"
	// Then add:
	// route add <vpn-server-ip> mask 255.255.255.255 <original-gw>
	// netsh interface ip add route 0.0.0.0/1 "IranUnlocked" 10.0.0.1
	// netsh interface ip add route 128.0.0.0/1 "IranUnlocked" 10.0.0.1

	cmds := [][]string{
		{"netsh", "interface", "ip", "set", "address", "IranUnlocked", "static", "10.0.0.2", "255.255.255.0", "10.0.0.1"},
		{"route", "add", "0.0.0.0", "mask", "128.0.0.0", "10.0.0.1", "metric", "5"},
		{"route", "add", "128.0.0.0", "mask", "128.0.0.0", "10.0.0.1", "metric", "5"},
	}
	for _, args := range cmds {
		cmd := exec.Command(args[0], args[1:]...)
		if out, err := cmd.CombinedOutput(); err != nil {
			log.Printf("route cmd %v failed: %s %v", args, string(out), err)
		}
	}
	return nil
}

func restoreRoutes() {
	cmds := [][]string{
		{"route", "delete", "0.0.0.0", "mask", "128.0.0.0"},
		{"route", "delete", "128.0.0.0", "mask", "128.0.0.0"},
	}
	for _, args := range cmds {
		exec.Command(args[0], args[1:]...).Run()
	}
}
