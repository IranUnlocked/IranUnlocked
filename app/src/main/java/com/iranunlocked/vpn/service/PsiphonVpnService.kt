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
import org.json.JSONObject
import psi.PsiphonProvider
import psi.Psi
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * VPN service that runs a Psiphon tunnel.
 *
 * Psiphon creates a local SOCKS5 proxy; we route all device traffic through
 * a TUN interface using tun2socks (bundled inside libv2ray / XrayCore).
 * Flow: TUN fd → Xray (dokodemo-door → socks outbound → 127.0.0.1:psiphonPort) → Psiphon tunnel → internet.
 */
class PsiphonVpnService : VpnService(), PsiphonProvider {

    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var stopping = false
    @Volatile private var localSocksPort = 0
    @Volatile private var localHttpPort = 0
    private val tunnelStarted = AtomicBoolean(false)
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.iranunlocked.vpn.ui.LocaleHelper.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTunnel()
                return START_NOT_STICKY
            }
            else -> startTunnel()
        }
        return START_STICKY
    }

    // ---------------------------------------------------------------- tunnel lifecycle

    private fun startTunnel() {
        val store = Store.get(this)
        goForeground("Psiphon", connected = false)
        VpnState.set(VpnState.Status.CONNECTING, "Psiphon")
        stopping = false

        worker.execute {
            try {
                // 1. Build Psiphon config
                val config = buildPsiphonConfig(store)

                // 2. Load Psiphon native library (renamed from libgojni.so to avoid V2Ray clash)
                try {
                    System.loadLibrary("psiphon")
                    log("Loaded libpsiphon.so")
                } catch (e: UnsatisfiedLinkError) {
                    log("libpsiphon.so load note: ${e.message}")
                }

                // 3. Start Psiphon tunnel (runs local SOCKS + HTTP proxy)
                log("Config: $config")
                log("Calling Psi.start()...")
                Psi.start(config, "", "", this, false, false, false)
                tunnelStarted.set(true)
                log("Psiphon tunnel starting, waiting for notices...")

            } catch (e: Throwable) {
                val errMsg = "${e.javaClass.name}: ${e.message}"
                Log.e(TAG, "Psiphon start failed: $errMsg", e)
                logErr("Start failed: $errMsg")
                tunnelStarted.set(false)
                VpnState.set(VpnState.Status.STOPPED, "Psiphon", e.message?.take(100) ?: e.javaClass.simpleName)
                stopForegroundCompat()
                stopSelf()
            }
        }
    }

    private fun buildPsiphonConfig(store: Store): String {
        val config = JSONObject()

        // Psiphon needs a propagation channel ID and sponsor ID
        // Using embedded config for open-source Psiphon network
        config.put("PropagationChannelId", "24BCA4EE20BEB92C")
        config.put("SponsorId", "721AE60D76700F5A")

        // Data root for Psiphon datastore/logs
        val dataDir = File(filesDir, "psiphon_data").apply { mkdirs() }
        config.put("DataRootDirectory", dataDir.absolutePath)

        // Local proxy ports (0 = auto-assign)
        config.put("LocalSocksProxyPort", 0)
        config.put("LocalHttpProxyPort", 0)

        // Use VPN/tunnel mode
        config.put("UseIndistinguishableTLS", true)

        // CDN Fronting settings from user preferences
        val protocol = store.psiphonProtocol
        when (protocol) {
            "direct" -> {
                config.put("DisableHTTPTransforms", true)
            }
            "cdn_fronting" -> {
                config.put("TunnelProtocol", "FRONTED-MEEK-HTTP-OSSH")
            }
            // "auto" and "conduit" use defaults
        }

        // Beast mode: try all protocols
        if (store.psiphonBeastMode) {
            config.put("LimitTunnelProtocols", JSONObject.NULL)
        }

        // CDN edge IPs
        val edgeIps = store.psiphonCdnEdgeIps.trim()
        if (edgeIps.isNotEmpty()) {
            val ips = edgeIps.split(Regex("[,\\s\\n]+")).filter { it.isNotBlank() }
            if (ips.isNotEmpty()) {
                config.put("UpstreamProxyUrl", "") // ensure no upstream proxy conflicts
            }
        }

        // Egress region (country selection)
        val region = store.psiphonRegion.trim().uppercase()
        if (region.isNotEmpty()) {
            config.put("EgressRegion", region)
        }

        // Network sharing (expose proxy on LAN)
        if (store.psiphonNetworkShare) {
            config.put("ListenInterface", "any")
        }

        // Connection timeout
        config.put("EstablishTunnelTimeoutSeconds", 60)
        config.put("ConnectionWorkerPoolSize", 10)

        // Disable feedback to avoid unnecessary traffic
        config.put("EmitDiagnosticNotices", true)

        return config.toString()
    }

    /**
     * Once Psiphon is connected and we have SOCKS port, establish TUN and route
     * traffic through Xray → Psiphon SOCKS proxy.
     */
    private fun establishVpn() {
        if (localSocksPort <= 0) return
        try {
            val store = Store.get(this)
            val fd = tun ?: establishTun(store).also { tun = it }

            // Build a minimal Xray config that routes TUN traffic → Psiphon SOCKS proxy
            val xrayConfig = buildXrayBridgeConfig(localSocksPort, localHttpPort)
            com.iranunlocked.vpn.core.XrayCore.start(this, xrayConfig, fd.fd)

            VpnState.set(VpnState.Status.CONNECTED, "Psiphon")
            goForeground("Psiphon", connected = true)
            Log.i(TAG, "Psiphon VPN established (SOCKS=$localSocksPort, HTTP=$localHttpPort)")
        } catch (e: Throwable) {
            Log.e(TAG, "VPN establish failed", e)
            VpnState.set(VpnState.Status.STOPPED, "Psiphon", e.message ?: "VPN failed")
            stopTunnel()
        }
    }

    private fun establishTun(store: Store): ParcelFileDescriptor {
        val builder = Builder()
            .setSession("Psiphon")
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

    /**
     * Builds a minimal Xray JSON config that:
     * - Accepts all traffic from TUN via dokodemo-door
     * - Forwards it to Psiphon's local SOCKS5 proxy
     */
    private fun buildXrayBridgeConfig(socksPort: Int, httpPort: Int): String {
        return """
        {
          "log": {"loglevel": "warning"},
          "inbounds": [{
            "tag": "tun-in",
            "port": 12345,
            "protocol": "dokodemo-door",
            "settings": {"network": "tcp,udp", "followRedirect": true},
            "sniffing": {"enabled": true, "destOverride": ["http","tls"]}
          }],
          "outbounds": [{
            "tag": "psiphon-out",
            "protocol": "socks",
            "settings": {
              "servers": [{"address": "127.0.0.1", "port": $socksPort}]
            }
          },{
            "tag": "direct",
            "protocol": "freedom"
          }],
          "routing": {
            "rules": [
              {"type": "field", "ip": ["geoip:private"], "outboundTag": "direct"},
              {"type": "field", "port": "0-65535", "outboundTag": "psiphon-out"}
            ]
          }
        }
        """.trimIndent()
    }

    private fun stopTunnel() {
        stopping = true
        VpnState.set(VpnState.Status.STOPPED)
        stopForegroundCompat()
        worker.execute {
            // Stop Xray bridge
            try { com.iranunlocked.vpn.core.XrayCore.stop() } catch (_: Exception) {}
            // Stop Psiphon
            if (tunnelStarted.getAndSet(false)) {
                try { Psi.stop() } catch (_: Exception) {}
            }
            closeTun()
            VpnState.set(VpnState.Status.STOPPED)
            main.post { stopForegroundCompat(); stopSelf() }
        }
    }

    private fun closeTun() {
        try { tun?.close() } catch (_: Exception) {}
        tun = null
    }

    override fun onRevoke() { stopTunnel() }

    override fun onDestroy() {
        stopping = true
        worker.execute {
            try { com.iranunlocked.vpn.core.XrayCore.stop() } catch (_: Exception) {}
            if (tunnelStarted.getAndSet(false)) {
                try { Psi.stop() } catch (_: Exception) {}
            }
            closeTun()
        }
        worker.shutdown()
        running = false
        if (VpnState.status != VpnState.Status.STOPPED) VpnState.set(VpnState.Status.STOPPED)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- PsiphonProvider callbacks

    override fun notice(noticeJSON: String?) {
        if (noticeJSON == null) return
        try {
            val notice = JSONObject(noticeJSON)
            val type = notice.optString("noticeType", "")
            val data = notice.optJSONObject("data")
            log("Notice: $type ${data?.toString()?.take(200) ?: ""}")

            when (type) {
                "ListeningSocksProxyPort" -> {
                    localSocksPort = data?.optInt("port", 0) ?: 0
                    log("SOCKS port: $localSocksPort")
                }
                "ListeningHttpProxyPort" -> {
                    localHttpPort = data?.optInt("port", 0) ?: 0
                    log("HTTP port: $localHttpPort")
                }
                "Tunnels" -> {
                    val count = data?.optInt("count", 0) ?: 0
                    log("Tunnels: $count")
                    if (count > 0 && !stopping) {
                        log("✅ Tunnel established!")
                        worker.execute { establishVpn() }
                    }
                }
                "Exiting" -> {
                    logErr("Psiphon exiting unexpectedly")
                    if (!stopping) main.post { stopTunnel() }
                }
                "Alert" -> {
                    val msg = data?.optString("message", "") ?: ""
                    logErr("Alert: $msg")
                }
            }
        } catch (e: Exception) {
            logErr("notice parse: ${e.message}")
        }
    }

    override fun hasNetworkConnectivity(): Long = 1  // 1 = has connectivity

    override fun bindToDevice(fileDescriptor: Long): String {
        val ok = protect(fileDescriptor.toInt())
        return if (ok) "" else "protect failed"
    }

    override fun iPv6Synthesize(ipv4Addr: String?): String = ""
    override fun hasIPv6Route(): Long = 0  // 0 = no IPv6 route
    override fun getDNSServersAsString(): String = "1.1.1.1,8.8.8.8"
    override fun getNetworkID(): String = ""
    override fun onAccessToken(token: String?) {}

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
            this, 1, Intent(this, PsiphonVpnService::class.java).setAction(ACTION_STOP),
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
        com.iranunlocked.vpn.ui.LogActivity.append("[PSI] $msg")
    }

    private fun logErr(msg: String) {
        Log.e(TAG, msg)
        com.iranunlocked.vpn.ui.LogActivity.appendError("[PSI] $msg")
    }

    companion object {
        private const val TAG = "PsiphonVpnService"
        private const val CHANNEL = "vpn"
        private const val NOTIF_ID = 1
        @Volatile var running = false
        const val ACTION_START = "com.iranunlocked.vpn.PSIPHON_START"
        const val ACTION_STOP = "com.iranunlocked.vpn.PSIPHON_STOP"
    }
}
