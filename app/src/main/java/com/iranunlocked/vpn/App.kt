package com.iranunlocked.vpn

import android.app.Application
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.data.Subscription
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import com.iranunlocked.vpn.ui.LocaleHelper

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
        addDefaultSubscription()
        cleanupRemovedSubs()
        com.iranunlocked.vpn.service.NoticeCheckJob.schedule(this)
    }

    /** Removes subscriptions that were dropped from the app (e.g. the unsupported WARP sub). */
    private fun cleanupRemovedSubs() {
        val store = Store.get(this)
        val subs = store.subscriptions()
        val gone = subs.filter { it.url in REMOVED_SUBS }
        if (gone.isEmpty()) return
        val ids = gone.map { it.id }.toSet()
        store.saveSubscriptions(subs.filter { it.id !in ids })
        store.saveProfiles(store.profiles().filter { it.subscriptionId !in ids })
    }

    /** Saves the stack trace of any crash so it can be shown (and copied) on the next launch. */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                File(filesDir, CRASH_FILE).writeText(
                    "version: ${BuildConfig.VERSION_NAME}\nandroid: ${android.os.Build.VERSION.SDK_INT} " +
                        "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\nthread: ${thread.name}\n\n$sw"
                )
            } catch (_: Throwable) { }
            previous?.uncaughtException(thread, e)
        }
    }

    private fun addDefaultSubscription() {
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val store = Store.get(this)
        for ((flag, name, url) in listOf(
            Triple("default_sub_added", "IranUnlocked", DEFAULT_SUB),
            Triple("default_ovpn_sub_added", "IranUnlocked OpenVPN", DEFAULT_OVPN_SUB),
        )) {
            if (prefs.getBoolean(flag, false)) continue
            val subs = store.subscriptions()
            if (subs.none { it.url == url }) {
                subs.add(Subscription(name = name, url = url))
                store.saveSubscriptions(subs)
            }
            prefs.edit().putBoolean(flag, true).apply()
        }
    }

    companion object {
        const val CRASH_FILE = "last_crash.txt"
        const val DEFAULT_SUB = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/Sub-IranUnlocked.txt"
        const val DEFAULT_OVPN_SUB = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/ovpn/index.txt"
        val DEFAULT_SUBS = setOf(DEFAULT_SUB, DEFAULT_OVPN_SUB)

        /** Remote, editable list of free subscriptions; read by the app so changes need no update. */
        const val FREE_SUBS_URL = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/free-subs.txt"

        /** Remote, editable list of Telegram (MTProto) proxies / proxy-list URLs. */
        const val TG_PROXY_URL = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/telegram-proxies.txt"

        // Floating in-app message, editable from the admin app (empty = no message).
        const val NOTICE_URL = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/notice.txt"

        // Minimum required versionCode; the app forces an update when older. Empty/0 = no force.
        const val MIN_VERSION_URL = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/min-version.txt"

        /** Worker URL for the new activation system (fetched from Sub repo). */
        const val WORKER_URL_FILE = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/worker-url.txt"

        /** Built-in fallback used until the remote list is fetched. */
        val FREE_SUBS: List<Pair<String, String>> = listOf(
            "VPN-cat" to "https://raw.githubusercontent.com/ShadowException/VPN/refs/heads/main/configs/VPN-cat",
            LocaleHelper.loc("Petrinia", "پترنیها") to "https://raw.githubusercontent.com/patterniha/Free-Configs/main/configs.txt",
            "AzadNet" to "https://raw.githubusercontent.com/AzadNetCH/Clash/main/AzadNet.txt",
            "hamedp71" to "https://zaya.link/hamedp71",
            "Lantern" to "https://lantern.darkpx.workers.dev/sub",
            LocaleHelper.loc("Mahsa", "مهسا") to "https://raw.githubusercontent.com/hiddify/hiddify-app/refs/heads/main/test.configs/mahsa",
            LocaleHelper.loc("Anonymous", "انانیموس") to "https://raw.githubusercontent.com/4n0nymou3/multi-proxy-config-fetcher/refs/heads/main/configs/proxy_configs.txt",
        )

        /** Parses the free-subs list format: "name|url" per line, # comments ignored. */
        fun parseFreeSubs(text: String): List<Pair<String, String>> {
            val out = ArrayList<Pair<String, String>>()
            for (raw in text.lines()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val i = line.indexOf('|')
                if (i <= 0) continue
                val name = line.substring(0, i).trim()
                val url = line.substring(i + 1).trim()
                if (url.startsWith("http")) out.add(name to url)
            }
            return out
        }

        /** The free-subs list to show: the fetched remote list if available, else the built-in one. */
        fun freeSubsList(ctx: android.content.Context): List<Pair<String, String>> {
            val cached = Store.get(ctx).freeSubsRaw
            if (cached.isNotBlank()) parseFreeSubs(cached).let { if (it.isNotEmpty()) return it }
            return FREE_SUBS
        }

        /** Subscriptions hidden from the editable list (defaults + whichever free subs are current). */
        fun hiddenSubs(ctx: android.content.Context): Set<String> =
            DEFAULT_SUBS + freeSubsList(ctx).map { it.second }

        /** Subscriptions removed from the app; cleaned up on startup if a user had them. */
        val REMOVED_SUBS: Set<String> = setOf(
            "https://raw.githubusercontent.com/hiddify/hiddify-app/refs/heads/main/test.configs/warp"
        )
    }
}
