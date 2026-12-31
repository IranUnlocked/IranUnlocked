package com.iranunlocked.vpn.core

import android.content.Context
import android.util.Log
import com.iranunlocked.vpn.data.Profile
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.io.File

/** Thin wrapper around the Xray core shipped in libv2ray.aar (AndroidLibXrayLite). */
object XrayCore {
    private const val TAG = "XrayCore"

    @Volatile private var initialized = false
    private var controller: CoreController? = null

    @Synchronized
    fun init(ctx: Context) {
        if (initialized) return
        Seq.setContext(ctx.applicationContext)
        val assetDir = prepareGeoFiles(ctx)
        Libv2ray.initCoreEnv(assetDir.absolutePath, "")
        controller = Libv2ray.newCoreController(object : CoreCallbackHandler {
            override fun startup(): Long = 0
            override fun shutdown(): Long = 0
            override fun onEmitStatus(code: Long, msg: String?): Long {
                Log.i(TAG, "status $code: $msg")
                return 0
            }
        })
        initialized = true
    }

    /**
     * Xray opens geoip.dat / geosite.dat with os.Stat, so they must exist as real files.
     * Copies them out of the APK assets once per app version.
     */
    private fun prepareGeoFiles(ctx: Context): File {
        val dir = File(ctx.filesDir, "assets").apply { mkdirs() }
        val version = try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            pi.lastUpdateTime.toString()
        } catch (e: Exception) { "0" }
        val marker = File(dir, ".version")
        val upToDate = marker.exists() && marker.readText() == version
        for (name in listOf("geoip.dat", "geosite.dat")) {
            val target = File(dir, name)
            if (upToDate && target.exists() && target.length() > 0) continue
            try {
                val tmp = File(dir, "$name.tmp")
                ctx.assets.open(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
            } catch (e: Exception) {
                Log.e(TAG, "copy $name failed", e)
            }
        }
        marker.writeText(version)
        return dir
    }

    /** Starts Xray. [tunFd] is the VpnService descriptor (0 = proxy only). Throws on error. */
    @Synchronized
    fun start(ctx: Context, config: String, tunFd: Int) {
        init(ctx)
        val c = controller ?: throw IllegalStateException("core not initialized")
        if (c.isRunning) c.stopLoop()
        c.startLoop(config, tunFd)
    }

    @Synchronized
    fun stop() {
        try {
            controller?.let { if (it.isRunning) it.stopLoop() }
        } catch (e: Exception) {
            Log.w(TAG, "stop failed", e)
        }
    }

    val isRunning: Boolean get() = controller?.isRunning == true

    /**
     * Bytes (down, up) an outbound carried since the previous call; the core resets its counters on read.
     * The core answers "tag,direction,value;tag,direction,value;" and leaves out zero counters.
     */
    fun takeTraffic(tag: String): Pair<Long, Long>? = try {
        controller?.takeIf { it.isRunning }?.let { parseTraffic(it.queryAllOutboundTrafficStats(), tag) }
    } catch (_: Throwable) { null }

    internal fun parseTraffic(stats: String?, tag: String): Pair<Long, Long> {
        var down = 0L
        var up = 0L
        for (entry in stats.orEmpty().split(';')) {
            val f = entry.split(',')
            if (f.size != 3 || f[0] != tag) continue
            val v = f[2].toLongOrNull() ?: continue
            if (f[1] == "downlink") down += v else if (f[1] == "uplink") up += v
        }
        return down to up
    }

    /** Real delay through the given server in ms, or -2 on failure. Safe to call from many threads. */
    fun measureDelay(ctx: Context, p: Profile, url: String): Long {
        init(ctx)
        return try {
            val d = Libv2ray.measureOutboundDelay(ConfigBuilder.buildForTest(p), url, 10L)
            if (d < 0) -2 else d
        } catch (e: Exception) {
            -2
        }
    }

    /**
     * Real exit country of a server: runs a short-lived core with a local SOCKS port and asks
     * Cloudflare's trace endpoint (by IP, so no DNS is needed) which country the request came from.
     */
    fun probeCountry(ctx: Context, p: Profile): String? {
        init(ctx)
        val port = try { java.net.ServerSocket(0).use { it.localPort } } catch (e: Exception) { return null }
        val ctl = Libv2ray.newCoreController(object : CoreCallbackHandler {
            override fun startup(): Long = 0
            override fun shutdown(): Long = 0
            override fun onEmitStatus(code: Long, msg: String?): Long = 0
        })
        try {
            // StartLoop sets a process-wide env var for the tun fd; never overlap with the VPN start
            synchronized(this) { ctl.startLoop(ConfigBuilder.buildProbe(p, port), 0) }
            val proxy = java.net.Proxy(java.net.Proxy.Type.SOCKS, java.net.InetSocketAddress("127.0.0.1", port))
            for (url in listOf("https://1.1.1.1/cdn-cgi/trace", "https://1.0.0.1/cdn-cgi/trace")) {
                try {
                    val conn = java.net.URL(url).openConnection(proxy) as java.net.HttpURLConnection
                    conn.connectTimeout = 8000
                    conn.readTimeout = 8000
                    try {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        val loc = body.lines().firstOrNull { it.startsWith("loc=") }?.substringAfter('=')?.trim()
                        if (loc != null && loc.length == 2 && loc != "XX") return loc.uppercase()
                    } finally {
                        conn.disconnect()
                    }
                } catch (_: Exception) { }
            }
            return null
        } catch (e: Exception) {
            return null
        } finally {
            try { ctl.stopLoop() } catch (_: Exception) { }
        }
    }

    fun version(ctx: Context): String = try {
        init(ctx); Libv2ray.checkVersionX()
    } catch (e: Exception) {
        "?"
    }
}
