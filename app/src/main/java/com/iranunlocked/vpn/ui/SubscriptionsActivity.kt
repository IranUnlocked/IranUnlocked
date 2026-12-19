package com.iranunlocked.vpn.ui

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.App
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.data.Subscription
import com.iranunlocked.vpn.data.SubscriptionUpdater
import java.text.DateFormat
import java.util.Date

/**
 * Subscriptions, split into two sections — V2Ray and OpenVPN — each with its own update button,
 * so the two engines can be refreshed independently.
 */
class SubscriptionsActivity : BaseActivity() {

    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        container.setPadding(Ui.dp(this, 4f), 0, Ui.dp(this, 4f), Ui.dp(this, 20f))
        scroll.addView(container)

        setContentView(screen(R.string.subscriptions, scroll,
            R.drawable.ic_add to { showEditDialog(this, null) { rebuildAll(); update(store.subscriptions().takeLast(1)) } }))

        // fetch the latest free-subs list from the remote file, then rebuild
        Thread {
            if (SubscriptionUpdater.refreshFreeSubsIndex(this)) runOnUiThread { rebuildAll() }
        }.start()

        rebuildAll()
    }

    override fun onDataChanged() { rebuildAll() }

    // ------------------------------------------------------------ sections

    /** Rebuilds both sections from scratch. */
    private fun rebuildAll() {
        container.removeAllViews()
        val userSubs = store.subscriptions().filter { it.url !in App.hiddenSubs(this) }

        // ---- OpenVPN section (shown first) ----
        container.addView(sectionLabel(R.string.sect_ovpn))
        container.addView(builtinRow(getString(R.string.default_ovpn_sub_title), getString(R.string.default_sub_desc), App.DEFAULT_OVPN_SUB))
        for (s in userSubs.filter { isOvpnSub(it) }) container.addView(userSubRow(s))
        container.addView(updateButton(R.string.update_ovpn) { updateEngineSubs("openvpn") })

        // ---- V2Ray section ----
        container.addView(sectionLabel(R.string.sect_v2ray))
        container.addView(builtinRow(getString(R.string.default_sub_title), getString(R.string.default_sub_desc), App.DEFAULT_SUB))
        for (s in userSubs.filter { !isOvpnSub(it) }) container.addView(userSubRow(s))
        container.addView(freeSubsLabel())
        for ((name, url) in App.freeSubsList(this)) container.addView(builtinRow(name, hostOf(url), url))
        container.addView(updateButton(R.string.update_v2ray) { updateEngineSubs("v2ray") })
    }

    private fun isOvpnSub(s: Subscription): Boolean =
        s.url == App.DEFAULT_OVPN_SUB || store.profiles().any { it.subscriptionId == s.id && it.isOpenVpn }

    private fun hostOf(url: String): String =
        try { android.net.Uri.parse(url).host ?: url } catch (_: Exception) { url }

    // ------------------------------------------------------------ rows

    private fun sectionLabel(res: Int): View {
        val d = resources.displayMetrics.density
        val t = TextView(this)
        t.setText(res)
        t.textSize = 12f
        t.typeface = Ui.bold(this)
        t.setTextColor(getColor(R.color.primary))
        t.setPadding((20 * d).toInt(), (18 * d).toInt(), (20 * d).toInt(), (6 * d).toInt())
        return t
    }

    private fun freeSubsLabel(): View {
        val d = resources.displayMetrics.density
        val t = TextView(this)
        t.setText(R.string.free_subs)
        t.textSize = 11f
        t.typeface = Ui.bold(this)
        t.setTextColor(getColor(R.color.text_secondary))
        t.setPadding((20 * d).toInt(), (14 * d).toInt(), (20 * d).toInt(), (4 * d).toInt())
        return t
    }

    /** A built-in subscription row (default or free): shown as a labelled on/off switch. */
    private fun builtinRow(name: String, desc: String, url: String): View {
        val d = resources.displayMetrics.density
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setBackgroundResource(R.drawable.bg_card)
        row.setPadding((16 * d).toInt(), (12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins((12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
        row.layoutParams = lp

        val logo = android.widget.ImageView(this)
        logo.setImageResource(R.drawable.logo)
        row.addView(logo, LinearLayout.LayoutParams((40 * d).toInt(), (40 * d).toInt()))
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.setPadding((12 * d).toInt(), 0, (8 * d).toInt(), 0)
        val t1 = TextView(this)
        t1.text = name
        t1.textSize = 14f
        t1.typeface = Ui.bold(this)
        t1.setTextColor(getColor(R.color.text))
        val t2 = TextView(this)
        val sub = store.subscriptions().firstOrNull { it.url == url }
        val count = if (sub != null) store.profiles().count { it.subscriptionId == sub.id } else 0
        t2.text = if (count > 0) desc + "  ·  " + getString(R.string.servers_count, count) else desc
        t2.textSize = 11f
        t2.typeface = Ui.regular(this)
        t2.setTextColor(getColor(R.color.text_secondary))
        texts.addView(t1); texts.addView(t2)
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))

        val sw = android.widget.Switch(this)
        sw.isChecked = store.subscriptions().firstOrNull { it.url == url }?.enabled ?: false
        sw.setOnCheckedChangeListener { _, on -> setBuiltinSub(url, name, on) }
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        return row
    }

    private fun setBuiltinSub(url: String, name: String, on: Boolean) {
        val list = store.subscriptions()
        var sub = list.firstOrNull { it.url == url }
        if (sub == null) {
            sub = Subscription(name = name, url = url)
            list.add(0, sub)
        }
        sub.enabled = on
        store.saveSubscriptions(list)
        if (on) {
            update(listOf(sub))
        } else {
            val ids = store.profiles().filter { it.subscriptionId == sub.id }.map { it.id }.toSet()
            if (store.selectedId in ids) store.selectedId = null
            ids.forEach { com.iranunlocked.vpn.core.OvpnConfig.delete(this, it) }
            store.saveProfiles(store.profiles().filter { it.id !in ids })
        }
    }

    /** A user-added subscription row: name, server count, URL and last-update time. */
    private fun userSubRow(s: Subscription): View {
        val v = layoutInflater.inflate(R.layout.item_profile, container, false)
        val count = store.profiles().count { it.subscriptionId == s.id }
        v.findViewById<TextView>(R.id.name).text = s.name
        v.findViewById<TextView>(R.id.type).text = getString(R.string.servers_count, count)
        v.findViewById<TextView>(R.id.address).text = s.url
        val du = v.findViewById<TextView>(R.id.delay)
        du.text = if (s.lastUpdate > 0)
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(s.lastUpdate)) else ""
        du.setTextColor(getColor(R.color.text_secondary))
        du.textSize = 10f
        v.setOnClickListener { showEditDialog(this, s) { rebuildAll() } }
        v.setOnLongClickListener {
            AlertDialog.Builder(this).setTitle(s.name)
                .setItems(arrayOf(getString(R.string.update), getString(R.string.edit), getString(R.string.delete))) { _, w ->
                    when (w) {
                        0 -> update(listOf(s))
                        1 -> showEditDialog(this, s) { rebuildAll() }
                        2 -> {
                            store.saveSubscriptions(store.subscriptions().filter { it.id != s.id })
                            store.saveProfiles(store.profiles().filter { it.subscriptionId != s.id })
                            rebuildAll()
                        }
                    }
                }.show()
            true
        }
        return v
    }

    /** A full-width update button for one engine's subscriptions. */
    private fun updateButton(textRes: Int, onClick: () -> Unit): View {
        val d = resources.displayMetrics.density
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        row.setBackgroundResource(R.drawable.bg_card)
        row.setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins((12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
        row.layoutParams = lp

        val icon = android.widget.ImageView(this)
        icon.setImageResource(R.drawable.ic_refresh)
        icon.setColorFilter(getColor(R.color.primary))
        row.addView(icon, LinearLayout.LayoutParams((20 * d).toInt(), (20 * d).toInt()))

        val t = TextView(this)
        t.setText(textRes)
        t.textSize = 13f
        t.typeface = Ui.bold(this)
        t.setTextColor(getColor(R.color.primary))
        t.setPadding((8 * d).toInt(), 0, 0, 0)
        row.addView(t)

        row.setOnClickListener { onClick() }
        return row
    }

    // ------------------------------------------------------------ actions

    /** Updates only the enabled subscriptions belonging to the given engine. */
    private fun updateEngineSubs(engine: String) {
        val list = store.subscriptions().filter {
            it.enabled && it.url.isNotBlank() && SubscriptionUpdater.engineOf(this, it) == engine
        }
        if (list.isEmpty()) { toast(getString(R.string.subs_none_on)); return }
        update(list)
    }

    private fun update(list: List<Subscription>) {
        if (list.isEmpty()) return
        toast(getString(R.string.updating))
        Thread {
            val results = list.map { SubscriptionUpdater.update(this, it) }
            main.post {
                rebuildAll()
                val msg = results.joinToString("\n") {
                    if (it.error != null && it.count > 0)
                        getString(R.string.sub_result_partial, it.sub.name, it.count, it.error)
                    else if (it.error == null)
                        getString(R.string.sub_result, it.sub.name, it.count)
                    else
                        getString(R.string.sub_error, it.sub.name, it.error)
                }
                toast(msg)
            }
        }.start()
    }

    companion object {
        /** Add (sub == null) or edit a subscription. */
        fun showEditDialog(activity: Activity, sub: Subscription?, onSaved: () -> Unit) {
            val store = Store.get(activity)
            val d = activity.resources.displayMetrics.density
            val box = LinearLayout(activity)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
            val name = EditText(activity)
            name.hint = activity.getString(R.string.name)
            name.setSingleLine()
            name.setText(sub?.name ?: "")
            val url = EditText(activity)
            url.hint = activity.getString(R.string.url)
            url.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            url.textDirection = View.TEXT_DIRECTION_LTR
            url.setText(sub?.url ?: "")
            box.addView(name)
            box.addView(url)
            AlertDialog.Builder(activity)
                .setTitle(if (sub == null) R.string.add_subscription else R.string.edit)
                .setView(box)
                .setPositiveButton(R.string.save) { _, _ ->
                    val u = url.text.toString().trim()
                    if (u.isEmpty()) return@setPositiveButton
                    val n = name.text.toString().trim().ifEmpty { android.net.Uri.parse(u).host ?: "Sub" }
                    val list = store.subscriptions()
                    if (sub == null) {
                        list.add(Subscription(name = n, url = u))
                    } else {
                        list.firstOrNull { it.id == sub.id }?.let { it.name = n; it.url = u }
                    }
                    store.saveSubscriptions(list)
                    onSaved()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }
}
