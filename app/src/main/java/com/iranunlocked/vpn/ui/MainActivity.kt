package com.iranunlocked.vpn.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.service.VpnState
import java.util.Locale

class MainActivity : BaseActivity() {

    private lateinit var connectButton: ConnectButton
    private lateinit var statusText: TextView
    private lateinit var timer: TextView
    private lateinit var errorText: TextView
    private lateinit var downText: TextView
    private lateinit var upText: TextView
    private lateinit var serverFlag: FlagView
    private lateinit var serverName: TextView
    private lateinit var serverInfo: TextView
    private lateinit var autoSubtitle: TextView
    private lateinit var autoIcon: ImageView
    private lateinit var autoProgress: ProgressBar

    private val stateListener: () -> Unit = { renderState() }
    private val ticker = object : Runnable {
        override fun run() {
            renderTicker()
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        connectButton = findViewById(R.id.connectButton)
        statusText = findViewById(R.id.statusText)
        timer = findViewById(R.id.timer)
        errorText = findViewById(R.id.errorText)
        downText = findViewById(R.id.downText)
        upText = findViewById(R.id.upText)
        serverFlag = findViewById(R.id.serverFlag)
        serverName = findViewById(R.id.serverName)
        serverInfo = findViewById(R.id.serverInfo)
        autoSubtitle = findViewById(R.id.autoSubtitle)
        autoIcon = findViewById(R.id.autoIcon)
        autoProgress = findViewById(R.id.autoProgress)

        connectButton.setOnClickListener { toggleConnection() }
        findViewById<View>(R.id.serverCard).setOnClickListener { openServers() }
        findViewById<View>(R.id.autoCard).setOnClickListener { runAuto() }
        findViewById<View>(R.id.tabV2ray).setOnClickListener { switchEngine("v2ray") }
        findViewById<View>(R.id.tabOpenvpn).setOnClickListener { switchEngine("openvpn") }
        buildBottomNav()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 3)
        }

        handleIntent(intent)
        showLastCrash()

