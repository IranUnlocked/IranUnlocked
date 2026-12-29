package com.iranunlocked.vpn.data

import android.os.Build
import com.iranunlocked.vpn.BuildConfig
import org.json.JSONObject

/**
 * Checks GitHub Releases for a newer build and finds the APK link for this phone's CPU.
 * Tags can be "v<versionName>" (e.g. "v2026.12.29-b05") or "build-<versionCode>".
 * We compare versionCode from the APK metadata when available, falling back to
 * extracting the build number from the tag/name.
 */
object Updater {

    private const val API = "https://api.github.com/repos/IranUnlocked/IranUnlocked/releases/latest"

    class Release(val code: Int, val name: String, val notes: String, val apkUrl: String, val size: Long)

    /** Newer release or null. Network call — run off the main thread. */
    fun check(): Release? {
        val json = JSONObject(SubscriptionUpdater.fetch(API))
        val tag = json.optString("tag_name")
        val name = json.optString("name")

        // Try multiple ways to extract a comparable version code:
        // 1) "build-<number>" tag
        // 2) build number from versionName pattern like "2026.12.29-b05" in tag or name
        val code = tag.substringAfter("build-", "").toIntOrNull()
            ?: extractBuildNumber(tag)
            ?: extractBuildNumber(name)
            ?: return null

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

    /**
     * Extracts build number from strings like "v2026.12.29-b05" or "2026.12.16-b03".
     * The "b<number>" part corresponds to github.run_number which is used as versionCode.
     */
    private fun extractBuildNumber(s: String): Int? {
        val m = Regex("""-b(\d+)""").find(s) ?: return null
        return m.groupValues[1].toIntOrNull()
    }
}
