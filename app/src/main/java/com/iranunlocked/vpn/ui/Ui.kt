package com.iranunlocked.vpn.ui

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.util.Locale

/** Small UI helpers: fonts, units, flags, formatting. */
object Ui {
    private var regular: Typeface? = null
    private var bold: Typeface? = null
    private var light: Typeface? = null

    private fun load(ctx: Context, name: String): Typeface = try {
        Typeface.createFromAsset(ctx.assets, "fonts/$name")
    } catch (e: Exception) {
        Typeface.DEFAULT
    }

    fun regular(ctx: Context) = regular ?: load(ctx, "Vazirmatn-Regular.ttf").also { regular = it }
    fun bold(ctx: Context) = bold ?: load(ctx, "Vazirmatn-Bold.ttf").also { bold = it }
    fun light(ctx: Context) = light ?: load(ctx, "Vazirmatn-Light.ttf").also { light = it }

    /** Applies Vazirmatn to every TextView in the tree (bold stays bold). Views tagged "keep" are skipped. */
    fun applyFont(v: View) {
        if (v.tag == "keep") return
        if (v is TextView) {
            val isBold = v.typeface?.isBold == true
            v.typeface = if (isBold) bold(v.context) else regular(v.context)
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) applyFont(v.getChildAt(i))
    }

    /**
     * Opens a Telegram chat/bot/channel directly in the Telegram app (tg:// link, works with any
     * Telegram client); falls back to the t.me web link only if no Telegram app is installed.
     */
    fun openTelegram(ctx: Context, username: String, start: String? = null) {
        val tg = "tg://resolve?domain=$username" + (start?.let { "&start=$it" } ?: "")
        val web = "https://t.me/$username" + (start?.let { "?start=$it" } ?: "")
        try {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(tg)))
        } catch (e: android.content.ActivityNotFoundException) {
            try { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(web))) }
            catch (_: Exception) { }
        }
    }

    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    // ------------------------------------------------------------ flags

    /** Two-letter country code from the first flag emoji in [name], or null. */
    fun countryCode(name: String): String? {
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            if (cp in 0x1F1E6..0x1F1FF) {
                val next = i + Character.charCount(cp)
                if (next < name.length) {
                    val cp2 = name.codePointAt(next)
                    if (cp2 in 0x1F1E6..0x1F1FF) {
                        return "" + ('A' + (cp - 0x1F1E6)) + ('A' + (cp2 - 0x1F1E6))
                    }
                }
            }
            i += Character.charCount(cp)
        }
        return null
    }

    fun flagEmoji(code: String?): String {
        if (code == null || code.length != 2) return "🌐"
        val a = Character.toChars(0x1F1E6 + (code[0].uppercaseChar() - 'A'))
        val b = Character.toChars(0x1F1E6 + (code[1].uppercaseChar() - 'A'))
        return String(a) + String(b)
    }

    fun countryName(ctx: Context, code: String?): String {
        if (code == null) return ctx.getString(com.iranunlocked.vpn.R.string.other_country)
        return try {
            val n = Locale("", code).getDisplayCountry(ctx.resources.configuration.locales[0])
            if (n.isNullOrBlank() || n == code) code else n
        } catch (e: Exception) {
            code
        }
    }

    fun formatBytes(b: Long): String {
        if (b < 1024) return "$b B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = b / 1024.0
        var u = 0
        while (v >= 1024 && u < units.size - 1) { v /= 1024; u++ }
        return String.format(Locale.US, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[u])
    }
}
