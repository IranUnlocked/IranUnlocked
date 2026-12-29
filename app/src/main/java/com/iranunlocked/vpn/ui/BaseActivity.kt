package com.iranunlocked.vpn.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Shared behaviour: Persian font, connecting, importing, pinging. */
abstract class BaseActivity : Activity() {

    protected lateinit var store: Store
    protected val main = Handler(Looper.getMainLooper())
    private var pendingConnect = false
    private var pendingBackupPassword: String? = null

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
        // Quick background check with worker before connecting
        val ctx = applicationContext
        Thread {
            try { com.iranunlocked.vpn.core.License.forceRecheckWorkerActivation(ctx) } catch (_: Exception) {}
            main.post {
                if (isFinishing) return@post
                if (!com.iranunlocked.vpn.core.License.isActive(ctx)) {
                    toast(getString(R.string.need_activation))
                    startActivity(Intent(this, ActivationActivity::class.java))
                    return@post
                }
                doConnect()
            }
        }.start()
    }

    private fun doConnect() {
        // Aether and Psiphon engines use their own servers — no profile needed
        if (store.engine == "aether" || store.engine == "psiphon" || store.engine == "firefox") {
            val prepare = VpnService.prepare(this)
            if (prepare != null) {
                pendingConnect = true
                startActivityForResult(prepare, REQ_VPN)
            } else {
                com.iranunlocked.vpn.service.Tunnel.start(this)
            }
            return
        }
        if (store.profile(store.selectedId) == null) {
            store.engineProfiles().firstOrNull()?.let { store.selectedId = it.id } ?: run {
                toast(getString(R.string.no_server_selected)); return
            }
        }
        val sel = store.profile(store.selectedId)!!
        if (sel.isOpenVpn && sel.authUser.isEmpty() &&
            com.iranunlocked.vpn.core.OvpnConfig.read(this, sel.id)?.let { com.iranunlocked.vpn.core.OvpnConfig.needsAuth(it) } == true
        ) {
            askCredentials(sel) { connect() }
            return
        }
        val prepare = VpnService.prepare(this)
        if (prepare != null) {
            pendingConnect = true
            startActivityForResult(prepare, REQ_VPN)
        } else {
            com.iranunlocked.vpn.service.Tunnel.start(this)
        }
    }

    fun toggleConnection() {
        if (VpnState.status != VpnState.Status.STOPPED) com.iranunlocked.vpn.service.Tunnel.stop(this) else connect()
    }

    fun select(p: Profile) {
        val changed = store.selectedId != p.id
        store.selectedId = p.id
        if (changed && VpnState.status != VpnState.Status.STOPPED) connect()
    }

    // ------------------------------------------------------------ updates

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
                val fa = store.language == "fa" ||
                    (store.language != "en" && java.util.Locale.getDefault().language == "fa")
                val notes = if (fa) getString(R.string.update_generic_fa)
                    else r.notes.lines().firstOrNull { it.isNotBlank() && !it.startsWith("Co-Authored") && !it.startsWith("Claude-") } ?: ""
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.update_available, r.name))
                    .setMessage(notes + (if (r.size > 0) "\n\n" + Ui.formatBytes(r.size) else ""))
                    .setPositiveButton(R.string.update_now) { _, _ -> startUpdate(r) }
                    .setNegativeButton(R.string.later, null)
                    .show()
            }
        }.start()
    }

    /** Opens the APK link in the browser; the user installs it from the browser's downloads. */
    private fun startUpdate(r: com.iranunlocked.vpn.data.Updater.Release) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(r.apkUrl)))
            toast(getString(R.string.update_download_started))
        } catch (e: Exception) {
            toast(r.apkUrl)
        }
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
                val d = if (gen == Shared.pingGeneration) measure(p, url) else p.delay
                results[p.id] = d
                main.post { p.delay = d; testing.remove(p.id); onEach(p) }
                // working server with unknown real country -> find out where it exits
                if (d > 0 && p.country.isEmpty() && !p.isOpenVpn) {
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

    /** Xray: real delay through the server. OpenVPN: TCP or UDP probe time. */
    fun measure(p: Profile, url: String): Long {
        if (!p.isOpenVpn) return XrayCore.measureDelay(this, p, url)
        if (p.network == "tcp") {
            return try {
                val t0 = System.nanoTime()
                java.net.Socket().use { it.connect(java.net.InetSocketAddress(p.address, p.port), 4000) }
                ((System.nanoTime() - t0) / 1_000_000).coerceAtLeast(1)
            } catch (e: Exception) { -2 }
        }
        // UDP probe: send OpenVPN reset packet, measure any response or use ICMP echo as fallback
        // Try 1: OpenVPN handshake probe (some servers respond)
        try {
            val t0 = System.nanoTime()
            java.net.DatagramSocket().use { sock ->
                sock.soTimeout = 2000
                val addr = java.net.InetSocketAddress(p.address, p.port)
                val probe = ByteArray(14)
                java.security.SecureRandom().nextBytes(probe); probe[0] = 0x38.toByte()
                sock.send(java.net.DatagramPacket(probe, probe.size, addr))
                val buf = ByteArray(64)
                sock.receive(java.net.DatagramPacket(buf, buf.size))
                return ((System.nanoTime() - t0) / 1_000_000).coerceAtLeast(1)
            }
        } catch (_: Exception) {}
        // Try 2: TCP ping to same host on port 443 (most VPS have HTTPS open)
        return try {
            val t0 = System.nanoTime()
            java.net.Socket().use { it.connect(java.net.InetSocketAddress(p.address, 443), 4000) }
            ((System.nanoTime() - t0) / 1_000_000).coerceAtLeast(1)
        } catch (_: Exception) {
            // Try 3: TCP ping on port 80
            try {
                val t0 = System.nanoTime()
                java.net.Socket().use { it.connect(java.net.InetSocketAddress(p.address, 80), 4000) }
                ((System.nanoTime() - t0) / 1_000_000).coerceAtLeast(1)
            } catch (_: Exception) { -2 }
        }
    }

    fun askCredentials(p: Profile, then: () -> Unit) {
        val box = android.widget.LinearLayout(this)
        box.orientation = android.widget.LinearLayout.VERTICAL
        val pad = Ui.dp(this, 20f)
        box.setPadding(pad, Ui.dp(this, 8f), pad, 0)
        val user = android.widget.EditText(this)
        user.hint = getString(R.string.username)
        user.setSingleLine()
        user.setText(p.authUser)
        val pass = android.widget.EditText(this)
        pass.hint = getString(R.string.password)
        pass.setSingleLine()
        pass.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        pass.setText(p.authPass)
        box.addView(user); box.addView(pass)
        AlertDialog.Builder(this).setTitle(R.string.ovpn_credentials).setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                p.authUser = user.text.toString().trim()
                p.authPass = pass.text.toString()
                store.updateProfile(p)
                if (p.authUser.isNotEmpty()) then()
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** "First responder": connects to the first server that answers. */
    fun autoConnectFirst(targets: List<Profile>, onFinished: () -> Unit) {
        if (targets.isEmpty()) { toast(getString(R.string.no_server_selected)); onFinished(); return }
        // UDP OpenVPN servers are now pingable via UDP probe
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
                val d = measure(p, url)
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

    /**
     * Shows an AlertDialog whose list rows are right-aligned (RTL) and use the app font,
     * instead of the platform default which left-aligns and looks wrong in Persian.
     */
    private fun rtlMenu(title: CharSequence, labels: Array<String>, onPick: (Int) -> Unit) {
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                (v as? TextView)?.apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    textDirection = View.TEXT_DIRECTION_RTL
                    Ui.applyFont(this)
                }
                return v
            }
        }
        AlertDialog.Builder(this).setTitle(title)
            .setAdapter(adapter) { _, which -> onPick(which) }
            .show()
    }

    fun showAddMenu() {
        if (store.engine == "openvpn") {
            rtlMenu(getString(R.string.add_config),
                arrayOf(getString(R.string.import_ovpn), getString(R.string.import_ovpn_folder), getString(R.string.paste_config), getString(R.string.from_clipboard))) { w ->
                when (w) {
                    0 -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), REQ_OVPN)
                    1 -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_OVPN_FOLDER)
                    2 -> promptConfigText()
                    3 -> importFromClipboard()
                }
            }
            return
        }
        val items = arrayOf(
            getString(R.string.from_clipboard), getString(R.string.paste_config), getString(R.string.import_file),
            getString(R.string.scan_qr), getString(R.string.qr_from_image), getString(R.string.add_subscription)
        )
        rtlMenu(getString(R.string.add_config), items) { which ->
            when (which) {
                0 -> importFromClipboard()
                1 -> promptConfigText()
                2 -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), REQ_OVPN)
                3 -> startActivityForResult(Intent(this, ScanActivity::class.java), REQ_SCAN)
                4 -> startActivityForResult(
                    Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), REQ_IMAGE)
                5 -> SubscriptionsActivity.showEditDialog(this, null) { updateSubscriptions(false) }
            }
        }
    }

    /** Copies the installed APK out and opens the system share sheet so the user can send it. */
    fun shareApp() {
        try {
            val src = java.io.File(applicationInfo.sourceDir)
            val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
            val safeName = "IranUnlocked-${com.iranunlocked.vpn.BuildConfig.VERSION_NAME}.apk"
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val out = java.io.File(dir, safeName)
            src.copyTo(out, overwrite = true)
            val uri = Uri.parse("content://${packageName}.share/${out.name}")
            val i = Intent(Intent.ACTION_SEND)
                .setType("application/vnd.android.package-archive")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, getString(R.string.share_app)))
        } catch (e: Exception) {
            toast(e.message ?: "share error")
        }
    }

    // ------------------------------------------------------------ backup / restore

    private fun askPassword(titleRes: Int, then: (String) -> Unit) {
        val input = android.widget.EditText(this)
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        input.setSingleLine()
        input.textDirection = View.TEXT_DIRECTION_LTR
        val pad = Ui.dp(this, 16f)
        val wrap = android.widget.FrameLayout(this)
        wrap.setPadding(pad, Ui.dp(this, 8f), pad, 0)
        wrap.addView(input)
        AlertDialog.Builder(this).setTitle(titleRes).setView(wrap)
            .setPositiveButton(R.string.ok) { _, _ ->
                val p = input.text.toString()
                if (p.length >= 4) then(p) else toast(getString(R.string.backup_password))
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    fun backupExport() {
        askPassword(R.string.backup_password) { pw ->
            pendingBackupPassword = pw
            try {
                startActivityForResult(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/octet-stream")
                        .putExtra(Intent.EXTRA_TITLE, "IranUnlocked-backup.iubk"), REQ_BACKUP_SAVE
                )
            } catch (e: Exception) { toast(e.message ?: "error") }
        }
    }

    fun backupImport() {
        try {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                REQ_BACKUP_OPEN
            )
        } catch (e: Exception) { toast(e.message ?: "error") }
    }

    /** Lets the user paste OpenVPN (or V2Ray) config text directly into a box. */
    fun promptConfigText() {
        val input = android.widget.EditText(this)
        input.hint = getString(R.string.config_text_hint)
        input.minLines = 6
        input.gravity = Gravity.TOP
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        input.textDirection = View.TEXT_DIRECTION_LTR
        val pad = Ui.dp(this, 16f)
        val wrap = android.widget.FrameLayout(this)
        wrap.setPadding(pad, Ui.dp(this, 8f), pad, 0)
        wrap.addView(input)
        AlertDialog.Builder(this).setTitle(R.string.paste_config).setView(wrap)
            .setPositiveButton(R.string.ok) { _, _ ->
                val t = input.text.toString()
                if (t.isNotBlank()) importText(t) else toast(getString(R.string.nothing_found))
            }
            .setNegativeButton(R.string.cancel, null).show()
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
        if (com.iranunlocked.vpn.core.OvpnConfig.looksLikeOvpn(text)) { importOvpn(listOf(text to null)); return }
        if (com.iranunlocked.vpn.core.WgConfig.looksLike(text)) {
            val p = com.iranunlocked.vpn.core.WgConfig.parse(text, null)
            if (p != null) {
                store.engine = "v2ray"
                val added = store.addProfiles(listOf(p))
                if (store.profile(store.selectedId) == null) store.selectedId = p.id
                onDataChanged()
                toast(getString(R.string.added_n, added))
                return
            }
        }
        if (com.iranunlocked.vpn.core.JsonConfig.looksLike(text)) {
            val ps = com.iranunlocked.vpn.core.JsonConfig.parse(text, null)
            if (ps.isNotEmpty()) {
                store.engine = "v2ray"
                val added = store.addProfiles(ps)
                if (store.profile(store.selectedId) == null) store.selectedId = ps.first().id
                onDataChanged()
                toast(getString(R.string.added_n, added))
                return
            }
        }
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

    /** Adds OpenVPN configs (text, file name) and switches the app to the OpenVPN list. */
    fun importOvpn(items: List<Pair<String, String?>>) {
        var added = 0
        val addedProfiles = ArrayList<Profile>()
        for ((text, name) in items) {
            if (!com.iranunlocked.vpn.core.OvpnConfig.looksLikeOvpn(text)) continue
            val p = com.iranunlocked.vpn.core.OvpnConfig.toProfile(text, name)
            if (store.profiles().any { it.link == p.link }) continue
            com.iranunlocked.vpn.core.OvpnConfig.save(this, p.id, text)
            store.addProfiles(listOf(p))
            addedProfiles.add(p)
            added++
        }
        store.engine = "openvpn"
        val first = addedProfiles.firstOrNull()
        if (first != null && store.profile(store.selectedId) == null) store.selectedId = first.id
        onDataChanged()
        toast(if (added > 0) getString(R.string.added_n, added) else getString(R.string.nothing_found))

        // If the imported config(s) need a username/password, ask for it now and save it.
        val needAuth = addedProfiles.filter { p ->
            p.authUser.isEmpty() &&
                com.iranunlocked.vpn.core.OvpnConfig.read(this, p.id)
                    ?.let { com.iranunlocked.vpn.core.OvpnConfig.needsAuth(it) } == true
        }
        if (needAuth.isNotEmpty()) {
            askCredentials(needAuth.first()) {
                // reuse the same credentials for any other imported config that also needs auth
                val u = needAuth.first().authUser
                val pw = needAuth.first().authPass
                needAuth.drop(1).forEach { it.authUser = u; it.authPass = pw; store.updateProfile(it) }
                onDataChanged()
            }
        }
    }

    /** Reads shared/opened files: .ovpn configs, or text files with links. */
    private fun importOvpnFolder(treeUri: android.net.Uri) {
        Thread {
            val uris = ArrayList<android.net.Uri>()
            val docId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
            val childUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            contentResolver.query(childUri, arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
            ), null, null, null)?.use { c ->
                val idCol = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (c.moveToNext()) {
                    val mime = if (mimeCol >= 0) c.getString(mimeCol) else ""
                    if (mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) continue
                    val name = if (nameCol >= 0) c.getString(nameCol) ?: "" else ""
                    if (name.endsWith(".ovpn", ignoreCase = true) || name.endsWith(".conf", ignoreCase = true)) {
                        val id = c.getString(idCol)
                        uris.add(android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, id))
                    }
                }
            }
            if (uris.isEmpty()) {
                main.post { toast(getString(R.string.nothing_found)) }
            } else {
                main.post { importUris(uris) }
            }
        }.start()
    }

    fun importUris(uris: List<android.net.Uri>) {
        Thread {
            val items = uris.mapNotNull { uri ->
                try {
                    val text = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return@mapNotNull null
                    val name = try {
                        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    } catch (e: Exception) { null } ?: uri.lastPathSegment
                    text to name
                } catch (e: Exception) { null }
            }
            main.post {
                val ovpn = items.filter { com.iranunlocked.vpn.core.OvpnConfig.looksLikeOvpn(it.first) }
                if (ovpn.isNotEmpty()) importOvpn(ovpn)
                items.filter { it !in ovpn }.forEach { importText(it.first) }
                if (items.isEmpty()) toast(getString(R.string.nothing_found))
            }
        }.start()
    }

    fun updateSubscriptions(silent: Boolean, engine: String? = null, onDone: () -> Unit = {}) {
        if (!silent) toast(getString(R.string.updating))
        Thread {
            val results = if (engine == null) SubscriptionUpdater.updateAll(this)
                          else SubscriptionUpdater.updateEngine(this, engine)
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
        if (p.isOpenVpn) {
            rtlMenu(p.name,
                arrayOf(getString(R.string.test_ping), getString(R.string.edit_credentials), getString(R.string.delete))) { w ->
                when (w) {
                    0 -> ping(listOf(p), { onChanged() })
                    1 -> askCredentials(p) { }
                    2 -> { store.deleteProfile(p.id); onDataChanged() }
                }
            }
            return
        }
        val items = arrayOf(
            getString(R.string.test_ping), getString(R.string.copy_link), getString(R.string.share_link),
            getString(R.string.show_qr), getString(R.string.delete)
        )
        rtlMenu(p.name, items) { which ->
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
        }
    }

    // ------------------------------------------------------------ results

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_VPN -> {
                if (resultCode == RESULT_OK && pendingConnect) com.iranunlocked.vpn.service.Tunnel.start(this)
                else toast(getString(R.string.vpn_permission_missing))
                pendingConnect = false
            }
            REQ_OVPN -> if (resultCode == RESULT_OK && data != null) {
                val uris = ArrayList<android.net.Uri>()
                data.clipData?.let { c -> for (i in 0 until c.itemCount) uris.add(c.getItemAt(i).uri) }
                data.data?.let { if (it !in uris) uris.add(it) }
                importUris(uris)
            }
            REQ_OVPN_FOLDER -> if (resultCode == RESULT_OK && data?.data != null) {
                importOvpnFolder(data.data!!)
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
            REQ_BACKUP_SAVE -> if (resultCode == RESULT_OK) {
                val uri = data?.data; val pw = pendingBackupPassword
                pendingBackupPassword = null
                if (uri != null && pw != null) Thread {
                    val ok = try {
                        val bytes = com.iranunlocked.vpn.core.Backup.export(this, pw)
                        contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        true
                    } catch (e: Exception) { false }
                    main.post { toast(getString(if (ok) R.string.backup_saved else R.string.nothing_found)) }
                }.start()
            }
            REQ_BACKUP_OPEN -> if (resultCode == RESULT_OK) {
                val uri = data?.data ?: return
                val bytes = try { contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (e: Exception) { null } ?: return
                askPassword(R.string.enter_password) { pw ->
                    Thread {
                        val n = try { com.iranunlocked.vpn.core.Backup.import(this, bytes, pw) } catch (e: Exception) { -1 }
                        main.post {
                            if (n < 0) toast(getString(R.string.wrong_password))
                            else { onDataChanged(); toast(getString(R.string.restored_n, n)) }
                        }
                    }.start()
                }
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
        const val REQ_OVPN = 5
        const val REQ_BACKUP_SAVE = 6
        const val REQ_BACKUP_OPEN = 7
        const val REQ_OVPN_FOLDER = 8
    }
}
