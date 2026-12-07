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

    /** A representative flag color for a country code (for tinting). Falls back to a neutral slate. */
    fun flagColor(code: String?): Int {
        val c = code?.uppercase() ?: return 0xFF3A3F4B.toInt()
        val v: Long = when (c) {
            "DE" -> 0xFFDD0000; "NL" -> 0xFFAE1C28; "US" -> 0xFF3C3B6E; "GB" -> 0xFF012169
            "FR" -> 0xFF0055A4; "FI" -> 0xFF003580; "SE" -> 0xFF006AA7; "NO" -> 0xFFBA0C2F
            "PL" -> 0xFFDC143C; "RO" -> 0xFF002B7F; "CY" -> 0xFFD57800; "EE" -> 0xFF0072CE
            "ES" -> 0xFFAA151B; "RU" -> 0xFF0039A6; "KZ" -> 0xFF00AFCA; "HU" -> 0xFFCD2A3E
            "BE" -> 0xFFEF3340; "TR" -> 0xFFE30A17; "AE" -> 0xFF00732F; "CA" -> 0xFFD80621
            "JP" -> 0xFFBC002D; "SG" -> 0xFFEF3340; "CH" -> 0xFFD52B1E; "IR" -> 0xFF239F40
            "GT" -> 0xFF4997D0; "PE" -> 0xFFD91023; "AT" -> 0xFFED2939; "IT" -> 0xFF008C45
            "UA" -> 0xFF0057B7; "IN" -> 0xFFFF9933; "AU" -> 0xFF00247D; "LT" -> 0xFF006A44
            "LV" -> 0xFF9E3039; "DK" -> 0xFFC8102E; "IE" -> 0xFF169B62; "PT" -> 0xFF046A38
            "CZ" -> 0xFF11457E; "SK" -> 0xFF0B4EA2; "BG" -> 0xFF00966E; "GR" -> 0xFF0D5EAF
            "MD" -> 0xFF0046AE; "RS" -> 0xFFC6363C; "AM" -> 0xFF0033A0; "AZ" -> 0xFF00B5E2
            "GE" -> 0xFFCE1126; "HK" -> 0xFFDE2910; "KR" -> 0xFF003478; "TW" -> 0xFF000095
            "BR" -> 0xFF009C3B; "MX" -> 0xFF006847; "AR" -> 0xFF74ACDF; "ZA" -> 0xFF007A4D
            "IL" -> 0xFF0038B8; "SA" -> 0xFF006C35; "QA" -> 0xFF8A1538; "OM" -> 0xFF008000
            "MY" -> 0xFF010066; "ID" -> 0xFFCE1126; "TH" -> 0xFF2D2A4A; "VN" -> 0xFFDA251D
            "PH" -> 0xFF0038A8; "LU" -> 0xFF00A1DE; "IS" -> 0xFF02529C; "HR" -> 0xFF171796
            else -> 0xFF3A3F4B
        }
        return v.toInt()
    }

    /** The actual main colors of a country's flag (2–4), for a gradient. Falls back to neutral. */
    fun flagColors(code: String?): IntArray {
        fun c(v: Long) = v.toInt()
        return when (code?.uppercase()) {
            "DE" -> intArrayOf(c(0xFF000000), c(0xFFDD0000), c(0xFFFFCE00))
            "IR" -> intArrayOf(c(0xFF239F40), c(0xFFEFEFEF), c(0xFFDA0000))
            "NL" -> intArrayOf(c(0xFFAE1C28), c(0xFFF0F0F0), c(0xFF21468B))
            "US" -> intArrayOf(c(0xFFB22234), c(0xFFF0F0F0), c(0xFF3C3B6E))
            "GB" -> intArrayOf(c(0xFF012169), c(0xFFF0F0F0), c(0xFFC8102E))
            "FR" -> intArrayOf(c(0xFF0055A4), c(0xFFF0F0F0), c(0xFFEF4135))
            "IT" -> intArrayOf(c(0xFF008C45), c(0xFFF0F0F0), c(0xFFCD212A))
            "RU" -> intArrayOf(c(0xFFF0F0F0), c(0xFF0039A6), c(0xFFD52B1E))
            "ES" -> intArrayOf(c(0xFFAA151B), c(0xFFF1BF00), c(0xFFAA151B))
            "SE" -> intArrayOf(c(0xFF006AA7), c(0xFFFECC00))
            "FI" -> intArrayOf(c(0xFFF0F0F0), c(0xFF003580))
            "NO" -> intArrayOf(c(0xFFBA0C2F), c(0xFFF0F0F0), c(0xFF00205B))
            "PL" -> intArrayOf(c(0xFFF0F0F0), c(0xFFDC143C))
            "RO" -> intArrayOf(c(0xFF002B7F), c(0xFFFCD116), c(0xFFCE1126))
            "CY" -> intArrayOf(c(0xFFF0F0F0), c(0xFFD57800))
            "EE" -> intArrayOf(c(0xFF0072CE), c(0xFF111111), c(0xFFF0F0F0))
            "KZ" -> intArrayOf(c(0xFF00AFCA), c(0xFFFEC50C))
            "HU" -> intArrayOf(c(0xFFCD2A3E), c(0xFFF0F0F0), c(0xFF436F4D))
            "BE" -> intArrayOf(c(0xFF111111), c(0xFFFAE042), c(0xFFED2939))
            "TR" -> intArrayOf(c(0xFFE30A17), c(0xFF9E0410))
            "AE" -> intArrayOf(c(0xFF00732F), c(0xFFF0F0F0), c(0xFFFF0000))
            "CA" -> intArrayOf(c(0xFFD80621), c(0xFFF0F0F0), c(0xFFD80621))
            "JP" -> intArrayOf(c(0xFFF0F0F0), c(0xFFBC002D))
            "CH" -> intArrayOf(c(0xFFD52B1E), c(0xFFF0F0F0))
            "GT" -> intArrayOf(c(0xFF4997D0), c(0xFFF0F0F0), c(0xFF4997D0))
            "PE" -> intArrayOf(c(0xFFD91023), c(0xFFF0F0F0), c(0xFFD91023))
            "AT" -> intArrayOf(c(0xFFED2939), c(0xFFF0F0F0), c(0xFFED2939))
            "UA" -> intArrayOf(c(0xFF0057B7), c(0xFFFFD700))
            "IN" -> intArrayOf(c(0xFFFF9933), c(0xFFF0F0F0), c(0xFF138808))
            "PT" -> intArrayOf(c(0xFF046A38), c(0xFFDA251D))
            "IE" -> intArrayOf(c(0xFF169B62), c(0xFFF0F0F0), c(0xFFFF883E))
            "DK" -> intArrayOf(c(0xFFC8102E), c(0xFFF0F0F0))
            "CZ" -> intArrayOf(c(0xFF11457E), c(0xFFF0F0F0), c(0xFFD7141A))
            "SK" -> intArrayOf(c(0xFFF0F0F0), c(0xFF0B4EA2), c(0xFFEE1C25))
            "GR" -> intArrayOf(c(0xFF0D5EAF), c(0xFFF0F0F0))
            "KR" -> intArrayOf(c(0xFFF0F0F0), c(0xFFCD2E3A), c(0xFF0047A0))
            "BR" -> intArrayOf(c(0xFF009C3B), c(0xFFFFDF00), c(0xFF002776))
            "AR" -> intArrayOf(c(0xFF74ACDF), c(0xFFF0F0F0), c(0xFF74ACDF))
            "SG" -> intArrayOf(c(0xFFEF3340), c(0xFFF0F0F0))
            "MY" -> intArrayOf(c(0xFF010066), c(0xFFCC0001), c(0xFFF0F0F0))
            "ID" -> intArrayOf(c(0xFFCE1126), c(0xFFF0F0F0))
            "TH" -> intArrayOf(c(0xFFA51931), c(0xFFF0F0F0), c(0xFF2D2A4A))
            "VN" -> intArrayOf(c(0xFFDA251D), c(0xFFFFFF00))
            "PH" -> intArrayOf(c(0xFF0038A8), c(0xFFCE1126), c(0xFFFCD116))
            else -> intArrayOf(flagColor(code), 0xFF2A2E38.toInt())
        }
    }

    /** Blends [color] over [base] at [ratio] (0..1 of color). Used to tint a dark card. */
    fun blend(color: Int, base: Int, ratio: Float): Int {
        val r = ((color shr 16 and 0xFF) * ratio + (base shr 16 and 0xFF) * (1 - ratio)).toInt()
        val g = ((color shr 8 and 0xFF) * ratio + (base shr 8 and 0xFF) * (1 - ratio)).toInt()
        val b = ((color and 0xFF) * ratio + (base and 0xFF) * (1 - ratio)).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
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
