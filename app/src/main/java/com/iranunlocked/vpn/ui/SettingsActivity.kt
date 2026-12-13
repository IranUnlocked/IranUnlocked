package com.iranunlocked.vpn.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.iranunlocked.vpn.BuildConfig
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.core.XrayCore
import com.iranunlocked.vpn.service.VpnState

class SettingsActivity : BaseActivity() {

    private lateinit var dns: EditText
    private lateinit var mtu: EditText
    private lateinit var pingUrl: EditText
    private var changed = false

    private fun dp(v: Float) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16f), dp(4f), dp(16f), dp(24f))

        // ---- appearance
        box.addView(section(R.string.appearance))
        val appearance = card()
        appearance.addView(choiceRow(R.string.language, languageLabel()) { pickLanguage() })
        appearance.addView(divider())
        appearance.addView(choiceRow(R.string.theme, themeLabel()) { pickTheme() })

        appearance.addView(switchRow(R.string.show_guide, R.string.show_guide_desc, store.showGuide) {
            store.showGuide = it
            if (it) Guide.reset(this)
        })
        box.addView(appearance)

        // ---- connection
        box.addView(section(R.string.connection))
        val conn = card()
        conn.addView(switchRow(R.string.bypass_iran, R.string.bypass_iran_desc, store.bypassIran) { store.bypassIran = it })
        conn.addView(divider())
        conn.addView(switchRow(R.string.block_quic, R.string.block_quic_desc, store.blockQuic) { store.blockQuic = it })
        conn.addView(divider())
        conn.addView(switchRow(R.string.block_ads, 0, store.blockAds) { store.blockAds = it })
        conn.addView(divider())
        conn.addView(switchRow(R.string.ipv6, 0, store.ipv6) { store.ipv6 = it })
        conn.addView(divider())
        conn.addView(switchRow(R.string.auto_reconnect, R.string.auto_reconnect_desc, store.autoReconnect) { store.autoReconnect = it })
        conn.addView(divider())
        conn.addView(switchRow(R.string.kill_switch, R.string.kill_switch_desc, store.killSwitch) { store.killSwitch = it })
        conn.addView(divider())
        conn.addView(switchRow(R.string.connect_on_boot, R.string.connect_on_boot_desc, store.connectOnBoot) { store.connectOnBoot = it })
        conn.addView(divider())
        conn.addView(choiceRow(R.string.per_app, "") { startActivity(Intent(this, AppsActivity::class.java)) })
        box.addView(conn)

        // ---- subscriptions
        box.addView(section(R.string.subscriptions))
        val subs = card()
        subs.addView(switchRow(R.string.auto_update_subs, 0, store.autoUpdateSubs) { store.autoUpdateSubs = it })
        subs.addView(divider())
        subs.addView(switchRow(R.string.bg_update, R.string.bg_update_desc, store.bgUpdate) {
            store.bgUpdate = it
            if (it) com.iranunlocked.vpn.service.SubUpdateJob.schedule(this)
            else com.iranunlocked.vpn.service.SubUpdateJob.cancel(this)
        })
        box.addView(subs)

        // ---- backup / restore
        box.addView(section(R.string.backup_restore))
        val bk = card()
        bk.addView(choiceRow(R.string.backup, "") { backupExport() })
        bk.addView(divider())
        bk.addView(choiceRow(R.string.restore, "") { backupImport() })
        box.addView(bk)

        // ---- advanced
        box.addView(section(R.string.advanced))
        val adv = card()
        dns = field(adv, R.string.dns_servers, store.dns, InputType.TYPE_CLASS_TEXT)
        mtu = field(adv, R.string.mtu, store.mtu.toString(), InputType.TYPE_CLASS_NUMBER)
        pingUrl = field(adv, R.string.ping_url, store.pingUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        box.addView(adv)

        // ---- about
        box.addView(section(R.string.about))
        val about = card()
        val lic = com.iranunlocked.vpn.core.License.status(this)
        about.addView(choiceRow(R.string.activation,
            if (lic.valid) getString(R.string.active_until, com.iranunlocked.vpn.core.License.formatDate(this, lic.expiresAt))
            else getString(R.string.not_activated)) { startActivity(Intent(this, ActivationActivity::class.java)) })
        about.addView(divider())
        about.addView(choiceRow(R.string.telegram_channel, "@IranUnlocked") {
            Ui.openTelegram(this, "IranUnlocked")
        })
        about.addView(divider())
        about.addView(choiceRow(R.string.share_app, "") { shareApp() })
        about.addView(divider())
        about.addView(switchRow(R.string.update_notify, R.string.update_notify_desc, store.autoUpdateCheck) { store.autoUpdateCheck = it })
        about.addView(choiceRow(R.string.check_update, BuildConfig.VERSION_NAME) { checkForUpdate(manual = true) })
        about.addView(divider())
        val core = infoRow(R.string.core_version_label, "…")
        about.addView(core)
        box.addView(about)
        Thread {
            val v = XrayCore.version(this)
            runOnUiThread { (core.getChildAt(1) as TextView).text = v }
        }.start()

        val scroll = ScrollView(this)
        scroll.addView(box)
        setContentView(screen(R.string.settings, scroll))
    }

    // ------------------------------------------------------------ language / theme

    private fun languageLabel() = getString(when (store.language) {
        "fa" -> R.string.lang_fa
        "en" -> R.string.lang_en
        else -> R.string.follow_system
    })

    private fun themeLabel() = getString(when (store.theme) {
        "light" -> R.string.theme_light
        "dark" -> R.string.theme_dark
        else -> R.string.follow_system
    })

    private fun pickLanguage() {
        val values = arrayOf("system", "fa", "en")
        val labels = arrayOf(getString(R.string.follow_system), getString(R.string.lang_fa), getString(R.string.lang_en))
        AlertDialog.Builder(this).setTitle(R.string.language)
            .setSingleChoiceItems(labels, values.indexOf(store.language).coerceAtLeast(0)) { d, i ->
                d.dismiss()
                if (store.language != values[i]) { store.language = values[i]; Prefs.bump(); recreate() }
            }.show()
    }

    private fun pickTheme() {
        val values = arrayOf("system", "light", "dark")
        val labels = arrayOf(getString(R.string.follow_system), getString(R.string.theme_light), getString(R.string.theme_dark))
        AlertDialog.Builder(this).setTitle(R.string.theme)
            .setSingleChoiceItems(labels, values.indexOf(store.theme).coerceAtLeast(0)) { d, i ->
                d.dismiss()
                if (store.theme != values[i]) { store.theme = values[i]; Prefs.bump(); recreate() }
            }.show()
    }

    // ------------------------------------------------------------ building blocks

    private fun section(title: Int): View {
        val t = TextView(this)
        t.setText(title)
        t.textSize = 11f
        t.typeface = Ui.bold(this)
        t.setTextColor(getColor(R.color.primary))
        t.setPadding(dp(8f), dp(18f), dp(8f), dp(8f))
        return t
    }

    private fun card(): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setBackgroundResource(R.drawable.bg_card)
        c.setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        return c
    }

    private fun divider(): View {
        val v = View(this)
        v.setBackgroundColor(getColor(R.color.divider))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1f))
        lp.setMargins(dp(16f), 0, dp(16f), 0)
        v.layoutParams = lp
        return v
    }

    private fun titleView(text: Int, desc: Int): LinearLayout {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val t = TextView(this)
        t.setText(text)
        t.textSize = 13f
        t.typeface = Ui.regular(this)
        t.setTextColor(getColor(R.color.text))
        col.addView(t)
        if (desc != 0) {
            val d = TextView(this)
            d.setText(desc)
            d.textSize = 11f
            d.typeface = Ui.regular(this)
            d.setTextColor(getColor(R.color.text_secondary))
            col.addView(d)
        }
        return col
    }

    private fun switchRow(title: Int, desc: Int, value: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(14f), dp(12f), dp(10f), dp(12f))
        row.addView(titleView(title, desc), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(this)
        sw.isChecked = value
        sw.setOnCheckedChangeListener { _, c -> onChange(c); changed = true }
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        return row
    }

    private fun choiceRow(title: Int, value: String, onClick: () -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(14f), dp(14f), dp(10f), dp(14f))
        row.setBackgroundResource(R.drawable.bg_row)
        row.addView(titleView(title, 0), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = TextView(this)
        v.text = value
        v.textSize = 12f
        v.typeface = Ui.regular(this)
        v.setTextColor(getColor(R.color.primary))
        row.addView(v)
        val chev = ImageView(this)
        chev.setImageResource(R.drawable.ic_chevron)
        chev.setColorFilter(getColor(R.color.text_secondary))
        row.addView(chev, LinearLayout.LayoutParams(dp(22f), dp(22f)))
        row.setOnClickListener { onClick() }
        return row
    }

    private fun infoRow(title: Int, value: String): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
        row.addView(titleView(title, 0), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = TextView(this)
        v.text = value
        v.textSize = 11f
        v.typeface = Ui.regular(this)
        v.textDirection = View.TEXT_DIRECTION_LTR
        v.setTextColor(getColor(R.color.text_secondary))
        row.addView(v)
        return row
    }

    private fun field(box: LinearLayout, title: Int, value: String, type: Int): EditText {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(dp(14f), dp(10f), dp(14f), dp(4f))
        val t = TextView(this)
        t.setText(title)
        t.textSize = 11f
        t.typeface = Ui.regular(this)
        t.setTextColor(getColor(R.color.text_secondary))
        wrap.addView(t)
        val e = EditText(this)
        e.setText(value)
        e.inputType = type
        e.textDirection = View.TEXT_DIRECTION_LTR
        e.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        e.typeface = Ui.regular(this)
        e.setSingleLine()
        wrap.addView(e)
        box.addView(wrap)
        return e
    }

    override fun onPause() {
        super.onPause()
        if (dns.text.toString().trim() != store.dns) { store.dns = dns.text.toString().trim(); changed = true }
        val m = mtu.text.toString().toIntOrNull()?.coerceIn(1280, 9000)
        if (m != null && m != store.mtu) { store.mtu = m; changed = true }
        val u = pingUrl.text.toString().trim()
        if (u.startsWith("http") && u != store.pingUrl) store.pingUrl = u
        if (changed && VpnState.running) {
            Toast.makeText(this, R.string.reconnect_needed, Toast.LENGTH_LONG).show()
            changed = false
        }
    }

    companion object {
        const val TELEGRAM_URL = "https://t.me/IranUnlocked"
    }
}
