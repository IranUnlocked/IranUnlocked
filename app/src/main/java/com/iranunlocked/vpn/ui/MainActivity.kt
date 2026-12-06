package com.iranunlocked.vpn.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.core.LinkParser
import com.iranunlocked.vpn.core.XrayCore
import com.iranunlocked.vpn.data.Profile
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.data.Subscription
import com.iranunlocked.vpn.data.SubscriptionUpdater
import com.iranunlocked.vpn.service.VpnState
import com.iranunlocked.vpn.service.XrayVpnService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var listView: ListView
    private lateinit var emptyView: TextView
    private lateinit var groupBar: LinearLayout
    private lateinit var connectButton: FrameLayout
    private lateinit var connectIcon: ImageView
    private lateinit var statusText: TextView
    private lateinit var serverText: TextView
    private lateinit var infoText: TextView

    private val main = Handler(Looper.getMainLooper())
    private var all: List<Profile> = emptyList()
    private var visible: List<Profile> = emptyList()
    private var group = GROUP_ALL
    private val testing = ConcurrentHashMap.newKeySet<String>()
    private var pingGeneration = 0
    private var pendingConnectAfterPermission = false
    private val adapter = ProfileAdapter()

    private val stateListener: () -> Unit = { renderState() }
    private val ticker = object : Runnable {
        override fun run() {
            renderTimer()
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store.get(this)

        listView = findViewById(R.id.list)
        emptyView = findViewById(R.id.empty)
        groupBar = findViewById(R.id.groupBar)
        connectButton = findViewById(R.id.connectButton)
        connectIcon = findViewById(R.id.connectIcon)
        statusText = findViewById(R.id.statusText)
        serverText = findViewById(R.id.serverText)
        infoText = findViewById(R.id.infoText)

        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, pos, _ -> onProfileClick(visible[pos]) }
        listView.setOnItemLongClickListener { _, _, pos, _ -> onProfileLongClick(visible[pos]); true }
        connectButton.setOnClickListener { toggleConnection() }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), REQ_NOTIF)
        }

        reload()
        handleIntent(intent)

        if (!autoUpdated && store.autoUpdateSubs && store.subscriptions().isNotEmpty()) {
            autoUpdated = true
            updateSubscriptions(silent = true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        VpnState.addListener(stateListener)
        reload()
        renderState()
        main.post(ticker)
    }

    override fun onPause() {
        VpnState.removeListener(stateListener)
        main.removeCallbacks(ticker)
        super.onPause()
    }

    // ------------------------------------------------------------------ data

    private fun reload() {
        all = store.profiles()
        if (group != GROUP_ALL && group != GROUP_MANUAL && store.subscriptions().none { it.id == group }) group = GROUP_ALL
        renderGroups()
        applyFilter()
    }

    private fun applyFilter() {
        var list = when (group) {
            GROUP_ALL -> all
            GROUP_MANUAL -> all.filter { it.subscriptionId.isEmpty() }
            else -> all.filter { it.subscriptionId == group }
        }
        if (store.sortByPing) {
            list = list.sortedWith(compareBy<Profile> { delayRank(it.delay) }.thenBy { if (it.delay > 0) it.delay else 0 })
        }
        visible = list
        adapter.notifyDataSetChanged()
        emptyView.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun delayRank(d: Long) = when {
        d > 0 -> 0
        d == -1L -> 1
        else -> 2
    }

    private fun renderGroups() {
        groupBar.removeAllViews()
        val groups = ArrayList<Pair<String, String>>()
        groups.add(GROUP_ALL to getString(R.string.all) + " (" + all.size + ")")
        val manualCount = all.count { it.subscriptionId.isEmpty() }
        if (manualCount > 0) groups.add(GROUP_MANUAL to getString(R.string.manual) + " ($manualCount)")
        for (s in store.subscriptions()) {
            groups.add(s.id to s.name.ifEmpty { "Sub" } + " (" + all.count { it.subscriptionId == s.id } + ")")
        }
        val d = resources.displayMetrics.density
        for ((id, label) in groups) {
            val tv = TextView(this)
            tv.text = label
            tv.textSize = 13f
            tv.setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt())
            val on = id == group
            tv.setBackgroundResource(if (on) R.drawable.bg_chip_on else R.drawable.bg_chip)
            tv.setTextColor(if (on) 0xFFFFFFFF.toInt() else getColor(R.color.text))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins((4 * d).toInt(), (2 * d).toInt(), (4 * d).toInt(), (6 * d).toInt())
            tv.layoutParams = lp
            tv.setOnClickListener { group = id; renderGroups(); applyFilter() }
            groupBar.addView(tv)
        }
    }

    // ------------------------------------------------------------------ connection

    private fun renderState() {
        val selected = store.profile(store.selectedId)
        when (VpnState.status) {
            VpnState.Status.CONNECTED -> {
                connectButton.setBackgroundResource(R.drawable.bg_connect_on)
                statusText.setText(R.string.connected)
                statusText.setTextColor(getColor(R.color.good))
            }
            VpnState.Status.CONNECTING -> {
                connectButton.setBackgroundResource(R.drawable.bg_connect_wait)
                statusText.setText(R.string.connecting)
                statusText.setTextColor(getColor(R.color.mid))
            }
            VpnState.Status.STOPPED -> {
                connectButton.setBackgroundResource(R.drawable.bg_connect_off)
                statusText.setText(R.string.not_connected)
                statusText.setTextColor(getColor(R.color.text))
                VpnState.lastError?.let { infoText.text = getString(R.string.error_prefix, it) }
            }
        }
        serverText.text = selected?.name ?: getString(R.string.no_server_selected)
        renderTimer()
        adapter.notifyDataSetChanged()
    }

    private fun renderTimer() {
        if (VpnState.status == VpnState.Status.CONNECTED) {
            val s = (System.currentTimeMillis() - VpnState.connectedAt) / 1000
            infoText.text = String.format(java.util.Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
        } else if (VpnState.status == VpnState.Status.STOPPED && VpnState.lastError == null) {
            infoText.setText(R.string.tap_to_connect)
        }
    }

    private fun toggleConnection() {
        if (VpnState.status != VpnState.Status.STOPPED) {
            XrayVpnService.stop(this)
            return
        }
        if (store.profile(store.selectedId) == null) {
            val first = visible.firstOrNull() ?: run { toast(getString(R.string.no_server_selected)); return }
            store.selectedId = first.id
        }
        connect()
    }

    private fun connect() {
        val prepare = VpnService.prepare(this)
        if (prepare != null) {
            pendingConnectAfterPermission = true
            startActivityForResult(prepare, REQ_VPN)
        } else {
            XrayVpnService.start(this)
        }
    }

    private fun onProfileClick(p: Profile) {
        val changed = store.selectedId != p.id
        store.selectedId = p.id
        renderState()
        if (changed && VpnState.status != VpnState.Status.STOPPED) connect() // switch server live
    }

    // ------------------------------------------------------------------ profile actions

    private fun onProfileLongClick(p: Profile) {
        val items = arrayOf(
            getString(R.string.test_ping), getString(R.string.copy_link), getString(R.string.share_link),
            getString(R.string.show_qr), getString(R.string.delete)
        )
        AlertDialog.Builder(this)
            .setTitle(p.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> ping(listOf(p))
                    1 -> { copy(p.link); toast(getString(R.string.copied)) }
                    2 -> startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, p.link), null))
                    3 -> showQr(p)
                    4 -> { store.deleteProfile(p.id); reload(); renderState() }
                }
            }.show()
    }

    private fun showQr(p: Profile) {
        try {
            val iv = ImageView(this)
            val pad = (16 * resources.displayMetrics.density).toInt()
            iv.setPadding(pad, pad, pad, pad)
            iv.setImageBitmap(QrUtil.encode(p.link))
            AlertDialog.Builder(this).setTitle(p.name).setView(iv).setPositiveButton(R.string.ok, null).show()
        } catch (e: Exception) {
            toast(e.message ?: "QR error")
        }
    }

    private fun copy(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("config", text))
    }

    // ------------------------------------------------------------------ import

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val text = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return
        intent.action = null // don't import twice on rotation
        importText(text)
    }

    private fun importFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this)?.toString() else null
        if (text.isNullOrBlank()) { toast(getString(R.string.nothing_found)); return }
        importText(text)
    }

    /** Accepts config links, a list of links, base64 subscription content, or a subscription URL. */
    fun importText(text: String) {
        val profiles = LinkParser.parseMany(text)
        if (profiles.isNotEmpty()) {
            val added = store.addProfiles(profiles)
            if (store.profile(store.selectedId) == null) store.selectedId = profiles.first().id
            group = GROUP_ALL
            reload(); renderState()
            toast(getString(R.string.added_n, added))
            return
        }
        val url = text.trim()
        if (url.startsWith("http://") || url.startsWith("https://")) {
            val sub = Subscription(name = android.net.Uri.parse(url).host ?: "Sub", url = url)
            store.saveSubscriptions(store.subscriptions() + sub)
            updateSubscriptions(silent = false)
            return
        }
        toast(getString(R.string.nothing_found))
    }

    private fun showAddMenu() {
        val items = arrayOf(
            getString(R.string.from_clipboard), getString(R.string.scan_qr),
            getString(R.string.qr_from_image), getString(R.string.add_subscription)
        )
        AlertDialog.Builder(this).setTitle(R.string.add_config).setItems(items) { _, which ->
            when (which) {
                0 -> importFromClipboard()
                1 -> startActivityForResult(Intent(this, ScanActivity::class.java), REQ_SCAN)
                2 -> startActivityForResult(
                    Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), REQ_IMAGE)
                3 -> SubscriptionsActivity.showEditDialog(this, null) { updateSubscriptions(silent = false) }
            }
        }.show()
    }

    // ------------------------------------------------------------------ subscriptions

    private fun updateSubscriptions(silent: Boolean) {
        if (!silent) toast(getString(R.string.updating))
        Thread {
            val results = SubscriptionUpdater.updateAll(this)
            main.post {
                if (isFinishing) return@post
                reload(); renderState()
                if (!silent || results.any { it.error != null }) {
                    val msg = results.joinToString("\n") {
                        if (it.error == null) getString(R.string.sub_result, it.sub.name, it.count)
                        else getString(R.string.sub_error, it.sub.name, it.error)
                    }
                    if (msg.isNotEmpty()) toast(msg)
                }
            }
        }.start()
    }

    // ------------------------------------------------------------------ ping

    private fun ping(targets: List<Profile>, then: (() -> Unit)? = null) {
        if (targets.isEmpty()) return
        val gen = ++pingGeneration
        val url = store.pingUrl
        val results = ConcurrentHashMap<String, Long>()
        val left = AtomicInteger(targets.size)
        targets.forEach { testing.add(it.id) }
        adapter.notifyDataSetChanged()
        val pool = Executors.newFixedThreadPool(8)
        for (p in targets) {
            pool.execute {
                val d = if (gen == pingGeneration) XrayCore.measureDelay(this, p, url) else -1L
                results[p.id] = d
                main.post {
                    p.delay = d
                    all.firstOrNull { it.id == p.id }?.delay = d
                    testing.remove(p.id)
                    adapter.notifyDataSetChanged()
                }
                if (left.decrementAndGet() == 0) {
                    store.updateDelays(results)
                    main.post {
                        if (isFinishing) return@post
                        reload()
                        then?.invoke()
                    }
                }
            }
        }
        pool.shutdown()
    }

    private fun connectFastest() {
        ping(visible) {
            val best = visible.filter { it.delay > 0 }.minByOrNull { it.delay }
            if (best == null) {
                toast(getString(R.string.no_tested_server))
            } else {
                store.selectedId = best.id
                renderState()
                connect()
            }
        }
    }

    // ------------------------------------------------------------------ menu

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, M_ADD, 0, R.string.add_config).setIcon(R.drawable.ic_add)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, M_PING, 1, R.string.ping_all).setIcon(R.drawable.ic_bolt)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, M_FASTEST, 2, R.string.connect_fastest)
        menu.add(0, M_SORT, 3, R.string.sort_by_ping).setCheckable(true).setChecked(store.sortByPing)
        menu.add(0, M_UPDATE, 4, R.string.update_subs)
        menu.add(0, M_SUBS, 5, R.string.subscriptions)
        menu.add(0, M_APPS, 6, R.string.per_app)
        menu.add(0, M_SETTINGS, 7, R.string.settings)
        menu.add(0, M_DEL_FAILED, 8, R.string.delete_failed)
        menu.add(0, M_DEL_ALL, 9, R.string.delete_all)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            M_ADD -> showAddMenu()
            M_PING -> ping(visible)
            M_FASTEST -> connectFastest()
            M_SORT -> {
                store.sortByPing = !store.sortByPing
                item.isChecked = store.sortByPing
                toast(getString(if (store.sortByPing) R.string.sort_on else R.string.sort_off))
                applyFilter()
            }
            M_UPDATE -> updateSubscriptions(silent = false)
            M_SUBS -> startActivity(Intent(this, SubscriptionsActivity::class.java))
            M_APPS -> startActivity(Intent(this, AppsActivity::class.java))
            M_SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java))
            M_DEL_FAILED -> {
                val ids = visible.filter { it.delay == -2L }.map { it.id }.toSet()
                store.saveProfiles(store.profiles().filter { it.id !in ids })
                reload(); renderState()
            }
            M_DEL_ALL -> AlertDialog.Builder(this)
                .setMessage(R.string.confirm_delete_all)
                .setPositiveButton(R.string.delete) { _, _ ->
                    val ids = visible.map { it.id }.toSet()
                    store.saveProfiles(store.profiles().filter { it.id !in ids })
                    reload(); renderState()
                }
                .setNegativeButton(R.string.cancel, null).show()
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_VPN -> if (resultCode == RESULT_OK && pendingConnectAfterPermission) {
                pendingConnectAfterPermission = false
                XrayVpnService.start(this)
            } else {
                pendingConnectAfterPermission = false
                toast(getString(R.string.vpn_permission_missing))
            }
            REQ_SCAN -> if (resultCode == RESULT_OK) {
                data?.getStringExtra(ScanActivity.EXTRA_RESULT)?.let { importText(it) }
            }
            REQ_IMAGE -> if (resultCode == RESULT_OK) {
                val uri = data?.data ?: return
                Thread {
                    val text = try {
                        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }?.let { QrUtil.decode(it) }
                    } catch (e: Exception) { null }
                    main.post {
                        if (text == null) toast(getString(R.string.no_qr)) else importText(text)
                    }
                }.start()
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ------------------------------------------------------------------ adapter

    private inner class ProfileAdapter : BaseAdapter() {
        override fun getCount() = visible.size
        override fun getItem(position: Int) = visible[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: layoutInflater.inflate(R.layout.item_profile, parent, false)
            val p = visible[position]
            val selected = p.id == store.selectedId
            v.findViewById<View>(R.id.card).setBackgroundResource(if (selected) R.drawable.bg_card_selected else R.drawable.bg_card)
            v.findViewById<TextView>(R.id.name).text = p.name
            v.findViewById<TextView>(R.id.type).text = p.displayProtocol
            v.findViewById<TextView>(R.id.address).text = "${p.address}:${p.port}"
            val delay = v.findViewById<TextView>(R.id.delay)
            delay.gravity = Gravity.CENTER
            when {
                testing.contains(p.id) -> {
                    delay.text = "…"; delay.setTextColor(getColor(R.color.text_secondary))
                }
                p.delay > 0 -> {
                    delay.text = getString(R.string.ping_ms, p.delay.toInt())
                    delay.setTextColor(getColor(when {
                        p.delay < 400 -> R.color.good
                        p.delay < 1000 -> R.color.mid
                        else -> R.color.bad
                    }))
                }
                p.delay == -2L -> {
                    delay.text = getString(R.string.ping_failed); delay.setTextColor(getColor(R.color.bad))
                }
                else -> delay.text = ""
            }
            return v
        }
    }

    companion object {
        private const val GROUP_ALL = "__all"
        private const val GROUP_MANUAL = "__manual"
        private const val REQ_VPN = 1
        private const val REQ_SCAN = 2
        private const val REQ_NOTIF = 3
        private const val REQ_IMAGE = 4
        private const val M_ADD = 1
        private const val M_PING = 2
        private const val M_FASTEST = 3
        private const val M_SORT = 4
        private const val M_UPDATE = 5
        private const val M_SUBS = 6
        private const val M_APPS = 7
        private const val M_SETTINGS = 8
        private const val M_DEL_FAILED = 9
        private const val M_DEL_ALL = 10

        @Volatile private var autoUpdated = false
    }
}
