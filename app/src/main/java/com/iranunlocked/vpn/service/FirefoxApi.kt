package com.iranunlocked.vpn.service

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Client for the Firefox Go core's local Dashboard HTTP API.
 *
 * The Go core (mobile.Mobile) runs a localhost HTTP server.
 * DashboardAddress() returns its address (e.g. "127.0.0.1:12345").
 * A local-api.token file in the data directory authorizes requests.
 *
 * Key endpoints:
 *   GET  /api/status          → core status, accounts, connection
 *   GET  /api/accounts        → list accounts
 *   POST /api/signin          → start email/password sign-in
 *   POST /api/signin/browser  → submit browser session token
 *   GET  /api/signin/{id}     → poll sign-in status
 *   POST /api/signin/{id}     → answer sign-in challenge
 *   DELETE /api/signin/{id}   → cancel sign-in
 *   DELETE /api/accounts/{id} → remove account
 *   POST /api/accounts/{id}/enabled  → enable/disable
 *   POST /api/accounts/{id}/activate → switch to this account
 *   GET  /api/locations       → list server locations
 *   POST /api/location        → select server location
 *   GET  /api/settings        → get settings
 *   PUT  /api/settings        → update settings
 *   POST /api/locations/ping  → measure latencies
 */
object FirefoxApi {
    private const val TAG = "FirefoxApi"
    private var token: String = ""
    private var baseUrl: String = ""
    private var coreLoaded = false

    /** Ensure the Go core native library is loaded. */
    private fun ensureCore() {
        if (coreLoaded) return
        try {
            System.loadLibrary("gocore")
            coreLoaded = true
        } catch (_: UnsatisfiedLinkError) {
            Log.w(TAG, "gocore native library not available")
        }
    }

    /** Initialize with the data directory to read the local token. */
    fun init(dataDir: String) {
        try {
            val tokenFile = File(dataDir, "local-api.token")
            if (tokenFile.exists()) {
                token = tokenFile.readText().trim()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read local-api.token: ${e.message}")
        }
    }

    /**
     * Ensure the Go core is running (dashboard available).
     * Starts it in "no connect" mode if not already running.
     * Must be called from a background thread.
     */
    fun ensureCoreRunning(dataDir: String) {
        ensureCore()
        try {
            if (mobile.Mobile.running()) {
                // Core already running — just make sure we have the token and address
                if (token.isEmpty()) init(dataDir)
                if (baseUrl.isEmpty()) refreshBase()
                Log.i(TAG, "Go core already running, token=${token.isNotEmpty()}, base=$baseUrl")
                return
            }
            Log.i(TAG, "Starting Go core for sign-in (no tunnel)...")
            mobile.Mobile.start(dataDir, false) // start WITHOUT tunnel — just need dashboard for sign-in API
            // Re-read the token the core writes on start
            refreshToken(dataDir)
            // Wait for dashboard to be ready (up to 10 seconds)
            var dashReady = false
            for (i in 0..19) {
                val addr = try { mobile.Mobile.dashboardAddress() } catch (_: Exception) { "" }
                if (addr.isNotEmpty()) {
                    baseUrl = "http://$addr"
                    dashReady = true
                    Log.i(TAG, "Dashboard ready at $baseUrl after ${i * 500}ms")
                    break
                }
                Thread.sleep(500)
            }
            if (!dashReady) Log.w(TAG, "Dashboard not ready after 10s")
            // Re-read token (core may write it after dashboard starts)
            init(dataDir)
            Log.i(TAG, "Go core started, running=${mobile.Mobile.running()}, token=${token.isNotEmpty()}, base=$baseUrl")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start Go core: ${e.message}")
        }
    }

    /** Refresh base URL from the running Go core. */
    private fun refreshBase(): String {
        if (baseUrl.isNotEmpty()) return baseUrl
        ensureCore()
        try {
            val addr = mobile.Mobile.dashboardAddress()
            if (addr.isNotEmpty()) {
                baseUrl = "http://$addr"
            }
        } catch (e: Exception) {
            Log.w(TAG, "DashboardAddress failed: ${e.message}")
        }
        return baseUrl
    }

    /** Check if Go core API is reachable (dashboard running). */
    fun isAvailable(): Boolean {
        return try {
            val addr = mobile.Mobile.dashboardAddress()
            addr.isNotEmpty()
        } catch (_: Exception) { false }
    }

    /** Check if API token is available. */
    fun hasToken(): Boolean = token.isNotEmpty()

    /** Re-read the token (the core writes it after Start). */
    fun refreshToken(dataDir: String) {
        baseUrl = "" // force refresh
        init(dataDir)
    }

    // ---- HTTP helpers ----

    private fun get(path: String): JSONObject? {
        val base = refreshBase()
        if (base.isEmpty()) return null
        return request("GET", "$base$path", null)
    }

    private fun post(path: String, body: JSONObject? = null): JSONObject? {
        val base = refreshBase()
        if (base.isEmpty()) return null
        return request("POST", "$base$path", body)
    }

    private fun put(path: String, body: JSONObject): JSONObject? {
        val base = refreshBase()
        if (base.isEmpty()) return null
        return request("PUT", "$base$path", body)
    }

    private fun delete(path: String): JSONObject? {
        val base = refreshBase()
        if (base.isEmpty()) return null
        return request("DELETE", "$base$path", null)
    }

    private fun request(method: String, url: String, body: JSONObject?): JSONObject? {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.setRequestProperty("Content-Type", "application/json")
            if (token.isNotEmpty()) {
                conn.setRequestProperty("X-Local-Token", token)
            }
            conn.connectTimeout = 30000
            conn.readTimeout = 60000
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = conn.responseCode
            val text = try {
                conn.inputStream.bufferedReader().readText()
            } catch (_: Exception) {
                conn.errorStream?.bufferedReader()?.readText() ?: ""
            }
            conn.disconnect()
            if (text.isNotEmpty()) {
                val json = JSONObject(text)
                json.put("_status", code)
                json
            } else {
                JSONObject().put("_status", code)
            }
        } catch (e: Exception) {
            Log.w(TAG, "$method $url failed: ${e.message}")
            null
        }
    }

