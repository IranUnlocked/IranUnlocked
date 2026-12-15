package com.iranunlocked.vpn.core

import com.iranunlocked.vpn.data.Store
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Worker-based activation: app sends device code to the Cloudflare Worker,
 * which checks KV for a valid activation record.
 *
 * This runs alongside the old ECDSA offline activation system.
 * Both systems are checked; either one being valid = app is activated.
 *
 * The worker URL is stored in Sub repo's worker-url.txt or hardcoded.
 */
object WorkerActivation {

    /** Default worker URL — update when deploying the worker. */
    private const val DEFAULT_WORKER_URL = ""

    /** Cached worker URL from remote config. */
    @Volatile private var workerUrl: String? = null

    /** Grace period: if worker check fails (network down), keep activation valid for 7 days. */
    private const val GRACE_DAYS = 7L
    private const val GRACE_SECONDS = GRACE_DAYS * 86400

    /** How often to re-check with worker (seconds). */
    private const val CHECK_INTERVAL = 1L * 3600 // every 1 hour

    class Result(val active: Boolean, val expiresAt: Long, val reason: Reason)
    enum class Reason { OK, NOT_ACTIVATED, EXPIRED, REVOKED, NETWORK_ERROR, NO_WORKER }

    /** Set the worker URL (called from remote config or admin). */
    fun setWorkerUrl(url: String) { workerUrl = url.trimEnd('/') }

    fun getWorkerUrl(): String = workerUrl ?: DEFAULT_WORKER_URL

    /**
     * Check activation with worker. Called on background thread.
     * Returns result and updates Store cache.
     */
    fun check(store: Store, deviceCode: String): Result {
        val url = getWorkerUrl()
        if (url.isEmpty()) return Result(false, 0, Reason.NO_WORKER)

        try {
            val conn = URL("$url/api/check").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.outputStream.use { it.write("""{"device":"$deviceCode"}""".toByteArray()) }

            val code = conn.responseCode
            if (code != 200) {
                return handleNetworkFailure(store)
            }

            val body = conn.inputStream.bufferedReader().readText()
            val json = JSONObject(body)
            val now = System.currentTimeMillis() / 1000

            store.workerActivationCheckedAt = now

            if (json.optBoolean("active", false)) {
                val exp = json.optLong("expiresAt", 0)
                store.workerActivationExpiry = exp
                store.deviceRevoked = false // clear revocation on successful activation
                return Result(true, exp, Reason.OK)
            }

            // Check if device has been revoked by admin
            if (json.optBoolean("revoked", false)) {
                store.workerActivationExpiry = 0
                store.deviceRevoked = true // persist revocation locally
                return Result(false, 0, Reason.REVOKED)
            }

            if (json.optBoolean("expired", false)) {
                store.workerActivationExpiry = 0
                return Result(false, json.optLong("expiresAt", 0), Reason.EXPIRED)
            }

            store.workerActivationExpiry = 0
            return Result(false, 0, Reason.NOT_ACTIVATED)
        } catch (e: Exception) {
            return handleNetworkFailure(store)
        }
    }

    /** When network is down, use cached result with grace period. */
    private fun handleNetworkFailure(store: Store): Result {
        val cachedExp = store.workerActivationExpiry
        val lastCheck = store.workerActivationCheckedAt
        val now = System.currentTimeMillis() / 1000

        // If we have a cached activation and it's within grace period of last check
        if (cachedExp > 0 && lastCheck > 0 && (now - lastCheck) < GRACE_SECONDS) {
            if (cachedExp > now) {
                return Result(true, cachedExp, Reason.OK)
            }
        }
        return Result(false, 0, Reason.NETWORK_ERROR)
    }

    /**
     * Quick local check using cached data. No network.
     * Returns true if cached worker activation is still valid.
     * Note: when worker returns NOT_ACTIVATED or EXPIRED, expiry is set to 0,
     * so this returns false immediately after a successful revocation check.
     */
    fun isActiveCached(store: Store): Boolean {
        val exp = store.workerActivationExpiry
        if (exp <= 0) return false
        val now = System.currentTimeMillis() / 1000
        if (exp > now) return true
        // Expired but within grace period — only if we haven't checked recently
        val lastCheck = store.workerActivationCheckedAt
        if (lastCheck > 0 && (now - lastCheck) < GRACE_SECONDS && exp > lastCheck) {
            return true
        }
        return false
    }

    /**
     * Force an immediate re-check regardless of CHECK_INTERVAL.
     * Call this e.g. when user opens app or connects VPN.
     */
    fun forceRecheck(store: Store, deviceCode: String): Result {
        return check(store, deviceCode)
    }

    /** Whether enough time has passed to re-check with the worker. */
    fun shouldRecheck(store: Store): Boolean {
        val last = store.workerActivationCheckedAt
        if (last <= 0) return true
        return (System.currentTimeMillis() / 1000 - last) > CHECK_INTERVAL
    }
}
