package com.iranunlocked.vpn.ui

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.data.Subscription
import com.iranunlocked.vpn.data.SubscriptionUpdater
import java.text.DateFormat
import java.util.Date

class SubscriptionsActivity : BaseActivity() {

    private var subs: List<Subscription> = emptyList()
    private lateinit var header: LinearLayout
    private val adapter = object : BaseAdapter() {
        override fun getCount() = subs.size
        override fun getItem(position: Int) = subs[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.item_profile, parent, false)
            val s = subs[position]
            val count = store.profiles().count { it.subscriptionId == s.id }
            v.findViewById<TextView>(R.id.name).text = s.name
            v.findViewById<TextView>(R.id.type).text = getString(R.string.servers_count, count)
            v.findViewById<TextView>(R.id.address).text = s.url
            v.findViewById<TextView>(R.id.delay).text =
                if (s.lastUpdate > 0) DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(s.lastUpdate)) else ""
            v.findViewById<TextView>(R.id.delay).setTextColor(getColor(R.color.text_secondary))
            v.findViewById<TextView>(R.id.delay).textSize = 10f
            return v
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val list = ListView(this)
        list.divider = null
        list.clipToPadding = false
        list.setPadding(Ui.dp(this, 12f), 0, Ui.dp(this, 12f), Ui.dp(this, 16f))

        header = LinearLayout(this)
        header.orientation = LinearLayout.VERTICAL
        buildHeaderRows()
        list.addHeaderView(header, null, false)
        list.adapter = adapter

        // fetch the latest free-subs list from the remote file, then rebuild the toggles
        Thread {
            if (com.iranunlocked.vpn.data.SubscriptionUpdater.refreshFreeSubsIndex(this)) {
                runOnUiThread { buildHeaderRows(); refresh() }
            }
        }.start()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(screen(R.string.subscriptions, root,
            R.drawable.ic_add to { showEditDialog(this, null) { refresh(); update(store.subscriptions().takeLast(1)) } },
            R.drawable.ic_refresh to { update(store.subscriptions().filter { it.enabled }) }))
        list.setOnItemClickListener { _, _, pos, _ ->
            val i = pos - list.headerViewsCount
            if (i in subs.indices) showEditDialog(this, subs[i]) { refresh() }
        }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            val i = pos - list.headerViewsCount
            if (i !in subs.indices) return@setOnItemLongClickListener true
            val s = subs[i]
            AlertDialog.Builder(this).setTitle(s.name)
                .setItems(arrayOf(getString(R.string.update), getString(R.string.edit), getString(R.string.delete))) { _, w ->
                    when (w) {
                        0 -> update(listOf(s))
                        1 -> showEditDialog(this, s) { refresh() }
                        2 -> {
                            store.saveSubscriptions(store.subscriptions().filter { it.id != s.id })
                            store.saveProfiles(store.profiles().filter { it.subscriptionId != s.id })
                            refresh()
                        }
                    }
                }.show()
            true
        }
        refresh()
    }

    /** The built-in IranUnlocked subscription is not listed; users can only switch it on or off. */
    private fun hostOf(url: String): String =
        try { android.net.Uri.parse(url).host ?: url } catch (_: Exception) { url }

    private fun freeSubsLabel(): View {
        val d = resources.displayMetrics.density
        val t = TextView(this)
        t.setText(R.string.free_subs)
        t.textSize = 11f
        t.typeface = Ui.bold(this)
        t.setTextColor(getColor(R.color.primary))
        t.setPadding((20 * d).toInt(), (16 * d).toInt(), (20 * d).toInt(), (6 * d).toInt())
        return t
    }

    /** A built-in subscription row (default or free): shown as a labelled on/off switch. */
    private fun builtinRow(name: String, desc: String, url: String): View {
        val d = resources.displayMetrics.density
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = android.view.Gravity.CENTER_VERTICAL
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
        t2.text = desc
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

    /** (Re)builds the pinned header: default subs + the current free-subs toggles. */
    private fun buildHeaderRows() {
        header.removeAllViews()
        header.addView(builtinRow(getString(R.string.default_sub_title), getString(R.string.default_sub_desc), com.iranunlocked.vpn.App.DEFAULT_SUB))
        header.addView(builtinRow(getString(R.string.default_ovpn_sub_title), getString(R.string.default_sub_desc), com.iranunlocked.vpn.App.DEFAULT_OVPN_SUB))
        header.addView(ovpnUpdateRow())
        header.addView(freeSubsLabel())
        for ((name, url) in com.iranunlocked.vpn.App.freeSubsList(this))
            header.addView(builtinRow(name, hostOf(url), url))
    }

    /** A dedicated button to refresh only the OpenVPN subscription(s), on demand. */
    private fun ovpnUpdateRow(): View {
        val d = resources.displayMetrics.density
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = android.view.Gravity.CENTER
        row.setBackgroundResource(R.drawable.bg_card)
        row.setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins((12 * d).toInt(), 0, (12 * d).toInt(), (8 * d).toInt())
        row.layoutParams = lp

        val icon = android.widget.ImageView(this)
        icon.setImageResource(R.drawable.ic_refresh)
        icon.setColorFilter(getColor(R.color.primary))
        row.addView(icon, LinearLayout.LayoutParams((20 * d).toInt(), (20 * d).toInt()))

        val t = TextView(this)
        t.setText(R.string.update_ovpn)
        t.textSize = 13f
        t.typeface = Ui.bold(this)
        t.setTextColor(getColor(R.color.primary))
        t.setPadding((8 * d).toInt(), 0, 0, 0)
        row.addView(t)

        row.setOnClickListener { updateOvpnSubs() }
        return row
    }

    /** Updates every enabled OpenVPN subscription (the default one, or any that yields .ovpn servers). */
    private fun updateOvpnSubs() {
        val ovpn = store.subscriptions().filter { s ->
            s.enabled && (s.url == com.iranunlocked.vpn.App.DEFAULT_OVPN_SUB ||
                store.profiles().any { it.subscriptionId == s.id && it.isOpenVpn })
        }
        if (ovpn.isEmpty()) { toast(getString(R.string.ovpn_sub_off)); return }
        update(ovpn)
    }

    private fun refresh() {
        subs = store.subscriptions().filter { it.url !in com.iranunlocked.vpn.App.hiddenSubs(this) }
        adapter.notifyDataSetChanged()
    }

    private fun update(list: List<Subscription>) {
        toast(getString(R.string.updating))
        Thread {
            val results = list.map { SubscriptionUpdater.update(this, it) }
            main.post {
                refresh()
                val msg = results.joinToString("\n") {
                    if (it.error == null) getString(R.string.sub_result, it.sub.name, it.count)
                    else getString(R.string.sub_error, it.sub.name, it.error)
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
