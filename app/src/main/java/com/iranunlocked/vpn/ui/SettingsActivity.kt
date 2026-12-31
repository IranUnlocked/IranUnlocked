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

    private var dns: EditText? = null
    private var mtu: EditText? = null
    private var pingUrl: EditText? = null
    private var fragmentLength: EditText? = null
    private var fragmentInterval: EditText? = null
    private var fragmentPackets: EditText? = null
    private var muxConcurrency: EditText? = null
    private var muxXudpConcurrency: EditText? = null
    private var sniSpoof: EditText? = null
    private var cdnEdgeIps: EditText? = null
    private var cdnSniHostnames: EditText? = null
    private var shareSocksPortField: EditText? = null
    private var shareHttpPortField: EditText? = null
    private var sharePortsContainer: View? = null
    private var changed = false

    private fun dp(v: Float) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val engine = store.engine
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16f), dp(4f), dp(16f), dp(24f))

        // ---- appearance (common)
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

        // ---- connection (common)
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

        // ---- subscriptions (V2Ray and OpenVPN — other engines use their own servers)
        if (engine == "v2ray" || engine == "openvpn") {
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
        }

        // ---- backup / restore (common)
        box.addView(section(R.string.backup_restore))
        val bk = card()
        bk.addView(choiceRow(R.string.backup, "") { backupExport() })
        bk.addView(divider())
        bk.addView(choiceRow(R.string.restore, "") { backupImport() })
        box.addView(bk)

        // ---- Log Viewer (common — all engines)
        box.addView(section(R.string.log_title))
        val logCard = card()
        logCard.addView(actionRow(R.string.log_menu, 0) {
            startActivity(Intent(this, LogActivity::class.java))
        })
        logCard.addView(divider())
        logCard.addView(switchRow(R.string.debug_log, R.string.debug_log_desc, store.debugLog) { store.debugLog = it })
        box.addView(logCard)

        // ================================================================
        // ENGINE-SPECIFIC SECTIONS
        // ================================================================

        if (engine == "psiphon") {
            // ---- Psiphon: Egress Region (Country)
            box.addView(section(R.string.psiphon_region_section))
            val regionCard = card()
            regionCard.addView(choiceRow(R.string.psiphon_region, regionLabel()) { pickRegion() })
            box.addView(regionCard)

            // ---- Psiphon: Connection Protocol
            box.addView(section(R.string.psiphon_protocol_section))
            val proto = card()
            proto.addView(choiceRow(R.string.psiphon_connection_protocol, protocolLabel()) { pickProtocol() })
            proto.addView(divider())
            proto.addView(switchRow(R.string.psiphon_beast_mode, R.string.psiphon_beast_mode_desc, store.psiphonBeastMode) {
                store.psiphonBeastMode = it; changed = true
            })
            box.addView(proto)

            // ---- Psiphon: CDN Fronting
            box.addView(section(R.string.psiphon_cdn_fronting))
            val cdn = card()
            val cdnDesc = TextView(this).apply {
                setText(R.string.psiphon_cdn_fronting_desc)
                textSize = 11f
                typeface = Ui.regular(this@SettingsActivity)
                setTextColor(getColor(R.color.text_secondary))
                setPadding(dp(14f), dp(10f), dp(14f), dp(6f))
            }
            cdn.addView(cdnDesc)
            cdn.addView(divider())
            cdnEdgeIps = multiLineField(cdn, R.string.psiphon_cdn_edge_ips, R.string.psiphon_cdn_edge_ips_desc,
                store.psiphonCdnEdgeIps, LocaleHelper.loc("Example: 104.16.0.0/16, 172.67.1.1", "مثال: 104.16.0.0/16, 172.67.1.1"))
            cdn.addView(divider())
            cdnSniHostnames = multiLineField(cdn, R.string.psiphon_cdn_sni_hostnames, R.string.psiphon_cdn_sni_hostnames_desc,
                store.psiphonCdnSniHostnames, LocaleHelper.loc("Example: google.com, bing.com", "مثال: google.com, bing.com"))
            box.addView(cdn)

            // ---- Psiphon: SNI Scanner
            box.addView(section(R.string.psiphon_sni_scanner))
            val scanner = card()
            scanner.addView(actionRow(R.string.psiphon_sni_scanner_start, R.string.psiphon_sni_scanner_desc) {
                startActivity(Intent(this, SniScannerActivity::class.java))
            })
            box.addView(scanner)

            // ---- Psiphon: Network Sharing
            box.addView(section(R.string.psiphon_network_sharing))
            val net = card()
            val netDesc = TextView(this).apply {
                setText(R.string.psiphon_network_sharing_desc)
                textSize = 11f
                typeface = Ui.regular(this@SettingsActivity)
                setTextColor(getColor(R.color.text_secondary))
                setPadding(dp(14f), dp(10f), dp(14f), dp(6f))
            }
            net.addView(netDesc)
            net.addView(divider())
            net.addView(switchRow(R.string.psiphon_share_proxy, R.string.psiphon_share_proxy_desc, store.psiphonNetworkShare) {
                store.psiphonNetworkShare = it; changed = true
                sharePortsContainer?.visibility = if (it) View.VISIBLE else View.GONE
            })

            // Port fields and device IP — visible when sharing is on
            val portsBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (store.psiphonNetworkShare) View.VISIBLE else View.GONE
            }
            sharePortsContainer = portsBox

            // Device IP display
            val ip = getWifiIp()
            val ipRow = TextView(this).apply {
                text = getString(R.string.psiphon_share_ip_label) + ":  " + (ip ?: "—")
                textSize = 13f
                typeface = Ui.regular(this@SettingsActivity)
                setTextColor(getColor(R.color.text))
                setPadding(dp(14f), dp(10f), dp(14f), dp(4f))
                setTextIsSelectable(true)
            }
            portsBox.addView(ipRow)

            shareSocksPortField = field(portsBox, R.string.psiphon_share_socks_port,
                store.psiphonShareSocksPort.let { if (it == 0) "" else it.toString() },
                InputType.TYPE_CLASS_NUMBER, getString(R.string.psiphon_share_port_hint))
            shareHttpPortField = field(portsBox, R.string.psiphon_share_http_port,
                store.psiphonShareHttpPort.let { if (it == 0) "" else it.toString() },
                InputType.TYPE_CLASS_NUMBER, getString(R.string.psiphon_share_port_hint))

            net.addView(portsBox)
            box.addView(net)

        } else if (engine == "v2ray") {
            // ---- V2Ray (Xray): Anti-censorship
            box.addView(section(R.string.anti_censorship))
            val ac = card()
            ac.addView(switchRow(R.string.fragment_enabled, R.string.fragment_enabled_desc, store.fragmentEnabled) { store.fragmentEnabled = it; changed = true })
            ac.addView(divider())
            fragmentLength = field(ac, R.string.fragment_length, store.fragmentLength, InputType.TYPE_CLASS_TEXT, LocaleHelper.loc("Example: 10-100", "مثال: 10-100"))
            fragmentInterval = field(ac, R.string.fragment_interval, store.fragmentInterval, InputType.TYPE_CLASS_TEXT, LocaleHelper.loc("Example: 10-20", "مثال: 10-20"))
            fragmentPackets = field(ac, R.string.fragment_packets, store.fragmentPackets, InputType.TYPE_CLASS_TEXT, LocaleHelper.loc("Example: tlshello", "مثال: tlshello"))
            ac.addView(divider())
            ac.addView(switchRow(R.string.mux_enabled, R.string.mux_enabled_desc, store.muxEnabled) { store.muxEnabled = it; changed = true })
            ac.addView(divider())
            muxConcurrency = field(ac, R.string.mux_concurrency, store.muxConcurrency.toString(), InputType.TYPE_CLASS_NUMBER, LocaleHelper.loc("Example: 8", "مثال: 8"))
            muxXudpConcurrency = field(ac, R.string.mux_xudp_concurrency, store.muxXudpConcurrency.toString(), InputType.TYPE_CLASS_NUMBER, LocaleHelper.loc("Example: 16", "مثال: 16"))
            ac.addView(choiceRow(R.string.mux_xudp_proxy_udp443, muxUdpLabel()) { pickMuxUdp() })
            ac.addView(divider())
            sniSpoof = field(ac, R.string.sni_spoof, store.sniSpoof, InputType.TYPE_CLASS_TEXT, LocaleHelper.loc("Example: google.com", "مثال: google.com"))
            ac.addView(divider())
            ac.addView(choiceRow(R.string.dns_method, dnsMethodLabel()) { pickDnsMethod() })
            ac.addView(divider())
            ac.addView(switchRow(R.string.fake_dns, R.string.fake_dns_desc, store.fakeDns) { store.fakeDns = it; changed = true })
            box.addView(ac)

            // ---- V2Ray (Xray): Advanced
            box.addView(section(R.string.advanced))
            val adv = card()
            dns = field(adv, R.string.dns_servers, store.dns, InputType.TYPE_CLASS_TEXT)
            mtu = field(adv, R.string.mtu, store.mtu.toString(), InputType.TYPE_CLASS_NUMBER)
            pingUrl = field(adv, R.string.ping_url, store.pingUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
            box.addView(adv)
        }

        // ---- about (common)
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

    // ------------------------------------------------------------ anti-censorship pickers (V2Ray/OpenVPN)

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

    // ------------------------------------------------------------ Psiphon pickers

    private val REGIONS = arrayOf(
        "" to LocaleHelper.loc("Auto (best performance)", "خودکار (بهترین عملکرد)"),
        "US" to LocaleHelper.loc("🇺🇸 USA", "🇺🇸 آمریکا"),
        "GB" to LocaleHelper.loc("🇬🇧 UK", "🇬🇧 بریتانیا"),
        "DE" to LocaleHelper.loc("🇩🇪 Germany", "🇩🇪 آلمان"),
        "NL" to LocaleHelper.loc("🇳🇱 Netherlands", "🇳🇱 هلند"),
        "FR" to LocaleHelper.loc("🇫🇷 France", "🇫🇷 فرانسه"),
        "JP" to LocaleHelper.loc("🇯🇵 Japan", "🇯🇵 ژاپن"),
        "SG" to LocaleHelper.loc("🇸🇬 Singapore", "🇸🇬 سنگاپور"),
        "IN" to LocaleHelper.loc("🇮🇳 India", "🇮🇳 هند"),
        "CA" to LocaleHelper.loc("🇨🇦 Canada", "🇨🇦 کانادا"),
        "CH" to LocaleHelper.loc("🇨🇭 Switzerland", "🇨🇭 سوئیس"),
        "SE" to LocaleHelper.loc("🇸🇪 Sweden", "🇸🇪 سوئد"),
        "ES" to LocaleHelper.loc("🇪🇸 Spain", "🇪🇸 اسپانیا"),
        "IT" to LocaleHelper.loc("🇮🇹 Italy", "🇮🇹 ایتالیا"),
        "RO" to LocaleHelper.loc("🇷🇴 Romania", "🇷🇴 رومانی"),
        "BG" to LocaleHelper.loc("🇧🇬 Bulgaria", "🇧🇬 بلغارستان"),
        "HK" to LocaleHelper.loc("🇭🇰 Hong Kong", "🇭🇰 هنگ‌کنگ"),
        "AT" to LocaleHelper.loc("🇦🇹 Austria", "🇦🇹 اتریش"),
        "CZ" to LocaleHelper.loc("🇨🇿 Czech Republic", "🇨🇿 چک"),
        "FI" to LocaleHelper.loc("🇫🇮 Finland", "🇫🇮 فنلاند"),
        "NO" to LocaleHelper.loc("🇳🇴 Norway", "🇳🇴 نروژ"),
        "DK" to LocaleHelper.loc("🇩🇰 Denmark", "🇩🇰 دانمارک"),
    )

    private fun regionLabel(): String {
        val code = store.psiphonRegion
        return REGIONS.firstOrNull { it.first == code }?.second ?: if (code.isEmpty()) LocaleHelper.loc("Auto", "خودکار") else code
    }

    private fun pickRegion() {
        val labels = REGIONS.map { it.second }.toTypedArray()
        val codes = REGIONS.map { it.first }.toTypedArray()
        val current = codes.indexOf(store.psiphonRegion).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle(R.string.psiphon_region)
            .setSingleChoiceItems(labels, current) { d, i ->
                d.dismiss()
                if (store.psiphonRegion != codes[i]) {
                    store.psiphonRegion = codes[i]
                    changed = true
                    recreate()
                }
            }.show()
    }

    private fun protocolLabel() = getString(when (store.psiphonProtocol) {
        "direct" -> R.string.psiphon_proto_direct
        "cdn_fronting" -> R.string.psiphon_proto_cdn
        "conduit" -> R.string.psiphon_proto_conduit
        else -> R.string.psiphon_proto_auto
    })

    private fun pickProtocol() {
        val values = arrayOf("auto", "direct", "cdn_fronting", "conduit")
        val labels = arrayOf(
            getString(R.string.psiphon_proto_auto),
            getString(R.string.psiphon_proto_direct),
            getString(R.string.psiphon_proto_cdn),
            getString(R.string.psiphon_proto_conduit),
        )
        AlertDialog.Builder(this).setTitle(R.string.psiphon_connection_protocol)
            .setSingleChoiceItems(labels, values.indexOf(store.psiphonProtocol).coerceAtLeast(0)) { d, i ->
                d.dismiss()
                if (store.psiphonProtocol != values[i]) {
                    store.psiphonProtocol = values[i]
                    changed = true
                    recreate()
                }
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

    private fun actionRow(title: Int, desc: Int, onClick: () -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(14f), dp(14f), dp(10f), dp(14f))
        row.setBackgroundResource(R.drawable.bg_row)
        row.addView(titleView(title, desc), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val chev = ImageView(this)
        chev.setImageResource(R.drawable.ic_chevron)
        chev.setColorFilter(getColor(R.color.primary))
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

    private fun multiLineField(box: LinearLayout, title: Int, desc: Int, value: String, hint: String): EditText {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(dp(14f), dp(10f), dp(14f), dp(4f))
        val col = titleView(title, desc)
        wrap.addView(col)
        val e = EditText(this)
        e.setText(value)
        e.hint = hint
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        e.minLines = 2
        e.maxLines = 5
        e.textDirection = View.TEXT_DIRECTION_LTR
        e.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        e.typeface = Ui.regular(this)
        e.textSize = 12f
        wrap.addView(e)
        box.addView(wrap)
        return e
    }

    override fun onPause() {
        super.onPause()

        // V2Ray / OpenVPN fields
        dns?.let { d ->
            if (d.text.toString().trim() != store.dns) { store.dns = d.text.toString().trim(); changed = true }
        }
        mtu?.let { m ->
            val v = m.text.toString().toIntOrNull()?.coerceIn(1280, 9000)
            if (v != null && v != store.mtu) { store.mtu = v; changed = true }
        }
        pingUrl?.let { p ->
            val u = p.text.toString().trim()
            if (u.startsWith("http") && u != store.pingUrl) store.pingUrl = u
        }
        fragmentLength?.let { fl ->
            val v = fl.text.toString().trim()
            if (v.isNotEmpty() && v != store.fragmentLength) { store.fragmentLength = v; changed = true }
        }
        fragmentInterval?.let { fi ->
            val v = fi.text.toString().trim()
            if (v.isNotEmpty() && v != store.fragmentInterval) { store.fragmentInterval = v; changed = true }
        }
        fragmentPackets?.let { fp ->
            val v = fp.text.toString().trim()
            if (v.isNotEmpty() && v != store.fragmentPackets) { store.fragmentPackets = v; changed = true }
        }
        muxConcurrency?.let { mc ->
            val v = mc.text.toString().toIntOrNull()?.coerceIn(1, 1024)
            if (v != null && v != store.muxConcurrency) { store.muxConcurrency = v; changed = true }
        }
        muxXudpConcurrency?.let { mx ->
            val v = mx.text.toString().toIntOrNull()?.coerceIn(1, 1024)
            if (v != null && v != store.muxXudpConcurrency) { store.muxXudpConcurrency = v; changed = true }
        }
        sniSpoof?.let { ss ->
            val v = ss.text.toString().trim()
            if (v != store.sniSpoof) { store.sniSpoof = v; changed = true }
        }

        // Psiphon fields
        cdnEdgeIps?.let { e ->
            val v = e.text.toString().trim()
            if (v != store.psiphonCdnEdgeIps) { store.psiphonCdnEdgeIps = v; changed = true }
        }
        cdnSniHostnames?.let { s ->
            val v = s.text.toString().trim()
            if (v != store.psiphonCdnSniHostnames) { store.psiphonCdnSniHostnames = v; changed = true }
        }
        shareSocksPortField?.let { e ->
            val v = e.text.toString().trim().toIntOrNull() ?: 0
            if (v != store.psiphonShareSocksPort) { store.psiphonShareSocksPort = v; changed = true }
        }
        shareHttpPortField?.let { e ->
            val v = e.text.toString().trim().toIntOrNull() ?: 0
            if (v != store.psiphonShareHttpPort) { store.psiphonShareHttpPort = v; changed = true }
        }

        if (changed && VpnState.running) {
            Toast.makeText(this, R.string.reconnect_needed, Toast.LENGTH_LONG).show()
            changed = false
        }
    }

    private fun getWifiIp(): String? {
        try {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return null
            for (iface in interfaces) {
                if (iface.isLoopback || !iface.isUp) continue
                for (addr in iface.inetAddresses) {
                    if (addr is java.net.Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress
                    }
                }
            }
        } catch (_: Exception) {}
        return null
    }

    companion object {
        const val TELEGRAM_URL = "https://t.me/IranUnlocked"
    }
}
