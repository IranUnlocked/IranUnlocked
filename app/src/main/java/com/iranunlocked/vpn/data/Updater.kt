package com.iranunlocked.vpn.data

import android.os.Build
import com.iranunlocked.vpn.BuildConfig
import org.json.JSONObject

/**
 * Checks GitHub Releases for a newer build and finds the APK link for this phone's CPU.
 * The download itself happens in the browser: the app never installs packages.
 * Releases are tagged "v2026.12.16-b01" by the CI workflow.
 */
object Updater {

    private const val API = "https://api.github.com/repos/IranUnlocked/IranUnlocked/releases/latest"

    class Release(val code: Int, val name: String, val notes: String, val apkUrl: String, val size: Long)

    /** Newer release or null. Network call — run off the main thread. */
    fun check(): Release? {
        val json = JSONObject(SubscriptionUpdater.fetch(API))
        // tag format: "v2026.12.16-b01"
        val tagName = json.optString("tag_name").removePrefix("v")
        if (tagName.isEmpty()) return null
        val currentVersion = BuildConfig.VERSION_NAME
        // Same version → no update
        if (tagName == currentVersion) return null
        // Compare lexicographically: "2026.12.16-b02" > "2026.12.15-b01"
        if (tagName <= currentVersion) return null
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
        return Release(BuildConfig.VERSION_CODE + 1, json.optString("name"), json.optString("body"), url, size)
    }

}
