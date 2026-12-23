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
    private lateinit var fragmentLength: EditText
    private lateinit var fragmentInterval: EditText
    private lateinit var fragmentPackets: EditText
    private lateinit var muxConcurrency: EditText
    private lateinit var muxXudpConcurrency: EditText
    private lateinit var sniSpoof: EditText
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

        // ---- anti-censorship
        box.addView(section(R.string.anti_censorship))
        val ac = card()
        ac.addView(switchRow(R.string.fragment_enabled, R.string.fragment_enabled_desc, store.fragmentEnabled) { store.fragmentEnabled = it; changed = true })
        ac.addView(divider())
        fragmentLength = field(ac, R.string.fragment_length, store.fragmentLength, InputType.TYPE_CLASS_TEXT, "مثال: 10-100")
        fragmentInterval = field(ac, R.string.fragment_interval, store.fragmentInterval, InputType.TYPE_CLASS_TEXT, "مثال: 10-20")
        fragmentPackets = field(ac, R.string.fragment_packets, store.fragmentPackets, InputType.TYPE_CLASS_TEXT, "مثال: tlshello")
        ac.addView(divider())
        ac.addView(switchRow(R.string.mux_enabled, R.string.mux_enabled_desc, store.muxEnabled) { store.muxEnabled = it; changed = true })
        ac.addView(divider())
        muxConcurrency = field(ac, R.string.mux_concurrency, store.muxConcurrency.toString(), InputType.TYPE_CLASS_NUMBER, "مثال: 8")
        muxXudpConcurrency = field(ac, R.string.mux_xudp_concurrency, store.muxXudpConcurrency.toString(), InputType.TYPE_CLASS_NUMBER, "مثال: 16")
        ac.addView(choiceRow(R.string.mux_xudp_proxy_udp443, muxUdpLabel()) { pickMuxUdp() })
        ac.addView(divider())
        sniSpoof = field(ac, R.string.sni_spoof, store.sniSpoof, InputType.TYPE_CLASS_TEXT, "مثال: google.com")
        ac.addView(divider())
        ac.addView(choiceRow(R.string.dns_method, dnsMethodLabel()) { pickDnsMethod() })
        ac.addView(divider())
        ac.addView(switchRow(R.string.fake_dns, R.string.fake_dns_desc, store.fakeDns) { store.fakeDns = it; changed = true })
        box.addView(ac)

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

    // ------------------------------------------------------------ anti-censorship pickers

    private fun dnsMethodLabel() = getString(when (store.dnsMethod) {
        "doh" -> R.string.dns_doh
        "dot" -> R.string.dns_dot
        else -> R.string.dns_plain
    })

    private fun pickDnsMethod() {
        val values = arrayOf("plain", "doh", "dot")
        val labels = arrayOf(getString(R.string.dns_plain), getString(R.string.dns_doh), getString(R.string.dns_dot))
        AlertDialog.Builder(this).setTitle(R.string.dns_method)
            .setSingleChoiceItems(labels, values.indexOf(store.dnsMethod).coerceAtLeast(0)) { d, i ->
                d.dismiss()
                if (store.dnsMethod != values[i]) { store.dnsMethod = values[i]; changed = true; recreate() }
            }.show()
    }

    private fun muxUdpLabel() = getString(when (store.muxXudpProxyUDP443) {
        "allow" -> R.string.mux_udp_allow
        "skip" -> R.string.mux_udp_skip
        else -> R.string.mux_udp_reject
    })

    private fun pickMuxUdp() {
        val values = arrayOf("reject", "allow", "skip")
        val labels = arrayOf(getString(R.string.mux_udp_reject), getString(R.string.mux_udp_allow), getString(R.string.mux_udp_skip))
        AlertDialog.Builder(this).setTitle(R.string.mux_xudp_proxy_udp443)
            .setSingleChoiceItems(labels, values.indexOf(store.muxXudpProxyUDP443).coerceAtLeast(0)) { d, i ->
                d.dismiss()
                if (store.muxXudpProxyUDP443 != values[i]) { store.muxXudpProxyUDP443 = values[i]; changed = true; recreate() }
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

    private fun field(box: LinearLayout, title: Int, value: String, type: Int, hintText: String? = null): EditText {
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
        if (hintText != null) e.hint = hintText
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

        // Anti-censorship fields
        val fl = fragmentLength.text.toString().trim()
        if (fl.isNotEmpty() && fl != store.fragmentLength) { store.fragmentLength = fl; changed = true }
        val fi = fragmentInterval.text.toString().trim()
        if (fi.isNotEmpty() && fi != store.fragmentInterval) { store.fragmentInterval = fi; changed = true }
        val fp = fragmentPackets.text.toString().trim()
        if (fp.isNotEmpty() && fp != store.fragmentPackets) { store.fragmentPackets = fp; changed = true }
        val mc = muxConcurrency.text.toString().toIntOrNull()?.coerceIn(1, 1024)
        if (mc != null && mc != store.muxConcurrency) { store.muxConcurrency = mc; changed = true }
        val mx = muxXudpConcurrency.text.toString().toIntOrNull()?.coerceIn(1, 1024)
        if (mx != null && mx != store.muxXudpConcurrency) { store.muxXudpConcurrency = mx; changed = true }
        val ss = sniSpoof.text.toString().trim()
        if (ss != store.sniSpoof) { store.sniSpoof = ss; changed = true }

        if (changed && VpnState.running) {
            Toast.makeText(this, R.string.reconnect_needed, Toast.LENGTH_LONG).show()
            changed = false
        }
    }

    companion object {
        const val TELEGRAM_URL = "https://t.me/IranUnlocked"
    }
}
