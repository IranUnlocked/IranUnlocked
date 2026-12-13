package com.iranunlocked.admin

import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Minimal GitHub REST client. All calls are blocking — run them on a background thread.
 * Auth is a personal access token with Contents (write) and Actions (write) on the repos.
 */
class AdminGit(private val token: String) {

    class GitException(msg: String) : Exception(msg)

    data class FileData(val text: String, val sha: String)

    /** GET a file's text + sha, or null if it doesn't exist. */
    fun getFile(repo: String, path: String): FileData? {
        val (code, body) = req("GET", contentsUrl(repo, path), null)
        if (code == 404) return null
        if (code !in 200..299) throw GitException("GET $path → $code")
        val o = JSONObject(body)
        val content = o.optString("content").replace("\\s".toRegex(), "")
        val text = String(Base64.decode(content, Base64.DEFAULT))
        return FileData(text, o.getString("sha"))
    }

    /** Create or update a file. Pass the current sha to update; null to create. */
    fun putFile(repo: String, path: String, text: String, sha: String?, message: String) {
        val body = JSONObject()
            .put("message", message)
            .put("content", Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP))
            .put("branch", AdminConfig.BRANCH)
        if (sha != null) body.put("sha", sha)
        val (code, resp) = req("PUT", contentsUrl(repo, path), body.toString())
        if (code !in 200..299) throw GitException("PUT $path → $code ${shortErr(resp)}")
    }

    fun deleteFile(repo: String, path: String, sha: String, message: String) {
        val body = JSONObject().put("message", message).put("sha", sha).put("branch", AdminConfig.BRANCH)
        val (code, resp) = req("DELETE", contentsUrl(repo, path), body.toString())
        if (code !in 200..299) throw GitException("DELETE $path → $code ${shortErr(resp)}")
    }

    /** Trigger a workflow_dispatch run (builds a release). */
    fun dispatchWorkflow(repo: String, workflow: String, ref: String) {
        val url = "https://api.github.com/repos/$repo/actions/workflows/$workflow/dispatches"
        val (code, resp) = req("POST", url, JSONObject().put("ref", ref).toString())
        if (code !in 200..299) throw GitException("dispatch → $code ${shortErr(resp)}")
    }

    data class RunInfo(val number: Int, val url: String)

    /** The latest successful run of a workflow: its run number and the page URL (for downloading artifacts). */
    fun latestRun(repo: String, workflow: String): RunInfo? {
        val url = "https://api.github.com/repos/$repo/actions/workflows/$workflow/runs?status=success&per_page=1"
        val (code, body) = req("GET", url, null)
        if (code !in 200..299) return null
        val runs = JSONObject(body).optJSONArray("workflow_runs") ?: return null
        if (runs.length() == 0) return null
        val r = runs.getJSONObject(0)
        return RunInfo(r.getInt("run_number"), r.getString("html_url"))
    }

    /** Total download count across all assets of the latest release. */
    fun releaseDownloads(repo: String): Int {
        val url = "https://api.github.com/repos/$repo/releases?per_page=5"
        val (code, body) = req("GET", url, null)
        if (code !in 200..299) return 0
        val arr = org.json.JSONArray(body)
        var total = 0
        for (i in 0 until arr.length()) {
            val assets = arr.getJSONObject(i).optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                total += assets.getJSONObject(j).optInt("download_count", 0)
            }
        }
        return total
    }

    // ------------------------------------------------------------ http

    private fun contentsUrl(repo: String, path: String): String {
        val enc = path.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        return "https://api.github.com/repos/$repo/contents/$enc"
    }

    private fun req(method: String, url: String, body: String?): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            c.setRequestProperty("User-Agent", "IranUnlocked-Admin")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            c.disconnect()
        }
    }

    private fun shortErr(resp: String): String =
        try { JSONObject(resp).optString("message").take(120) } catch (_: Exception) { resp.take(120) }
}
