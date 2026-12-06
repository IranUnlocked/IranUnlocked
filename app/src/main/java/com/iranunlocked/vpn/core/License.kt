package com.iranunlocked.vpn.core

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import com.iranunlocked.vpn.data.Store

/** App-side wrapper around [Activation]: device identity + the stored code. */
object License {

    @SuppressLint("HardwareIds")
    fun device(ctx: Context): ByteArray {
        val id = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        return Activation.deviceBytes(id, ctx.packageName)
    }

    fun deviceCode(ctx: Context): String = Activation.deviceCode(device(ctx))

    fun status(ctx: Context): Activation.Result {
        val code = Store.get(ctx).activationCode
        if (code.isEmpty()) return Activation.Result(false, 0, 0, Activation.Reason.MALFORMED)
        return Activation.verify(code, device(ctx))
    }

    fun isActive(ctx: Context) = status(ctx).valid

    /** Saves the code if it is valid for this device; returns the verification result either way. */
    fun activate(ctx: Context, text: String): Activation.Result {
        val r = Activation.verify(text, device(ctx))
        if (r.valid) Store.get(ctx).activationCode = Activation.extract(text) ?: text.trim()
        return r
    }

    fun botUrl(ctx: Context) = "https://t.me/${Activation.BOT_USERNAME}?start=${deviceCode(ctx)}"

    /** Expiry as a date string; Persian (Solar Hijri) calendar when the UI is Persian. */
    fun formatDate(ctx: Context, seconds: Long): String {
        val loc = ctx.resources.configuration.locales[0]
        val uloc = if (loc.language == "fa") android.icu.util.ULocale("fa_IR@calendar=persian")
        else android.icu.util.ULocale.forLocale(loc)
        val df = android.icu.text.DateFormat.getDateInstance(android.icu.text.DateFormat.LONG, uloc)
        return df.format(java.util.Date(seconds * 1000))
    }
}
