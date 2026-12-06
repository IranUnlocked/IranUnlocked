package com.iranunlocked.vpn.ui

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.core.XrayCore
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.service.VpnState

class SettingsActivity : Activity() {

    private lateinit var store: Store
    private lateinit var dns: EditText
    private lateinit var mtu: EditText
    private lateinit var pingUrl: EditText
    private var changed = false
    private var density = 1f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        store = Store.get(this)
        density = resources.displayMetrics.density

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val p = dp(16)
        box.setPadding(p, p, p, p)

        box.addView(switch(R.string.bypass_iran, R.string.bypass_iran_desc, store.bypassIran) { store.bypassIran = it })
        box.addView(switch(R.string.block_quic, R.string.block_quic_desc, store.blockQuic) { store.blockQuic = it })
        box.addView(switch(R.string.block_ads, 0, store.blockAds) { store.blockAds = it })
        box.addView(switch(R.string.ipv6, 0, store.ipv6) { store.ipv6 = it })
        box.addView(switch(R.string.auto_update_subs, 0, store.autoUpdateSubs) { store.autoUpdateSubs = it })

        dns = field(box, R.string.dns_servers, store.dns, InputType.TYPE_CLASS_TEXT)
        mtu = field(box, R.string.mtu, store.mtu.toString(), InputType.TYPE_CLASS_NUMBER)
        pingUrl = field(box, R.string.ping_url, store.pingUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)

        val version = TextView(this)
        version.setPadding(0, dp(24), 0, 0)
        version.setTextColor(getColor(R.color.text_secondary))
        version.textSize = 12f
        version.text = getString(R.string.core_version, "…")
        box.addView(version)
        Thread {
            val v = XrayCore.version(this)
            runOnUiThread { version.text = getString(R.string.core_version, v) }
        }.start()

        val scroll = ScrollView(this)
        scroll.addView(box)
        setContentView(scroll)
    }

    private fun dp(v: Int) = (v * density).toInt()

    private fun switch(title: Int, desc: Int, value: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.setPadding(0, dp(10), 0, dp(10))
        val sw = Switch(this)
        sw.setText(title)
        sw.textSize = 15f
        sw.isChecked = value
        sw.setOnCheckedChangeListener { _, checked -> onChange(checked); changed = true }
        row.addView(sw)
        if (desc != 0) {
            val d = TextView(this)
            d.setText(desc)
            d.textSize = 12f
            d.setTextColor(getColor(R.color.text_secondary))
            row.addView(d)
        }
        return row
    }

    private fun field(box: LinearLayout, title: Int, value: String, type: Int): EditText {
        val t = TextView(this)
        t.setText(title)
        t.setPadding(0, dp(14), 0, 0)
        t.textSize = 13f
        t.setTextColor(getColor(R.color.text_secondary))
        box.addView(t)
        val e = EditText(this)
        e.setText(value)
        e.inputType = type
        e.textDirection = View.TEXT_DIRECTION_LTR
        e.setSingleLine()
        box.addView(e)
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

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }
}
