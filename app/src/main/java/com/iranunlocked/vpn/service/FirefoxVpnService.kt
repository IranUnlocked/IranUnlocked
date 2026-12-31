package com.iranunlocked.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.ui.MainActivity
import java.util.concurrent.atomic.AtomicBoolean
import com.iranunlocked.vpn.ui.LocaleHelper

/**
 * VPN service that wraps the Firefox VPN Go core (core.aar from Arman VPN project).
 *
 * The Go core (mobile.Mobile) connects to Mozilla's Guardian VPN infrastructure
 * via Firefox Accounts (FxA). It runs a local SOCKS5 proxy. We route device traffic
 * through hev-socks5-tunnel (Tun2Socks) → Go core SOCKS5 proxy → Mozilla/Fastly CDN.
 *
 * Features:
 *   • Multiple Firefox account switching (auto failover)
 *   • TLS ClientHello fragmentation for censorship evasion
 *   • uTLS Firefox fingerprint mimicry
 *   • HTTP/1.1, HTTP/2, HTTP/3 (QUIC) tunnel protocols
 *   • WARP fallback when Mozilla is blocked
 *   • Relay server support (Cloudflare Worker)
 *   • Upstream proxy support
 *   • Per-app routing with geosite/geoip rules
 */
class FirefoxVpnService : VpnService() {

    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var stopping = false
    private val coreStarted = AtomicBoolean(false)
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.iranunlocked.vpn.ui.LocaleHelper.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        Tunnel.firefoxRunning = true
        Tunnel.lastCtx = this
        VpnState.initContext(this)
        com.iranunlocked.vpn.ui.LogActivity.initContext(this)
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
        running = true
        Tunnel.firefoxRunning = true
        val store = Store.get(this)
        goForeground("Firefox VPN", connected = false)
        VpnState.set(VpnState.Status.CONNECTING, "Firefox")
        stopping = false

