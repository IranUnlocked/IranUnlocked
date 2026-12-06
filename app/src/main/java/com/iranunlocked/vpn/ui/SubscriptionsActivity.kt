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

class SubscriptionsActivity : Activity() {

    private lateinit var store: Store
    private var subs: List<Subscription> = emptyList()
    private val main = Handler(Looper.getMainLooper())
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
            v.findViewById<TextView>(R.id.delay).textSize = 11f
            return v
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        store = Store.get(this)
        val list = ListView(this)
        list.divider = null
        list.setPadding(0, 16, 0, 16)
        list.clipToPadding = false
        list.adapter = adapter
        setContentView(list)
        list.setOnItemClickListener { _, _, pos, _ -> showEditDialog(this, subs[pos]) { refresh() } }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            val s = subs[pos]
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

    private fun refresh() {
        subs = store.subscriptions()
        adapter.notifyDataSetChanged()
    }

    private fun update(list: List<Subscription>) {
        Toast.makeText(this, R.string.updating, Toast.LENGTH_SHORT).show()
        Thread {
            val results = list.map { SubscriptionUpdater.update(this, it) }
            main.post {
                refresh()
                val msg = results.joinToString("\n") {
                    if (it.error == null) getString(R.string.sub_result, it.sub.name, it.count)
                    else getString(R.string.sub_error, it.sub.name, it.error)
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, R.string.add_subscription).setIcon(R.drawable.ic_add)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, 2, 1, R.string.update_subs).setIcon(R.drawable.ic_refresh)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            1 -> showEditDialog(this, null) { refresh(); update(store.subscriptions().takeLast(1)) }
            2 -> update(store.subscriptions().filter { it.enabled })
            else -> return super.onOptionsItemSelected(item)
        }
        return true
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
