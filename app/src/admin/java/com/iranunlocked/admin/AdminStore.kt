package com.iranunlocked.admin

import android.content.Context
import com.iranunlocked.vpn.core.Crypt
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Encrypted on-device storage for the admin's private key and GitHub token. Never leaves the device. */
object AdminStore {
    private fun f(ctx: Context, n: String) = File(ctx.filesDir, n)

    fun privateKey(ctx: Context): String = Crypt.readText(f(ctx, "admin_pk.enc")) ?: ""
    fun setPrivateKey(ctx: Context, v: String) = Crypt.writeText(f(ctx, "admin_pk.enc"), v.trim())

    fun token(ctx: Context): String = Crypt.readText(f(ctx, "admin_gh.enc")) ?: ""
    fun setToken(ctx: Context, v: String) = Crypt.writeText(f(ctx, "admin_gh.enc"), v.trim())

    fun workerUrl(ctx: Context): String = Crypt.readText(f(ctx, "admin_worker.enc")) ?: ""
    fun setWorkerUrl(ctx: Context, v: String) = Crypt.writeText(f(ctx, "admin_worker.enc"), v.trim())

    fun webhookSecret(ctx: Context): String = Crypt.readText(f(ctx, "admin_wh.enc")) ?: ""
    fun setWebhookSecret(ctx: Context, v: String) = Crypt.writeText(f(ctx, "admin_wh.enc"), v.trim())

    fun adminSecret(ctx: Context): String = Crypt.readText(f(ctx, "admin_secret.enc")) ?: ""
    fun setAdminSecret(ctx: Context, v: String) = Crypt.writeText(f(ctx, "admin_secret.enc"), v.trim())

    /** Open an admin API connection with the secret sent via header instead of URL query. */
    fun adminConn(ctx: Context, endpoint: String): HttpURLConnection {
        val base = workerUrl(ctx).trimEnd('/')
        val secret = adminSecret(ctx).ifEmpty { webhookSecret(ctx) }
        val conn = URL("$base/$endpoint").openConnection() as HttpURLConnection
        conn.setRequestProperty("X-Admin-Secret", secret)
        return conn
    }

    /** App lock PIN — empty means disabled */
    fun appPin(ctx: Context): String = Crypt.readText(f(ctx, "admin_pin.enc")) ?: ""
    fun setAppPin(ctx: Context, v: String) {
        if (v.isEmpty()) f(ctx, "admin_pin.enc").delete()
        else Crypt.writeText(f(ctx, "admin_pin.enc"), v.trim())
    }

    /** AmirWeb AW_READER key (base64url) — empty means use built-in default */
    fun ambReaderKey(ctx: Context): String = Crypt.readText(f(ctx, "admin_amb_reader.enc")) ?: ""
    fun setAmbReaderKey(ctx: Context, v: String) = Crypt.writeText(f(ctx, "admin_amb_reader.enc"), v.trim())

    /** AmirWeb publisher public key JWK JSON — empty means use built-in default */
    fun ambPublisherKey(ctx: Context): String = Crypt.readText(f(ctx, "admin_amb_pub.enc")) ?: ""
    fun setAmbPublisherKey(ctx: Context, v: String) = Crypt.writeText(f(ctx, "admin_amb_pub.enc"), v.trim())

    /** AmirWeb .amb password — empty means no password */
    fun ambPassword(ctx: Context): String = Crypt.readText(f(ctx, "admin_amb_pass.enc")) ?: ""
    fun setAmbPassword(ctx: Context, v: String) = Crypt.writeText(f(ctx, "admin_amb_pass.enc"), v.trim())
}

/** Repos and paths the admin app edits. */
object AdminConfig {
    const val APP_REPO = "IranUnlocked/IranUnlocked"
    const val SUB_REPO = "IranUnlocked/Sub"
    const val BRANCH = "main"

    const val FREE_SUBS = "free-subs.txt"
    const val NOTICE = "notice.txt"
    const val MIN_VERSION = "min-version.txt"
    const val OVPN_INDEX = "ovpn/index.txt"
    const val OVPN_DIR = "ovpn/"
    const val BUILD_WORKFLOW = "build.yml"
    const val ADMIN_WORKFLOW = "admin.yml"
    const val TG_PROXIES = "telegram-proxies.txt"
    const val DOWNLOADS_INDEX = "downloads/index.json"
    const val DOWNLOADS_DIR = "downloads/"
}
