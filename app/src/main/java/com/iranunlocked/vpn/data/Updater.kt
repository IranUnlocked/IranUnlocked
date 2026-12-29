package com.iranunlocked.vpn.data

import android.os.Build
import com.iranunlocked.vpn.BuildConfig
import org.json.JSONObject

/**
 * Checks GitHub Releases for a newer build and finds the APK link for this phone's CPU.
 *
 * Version comparison uses versionName strings (e.g. "2026.12.29-b01") which sort
 * lexicographically in chronological order. The tag may have a "v" prefix or be
 * the legacy "build-<run_number>" format.
 */
object Updater {

    private const val API = "https://api.github.com/repos/IranUnlocked/IranUnlocked/releases/latest"

    class Release(val code: Int, val name: String, val notes: String, val apkUrl: String, val size: Long)

    /** Newer release or null. Network call — run off the main thread. */
    fun check(): Release? {
        val json = JSONObject(SubscriptionUpdater.fetch(API))
        val tag = json.optString("tag_name")
        val releaseName = json.optString("name")

        // Current installed versionName, e.g. "2026.12.29-b01"
        val currentVersion = BuildConfig.VERSION_NAME

        // Extract comparable version from tag/name:
        // - "v2026.12.26-b01" → "2026.12.26-b01"
        // - "build-120" → use run_number comparison (legacy)
        // - "IranUnlocked v2026.12.26-b01" → "2026.12.26-b01"
        val remoteVersion = extractVersion(tag) ?: extractVersion(releaseName)

        // Legacy "build-<number>" tag: compare against VERSION_CODE
        val legacyCode = tag.substringAfter("build-", "").toIntOrNull()

        val isNewer = when {
            remoteVersion != null && currentVersion.isNotEmpty() ->
                remoteVersion > currentVersion
            legacyCode != null ->
                legacyCode > BuildConfig.VERSION_CODE
            else -> false
        }

        if (!isNewer) return null

        // Use legacy code if available, otherwise derive a code from versionName
        val code = legacyCode ?: (remoteVersion?.hashCode()?.and(0x7FFFFFFF) ?: 0)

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
     * Extracts a comparable version string like "2026.12.26-b01" from various formats:
     * - "v2026.12.26-b01" → "2026.12.26-b01"
     * - "2026.12.26-b01" → "2026.12.26-b01"
     * - "IranUnlocked v2026.12.26-b01" → "2026.12.26-b01"
     */
    private fun extractVersion(s: String): String? {
        val m = Regex("""(\d{4}\.\d{2}\.\d{2}-b\d+)""").find(s) ?: return null
        return m.groupValues[1]
    }
}
