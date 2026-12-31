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
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.service.VpnState

class PsiphonSettingsActivity : BaseActivity() {

    private lateinit var cdnEdgeIps: EditText
    private lateinit var cdnSniHostnames: EditText
    private var changed = false

    private fun dp(v: Float) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16f), dp(4f), dp(24f), dp(24f))

        // ---- Egress Region (Country)
        box.addView(section(R.string.psiphon_region_section))
        val regionCard = card()
        regionCard.addView(choiceRow(R.string.psiphon_region, regionLabel()) { pickRegion() })
        box.addView(regionCard)

        // ---- Connection Protocol
        box.addView(section(R.string.psiphon_protocol_section))
        val proto = card()
        proto.addView(choiceRow(R.string.psiphon_connection_protocol, protocolLabel()) { pickProtocol() })
        proto.addView(divider())
        proto.addView(switchRow(R.string.psiphon_beast_mode, R.string.psiphon_beast_mode_desc, store.psiphonBeastMode) {
            store.psiphonBeastMode = it; changed = true
        })
        box.addView(proto)

        // ---- CDN Fronting
        box.addView(section(R.string.psiphon_cdn_fronting))
        val cdn = card()
        val cdnDesc = TextView(this).apply {
            setText(R.string.psiphon_cdn_fronting_desc)
            textSize = 11f
            typeface = Ui.regular(this@PsiphonSettingsActivity)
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

        // ---- SNI Scanner
        box.addView(section(R.string.psiphon_sni_scanner))
        val scanner = card()
        scanner.addView(actionRow(R.string.psiphon_sni_scanner_start, R.string.psiphon_sni_scanner_desc) {
            startActivity(Intent(this, SniScannerActivity::class.java))
        })
        box.addView(scanner)

        // ---- Network Sharing
        box.addView(section(R.string.psiphon_network_sharing))
        val net = card()
        val netDesc = TextView(this).apply {
            setText(R.string.psiphon_network_sharing_desc)
            textSize = 11f
            typeface = Ui.regular(this@PsiphonSettingsActivity)
            setTextColor(getColor(R.color.text_secondary))
            setPadding(dp(14f), dp(10f), dp(14f), dp(6f))
        }
        net.addView(netDesc)
        net.addView(divider())
        net.addView(switchRow(R.string.psiphon_share_proxy, R.string.psiphon_share_proxy_desc, store.psiphonNetworkShare) {
            store.psiphonNetworkShare = it; changed = true
        })
        box.addView(net)

        val scroll = ScrollView(this)
        scroll.addView(box)
        setContentView(screen(R.string.psiphon_settings_title, scroll))
    }

    // ------------------------------------------------------------ region picker

    // Psiphon-supported egress regions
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

    // ------------------------------------------------------------ protocol picker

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
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f))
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
        sw.setOnCheckedChangeListener { _, c -> onChange(c) }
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
        val edges = cdnEdgeIps.text.toString().trim()
        if (edges != store.psiphonCdnEdgeIps) { store.psiphonCdnEdgeIps = edges; changed = true }
        val sni = cdnSniHostnames.text.toString().trim()
        if (sni != store.psiphonCdnSniHostnames) { store.psiphonCdnSniHostnames = sni; changed = true }
        if (changed && VpnState.running) {
            Toast.makeText(this, R.string.reconnect_needed, Toast.LENGTH_LONG).show()
            changed = false
        }
    }
}