        worker.execute {
            try {
                // 0. Set timezone for the Go core
                try {
                    val tz = java.util.TimeZone.getDefault()
                    mobile.Mobile.setTimeZone(tz.id, (tz.getOffset(System.currentTimeMillis()) / 1000).toInt())
                } catch (e: Exception) {
                    log("Failed to set timezone: ${e.message}")
                }

                // 1. Set WARP engine path (Aether binary for fallback)
                try {
                    val aetherBinary = java.io.File(applicationInfo.nativeLibraryDir, "libaether.so")
                    if (aetherBinary.exists()) {
                        mobile.Mobile.setWarpEngine(aetherBinary.absolutePath)
                        log("WARP engine set: ${aetherBinary.absolutePath}")
                    }
                } catch (e: Exception) {
                    log("WARP engine not available: ${e.message}")
                }

                // 2. Check if core is already running
                if (mobile.Mobile.running()) {
                    log("Core already running, stopping first...")
                    mobile.Mobile.stop()
                    Thread.sleep(1000)
                }

                // 3. Prepare data directory
                val dataDir = java.io.File(filesDir, "firefox-data").apply { mkdirs() }
                log("Data dir: ${dataDir.absolutePath}")

                // 4. Apply Firefox settings before starting
                applyFirefoxSettings(store, dataDir)

                // 4.5 Verify accounts exist before starting
                val accs = store.firefoxAccounts()
                if (accs.isEmpty()) {
                    // Also check if accounts.json was written directly by login activity
                    val accFile = java.io.File(dataDir, "accounts.json")
                    val hasFileAccounts = accFile.exists() && accFile.length() > 10
                    if (!hasFileAccounts) {
                        throw IllegalStateException(LocaleHelper.loc("No accounts added — sign in first", "هیچ اکانتی اضافه نشده — ابتدا وارد شوید"))
                    }
                    log("No Store accounts but accounts.json exists (${accFile.length()} bytes)")
                } else {
                    log("${accs.size} account(s) ready")
                }

                // 5. Start the Go core daemon
                val shouldConnect = true // Start connected
                log("Starting Firefox core (on=$shouldConnect)...")
                mobile.Mobile.start(dataDir.absolutePath, shouldConnect)
                coreStarted.set(true)
                log("Core started, running=${mobile.Mobile.running()}")

                // Connect (like reference app's turnOn)
                mobile.Mobile.connect()

                // 6. Wait for connection and set up VPN
                waitForConnectionAndSetupVpn(store)

                // 7. Register network change callback
                registerNetworkCallback()

                // 8. Monitor core status
                monitorCore(store)

            } catch (e: Throwable) {
                if (!stopping) {
                    val errMsg = "${e.javaClass.name}: ${e.message}"
                    Log.e(TAG, "Firefox start failed: $errMsg", e)
                    logErr("Start failed: $errMsg")
                    coreStarted.set(false)
                    VpnState.set(VpnState.Status.STOPPED, "Firefox", e.message?.take(100) ?: e.javaClass.simpleName)
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }
    }

    /**
     * Apply Firefox-specific settings to the Go core's config before starting.
     * Settings are written to JSON files in the data directory that the core reads.
     */
    private fun applyFirefoxSettings(store: Store, dataDir: java.io.File) {
        // The Go core reads its config from files in the data directory.
        // We write the user's preferences there before starting.
        try {
            val config = org.json.JSONObject().apply {
                // Connection protocol
                put("protocol", store.firefoxProtocol)
                put("ipVersion", store.firefoxIpVersion)
                put("mtu", store.firefoxMtu)

                // Local proxy
                put("localProxyEnabled", store.firefoxLocalProxy)
                put("localProxyPort", store.firefoxLocalProxyPort)
                put("localProxyListen", store.firefoxLocalProxyListen)

                // DNS
                put("dnsMode", store.firefoxDnsMode)
                put("dnsCustom", store.firefoxDnsCustom)
                put("dnsFallbackSystem", store.firefoxDnsFallback)

                // WARP fallback
                put("warpMode", store.firefoxWarpMode)

                // Relay server
                put("sharedRelay", store.firefoxSharedRelay)
                put("personalRelay", store.firefoxPersonalRelay)

                // TLS fragmentation
                put("tlsFragMode", store.firefoxTlsFragMode)
                put("tlsFragSize", store.firefoxTlsFragSize)

                // Upstream proxy
                put("upstreamProxyEnabled", store.firefoxUpstreamProxy)
                put("upstreamProxyAddress", store.firefoxUpstreamAddress)
                put("upstreamProxyPort", store.firefoxUpstreamPort)
                put("upstreamProxyUser", store.firefoxUpstreamUser)
                put("upstreamProxyPass", store.firefoxUpstreamPass)

                // Routing
                put("routingCountry", store.firefoxRoutingCountry)
                put("directLocal", store.firefoxDirectLocal)
                put("blockAds", store.firefoxBlockAds)
            }

            java.io.File(dataDir, "app-config.json").writeText(config.toString(2))
            log("Firefox config written")
        } catch (e: Exception) {
            log("Failed to write config: ${e.message}")
        }

        // Restore Go core's own accounts.json from backup ONLY if the original
        // is missing or empty. Go core persists its own accounts.json with real
        // OAuth tokens — we must NOT overwrite it with a potentially stale backup.
        val accFile = java.io.File(dataDir, "accounts.json")
        val backupFile = java.io.File(filesDir, "firefox_accounts_core.json")
        log("accounts.json exists=${accFile.exists()}, size=${if (accFile.exists()) accFile.length() else 0}")
        log("backup exists=${backupFile.exists()}, size=${if (backupFile.exists()) backupFile.length() else 0}")
        if ((!accFile.exists() || accFile.length() <= 10) && backupFile.exists() && backupFile.length() > 10) {
            backupFile.copyTo(accFile, overwrite = true)
            log("Restored accounts.json from backup (original missing/empty)")
        } else if (accFile.exists() && accFile.length() > 10) {
            log("accounts.json already exists with data — not overwriting with backup")
        }
        if (accFile.exists()) {
            log("accounts.json size: ${accFile.length()} bytes")
        }
        val accounts = store.firefoxAccounts()
        log("Store has ${accounts.size} Firefox accounts (local reference only)")
    }

    /**
     * Wait for the Go core to establish connection and set up TUN interface.
     */
    private fun waitForConnectionAndSetupVpn(store: Store) {
        val timeout = 120_000L // 2 minutes
        val start = System.currentTimeMillis()

        while (!stopping && System.currentTimeMillis() - start < timeout) {
            try {
                if (mobile.Mobile.connectPending()) {
                    VpnState.setDetail("Connecting...")
                    Thread.sleep(500)
                    continue
                }
            } catch (e: Exception) {
                log("connectPending error: ${e.message}")
            }

            try {
                if (mobile.Mobile.running() && mobile.Mobile.isOn()) {
                    // Core reports ready — set up VPN with Go core's own YAML config
                    establishVpn(store)
                    return
                }
            } catch (e: Exception) {
                log("Status check error: ${e.message}")
            }

            try {
                val lastErr = mobile.Mobile.lastError()
                if (lastErr.isNotEmpty()) {
                    log("Core error: $lastErr")
                    VpnState.setDetail(lastErr.take(50))
                }
            } catch (_: Exception) {}

            Thread.sleep(1000)
        }

        if (!stopping) {
            val lastErr = try { mobile.Mobile.lastError() } catch (_: Exception) { "" }
            throw IllegalStateException("Connection timeout: ${lastErr.ifEmpty { "no response from core" }}")
        }
    }

    private fun establishVpn(store: Store) {
        try {
            log("Setting up VPN TUN interface...")

            val mtu = mobile.Mobile.tunMTU().takeIf { it > 0 } ?: 1500

            // Open the Go core's TUN listener (SOCKS5 proxy with auth)
            // TunConfig writes the hev-socks5-tunnel YAML and returns its file path.
            // We use hev-socks5-tunnel (native C) for TUN→SOCKS5 bridging.
            // But we still call TunConfig to open the listener in the core.
            val tunConfigPath = try {
                mobile.Mobile.tunConfig(mtu)
            } catch (e: Exception) {
                log("TunConfig failed (expected if core uses proxyAddress): ${e.message}")
                ""
            }
            log("TUN config path: $tunConfigPath")
            // Log Go core YAML summary (auth present?)
            if (tunConfigPath.isNotEmpty()) {
                try {
                    val yaml = java.io.File(tunConfigPath).readText()
                    val hasAuth = yaml.contains("username:") && yaml.contains("password:")
                    val portMatch = Regex("""port:\s*(\d+)""").find(yaml)?.groupValues?.get(1)
                    log("Go core YAML: port=$portMatch, hasAuth=$hasAuth")
                } catch (_: Exception) {}
            }

            // Get proxy address from Go core
            val coreProxy = try { mobile.Mobile.proxyAddress() } catch (_: Exception) { "" }
            log("Core proxy address: $coreProxy")

            // proxyAddress (10810) = no-auth proxy for IP check / API use
            // YAML port (dynamic) = auth-required proxy for tun2socks tunneling
            // tun2socks uses YAML config directly; socksPort uses proxyAddress for IP check
            val ipCheckPort: Int
            if (coreProxy.isNotEmpty() && coreProxy.contains(":")) {
                val parts = coreProxy.split(":")
                ipCheckPort = parts.last().toIntOrNull() ?: DEFAULT_PROXY_PORT
            } else {
                ipCheckPort = DEFAULT_PROXY_PORT
            }
            log("IP check port (proxyAddress): $ipCheckPort")

            // Build TUN interface
            val builder = Builder()
                .setSession("Firefox VPN")
                .setMtu(mtu)
                .addAddress("172.19.0.1", 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("172.19.0.2")
                .addAddress("fdfe:dcba:9876::1", 126)
                .addRoute("::", 0)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
            Tunnel.applyPerApp(builder, this)
            builder.setConfigureIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )

            tun = builder.establish() ?: throw IllegalStateException(getString(R.string.vpn_permission_missing))
            log("TUN interface established, fd=${tun!!.fd}")

            // Start tun2socks bridge: TUN → SOCKS5 → Go core
            // Uses hev-socks5-tunnel (native C) instead of XrayCore (libv2ray)
            // to avoid dual Go runtime conflict with Firefox's Go core.
            // Use Go core's own YAML config (includes SOCKS5 auth) instead of writing our own
            val t2sConfig = if (tunConfigPath.isNotEmpty() && java.io.File(tunConfigPath).exists()) {
                log("Using Go core's YAML config (with auth): $tunConfigPath")
                tunConfigPath
            } else {
                log("Go core YAML not available, writing own config (no auth)")
                com.iranunlocked.vpn.core.Tun2Socks.writeConfig(cacheDir, "127.0.0.1", ipCheckPort, mtu)
            }
            com.iranunlocked.vpn.core.Tun2Socks.start(t2sConfig, tun!!.fd)
            log("Tun2Socks bridge started, isRunning=${com.iranunlocked.vpn.core.Tun2Socks.isRunning}")

            // Update state
            val country = try { mobile.Mobile.exitCountry() } catch (_: Exception) { "" }
            val countryLabel = if (country.isNotEmpty()) " · $country" else ""
            // Set socksPort to proxyAddress port (no auth) for IP-check
            VpnState.socksPort = ipCheckPort
            log("VpnState.socksPort set to $ipCheckPort (proxyAddress, no auth)")

            // Set TUN interface name for accurate traffic stats (avoid Go core overhead)
            val tunIfName = findTunInterface()
            VpnState.tunInterface = tunIfName
            log("TUN interface for traffic: $tunIfName")

            VpnState.set(VpnState.Status.CONNECTED, "Firefox")
            startTrafficReporter()
            VpnState.setDetail("Connected$countryLabel")
            goForeground("Firefox VPN$countryLabel", connected = true)
            log("✅ VPN established (Firefox VPN$countryLabel)")

            // Backup Go core's accounts.json so it survives app restarts
            try {
                val accFile = java.io.File(java.io.File(filesDir, "firefox-data"), "accounts.json")
                if (accFile.exists() && accFile.length() > 10) {
                    val backupFile = java.io.File(filesDir, "firefox_accounts_core.json")
                    accFile.copyTo(backupFile, overwrite = true)
                    log("Backed up accounts.json after connect (${accFile.length()} bytes)")
                }
            } catch (e: Exception) {
                log("accounts.json backup failed: ${e.message}")
            }

        } catch (e: Throwable) {
            logErr("❌ VPN establish failed: ${e.javaClass.simpleName}: ${e.message}")
            Log.e(TAG, "VPN establish failed", e)
            VpnState.set(VpnState.Status.STOPPED, "Firefox", e.message ?: "VPN failed")
            stopTunnel()
        }
    }

    /**
     * Parse SOCKS5 host/port from hev-socks5-tunnel YAML config.
     * Format: socks5:\n  address: 'HOST'\n  port: PORT
     */
    data class Socks5Config(val host: String, val port: Int, val username: String?, val password: String?)

    private fun parseSocks5FromYaml(configPath: String): Socks5Config {
        try {
            val content = java.io.File(configPath).readText()
            var host = "127.0.0.1"
            var port = DEFAULT_PROXY_PORT
            var username: String? = null
            var password: String? = null
            var inSocks5 = false
            for (line in content.lines()) {
                val trimmed = line.trim()
                if (!line.startsWith(" ") && !line.startsWith("\t") && trimmed.endsWith(":")) {
                    inSocks5 = trimmed == "socks5:"
                }
                if (inSocks5) {
                    if (trimmed.startsWith("address:")) {
                        host = trimmed.substringAfter("address:").trim().removeSurrounding("'").removeSurrounding("\"")
                    } else if (trimmed.startsWith("port:")) {
                        port = trimmed.substringAfter("port:").trim().toIntOrNull() ?: DEFAULT_PROXY_PORT
                    } else if (trimmed.startsWith("username:")) {
                        username = trimmed.substringAfter("username:").trim().removeSurrounding("'").removeSurrounding("\"")
                    } else if (trimmed.startsWith("password:")) {
                        password = trimmed.substringAfter("password:").trim().removeSurrounding("'").removeSurrounding("\"")
                    }
                }
            }
            return Socks5Config(host, port, username, password)
        } catch (e: Exception) {
            log("Failed to parse YAML config: ${e.message}")
            return Socks5Config("127.0.0.1", DEFAULT_PROXY_PORT, null, null)
        }
    }

    private val reporterId = java.util.concurrent.atomic.AtomicInteger()

    /** Sends tun2socks byte counters to the main process every second while the screen is on. */
    private fun startTrafficReporter() {
        val id = reporterId.incrementAndGet()
        val power = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        Thread({
            while (reporterId.get() == id && VpnState.status == VpnState.Status.CONNECTED) {
                if (power.isInteractive) {
                    com.iranunlocked.vpn.core.Tun2Socks.getStats()?.let { VpnState.reportTraffic(it.rxBytes, it.txBytes) }
                }
                try { Thread.sleep(1000) } catch (_: InterruptedException) { return@Thread }
            }
        }, "fx-traffic").apply { isDaemon = true }.start()
    }

    /** Find the TUN network interface name (e.g. "tun0") for traffic stats. */
    private fun findTunInterface(): String? {
        try {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return null
            for (ni in interfaces) {
                if (ni.name.startsWith("tun")) return ni.name
            }
        } catch (_: Exception) {}
        return null
    }

    /**
     * Monitor Go core status and handle disconnects.
     */
    private fun monitorCore(store: Store) {
        while (!stopping) {
            Thread.sleep(3000)

            if (!mobile.Mobile.running()) {
                if (!stopping) {
                    val err = mobile.Mobile.lastError()
                    logErr("Core stopped unexpectedly: $err")
                    VpnState.set(VpnState.Status.STOPPED, "Firefox", err.take(100))
                    main.post { stopTunnel() }
                }
                return
            }

            // Update speed info
            try {
                val speed = mobile.Mobile.speed()
                if (speed.isNotEmpty()) {
                    VpnState.setDetail(speed)
                }
            } catch (_: Exception) {}

            // Update country
            try {
                val country = mobile.Mobile.exitCountry()
                if (country.isNotEmpty()) {
                    goForeground("Firefox VPN · $country", connected = true)
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Register network change callback to notify the Go core.
     */
    private fun registerNetworkCallback() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    try { mobile.Mobile.networkChanged(true) } catch (_: Exception) {}
                    log("Network available, notified core")
                }
                override fun onLost(network: Network) {
                    try { mobile.Mobile.networkChanged(false) } catch (_: Exception) {}
                    log("Network lost, notified core")
                }
            }
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, cb)
            networkCallback = cb
            log("Network callback registered")
        } catch (e: Exception) {
            log("Failed to register network callback: ${e.message}")
        }
    }