        if (!updateChecked) { updateChecked = true; checkForUpdate(manual = false) }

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
        renderState()
        classify()
        main.post(ticker)
    }

    override fun onPause() {
        VpnState.removeListener(stateListener)
        main.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDataChanged() { renderState(); classify() }

    private fun classify() {
        val list = store.profiles()
        if (list.none { it.geoCountry.isEmpty() }) return
        Thread {
            if (com.iranunlocked.vpn.core.CountryDetector.classifyOffline(this, list)) main.post { if (!isFinishing) renderState() }
        }.start()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        // files (.ovpn etc.) shared or opened from Telegram / a file manager
        @Suppress("DEPRECATION")
        val uris = ArrayList<android.net.Uri>().apply {
            when (intent.action) {
                Intent.ACTION_SEND -> (intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? android.net.Uri)?.let { add(it) }
                Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<android.os.Parcelable>(Intent.EXTRA_STREAM)
                    ?.forEach { (it as? android.net.Uri)?.let { u -> add(u) } }
                Intent.ACTION_VIEW -> intent.data?.takeIf { it.scheme == "content" || it.scheme == "file" }?.let { add(it) }
            }
        }
        if (uris.isNotEmpty()) { intent.action = null; importUris(uris); return }
        val text = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return
        intent.action = null
        importText(text)
    }

    /** Shows the stack trace of the previous crash once, so it can be copied and sent to the developer. */
    private fun showLastCrash() {
        val f = java.io.File(filesDir, com.iranunlocked.vpn.App.CRASH_FILE)
        if (!f.exists()) return
        val text = try { f.readText() } catch (e: Exception) { "" }
        f.delete()
        if (text.isBlank()) return
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 10f
        tv.setTextIsSelectable(true)
        tv.textDirection = View.TEXT_DIRECTION_LTR
        val pad = Ui.dp(this, 16f)
        tv.setPadding(pad, pad, pad, pad)
        val scroll = android.widget.ScrollView(this)
        scroll.addView(tv)
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.crash_title)
            .setView(scroll)
            .setPositiveButton(R.string.copy_link) { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", text))
                toast(getString(R.string.copied))
            }
            .setNeutralButton(R.string.share_link) { _, _ ->
                startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
            }
            .setNegativeButton(R.string.ok, null)
            .show()
    }

    private fun openServers() = startActivity(Intent(this, ServersActivity::class.java))

    private fun switchEngine(e: String) {
        if (store.engine == e) return
        store.engine = e
        renderState()
    }

    private fun renderTabs() {
        val ovpn = store.engine == "openvpn"
        val on = findViewById<TextView>(if (ovpn) R.id.tabOpenvpn else R.id.tabV2ray)
        val off = findViewById<TextView>(if (ovpn) R.id.tabV2ray else R.id.tabOpenvpn)
        on.setBackgroundResource(R.drawable.bg_segment_on)
        on.setTextColor(0xFFFFFFFF.toInt())
        on.typeface = Ui.bold(this)
        on.elevation = Ui.dp(this, 2f).toFloat()
        off.background = null
        off.setTextColor(getColor(R.color.text_secondary))
        off.typeface = Ui.regular(this)
        off.elevation = 0f
    }

    private fun runAuto() {
        autoIcon.visibility = View.INVISIBLE
        autoProgress.visibility = View.VISIBLE
        autoConnect(store.engineProfiles(), {}) {
            autoIcon.visibility = View.VISIBLE
            autoProgress.visibility = View.GONE
            renderState()
        }
    }

    // ------------------------------------------------------------ rendering

    private fun renderState() {
        when (VpnState.status) {
            VpnState.Status.CONNECTED -> {
                connectButton.state = ConnectButton.State.ON
                statusText.setText(R.string.connected)
                statusText.setTextColor(getColor(R.color.good))
            }
            VpnState.Status.CONNECTING -> {
                connectButton.state = ConnectButton.State.CONNECTING
                statusText.setText(R.string.connecting)
                statusText.setTextColor(getColor(R.color.mid))
            }
            VpnState.Status.STOPPED -> {
                connectButton.state = ConnectButton.State.OFF
                statusText.setText(R.string.not_connected)
                statusText.setTextColor(getColor(R.color.text_secondary))
            }
        }
        val err = VpnState.lastError
        if (VpnState.status == VpnState.Status.STOPPED && err != null) {
            errorText.text = err
            errorText.visibility = View.VISIBLE
        } else {
            errorText.visibility = View.GONE
        }

        val p = store.profile(store.selectedId)
        if (p == null) {
            serverFlag.emoji = "🌐"
            serverName.setText(R.string.select_server)
            serverInfo.setText(R.string.tap_choose_server)
        } else {
            val code = p.countryCode
            serverFlag.emoji = Ui.flagEmoji(code)
            serverName.text = p.name
            val ping = if (p.delay > 0) " · " + getString(R.string.ping_ms, p.delay.toInt()) else ""
            serverInfo.text = Ui.countryName(this, code) + " · " + p.displayProtocol + ping
        }
        renderActivation()
        renderTabs()
        autoSubtitle.setText(if (store.autoMode == "best") R.string.auto_best_desc else R.string.auto_first_desc)
        renderTicker()
    }

    private fun renderActivation() {
        val banner = findViewById<TextView>(R.id.activationBanner)
        val st = com.iranunlocked.vpn.core.License.status(this)
        val daysLeft = (st.expiresAt - System.currentTimeMillis() / 1000) / 86400
        when {
            !st.valid -> {
                banner.setText(if (st.reason == com.iranunlocked.vpn.core.Activation.Reason.EXPIRED)
                    R.string.banner_expired else R.string.banner_not_active)
                banner.visibility = View.VISIBLE
            }
            daysLeft <= 5 -> {
                banner.text = getString(R.string.banner_expiring, daysLeft.toInt())
                banner.visibility = View.VISIBLE
            }
            else -> banner.visibility = View.GONE
        }
        banner.setOnClickListener { startActivity(Intent(this, ActivationActivity::class.java)) }
    }

    private fun renderTicker() {
        if (VpnState.status == VpnState.Status.CONNECTED) {
            val s = (System.currentTimeMillis() - VpnState.connectedAt) / 1000
            timer.text = String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
            val (rx, tx) = VpnState.traffic()
            downText.text = Ui.formatBytes(rx)
            upText.text = Ui.formatBytes(tx)
        } else {
            timer.text = "00:00:00"
            downText.text = "0 B"
            upText.text = "0 B"
        }
    }

    // ------------------------------------------------------------ bottom navigation

    private fun buildBottomNav() {
        val nav = findViewById<LinearLayout>(R.id.bottomNav)
        val items = listOf(
            Triple(R.drawable.ic_home, R.string.nav_home, null),
            Triple(R.drawable.ic_globe, R.string.nav_servers, ServersActivity::class.java),
            Triple(R.drawable.ic_link, R.string.nav_subs, SubscriptionsActivity::class.java),
            Triple(R.drawable.ic_grid, R.string.nav_more, SettingsActivity::class.java),
        )
        for ((i, item) in items.withIndex()) {
            val (icon, label, target) = item
            val active = i == 0
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER_HORIZONTAL
            col.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 4f))

            val iv = ImageView(this)
            iv.setImageResource(icon)
            iv.setColorFilter(getColor(if (active) R.color.primary else R.color.off))
            val ivp = Ui.dp(this, 8f)
            iv.setPadding(Ui.dp(this, 18f), ivp, Ui.dp(this, 18f), ivp)
            if (active) iv.setBackgroundResource(R.drawable.bg_nav_on)
            col.addView(iv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 42f)))

            val tv = TextView(this)
            tv.setText(label)
            tv.textSize = 11f
            tv.gravity = Gravity.CENTER
            tv.setTextColor(getColor(if (active) R.color.primary else R.color.off))
            tv.typeface = if (active) Ui.bold(this) else Ui.regular(this)
            col.addView(tv)

            if (target != null) col.setOnClickListener { startActivity(Intent(this, target)) }
            nav.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    companion object {
        @Volatile private var autoUpdated = false
        @Volatile private var updateChecked = false
    }
}
