package com.iranunlocked.vpn.ui

import android.content.Context
import android.content.res.Configuration
import com.iranunlocked.vpn.data.Store
import java.util.Locale

/** Applies the language and theme chosen in settings to a context. */
object LocaleHelper {
    /** Returns the right string for the current locale. No context needed. */
    fun loc(en: String, fa: String): String =
        if (Locale.getDefault().language == "fa") fa else en

    fun wrap(base: Context): Context {
        val store = Store.get(base)
        val config = Configuration(base.resources.configuration)
        val lang = store.language
        if (lang == "fa" || lang == "en") {
            val locale = Locale(lang)
            Locale.setDefault(locale)
            config.setLocale(locale)
            config.setLayoutDirection(locale)
        }
        val night = when (store.theme) {
            "light" -> Configuration.UI_MODE_NIGHT_NO
            "dark" -> Configuration.UI_MODE_NIGHT_YES
            else -> -1
        }
        if (night != -1) {
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        }
        return base.createConfigurationContext(config)
    }
}

/** Bumped when language/theme changes so open screens recreate themselves. */
object Prefs {
    @Volatile var version = 0
        private set
    fun bump() { version++ }
}