    private fun unregisterNetworkCallback() {
        networkCallback?.let {
            try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(it)
            } catch (_: Exception) {}
            networkCallback = null
        }
    }

    private fun stopTunnel(stopStartId: Int = -1) {
        log("stopTunnel called, stopping=$stopping, coreStarted=${coreStarted.get()}")
        stopping = true
        running = false
        Tunnel.firefoxRunning = false
        VpnState.socksPort = 0
        VpnState.tunInterface = null
        VpnState.set(VpnState.Status.STOPPED)
        val capturedId = if (stopStartId > 0) stopStartId else latestStartId

        // Stop core — run in background to avoid blocking main thread
        val wasCoreStarted = coreStarted.getAndSet(false)
        try { com.iranunlocked.vpn.core.Tun2Socks.stop() } catch (e: Exception) {
            log("Tun2Socks.stop error: ${e.message}")
        }
        log("Tun2Socks stopped")
        if (wasCoreStarted) {
            try {
                log("Stopping Go core (stopTun, setOn(false), stop)...")
                mobile.Mobile.stopTun()
                mobile.Mobile.setOn(false)
                mobile.Mobile.stop()
                log("Go core stopped")
            } catch (e: Exception) {
                log("Go core stop error: ${e.message}")
            }
        }

        unregisterNetworkCallback()

        worker.execute {
            closeTun()
            main.post {
                stopForegroundCompat()
                stopSelf(capturedId)
            }
        }
    }

    private fun closeTun() {
        try { tun?.close() } catch (_: Exception) {}
        tun = null
    }

    override fun onRevoke() { stopTunnel() }

    override fun onDestroy() {
        stopping = true
        running = false
        Tunnel.firefoxRunning = false
        try { com.iranunlocked.vpn.core.Tun2Socks.stop() } catch (_: Exception) {}
        if (coreStarted.getAndSet(false)) {
            try {
                mobile.Mobile.stopTun()
                mobile.Mobile.setOn(false)
                mobile.Mobile.stop()
            } catch (_: Exception) {}
        }
        unregisterNetworkCallback()
        closeTun()
        worker.shutdown()
        VpnState.socksPort = 0
        VpnState.tunInterface = null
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
            this, 1, Intent(this, FirefoxVpnService::class.java).setAction(ACTION_STOP),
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

    // ---------------------------------------------------------------- logging

    private fun log(msg: String) {
        Log.i(TAG, msg)
        com.iranunlocked.vpn.ui.LogActivity.appendTo(LOG_TAB, msg)
    }

    private fun logErr(msg: String) {
        Log.e(TAG, msg)
        com.iranunlocked.vpn.ui.LogActivity.appendErrorTo(LOG_TAB, msg)
    }

    companion object {
        init {
            // Load the Firefox Go core native library (renamed from libgojni.so
            // to libgocore.so to avoid clash with libv2ray.aar's Go runtime)
            try { System.loadLibrary("gocore") } catch (_: UnsatisfiedLinkError) {}
        }
        private const val TAG = "FirefoxVpnService"
        private const val CHANNEL = "vpn"
        private const val NOTIF_ID = 1
        private const val DEFAULT_PROXY_PORT = 10810
        const val LOG_TAB = "firefox"
        @Volatile var running = false
        const val ACTION_START = "com.iranunlocked.vpn.FIREFOX_START"
        const val ACTION_STOP = "com.iranunlocked.vpn.FIREFOX_STOP"
    }
}
