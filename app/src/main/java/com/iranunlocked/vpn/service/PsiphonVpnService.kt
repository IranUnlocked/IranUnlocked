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
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * VPN service that runs a Psiphon tunnel via subprocess.
 *
 * Instead of loading the Psiphon AAR (which embeds a second Go runtime
 * that crashes when coexisting with V2Ray's), we run the Psiphon
 * ConsoleClient as a standalone process.  It creates local SOCKS5/HTTP
 * proxies and emits JSON notices on stdout.  We route device traffic
 * through Xray → Psiphon SOCKS.
 */
class PsiphonVpnService : VpnService() {

    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var stopping = false
    @Volatile private var localSocksPort = 0
    @Volatile private var localHttpPort = 0
    @Volatile private var psiphonProcess: Process? = null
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
        goForeground("Psiphon", connected = false)
        VpnState.set(VpnState.Status.CONNECTING, "Psiphon")
        stopping = false

        worker.execute {
            try {
                // 0. Clean up any leftover Psiphon process from previous run
                if (psiphonProcess?.isAlive == true) {
                    log("Killing leftover Psiphon process...")
                    psiphonProcess?.destroyForcibly()
                    psiphonProcess?.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
                    psiphonProcess = null
                }
                try { com.iranunlocked.vpn.core.XrayCore.stop() } catch (_: Exception) {}
                if (localSocksPort > 0) killPort(localSocksPort)
                closeTun()

                // 1. Find the Psiphon CLI binary (bundled as libpsiphoncli.so)
                val cliBinary = findPsiphonBinary()
                if (cliBinary == null) {
                    logErr("Psiphon CLI binary not found")
                    VpnState.set(VpnState.Status.STOPPED, "Psiphon", "CLI binary missing")
                    stopForegroundCompat()
                    stopSelf()
                    return@execute
                }
                log("Found CLI: ${cliBinary.absolutePath}")

                // 2. Write config JSON to temp file
                val configJson = buildPsiphonConfig(store)
                log("Config: $configJson")
                val configFile = File(filesDir, "psiphon_config.json")
                configFile.writeText(configJson)

                // 3. Start ConsoleClient subprocess
                log("Starting Psiphon subprocess...")
                val pb = ProcessBuilder(cliBinary.absolutePath, "-config", configFile.absolutePath)
                    .redirectErrorStream(false)
                pb.environment()["HOME"] = filesDir.absolutePath
                val proc = pb.start()
                psiphonProcess = proc
                tunnelStarted.set(true)

                // 4. ConsoleClient sends JSON notices on STDERR
                // Read stdout in background (usually empty)
                Thread({
                    try {
                        BufferedReader(InputStreamReader(proc.inputStream)).use { r ->
                            var l: String?
                            while (r.readLine().also { l = it } != null) {
                                log("stdout: ${l?.take(200)}")
                            }
                        }
                    } catch (_: Exception) {}
                }, "psiphon-stdout").start()

                // Read stderr for JSON notices (main loop)
                val reader = BufferedReader(InputStreamReader(proc.errorStream))
                while (!stopping) {
                    val line = reader.readLine() ?: break
                    handleNotice(line)
                }

                // Process exited
                val exit = try { proc.waitFor() } catch (_: Exception) { -1 }
                log("Psiphon process exited with code $exit")
                if (!stopping) {
                    logErr("Psiphon exited unexpectedly (code $exit)")
                    main.post { stopTunnel() }
                }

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

    /**
     * Find the Psiphon ConsoleClient binary bundled as a native lib.
     * Android extracts it to applicationInfo.nativeLibraryDir.
     */
    private fun findPsiphonBinary(): File? {
        val nativeDir = applicationInfo.nativeLibraryDir
        val binary = File(nativeDir, "libpsiphoncli.so")
        if (binary.exists() && binary.canExecute()) return binary

        // Also check if it needs +x
        if (binary.exists()) {
            binary.setExecutable(true)
            if (binary.canExecute()) return binary
        }

        // Fallback: check in app files
        val fallback = File(filesDir, "psiphon-cli")
        if (fallback.exists() && fallback.canExecute()) return fallback

        log("Binary not at $binary")
        return null
    }

    /**
     * Parse a JSON notice line from Psiphon ConsoleClient stdout.
     * ConsoleClient outputs one JSON object per line.
     */
    private fun handleNotice(line: String) {
        try {
            val notice = JSONObject(line)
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
                "ConnectingServer" -> {
                    val region = data?.optString("region", "") ?: ""
                    val protocol = data?.optString("protocol", "") ?: ""
                    val detail = if (region.isNotEmpty()) "$protocol · $region" else protocol
                    if (detail.isNotEmpty()) VpnState.setDetail(detail)
                }
                "ActiveTunnel" -> {
                    val region = data?.optString("serverRegion", "") ?: ""
                    val protocol = data?.optString("protocol", "") ?: ""
                    val detail = buildString {
                        if (protocol.isNotEmpty()) append(protocol)
                        if (region.isNotEmpty()) { if (isNotEmpty()) append(" · "); append(region.uppercase()) }
                    }
                    if (detail.isNotEmpty()) VpnState.setDetail(detail)
                }
                "Tunnels" -> {
                    val count = data?.optInt("count", 0) ?: 0
                    log("Tunnels: $count")
                    if (count > 0 && !stopping) {
                        log("✅ Tunnel established!")
                        // Run on a NEW thread — worker is busy reading stderr
                        Thread({ establishVpn() }, "psiphon-vpn").start()
                    }
                }
                "Exiting" -> {
                    logErr("Psiphon exiting")
                    if (!stopping) main.post { stopTunnel() }
                }
                "Alert" -> {
                    val msg = data?.optString("message", "") ?: ""
                    logErr("Alert: $msg")
                }
            }
        } catch (_: Exception) {
            // Not JSON — raw log line
            if (line.isNotBlank()) log("raw: ${line.take(200)}")
        }
    }

    private fun buildPsiphonConfig(store: Store): String {
        val config = JSONObject()

        config.put("PropagationChannelId", "FFFFFFFFFFFFFFFF")
        config.put("SponsorId", "FFFFFFFFFFFFFFFF")

        // Remote server list — allows ConsoleClient to fetch server entries
        config.put("RemoteServerListUrl", "https://s3.amazonaws.com//psiphon/web/mjr4-p23r-puwl/server_list_compressed")
        config.put("RemoteServerListDownloadFilename", "remote_server_list")
        config.put("RemoteServerListSignaturePublicKey",
            "MIICIDANBgkqhkiG9w0BAQEFAAOCAg0AMIICCAKCAgEAt7Ls+/39r+T6zNW7GiVpJfzq" +
            "/xvL9SBH5rIFnk0RXYEYavax3WS6HOD35eTAqn8AniOwiH+DOkvgSKF2caqk/y1dfq47" +
            "Pdymtwzp9ikpB1C5OfAysXzBiwVJlCdajBKvBZDerV1cMvRzCKvKwRmvDmHgphQQ7WfXI" +
            "GbRbmmk6opMBh3roE42KcotLFtqp0RRwLtcBRNtCdsrVsjiI1Lqz/lH+T61sGjSjQ3CH" +
            "MuZYSQJZo/KrvzgQXpkaCTdbObxHqb6/+i1qaVOfEsvjoiyzTxJADvSytVtcTjijhPEV6" +
            "XskJVHE1Zgl+7rATr/pDQkw6DPCNBS1+Y6fy7GstZALQXwEDN/qhQI9kWkHijT8ns+i1" +
            "vGg00Mk/6J75arLhqcodWsdeG/M/moWgqQAnlZAGVtJI1OgeF5fsPpXu4kctOfuZlGjVZ" +
            "XQNW34aOzm8r8S0eVZitPlbhcPiR4gT/aSMz/wd8lZlzZYsje/Jr8u/YtlwjjreZrGRm" +
            "G8KMOzukV3lLmMppXFMvl4bxv6YFEmIuTsOhbLTwFgh7KYNjodLj/LsqRVfwz31PgWQFT" +
            "EPICV7GCvgVlPRxnofqKSjgTWI4mxDhBpVcATvaoBl1L/6WLbFvBsoAUBItWwctO2xalK" +
            "xF5szhGm8lccoc5MZr8kfE0uxMgsxz4er68iCID+rsCAQM="
        )

        val dataDir = File(filesDir, "psiphon_data").apply { mkdirs() }
        config.put("DataRootDirectory", dataDir.absolutePath)

        config.put("LocalSocksProxyPort", store.psiphonShareSocksPort)
        config.put("LocalHttpProxyPort", store.psiphonShareHttpPort)
        config.put("UseIndistinguishableTLS", true)
        config.put("DeviceRegion", "IR")

        // Disable tactics — server tactics override LimitTunnelProtocols with
        // initialLimitTunnelProtocols forcing in-proxy protocols which fail
        // ("missing public key") and waste connection time
        config.put("DisableTactics", true)

        // Limit to CDN fronting protocols — direct and in-proxy are blocked from Iran
        val protocol = store.psiphonProtocol
        when (protocol) {
            "direct" -> {
                config.put("DisableHTTPTransforms", true)
                config.put("LimitTunnelProtocols", JSONArray(listOf("SSH", "OSSH")))
            }
            else -> {
                // CDN fronting only (like shirokhorshid) — only way through Iran's censorship
                config.put("LimitTunnelProtocols", JSONArray(listOf(
                    "FRONTED-MEEK-CDN-OSSH",
                    "FRONTED-MEEK-CDN-HTTP-OSSH",
                    "FRONTED-MEEK-CDN-QUIC-OSSH"
                )))
            }
        }

        val region = store.psiphonRegion.trim().uppercase()
        if (region.isNotEmpty()) {
            config.put("EgressRegion", region)
        }

        if (store.psiphonNetworkShare) {
            config.put("ListenInterface", "any")
        }

        // Aggressive reconnection when restriction mode is on
        if (store.psiphonRestrictionMode) {
            config.put("EstablishTunnelTimeoutSeconds", 300)
            config.put("ConnectionWorkerPoolSize", 50)
            config.put("TunnelPoolSize", 3)
            config.put("FetchRemoteServerListRetryPeriodMilliseconds", 5_000)
            config.put("EstablishTunnelPausePeriodSeconds", 2)
            config.put("TransformHostNameProbability", 1.0)
            config.put("FragmentorProbability", 1.0)
            // Use cached Edge IPs/SNI as fallback
            if (store.psiphonCdnEdgeIps.isBlank() && store.cachedEdgeIps.isNotBlank()) {
                val age = System.currentTimeMillis() - store.scanCacheTime
                if (age < 24 * 3600_000L) {
                    store.psiphonCdnEdgeIps = store.cachedEdgeIps
                }
            }
            if (store.psiphonCdnSniHostnames.isBlank() && store.cachedSniList.isNotBlank()) {
                val age = System.currentTimeMillis() - store.scanCacheTime
                if (age < 24 * 3600_000L) {
                    store.psiphonCdnSniHostnames = store.cachedSniList
                }
            }
        } else {
            config.put("EstablishTunnelTimeoutSeconds", 120)
            config.put("ConnectionWorkerPoolSize", 20)
        }
        config.put("EmitDiagnosticNotices", true)

        // CDN fronting overrides for Iran — routes through Akamai/Fastly edges
        val customSni = store.psiphonCdnSniHostnames.trim()
        config.put("FrontedMeekDialOverrides", buildCdnFrontingOverrides(customSni))
        config.put("FrontedMeekDialOverridesProbability", 1.0)
        config.put("FrontedMeekCDNScanUseBuiltInSpec", true)

        // User-provided CDN edge IPs for scanning (from SNI scanner or manual)
        val customIps = store.psiphonCdnEdgeIps.trim()
        if (customIps.isNotEmpty()) {
            val scanSpec = JSONObject()
            val ipList = customIps.split(Regex("[\\s,;]+")).filter { it.isNotBlank() }
            scanSpec.put("IPCandidates", JSONArray(ipList))
            if (customSni.isNotEmpty()) {
                val sniList = customSni.split(Regex("[\\s,;]+")).filter { it.isNotBlank() }
                scanSpec.put("SNIServerNames", JSONArray(sniList))
            }
            config.put("FrontedMeekCDNScanSpec", scanSpec)
        }

        return config.toString()
    }

    /**
     * Build CDN fronting dial overrides for Iran.
     * Uses Fastly (pypi.org) and Akamai edge IPs to bypass censorship.
     * Requires shirokhorshid fork of psiphon-tunnel-core for SkipCertVerify.
     */
    private fun buildCdnFrontingOverrides(customSni: String = ""): JSONArray {
        val overrides = JSONArray()

        // Fastly CDN fronting via pypi.org
        val fastlyVerify = JSONArray(listOf(
            "www.python.org", "pypi.org", "fastly.com", "www.fastly.com",
            "developer.fastly.com", "githubassets.com", "github.com",
            "github.io", "githubusercontent.com"
        ))
        val fastlyALPN = JSONArray(listOf("h2", "http/1.1"))

        // Match Fastly by provider ID
        overrides.put(JSONObject().apply {
            put("OverrideID", "fastly-provider")
            put("MatchFrontingProviderIDRegexes", JSONArray(listOf("(?i)fastly")))
            put("DialAddresses", JSONArray(listOf("pypi.org")))
            put("SNIServerName", "pypi.org")
            put("VerifyServerNames", fastlyVerify)
            put("ALPNProtocols", fastlyALPN)
            put("TLSProfile", "Chrome-83")
        })
        // Match Fastly by dial address pattern
        overrides.put(JSONObject().apply {
            put("OverrideID", "fastly-address")
            put("MatchDialAddressRegexes", JSONArray(listOf("(?i)(fastly|pypi|python|github)")))
            put("DialAddresses", JSONArray(listOf("pypi.org")))
            put("SNIServerName", "pypi.org")
            put("VerifyServerNames", fastlyVerify)
            put("ALPNProtocols", fastlyALPN)
            put("TLSProfile", "Chrome-83")
        })

        // Akamai edge IPs with SkipCertVerify (requires shirokhorshid fork)
        val akamaiEdges = listOf(
            "23.215.0.206", "23.215.0.203",
            "23.212.250.91", "23.212.250.78",
            "23.12.147.13", "23.12.147.29",
            "23.73.207.8", "23.73.207.15",
            "92.123.102.43"
        )
        // Use custom SNI if provided, otherwise use IP as SNI
        val edgeSni = customSni.split(Regex("[\\s,;]+")).firstOrNull { it.isNotBlank() } ?: ""

        akamaiEdges.forEachIndexed { i, ip ->
            val sni = edgeSni.ifEmpty { ip }
            overrides.put(JSONObject().apply {
                put("OverrideID", "edge-${i + 1}")
                put("MatchDialAddressRegexes", JSONArray(listOf(".*")))
                put("DialAddresses", JSONArray(listOf(ip)))
                put("SNIServerName", sni)
                put("SkipCertVerify", true)
                put("ALPNProtocols", JSONArray(listOf("http/1.1")))
                put("TLSProfile", "Chrome-83")
            })
        }

        return overrides
    }

    private fun establishVpn() {
        if (localSocksPort <= 0) {
            logErr("establishVpn: no SOCKS port")
            return
        }
        try {
            log("establishVpn: creating TUN interface...")
            val store = Store.get(this)
            val fd = tun ?: establishTun(store).also { tun = it }
            log("establishVpn: TUN fd=${fd.fd}")

            log("establishVpn: starting XrayCore bridge to SOCKS=$localSocksPort...")
            val xrayConfig = buildXrayBridgeConfig(localSocksPort, localHttpPort)
            com.iranunlocked.vpn.core.XrayCore.start(this, xrayConfig, fd.fd)
            log("establishVpn: XrayCore started, isRunning=${com.iranunlocked.vpn.core.XrayCore.isRunning}")

            VpnState.socksPort = localSocksPort
            VpnState.coreTag = "psiphon-out"
            VpnState.set(VpnState.Status.CONNECTED, "Psiphon")
            goForeground("Psiphon", connected = true)
            log("✅ VPN established (SOCKS=$localSocksPort, HTTP=$localHttpPort)")
        } catch (e: Throwable) {
            logErr("❌ VPN establish failed: ${e.javaClass.simpleName}: ${e.message}")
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

    private fun buildXrayBridgeConfig(socksPort: Int, httpPort: Int): String {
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
            "tag": "psiphon-out",
            "protocol": "socks",
            "settings": {
              "address": "127.0.0.1",
              "port": $socksPort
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
              {"type": "field", "port": "53", "network": "udp", "outboundTag": "psiphon-out"},
              {"type": "field", "port": "0-65535", "outboundTag": "psiphon-out"}
            ]
          }
        }
        """.trimIndent()
    }

    private fun stopTunnel(stopStartId: Int = -1) {
        stopping = true
        VpnState.set(VpnState.Status.STOPPED)
        VpnState.socksPort = 0
        running = false          // before stopSelf so Tunnel.start() sees it immediately
        stopForegroundCompat()
        val capturedId = if (stopStartId > 0) stopStartId else latestStartId
        worker.execute {
            // Stop Xray bridge
            try { com.iranunlocked.vpn.core.XrayCore.stop() } catch (_: Exception) {}
            // Stop Psiphon subprocess forcibly
            if (tunnelStarted.getAndSet(false)) {
                try {
                    psiphonProcess?.destroyForcibly()
                    psiphonProcess?.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
                } catch (_: Exception) {}
                psiphonProcess = null
            }
            killPort(localSocksPort)
            closeTun()
            main.post { stopForegroundCompat(); stopSelf(capturedId) }
        }
    }

    /** Kill any process still bound to the given port */
    private fun killPort(port: Int) {
        if (port <= 0) return
        try {
            val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", "fuser ${port}/tcp 2>/dev/null"))
            val pids = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
            if (pids.isNotEmpty()) {
                log("Killing leftover processes on port $port: $pids")
                Runtime.getRuntime().exec(arrayOf("sh", "-c", "kill -9 $pids")).waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
                Thread.sleep(500)
            }
        } catch (_: Exception) {}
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
                try {
                    psiphonProcess?.destroyForcibly()
                    psiphonProcess?.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
                } catch (_: Exception) {}
                psiphonProcess = null
            }
            if (localSocksPort > 0) killPort(localSocksPort)
            closeTun()
        }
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
        com.iranunlocked.vpn.ui.LogActivity.appendTo(com.iranunlocked.vpn.ui.LogActivity.PSIPHON, msg)
    }

    private fun logErr(msg: String) {
        Log.e(TAG, msg)
        com.iranunlocked.vpn.ui.LogActivity.appendErrorTo(com.iranunlocked.vpn.ui.LogActivity.PSIPHON, msg)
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
