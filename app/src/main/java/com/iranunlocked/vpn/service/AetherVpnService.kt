package com.iranunlocked.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.ui.MainActivity
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * VPN service that runs Aether Core as a subprocess.
 *
 * Aether is a Rust-based anti-censorship engine that tunnels traffic through
 * Cloudflare WARP via MASQUE (HTTP/3 QUIC or HTTP/2), WireGuard, or nested
 * combinations.  The binary serves a local SOCKS5 proxy on 127.0.0.1:1819.
 * We route device traffic through Xray TUN → Aether SOCKS5.
 *
 * Three user-facing modes:
 *   • MASQUE  — fastest, HTTP/3 QUIC (or HTTP/2 fallback)
 *   • Gool   — WireGuard-over-MASQUE with NAT64 foreign exit
 *   • MiM    — MASQUE-in-MASQUE, double encryption
 */
class AetherVpnService : VpnService() {

    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var stopping = false
    @Volatile private var aetherProcess: Process? = null
    private val tunnelStarted = AtomicBoolean(false)
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val recentLogs = java.util.LinkedList<String>()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.iranunlocked.vpn.ui.LocaleHelper.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        running = true
    }

    @Volatile private var latestStartId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        when (intent?.action) {
            ACTION_STOP -> {
                stopTunnel(startId)
                return START_NOT_STICKY
            }
            else -> startTunnel()
        }
        return START_STICKY
    }

    // ---------------------------------------------------------------- tunnel lifecycle

    private fun startTunnel() {
        running = true  // ensure running=true even if onCreate didn't re-run
        val store = Store.get(this)
        goForeground("Aether", connected = false)
        VpnState.set(VpnState.Status.CONNECTING, "Aether")
        stopping = false

        worker.execute {
            try {
                // 0. Clean up any leftover Aether process from previous run
                if (aetherProcess?.isAlive == true) {
                    log("Killing leftover Aether process...")
                    aetherProcess?.destroyForcibly()
                    aetherProcess?.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
                    aetherProcess = null
                }
                try { com.iranunlocked.vpn.core.XrayCore.stop() } catch (_: Exception) {}
                killPort(SOCKS_PORT)
                // Wait until port is actually free (previous instance may still be cleaning up)
                var portWait = 0
                while (portWait < 5000 && isPortInUse(SOCKS_PORT)) {
                    log("Port $SOCKS_PORT still in use, waiting...")
                    Thread.sleep(500)
                    portWait += 500
                    if (portWait % 1500 == 0) killPort(SOCKS_PORT)  // retry kill
                }
                closeTun()

                // 1. Find the Aether binary (bundled as libaether.so)
                val binary = findAetherBinary()
                if (binary == null) {
                    val nativeDir = applicationInfo.nativeLibraryDir
                    val files = File(nativeDir).listFiles()?.map { it.name }?.joinToString(", ") ?: "empty"
                    logErr("Aether binary not found in $nativeDir: [$files]")
                    VpnState.set(VpnState.Status.STOPPED, "Aether", "libaether.so not found\n$nativeDir: [$files]")
                    stopForegroundCompat()
                    stopSelf()
                    return@execute
                }
                log("Found binary: ${binary.absolutePath}")

                // 2. Build command line based on selected mode
                val cmd = buildCommand(binary, store)
                log("Command: ${cmd.joinToString(" ")}")

                // 3. Prepare persistent data directory for WARP identity
                val aetherDataDir = File(filesDir, "aether-data").apply { mkdirs() }
                log("Aether data dir: ${aetherDataDir.absolutePath}")

                // 4. Start Aether subprocess
                log("Starting Aether subprocess...")
                val pb = ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .directory(aetherDataDir)
                pb.environment()["HOME"] = aetherDataDir.absolutePath
                pb.environment()["XDG_DATA_HOME"] = aetherDataDir.absolutePath
                pb.environment()["XDG_CONFIG_HOME"] = aetherDataDir.absolutePath
                // Non-interactive mode — skip prompts
                pb.environment()["AETHER_PROTOCOL"] = store.aetherMode
                pb.environment()["AETHER_SCAN"] = store.aetherScanMode
                val proc = pb.start()
                aetherProcess = proc
                tunnelStarted.set(true)

                // 4. Read combined stdout+stderr for status messages
                val reader = BufferedReader(InputStreamReader(proc.inputStream))
                var socksReady = false

                // Poll: check if SOCKS port is actually listening every 3s
                Thread({
                    for (attempt in 1..60) {  // up to 3 minutes
                        try { Thread.sleep(3_000) } catch (_: InterruptedException) { return@Thread }
                        if (socksReady || stopping || !proc.isAlive) return@Thread
                        try {
                            java.net.Socket().use { s ->
                                s.connect(java.net.InetSocketAddress(SOCKS_HOST, SOCKS_PORT), 1000)
                            }
                            // Port is open!
                            if (!socksReady) {
                                log("✅ SOCKS port $SOCKS_PORT is listening (detected by poll, attempt=$attempt)")
                                socksReady = true
                                Thread({ establishVpn(store) }, "aether-vpn-poll").start()
                            }
                            return@Thread
                        } catch (_: Exception) {
                            if (attempt % 10 == 0) log("⏳ Waiting for SOCKS port... attempt=$attempt")
                        }
                    }
                    if (!socksReady && !stopping) {
                        log("❌ SOCKS port never opened after 3 min")
                        logErr("Aether: SOCKS proxy never started")
                    }
                }, "aether-socks-poll").apply { isDaemon = true; start() }

                var probeCount = 0
                while (!stopping) {
                    val line = reader.readLine() ?: break
                    val ll = line.lowercase()
                    // Suppress noisy probe lines — just count them
                    val isProbe = ll.contains("probing") || ll.contains("probe ") ||
                        (ll.contains("candidate") && !ll.contains("candidate ok"))
                    if (isProbe) {
                        probeCount++
                        if (probeCount % 50 == 1) log("aether: [scanning... $probeCount probes]")
                    } else {
                        if (probeCount > 0) {
                            log("aether: [scan completed $probeCount probes]")
                            probeCount = 0
                        }
                        log("aether: ${line.take(300)}")
                    }
                    synchronized(recentLogs) {
                        recentLogs.add(line.take(200))
                        while (recentLogs.size > 30) recentLogs.removeFirst()
                    }
                    handleOutput(line)

                    // Once we see SOCKS proxy is ready, establish VPN
                    if (!socksReady && isProxyReady(line)) {
                        socksReady = true
                        Thread({ establishVpn(store) }, "aether-vpn").start()
                    }
                }

                // Process exited
                val exit = try { proc.waitFor() } catch (_: Exception) { -1 }
                log("Aether process exited with code $exit")
                if (!stopping) {
                    val lastLines = synchronized(recentLogs) { recentLogs.takeLast(5).joinToString("\n") }
                    val detail = "exit=$exit\n$lastLines"
                    logErr("Aether exited unexpectedly (code $exit)\n$lastLines")
                    VpnState.set(VpnState.Status.STOPPED, "Aether", detail.take(200))
                    // Save full log to file for debugging
                    try {
                        val logFile = File(filesDir, "aether-last.log")
                        synchronized(recentLogs) {
                            logFile.writeText(recentLogs.joinToString("\n"))
                        }
                        log("Log saved to ${logFile.absolutePath}")
                    } catch (_: Exception) {}
                    main.post { stopTunnel() }
                }

            } catch (e: Throwable) {
                if (!stopping) {
                    val errMsg = "${e.javaClass.name}: ${e.message}"
                    Log.e(TAG, "Aether start failed: $errMsg", e)
                    logErr("Start failed: $errMsg")
                    tunnelStarted.set(false)
                    VpnState.set(VpnState.Status.STOPPED, "Aether", e.message?.take(100) ?: e.javaClass.simpleName)
                    stopForegroundCompat()
                    stopSelf()
                } else {
                    log("Aether read interrupted during shutdown (expected)")
                }
            }
        }
    }

    /**
     * Find the Aether binary bundled as a native lib.
     * Android extracts it to applicationInfo.nativeLibraryDir.
     */
    private fun findAetherBinary(): File? {
        val nativeDir = applicationInfo.nativeLibraryDir
        val binary = File(nativeDir, "libaether.so")
        if (binary.exists() && binary.canExecute()) return binary

        if (binary.exists()) {
            binary.setExecutable(true)
            if (binary.canExecute()) return binary
        }

        // Fallback: check in app files
        val fallback = File(filesDir, "aether")
        if (fallback.exists() && fallback.canExecute()) return fallback

        log("Binary not at $binary")
        return null
    }

    /**
     * Build the command line for Aether based on user-selected mode.
     *
     * Modes:
     *   masque → --masque -4 --scan <scanMode> --bind 127.0.0.1:1819
     *   gool   → --gool -4 --scan <scanMode> --bind 127.0.0.1:1819
     *   mim    → --mim -4 --scan <scanMode> --bind 127.0.0.1:1819
     */
    private fun buildCommand(binary: File, store: Store): List<String> {
        val cmd = mutableListOf(binary.absolutePath)

        // Point to persistent config/identity directory
        val aetherDataDir = File(filesDir, "aether-data")
        cmd.add("--config")
        cmd.add(File(aetherDataDir, "aether.toml").absolutePath)

        when (store.aetherMode) {
            "gool" -> cmd.add("--gool")
            "wg" -> cmd.add("--wg")
            "mim" -> cmd.add("--mim")
            else -> cmd.add("--masque")
        }

        // IPv4
        cmd.add("-4")

        // Scan mode for endpoint discovery
        cmd.add("--scan")
        cmd.add(store.aetherScanMode)

        // Bind SOCKS5 proxy
        cmd.add("--bind")
        cmd.add("$SOCKS_HOST:$SOCKS_PORT")

        // Anti-DPI noise profile if set
        val noise = store.aetherNoiseProfile
        if (noise.isNotEmpty() && noise != "none") {
            cmd.add("--noize")
            cmd.add(noise)
        }

        // HTTP/2 fallback if QUIC is blocked
        if (store.aetherForceH2) {
            cmd.add("--h2")
        }

        return cmd
    }

    /**
     * Check if Aether has started the SOCKS5 proxy.
     * Aether prints a line when the proxy is ready.
     */
    private fun isProxyReady(line: String): Boolean {
        val l = line.lowercase()
        return l.contains("socks") && (l.contains("listening") || l.contains("ready") || l.contains("started") || l.contains("1819")) ||
            l.contains("proxy ready") ||
            l.contains("serving") && l.contains("1819") ||
            l.contains("bind") && l.contains("1819") ||
            l.contains("listening on") ||
            l.contains("started successfully") ||
            l.contains("candidate ok") ||
            l.contains("tunnel established") ||
            l.contains("connect-ip") && l.contains("ok") ||
            l.contains("gateway") && l.contains("ready") ||
            l.contains("masque") && l.contains("established") ||
            l.contains("warp") && l.contains("connected") ||
            l.contains("wireguard") && l.contains("up")
    }

    private fun handleOutput(line: String) {
        val l = line.lowercase()
        when {
            l.contains("endpoint") && l.contains("found") -> {
                VpnState.setDetail("Endpoint found")
            }
            l.contains("connected") && l.contains("warp") -> {
                VpnState.setDetail("WARP connected")
            }
            l.contains("scan") && l.contains("start") -> {
                VpnState.setDetail("Scanning endpoints...")
            }
            l.contains("error") || l.contains("fatal") -> {
                logErr("Aether error: ${line.take(200)}")
            }
        }
    }

    private fun establishVpn(store: Store) {
        try {
            log("establishVpn: creating TUN interface...")
            val fd = tun ?: establishTun(store).also { tun = it }
            log("establishVpn: TUN fd=${fd.fd}")

            log("establishVpn: starting XrayCore bridge to SOCKS=$SOCKS_PORT...")
            val xrayConfig = buildXrayBridgeConfig()
            com.iranunlocked.vpn.core.XrayCore.start(this, xrayConfig, fd.fd)
            log("establishVpn: XrayCore started, isRunning=${com.iranunlocked.vpn.core.XrayCore.isRunning}")

            val modeLabel = when (store.aetherMode) {
                "gool" -> "Gool"
                "wg" -> "WireGuard"
                "mim" -> "MiM"
                else -> "MASQUE"
            }
            VpnState.socksPort = SOCKS_PORT
            VpnState.coreTag = "aether-out"
            VpnState.set(VpnState.Status.CONNECTED, "Aether")
            VpnState.setDetail(modeLabel)
            goForeground("Aether · $modeLabel", connected = true)
            log("✅ VPN established (Aether $modeLabel, SOCKS=$SOCKS_HOST:$SOCKS_PORT)")
        } catch (e: Throwable) {
            logErr("❌ VPN establish failed: ${e.javaClass.simpleName}: ${e.message}")
            Log.e(TAG, "VPN establish failed", e)
            VpnState.set(VpnState.Status.STOPPED, "Aether", e.message ?: "VPN failed")
            stopTunnel()
        }
    }

    private fun establishTun(store: Store): ParcelFileDescriptor {
        val builder = Builder()
            .setSession("Aether")
            .setMtu(1500)
            .addAddress("10.10.14.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        Tunnel.applyPerApp(builder, this)
        builder.setConfigureIntent(
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        )
        return builder.establish() ?: throw IllegalStateException(getString(R.string.vpn_permission_missing))
    }

    private fun buildXrayBridgeConfig(): String {
        return """
        {
          "log": {"loglevel": "warning"},
          "stats": {},
          "policy": {"system": {"statsOutboundUplink": true, "statsOutboundDownlink": true}},
          "dns": {
            "hosts": {"localhost": "127.0.0.1"},
            "servers": ["localhost"],
            "queryStrategy": "UseIPv4",
            "disableFallback": true
          },
          "inbounds": [{
            "tag": "tun-in",
            "protocol": "tun",
            "settings": {"name": "xray0", "MTU": 1500, "userLevel": 8},
            "sniffing": {"enabled": true, "destOverride": ["http","tls"], "routeOnly": true}
          }],
          "outbounds": [{
            "tag": "aether-out",
            "protocol": "socks",
            "settings": {
              "address": "$SOCKS_HOST",
              "port": $SOCKS_PORT
            }
          },{
            "tag": "direct",
            "protocol": "freedom",
            "settings": {"domainStrategy": "UseIPv4"}
          },{
            "tag": "dns-out",
            "protocol": "dns"
          }],
          "routing": {
            "domainStrategy": "AsIs",
            "rules": [
              {"type": "field", "ip": ["geoip:private"], "outboundTag": "direct"},
              {"type": "field", "port": "53", "network": "udp", "outboundTag": "aether-out"},
              {"type": "field", "port": "0-65535", "outboundTag": "aether-out"}
            ]
          }
        }
        """.trimIndent()
    }

    private fun stopTunnel(stopStartId: Int = -1) {
        stopping = true
        VpnState.set(VpnState.Status.STOPPED)
        VpnState.socksPort = 0
        val capturedId = if (stopStartId > 0) stopStartId else latestStartId
        // Kill aether process IMMEDIATELY on the calling thread (main thread).
        // This is critical because the worker thread is blocked in readLine() inside
        // startTunnel() — so worker.execute{} would never run until the process dies.
        // Killing the process unblocks readLine() → the worker becomes free.
        try { com.iranunlocked.vpn.core.XrayCore.stop() } catch (_: Exception) {}
        if (tunnelStarted.getAndSet(false)) {
            try {
                aetherProcess?.destroyForcibly()
                // Don't waitFor here — we're on main thread; just let it die
            } catch (_: Exception) {}
            aetherProcess = null
        }
        // Now schedule port/tun cleanup on the worker (which will be free once readLine unblocks)
        worker.execute {
            killPort(SOCKS_PORT)
            closeTun()
            running = false
            main.post {
                stopForegroundCompat()
                stopSelf(capturedId)
            }
        }
    }

    /** Kill any process still bound to the given port */
    private fun killPort(port: Int) {
        try {
            val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", "fuser ${port}/tcp 2>/dev/null"))
            val pids = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
            if (pids.isNotEmpty()) {
                log("Killing leftover processes on port $port: $pids")
                Runtime.getRuntime().exec(arrayOf("sh", "-c", "kill -9 $pids")).waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
                Thread.sleep(500) // give OS time to release
            }
        } catch (_: Exception) {}
    }

    /** Check if a TCP port is still in use */
    private fun isPortInUse(port: Int): Boolean {
        return try {
            java.net.ServerSocket(port).use { false }
        } catch (_: Exception) { true }
    }

    private fun closeTun() {
        try { tun?.close() } catch (_: Exception) {}
        tun = null
    }

    override fun onRevoke() { stopTunnel() }

    override fun onDestroy() {
        stopping = true
        try { com.iranunlocked.vpn.core.XrayCore.stop() } catch (_: Exception) {}
        if (tunnelStarted.getAndSet(false)) {
            try {
                aetherProcess?.destroyForcibly()
                aetherProcess?.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
            } catch (_: Exception) {}
            aetherProcess = null
        }
        killPort(SOCKS_PORT)
        closeTun()
        worker.shutdown()
        running = false
        if (VpnState.status != VpnState.Status.STOPPED) VpnState.set(VpnState.Status.STOPPED)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- notification

    private fun goForeground(name: String, connected: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AetherVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL)
        else Notification.Builder(this)
        val n = b.setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(getString(if (connected) R.string.connected else R.string.connecting))
            .setContentText(name)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.disconnect), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
    }

    // ---------------------------------------------------------------- in-app logging

    private fun log(msg: String) {
        Log.i(TAG, msg)
        com.iranunlocked.vpn.ui.LogActivity.appendTo(com.iranunlocked.vpn.ui.LogActivity.AETHER, msg)
    }

    private fun logErr(msg: String) {
        Log.e(TAG, msg)
        com.iranunlocked.vpn.ui.LogActivity.appendErrorTo(com.iranunlocked.vpn.ui.LogActivity.AETHER, msg)
    }

    companion object {
        private const val TAG = "AetherVpnService"
        private const val CHANNEL = "vpn"
        private const val NOTIF_ID = 1
        private const val SOCKS_HOST = "127.0.0.1"
        private const val SOCKS_PORT = 1819
        @Volatile var running = false
        const val ACTION_START = "com.iranunlocked.vpn.AETHER_START"
        const val ACTION_STOP = "com.iranunlocked.vpn.AETHER_STOP"
    }
}
