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

    /** Real delay through the given server in ms, or -2 on failure. Safe to call from many threads. */
    fun measureDelay(ctx: Context, p: Profile, url: String): Long {
        init(ctx)
        return try {
            val d = Libv2ray.measureOutboundDelay(ConfigBuilder.buildForTest(p), url)
            if (d < 0) -2 else d
        } catch (e: Exception) {
            -2
        }
    }

    fun version(ctx: Context): String = try {
        init(ctx); Libv2ray.checkVersionX()
    } catch (e: Exception) {
        "?"
    }
}
