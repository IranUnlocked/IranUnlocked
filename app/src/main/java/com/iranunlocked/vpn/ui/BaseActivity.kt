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
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Shared behaviour: Persian font, connecting, importing, pinging. */
abstract class BaseActivity : Activity() {

    protected lateinit var store: Store
    protected val main = Handler(Looper.getMainLooper())
    private var pendingConnect = false

    /** ids currently being ping-tested (shared across screens) */
    protected val testing: MutableSet<String> get() = Shared.testing

    private var createdVersion = 0

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store.get(this)
        createdVersion = Prefs.version
    }

    override fun onResume() {
        super.onResume()
        // came back from "allow installs from this source" settings
        pendingRelease?.let { r ->
            if (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) {
                pendingRelease = null
                downloadAndInstall(r)
            }
        }
        if (createdVersion != Prefs.version) {
            createdVersion = Prefs.version
            recreate()
        }
    }

    override fun setContentView(view: View) {
        Ui.applyFont(view)
        super.setContentView(view)
    }

    override fun setContentView(layoutResID: Int) {
        super.setContentView(layoutResID)
        Ui.applyFont(window.decorView)
    }

    /** Wraps [body] in a screen with a back arrow, a centered title and optional action icons. */
    fun screen(title: Int, body: View, vararg actions: Pair<Int, () -> Unit>): View {
        val root = android.widget.LinearLayout(this)
        root.orientation = android.widget.LinearLayout.VERTICAL
        root.setBackgroundColor(getColor(R.color.bg))
        val header = android.widget.LinearLayout(this)
        header.orientation = android.widget.LinearLayout.HORIZONTAL
        header.gravity = android.view.Gravity.CENTER_VERTICAL
        header.setPadding(Ui.dp(this, 8f), Ui.dp(this, 12f), Ui.dp(this, 8f), Ui.dp(this, 8f))
        header.addView(headerIcon(R.drawable.ic_back, R.color.text) { finish() })
        val t = android.widget.TextView(this)
        t.setText(title)
        t.textSize = 19f
        t.setTextColor(getColor(R.color.text))
        t.gravity = android.view.Gravity.CENTER
        header.addView(t, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        for ((icon, action) in actions) header.addView(headerIcon(icon, R.color.primary, action))
        // keep the title centered
        val pad = 1 - actions.size
        repeat(pad.coerceAtLeast(0)) { header.addView(View(this), android.widget.LinearLayout.LayoutParams(Ui.dp(this, 46f), 1)) }
        root.addView(header)
        root.addView(body, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun headerIcon(res: Int, color: Int, onClick: () -> Unit): ImageView {
        val iv = ImageView(this)
        iv.setImageResource(res)
        iv.setColorFilter(getColor(color))
        val p = Ui.dp(this, 10f)
        iv.setPadding(p, p, p, p)
        iv.layoutParams = android.widget.LinearLayout.LayoutParams(Ui.dp(this, 46f), Ui.dp(this, 46f))
        iv.setBackgroundResource(R.drawable.bg_row)
        iv.setOnClickListener { onClick() }
        return iv
    }

    fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ------------------------------------------------------------ connection

    fun connect() {
        if (!com.iranunlocked.vpn.core.License.isActive(this)) {
            toast(getString(R.string.need_activation))
            startActivity(Intent(this, ActivationActivity::class.java))
            return
        }
        if (store.profile(store.selectedId) == null) {
            store.profiles().firstOrNull()?.let { store.selectedId = it.id } ?: run {
                toast(getString(R.string.no_server_selected)); return
            }
        }
        val prepare = VpnService.prepare(this)
        if (prepare != null) {
            pendingConnect = true
            startActivityForResult(prepare, REQ_VPN)
        } else {
            XrayVpnService.start(this)
        }
    }

    fun toggleConnection() {
        if (VpnState.status != VpnState.Status.STOPPED) XrayVpnService.stop(this) else connect()
    }

    fun select(p: Profile) {
        val changed = store.selectedId != p.id
        store.selectedId = p.id
        if (changed && VpnState.status != VpnState.Status.STOPPED) connect()
    }

    // ------------------------------------------------------------ updates

    private var pendingRelease: com.iranunlocked.vpn.data.Updater.Release? = null

    /** Looks for a newer release on GitHub. [manual] also reports "up to date" and errors. */
    fun checkForUpdate(manual: Boolean) {
        if (manual) toast(getString(R.string.update_checking))
        Thread {
            val r = try { com.iranunlocked.vpn.data.Updater.check() } catch (e: Exception) {
                if (manual) main.post { toast(getString(R.string.update_check_failed)) }
                return@Thread
            }
            main.post {
                if (isFinishing) return@post
                if (r == null) { if (manual) toast(getString(R.string.update_latest)); return@post }
                val notes = r.notes.lines().firstOrNull { it.isNotBlank() && !it.startsWith("Co-Authored") && !it.startsWith("Claude-") } ?: ""
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.update_available, r.name))
                    .setMessage(notes + (if (r.size > 0) "\n\n" + Ui.formatBytes(r.size) else ""))
                    .setPositiveButton(R.string.update_now) { _, _ -> startUpdate(r) }
                    .setNegativeButton(R.string.later, null)
                    .show()
            }
        }.start()
    }

    private fun startUpdate(r: com.iranunlocked.vpn.data.Updater.Release) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            pendingRelease = r
            toast(getString(R.string.update_allow_install))
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:$packageName")))
            return
        }
        downloadAndInstall(r)
    }

    private fun downloadAndInstall(r: com.iranunlocked.vpn.data.Updater.Release) {
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 100
        val pad = Ui.dp(this, 20f)
        bar.setPadding(pad, pad, pad, pad)
        val dlg = AlertDialog.Builder(this).setTitle(R.string.update_downloading).setView(bar).setCancelable(false).show()
        Thread {
            try {
                val apk = com.iranunlocked.vpn.data.Updater.download(this, r) { f -> main.post { bar.progress = (f * 100).toInt() } }
                main.post { dlg.dismiss() }
                com.iranunlocked.vpn.data.Updater.install(this, apk)
            } catch (e: Exception) {
                main.post { dlg.dismiss(); toast(getString(R.string.update_failed) + " " + (e.message ?: "")) }
            }
        }.start()
    }

    // ------------------------------------------------------------ ping

    /** Pings [targets] in parallel. [onEach] runs on the main thread for every result. */
    fun ping(targets: List<Profile>, onEach: (Profile) -> Unit, onDone: () -> Unit = {}) {
        if (targets.isEmpty()) { onDone(); return }
        val gen = ++Shared.pingGeneration
        val url = store.pingUrl
        val results = ConcurrentHashMap<String, Long>()
        val left = AtomicInteger(targets.size)
        targets.forEach { testing.add(it.id) }
        val pool = Executors.newFixedThreadPool(10)
        for (p in targets) {
            pool.execute {
                val d = if (gen == Shared.pingGeneration) XrayCore.measureDelay(this, p, url) else p.delay
                results[p.id] = d
                main.post { p.delay = d; testing.remove(p.id); onEach(p) }
                // working server with unknown real country -> find out where it exits
                if (d > 0 && p.country.isEmpty()) {
                    Shared.probes.execute {
                        if (VpnState.status != VpnState.Status.CONNECTING &&
                            com.iranunlocked.vpn.core.CountryDetector.probe(this, p) != null
                        ) main.post { if (!isFinishing) onEach(p) }
                    }
                }
                if (left.decrementAndGet() == 0) {
                    store.updateDelays(results)
                    main.post { if (!isFinishing) onDone() }
                }
            }
        }
        pool.shutdown()
    }

    /** "First responder": connects to the first server that answers. */
    fun autoConnectFirst(targets: List<Profile>, onFinished: () -> Unit) {
        if (targets.isEmpty()) { toast(getString(R.string.no_server_selected)); onFinished(); return }
        val gen = ++Shared.pingGeneration
        val url = store.pingUrl
        val found = AtomicBoolean(false)
        val left = AtomicInteger(targets.size)
        toast(getString(R.string.searching_server))
        val pool = Executors.newFixedThreadPool(12)
        for (p in targets) {
            pool.execute {
                if (found.get() || gen != Shared.pingGeneration) {
                    if (left.decrementAndGet() == 0) main.post { onFinished() }
                    return@execute
                }
                val d = XrayCore.measureDelay(this, p, url)
                if (d > 0) store.updateDelays(mapOf(p.id to d))
                if (d > 0 && found.compareAndSet(false, true)) {
                    main.post {
                        store.selectedId = p.id
                        toast(getString(R.string.connecting_to, p.name))
                        connect()
                        onFinished()
                    }
                }
                if (left.decrementAndGet() == 0 && !found.get()) {
                    main.post { toast(getString(R.string.no_tested_server)); onFinished() }
                }
            }
        }
        pool.shutdown()
    }

    /** "Best ping": tests everything, then connects to the lowest delay. */
    fun autoConnectBest(targets: List<Profile>, onEach: (Profile) -> Unit, onFinished: () -> Unit) {
        if (targets.isEmpty()) { toast(getString(R.string.no_server_selected)); onFinished(); return }
        toast(getString(R.string.searching_server))
        ping(targets, onEach) {
            val best = targets.filter { it.delay > 0 }.minByOrNull { it.delay }
            if (best == null) toast(getString(R.string.no_tested_server))
            else {
                store.selectedId = best.id
                toast(getString(R.string.connecting_to, best.name))
                connect()
            }
            onFinished()
        }
    }

    fun autoConnect(targets: List<Profile>, onEach: (Profile) -> Unit, onFinished: () -> Unit) {
        if (store.autoMode == "best") autoConnectBest(targets, onEach, onFinished)
        else autoConnectFirst(targets, onFinished)
    }

    // ------------------------------------------------------------ import

    open fun onDataChanged() {}

    fun showAddMenu() {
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
                3 -> SubscriptionsActivity.showEditDialog(this, null) { updateSubscriptions(false) }
            }
        }.show()
    }

    fun importFromClipboard() {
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
            onDataChanged()
            toast(getString(R.string.added_n, added))
            return
        }
        val url = text.trim()
        if (url.startsWith("http://") || url.startsWith("https://")) {
            val sub = Subscription(name = android.net.Uri.parse(url).host ?: "Sub", url = url)
            store.saveSubscriptions(store.subscriptions() + sub)
            updateSubscriptions(false)
            return
        }
        toast(getString(R.string.nothing_found))
    }

    fun updateSubscriptions(silent: Boolean, onDone: () -> Unit = {}) {
        if (!silent) toast(getString(R.string.updating))
        Thread {
            val results = SubscriptionUpdater.updateAll(this)
            main.post {
                if (isFinishing) return@post
                onDataChanged()
                onDone()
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

    // ------------------------------------------------------------ profile menu

    fun showProfileMenu(p: Profile, onChanged: () -> Unit) {
        val items = arrayOf(
            getString(R.string.test_ping), getString(R.string.copy_link), getString(R.string.share_link),
            getString(R.string.show_qr), getString(R.string.delete)
        )
        AlertDialog.Builder(this)
            .setTitle(p.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> ping(listOf(p), { onChanged() })
                    1 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("config", p.link))
                        toast(getString(R.string.copied))
                    }
                    2 -> startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, p.link), null))
                    3 -> try {
                        val iv = ImageView(this)
                        val pad = Ui.dp(this, 16f)
                        iv.setPadding(pad, pad, pad, pad)
                        iv.setImageBitmap(QrUtil.encode(p.link))
                        AlertDialog.Builder(this).setTitle(p.name).setView(iv).setPositiveButton(R.string.ok, null).show()
                    } catch (e: Exception) { toast(e.message ?: "QR error") }
                    4 -> { store.deleteProfile(p.id); onDataChanged() }
                }
            }.show()
    }

    // ------------------------------------------------------------ results

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_VPN -> {
                if (resultCode == RESULT_OK && pendingConnect) XrayVpnService.start(this)
                else toast(getString(R.string.vpn_permission_missing))
                pendingConnect = false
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
                    main.post { if (text == null) toast(getString(R.string.no_qr)) else importText(text) }
                }.start()
            }
        }
    }

    object Shared {
        val testing: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val probes: java.util.concurrent.ExecutorService = Executors.newFixedThreadPool(3)
        @Volatile var pingGeneration = 0
    }

    companion object {
        const val REQ_VPN = 1
        const val REQ_SCAN = 2
        const val REQ_IMAGE = 4
    }
}
