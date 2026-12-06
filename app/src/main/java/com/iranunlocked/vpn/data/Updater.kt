package com.iranunlocked.vpn.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.iranunlocked.vpn.BuildConfig
import com.iranunlocked.vpn.service.VpnState
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

/**
 * Checks GitHub Releases for a newer build, downloads the APK for this phone's CPU and
 * hands it to the system installer (PackageInstaller, no file sharing needed).
 * Releases are tagged "build-<versionCode>" by the CI workflow.
 */
object Updater {

    private const val API = "https://api.github.com/repos/IranUnlocked/IranUnlocked/releases/latest"

    class Release(val code: Int, val name: String, val notes: String, val apkUrl: String, val size: Long)

    /** Newer release or null. Network call — run off the main thread. */
    fun check(): Release? {
        val json = JSONObject(SubscriptionUpdater.fetch(API))
        val code = json.optString("tag_name").substringAfter("build-", "").toIntOrNull() ?: return null
        if (code <= BuildConfig.VERSION_CODE) return null
        val assets = json.optJSONArray("assets") ?: return null
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: ""
        var url = ""
        var size = 0L
        var fallback: Pair<String, Long>? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val n = a.optString("name")
            if (n == "IranUnlocked-$abi.apk") { url = a.optString("browser_download_url"); size = a.optLong("size") }
            if (n == "IranUnlocked-universal.apk") fallback = a.optString("browser_download_url") to a.optLong("size")
        }
        if (url.isEmpty()) fallback?.let { url = it.first; size = it.second }
        if (url.isEmpty()) return null
        return Release(code, json.optString("name"), json.optString("body"), url, size)
    }

    /** Downloads [r] into the cache, reporting progress 0..1. Uses the tunnel when connected. */
    fun download(ctx: Context, r: Release, progress: (Float) -> Unit): File {
        val out = File(ctx.cacheDir, "update.apk")
        val routes = if (VpnState.running) {
            listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 10808)), Proxy.NO_PROXY)
        } else listOf(Proxy.NO_PROXY)
        var last: Exception? = null
        for (proxy in routes) {
            try {
                var link = r.apkUrl
                var conn: HttpURLConnection
                var hops = 0
                while (true) { // follow redirects manually (github -> objects.githubusercontent.com)
                    conn = URL(link).openConnection(proxy) as HttpURLConnection
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = 15000
                    conn.readTimeout = 30000
                    conn.setRequestProperty("User-Agent", "IranUnlocked-updater")
                    val code = conn.responseCode
                    if (code in 300..399 && hops++ < 5) {
                        link = conn.getHeaderField("Location") ?: break
                        conn.disconnect()
                        continue
                    }
                    if (code !in 200..299) throw RuntimeException("HTTP $code")
                    break
                }
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: r.size
                conn.inputStream.use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            done += n
                            if (total > 0) progress((done.toFloat() / total).coerceAtMost(1f))
                        }
                    }
                }
                conn.disconnect()
                return out
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: RuntimeException("download failed")
    }

    /** Streams the APK into a PackageInstaller session; Android then shows its own install dialog. */
    fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java), flags or PendingIntent.FLAG_UPDATE_CURRENT)
            session.commit(pi.intentSender)
        }
    }

    /** Receives installer status; when the system needs the user's confirmation, shows its dialog. */
    class InstallReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { context.startActivity(confirm) } catch (_: Exception) { }
            } else if (status != PackageInstaller.STATUS_SUCCESS) {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "error $status"
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
}
