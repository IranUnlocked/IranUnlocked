package com.iranunlocked.vpn.core

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import com.iranunlocked.vpn.data.Store

/**
 * App-side wrapper: checks BOTH old ECDSA activation AND new Worker-based activation.
 * Either one being valid = app is activated.
 */
object License {

    @SuppressLint("HardwareIds")
    fun device(ctx: Context): ByteArray {
        val id = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        return Activation.deviceBytes(id, ctx.packageName)
    }

    fun deviceCode(ctx: Context): String = Activation.deviceCode(device(ctx))

    /** ECDSA offline status (old system). */
    fun ecdsaStatus(ctx: Context): Activation.Result {
        val code = Store.get(ctx).activationCode
        if (code.isEmpty()) return Activation.Result(false, 0, 0, Activation.Reason.MALFORMED)
        return Activation.verify(code, device(ctx))
    }

    /** Combined check: active if EITHER old ECDSA or new Worker activation is valid. */
    fun isActive(ctx: Context): Boolean {
        // 1) Old ECDSA system
        if (ecdsaStatus(ctx).valid) return true
        // 2) New Worker system (cached local check, no network)
        if (WorkerActivation.isActiveCached(Store.get(ctx))) return true
        return false
    }

    /** Full status for display — prefers worker expiry if both active. */
    fun status(ctx: Context): Activation.Result {
        val ecdsa = ecdsaStatus(ctx)
        if (ecdsa.valid) return ecdsa
        // Check worker cached
        val store = Store.get(ctx)
        if (WorkerActivation.isActiveCached(store)) {
            return Activation.Result(true, store.workerActivationExpiry, 0, Activation.Reason.OK)
        }
        return ecdsa // return ECDSA result (might be expired/malformed)
    }

    /** Saves the ECDSA code if it is valid for this device; returns the verification result either way.
     *  Also checks with worker — if device is revoked, the code is rejected. */
    fun activate(ctx: Context, text: String): Activation.Result {
        val r = Activation.verify(text, device(ctx))
        if (!r.valid) return r

        // Before accepting, check with Worker if device is revoked
        val workerUrl = WorkerActivation.getWorkerUrl()
        if (workerUrl.isNotEmpty()) {
            try {
                val store = Store.get(ctx)
                val result = WorkerActivation.forceRecheck(store, deviceCode(ctx))
                if (result.reason == WorkerActivation.Reason.REVOKED) {
                    // Device is blacklisted — reject the activation code
                    return Activation.Result(false, 0, 0, Activation.Reason.REVOKED)
                }
            } catch (_: Exception) {
                // Network error — allow activation (offline use case)
            }
        }

        Store.get(ctx).activationCode = Activation.extract(text) ?: text.trim()
        return r
    }

    fun botUrl(ctx: Context) = "https://t.me/${Activation.BOT_USERNAME}?start=${deviceCode(ctx)}"

    /**
     * Background check: re-verify worker activation if enough time has passed.
     * Call this from a background thread (SubUpdateJob, or at app start).
     */
    fun recheckWorkerActivation(ctx: Context) {
        val store = Store.get(ctx)
        if (!WorkerActivation.shouldRecheck(store)) return
        val result = WorkerActivation.check(store, deviceCode(ctx))
        // If worker explicitly says NOT_ACTIVATED, EXPIRED, or REVOKED, clear ECDSA code too
        // so admin revocation fully deactivates the app
        if (result.reason == WorkerActivation.Reason.NOT_ACTIVATED ||
            result.reason == WorkerActivation.Reason.EXPIRED ||
            result.reason == WorkerActivation.Reason.REVOKED) {
            store.activationCode = ""
        }
    }

    /**
     * Force re-check and apply revocation. Called on app open.
     */
    fun forceRecheckWorkerActivation(ctx: Context) {
        val store = Store.get(ctx)
        val result = WorkerActivation.forceRecheck(store, deviceCode(ctx))
        if (result.reason == WorkerActivation.Reason.NOT_ACTIVATED ||
            result.reason == WorkerActivation.Reason.EXPIRED ||
            result.reason == WorkerActivation.Reason.REVOKED) {
            store.activationCode = ""
        }
    }

    /** Expiry as a date string; Persian (Solar Hijri) calendar when the UI is Persian. */
    fun formatDate(ctx: Context, seconds: Long): String {
        val loc = ctx.resources.configuration.locales[0]
        val uloc = if (loc.language == "fa") android.icu.util.ULocale("fa_IR@calendar=persian")
        else android.icu.util.ULocale.forLocale(loc)
        val df = android.icu.text.DateFormat.getDateInstance(android.icu.text.DateFormat.LONG, uloc)
        return df.format(java.util.Date(seconds * 1000))
    }
}
