package com.iranunlocked.vpn

import android.app.Application
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.data.Subscription
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
        addDefaultSubscription()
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
        if (prefs.getBoolean("default_sub_added", false)) return
        val store = Store.get(this)
        val subs = store.subscriptions()
        if (subs.none { it.url == DEFAULT_SUB }) {
            subs.add(0, Subscription(name = "IranUnlocked", url = DEFAULT_SUB))
            store.saveSubscriptions(subs)
        }
        prefs.edit().putBoolean("default_sub_added", true).apply()
    }

    companion object {
        const val CRASH_FILE = "last_crash.txt"
        const val DEFAULT_SUB = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/Sub-IranUnlocked.txt"
    }
}