    // ---- Status ----

    fun status(): JSONObject? = get("/api/status")

    // ---- Accounts ----

    fun accounts(): JSONObject? = get("/api/accounts")

    fun removeAccount(id: String): JSONObject? = delete("/api/accounts/$id")

    fun enableAccount(id: String, enabled: Boolean): JSONObject? =
        post("/api/accounts/$id/enabled", JSONObject().put("enabled", enabled))

    fun activateAccount(id: String): JSONObject? =
        post("/api/accounts/$id/activate")

    fun refreshAccount(id: String): JSONObject? =
        post("/api/accounts/$id/refresh")

    // ---- Sign-in ----

    /** Start email/password sign-in. Returns sign-in session with id. */
    fun signInStart(email: String, password: String): JSONObject? =
        post("/api/signin", JSONObject().apply {
            put("email", email)
            put("password", password)
        })

    /** Submit browser session token (from WebView FxA flow). */
    fun signInBrowser(email: String, sessionToken: String): JSONObject? =
        post("/api/signin/browser", JSONObject().apply {
            put("email", email)
            put("session_token", sessionToken)
        })

    /** Poll sign-in session status. */
    fun signInGet(id: String): JSONObject? = get("/api/signin/$id")

    /** Answer a sign-in challenge (e.g. verification code). */
    fun signInAnswer(id: String, value: String): JSONObject? =
        post("/api/signin/$id", JSONObject().put("value", value))

    /** Cancel a sign-in. */
    fun signInCancel(id: String): JSONObject? = delete("/api/signin/$id")

    /** Open sign-in proxy for WebView. Returns proxy address. */
    fun signInProxyOpen(): JSONObject? = post("/api/signin/browser/proxy")

    /** Close sign-in proxy. */
    fun signInProxyClose(): JSONObject? = delete("/api/signin/browser/proxy")

    // ---- Locations ----

    fun locations(): JSONObject? = get("/api/locations")

    fun setLocation(country: String): JSONObject? =
        post("/api/location", JSONObject().put("country", country))

    fun pingLocations(): JSONObject? =
        post("/api/locations/ping", JSONObject().put("fresh", true))

    // ---- Settings ----

    fun getSettings(): JSONObject? = get("/api/settings")

    fun putSettings(settings: JSONObject): JSONObject? =
        put("/api/settings", settings)

    // ---- Power ----

    fun power(on: Boolean): JSONObject? =
        post("/api/power", JSONObject().put("on", on))

    fun restart(): JSONObject? = post("/api/proxy/restart")

    // ---- Data usage ----

    fun usage(): JSONObject? = get("/api/usage")

    fun resetUsage(): JSONObject? = delete("/api/usage")

    // ---- Account ordering ----

    /** Reorder accounts. ids = ordered list of account IDs. */
    fun orderAccounts(ids: List<String>): JSONObject? {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        return post("/api/accounts/order", JSONObject().put("order", arr))
    }

    // ---- Connections ----

    fun connections(): JSONObject? = get("/api/connections")

    fun clearConnections(): JSONObject? = delete("/api/connections")

    // ---- WARP ----

    fun warpStatus(): JSONObject? = get("/api/warp")

    fun warpTest(): JSONObject? = post("/api/warp/test")

    fun warpClear(): JSONObject? = post("/api/warp/clear")

    // ---- Logs ----

    fun logs(): JSONObject? = get("/api/logs")

    // ---- Sign-in again (for re-auth) ----

    fun signInAgain(accountId: String): JSONObject? =
        post("/api/accounts/$accountId/refresh")

    // ---- Routing ----

    fun routing(): JSONObject? = get("/api/routing")

    fun updateRouting(routing: JSONObject): JSONObject? =
        post("/api/routing/update", routing)

    // ---- DNS test ----

    fun dnsTest(): JSONObject? = post("/api/dns/test")

    // ---- Relay test ----

    fun relayTest(): JSONObject? = post("/api/relay/test")

    // ---- Upstream proxy test ----

    fun upstreamProxyTest(): JSONObject? = post("/api/upstream-proxy/test")

    // ---- Backup ----

    fun backup(): JSONObject? = get("/api/backup")

    fun inspectBackup(data: JSONObject): JSONObject? =
        post("/api/backup/inspect", data)

    fun importBackup(data: JSONObject): JSONObject? =
        post("/api/backup/import", data)

    // ---- Raw string GET (for logs which return text) ----

    fun logsRaw(): String {
        val base = refreshBase()
        if (base.isEmpty()) return ""
        return try {
            val conn = java.net.URL("$base/api/logs").openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            if (token.isNotEmpty()) conn.setRequestProperty("X-Local-Token", token)
            conn.connectTimeout = 30000
            conn.readTimeout = 60000
            val text = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            text
        } catch (e: Exception) {
            Log.w(TAG, "logsRaw failed: ${e.message}")
            ""
        }
    }
}
