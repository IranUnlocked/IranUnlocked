package com.iranunlocked.vpn.ui

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.service.VpnState
import java.util.Locale

class MainActivity : BaseActivity() {

    private lateinit var connectButton: ConnectButton
    private lateinit var ipInfoText: TextView
    private lateinit var statusText: TextView
    private lateinit var statusDetailText: TextView
    private lateinit var timer: TextView
    private lateinit var errorText: TextView
    private lateinit var downText: TextView
    private lateinit var upText: TextView
    private lateinit var serverFlag: FlagView
    private lateinit var serverName: TextView
    private lateinit var serverInfo: TextView
    private lateinit var serverCard: View
    private var downWater: WaterView? = null
    private var upWater: WaterView? = null
    private lateinit var pingText: TextView
    private var pingBars: BarsView? = null
    private var pingSection: View? = null
    private var pingDivider: View? = null
    private var psiphonQuickPanel: LinearLayout? = null
    private var aetherQuickPanel: LinearLayout? = null
    private lateinit var activationText: TextView
    private lateinit var activationIcon: ImageView
    private var protocolText: TextView? = null
    private var protocolIcon: ImageView? = null
    private lateinit var autoIcon: ImageView
    private lateinit var autoProgress: ProgressBar
    private var protocolButton: View? = null
    private var menuButton: View? = null
    private lateinit var refreshSubIcon: ImageView
    private lateinit var refreshSubProgress: ProgressBar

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
        statusDetailText = findViewById(R.id.statusDetailText)
        timer = findViewById(R.id.timer)
        errorText = findViewById(R.id.errorText)
        ipInfoText = findViewById(R.id.ipInfoText)
        downText = findViewById(R.id.downText)
        upText = findViewById(R.id.upText)
        serverFlag = findViewById(R.id.serverFlag)
        serverName = findViewById(R.id.serverName)
        serverInfo = findViewById(R.id.serverInfo)
        serverCard = findViewById(R.id.serverCard)
        serverName.visibility = View.GONE // home shows the flag, not the config name
        pingText = findViewById(R.id.pingText)
        downWater = findViewById(R.id.downWater)
        upWater = findViewById(R.id.upWater)
        pingBars = findViewById(R.id.pingBars)
        pingSection = findViewById(R.id.pingSection)
        pingDivider = findViewById(R.id.pingDivider)
        psiphonQuickPanel = findViewById(R.id.psiphonQuickPanel)
        aetherQuickPanel = findViewById(R.id.aetherQuickPanel)
        downWater?.setWater(getColor(R.color.download))
        upWater?.setWater(getColor(R.color.upload))
        activationText = findViewById(R.id.activationText)
        activationIcon = findViewById(R.id.activationIcon)
        autoIcon = findViewById(R.id.autoIcon)
        autoProgress = findViewById(R.id.autoProgress)
        refreshSubIcon = findViewById(R.id.refreshSubIcon)
        refreshSubProgress = findViewById(R.id.refreshSubProgress)

        connectButton.setOnClickListener { toggleConnection() }
        findViewById<View>(R.id.serverCard).setOnClickListener {
            if (store.engine == "psiphon") pickPsiphonRegion()
            else openServers()
        }
        findViewById<View>(R.id.autoFab).setOnClickListener { runAuto() }
        findViewById<View>(R.id.autoLabel).setOnClickListener { runAuto() }
        findViewById<View>(R.id.refreshSubFab).setOnClickListener { refreshSubscriptions() }
        findViewById<View>(R.id.activationRow).setOnClickListener { startActivity(Intent(this, ActivationActivity::class.java)) }
        setupBottomBar()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 3)
        }

        handleIntent(intent)
        showLastCrash()

        if (!updateChecked) { updateChecked = true; if (store.autoUpdateCheck) checkForUpdate(manual = false) }

        if (!autoUpdated && store.autoUpdateSubs && store.subscriptions().isNotEmpty()) {
            autoUpdated = true
            updateSubscriptions(silent = true)
        }

        loadNotice()
        loadWorkerAndCheckActivation()
        forceUpdateCheck()

        Guide.showOnce(this, "main", listOf(
            Guide.Step(connectButton, getString(R.string.guide_main_connect)),
            Guide.Step(protocolButton, getString(R.string.guide_main_proto)),
            Guide.Step(serverCard, getString(R.string.guide_main_server)),
            Guide.Step(menuButton, getString(R.string.guide_main_menu))
        ))
    }

    /** Forces an update when the installed version is below the remote minimum required version. */
    private fun forceUpdateCheck() {
        Thread {
            val min = try {
                com.iranunlocked.vpn.data.SubscriptionUpdater.fetch(com.iranunlocked.vpn.App.MIN_VERSION_URL)
                    .trim().toIntOrNull()
            } catch (_: Exception) { null } ?: return@Thread
            if (com.iranunlocked.vpn.BuildConfig.VERSION_CODE < min) main.post { if (!isFinishing) showForceUpdate() }
        }.start()
    }

    private var forceBlocked = false

    private fun showForceUpdate() {
        forceBlocked = true
        AlertDialog.Builder(this)
            .setCancelable(false)
            .setTitle(R.string.force_update_title)
            .setMessage(R.string.force_update_msg)
            .setPositiveButton(R.string.update_now) { _, _ -> checkForUpdate(manual = true); finish() }
            .show()
            .apply {
                setOnKeyListener { _, keyCode, _ -> keyCode == android.view.KeyEvent.KEYCODE_BACK }
            }
    }

    override fun onBackPressed() {
        if (forceBlocked) return   // block exit — only Update button works
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** Fetches the remote notice and, when it changes, shows it once as a system notification. */
    private fun loadNotice() {
        Thread {
            try { com.iranunlocked.vpn.service.NoticeCheckJob.checkAndNotify(this) } catch (_: Exception) { }
        }.start()
    }

    /** Fetch worker URL from Sub repo and re-check worker activation if needed. */
    private fun loadWorkerAndCheckActivation() {
        Thread {
            try {
                // 1. Fetch worker URL from Sub repo
                val url = java.net.URL(com.iranunlocked.vpn.App.WORKER_URL_FILE)
                val conn = url.openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                if (conn.responseCode == 200) {
                    val workerUrl = conn.inputStream.bufferedReader().readText().trim()
                    if (workerUrl.startsWith("http")) {
                        com.iranunlocked.vpn.core.WorkerActivation.setWorkerUrl(workerUrl)
                    }
                }
            } catch (_: Exception) { }
            // 2. Always check worker activation on app open (also clears ECDSA if revoked)
            try {
                com.iranunlocked.vpn.core.License.forceRecheckWorkerActivation(this)
                main.post { renderActivation() }
            } catch (_: Exception) { }
        }.start()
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
        forceUpdateCheck()
        // Auto-detect restriction when Psiphon engine is selected
        if (store.engine == "psiphon" && !store.psiphonRestrictionMode) {
            checkRestriction()
        }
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

    /** Check if international internet is blocked (national internet) */
    private fun checkRestriction() {
        Thread {
            val blocked = try {
                val sock = java.net.Socket()
                sock.connect(java.net.InetSocketAddress("google.com", 443), 5000)
                sock.close()
                false
            } catch (_: Exception) { true }
            if (blocked) {
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    android.app.AlertDialog.Builder(this)
                        .setMessage(R.string.restriction_detected)
                        .setPositiveButton(R.string.enable) { _, _ ->
                            store.psiphonRestrictionMode = true
                            store.psiphonBeastMode = true
                            store.psiphonProtocol = "FRONTED-MEEK-CDN-OSSH"
                            if (store.psiphonCdnEdgeIps.isBlank() && store.cachedEdgeIps.isNotBlank()) {
                                store.psiphonCdnEdgeIps = store.cachedEdgeIps
                            }
                            if (store.psiphonCdnSniHostnames.isBlank() && store.cachedSniList.isNotBlank()) {
                                store.psiphonCdnSniHostnames = store.cachedSniList
                            }
                            psiphonPanelBuilt = false
                            buildPsiphonQuickPanel()
                            Toast.makeText(this, R.string.restriction_mode_on, Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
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

    private fun pickPsiphonRegion() {
        val regions = arrayOf(
            "" to "خودکار (سریع‌ترین)", "US" to "🇺🇸 آمریکا", "GB" to "🇬🇧 بریتانیا",
            "DE" to "🇩🇪 آلمان", "NL" to "🇳🇱 هلند", "FR" to "🇫🇷 فرانسه",
            "JP" to "🇯🇵 ژاپن", "SG" to "🇸🇬 سنگاپور", "IN" to "🇮🇳 هند",
            "CA" to "🇨🇦 کانادا", "CH" to "🇨🇭 سوئیس", "SE" to "🇸🇪 سوئد",
            "ES" to "🇪🇸 اسپانیا", "IT" to "🇮🇹 ایتالیا", "RO" to "🇷🇴 رومانی",
            "BG" to "🇧🇬 بلغارستان", "HK" to "🇭🇰 هنگ‌کنگ", "AT" to "🇦🇹 اتریش",
            "CZ" to "🇨🇿 چک", "FI" to "🇫🇮 فنلاند", "NO" to "🇳🇴 نروژ", "DK" to "🇩🇰 دانمارک"
        )
        val labels = regions.map { it.second }.toTypedArray()
        val codes = regions.map { it.first }.toTypedArray()
        val current = codes.indexOf(store.psiphonRegion).coerceAtLeast(0)
        android.app.AlertDialog.Builder(this).setTitle("انتخاب کشور")
            .setSingleChoiceItems(labels, current) { d, i ->
                d.dismiss()
                store.psiphonRegion = codes[i]
                renderState()
            }.show()
    }

    private fun switchEngine(e: String) {
        if (store.engine == e) return
        store.engine = e
        renderState()
    }

    // ------------------------------------------------------------ Psiphon quick panel

    private var psiphonPanelBuilt = false

    private fun buildPsiphonQuickPanel() {
        val panel = psiphonQuickPanel ?: return
        if (psiphonPanelBuilt) return
        psiphonPanelBuilt = true
        panel.removeAllViews()

        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d + 0.5f).toInt()

        // ---- Heavy restriction mode toggle
        val restrictRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
            setBackgroundColor(if (store.psiphonRestrictionMode) 0x1AFF5722.toInt() else 0)
        }
        restrictRow.addView(TextView(this).apply {
            text = "🛡️ " + getString(R.string.restriction_mode)
            textSize = 13f; setTextColor(getColor(R.color.text))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val restrictSwitch = android.widget.Switch(this).apply {
            isChecked = store.psiphonRestrictionMode
            setOnCheckedChangeListener { _, c ->
                store.psiphonRestrictionMode = c
                restrictRow.setBackgroundColor(if (c) 0x1AFF5722.toInt() else 0)
                if (c) {
                    // Auto-enable beast mode + set CDN fronting protocol
                    store.psiphonBeastMode = true
                    store.psiphonProtocol = "FRONTED-MEEK-CDN-OSSH"
                    // Load cached results if available and no manual IPs
                    if (store.psiphonCdnEdgeIps.isBlank() && store.cachedEdgeIps.isNotBlank()) {
                        store.psiphonCdnEdgeIps = store.cachedEdgeIps
                    }
                    if (store.psiphonCdnSniHostnames.isBlank() && store.cachedSniList.isNotBlank()) {
                        store.psiphonCdnSniHostnames = store.cachedSniList
                    }
                    Toast.makeText(this@MainActivity, R.string.restriction_mode_on, Toast.LENGTH_SHORT).show()
                    // Rebuild panel to reflect changes
                    psiphonPanelBuilt = false
                    buildPsiphonQuickPanel()
                } else {
                    Toast.makeText(this@MainActivity, R.string.restriction_mode_off, Toast.LENGTH_SHORT).show()
                }
            }
        }
        restrictRow.addView(restrictSwitch)
        panel.addView(restrictRow)

        // ---- divider after restriction mode
        panel.addView(View(this).apply {
            setBackgroundColor(getColor(R.color.divider))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            topMargin = dp(4f); bottomMargin = dp(4f)
        })

        // ---- Protocol selector
        panel.addView(quickLabel("پروتکل اتصال"))
        panel.addView(quickChip(protocolLabel()) { pickPsiphonProtocol() })

        // ---- Beast mode toggle
        val beastRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
        }
        beastRow.addView(TextView(this).apply {
            text = getString(R.string.psiphon_beast_mode)
            textSize = 13f; setTextColor(getColor(R.color.text))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val beastSwitch = android.widget.Switch(this).apply {
            isChecked = store.psiphonBeastMode
            setOnCheckedChangeListener { _, c -> store.psiphonBeastMode = c }
        }
        beastRow.addView(beastSwitch)
        panel.addView(beastRow)

        // ---- divider
        panel.addView(View(this).apply {
            setBackgroundColor(getColor(R.color.divider))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            topMargin = dp(4f); bottomMargin = dp(4f)
        })

        // ---- CDN Edge IPs
        panel.addView(quickLabel("آی‌پی‌های CDN"))
        panel.addView(quickChip(
            if (store.psiphonCdnEdgeIps.isBlank()) "پیش‌فرض" else "${store.psiphonCdnEdgeIps.lines().filter { it.isNotBlank() }.size} آی‌پی"
        ) { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) })

        // ---- SNI Scanner
        panel.addView(View(this).apply {
            setBackgroundColor(getColor(R.color.divider))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            topMargin = dp(4f); bottomMargin = dp(4f)
        })
        panel.addView(quickChip("🔍  " + getString(R.string.psiphon_sni_scanner)) {
            startActivity(Intent(this@MainActivity, SniScannerActivity::class.java))
        })

        // ---- divider
        panel.addView(View(this).apply {
            setBackgroundColor(getColor(R.color.divider))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            topMargin = dp(4f); bottomMargin = dp(4f)
        })

        // ---- Reset to defaults button
    }

    private fun quickLabel(text: String): TextView {
        val d = resources.displayMetrics.density
        return TextView(this).apply {
            this.text = text
            textSize = 11f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, (4 * d).toInt(), 0, (2 * d).toInt())
        }
    }

    private fun quickChip(text: String, onClick: () -> Unit): TextView {
        val d = resources.displayMetrics.density
        return TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(getColor(R.color.text))
            setBackgroundResource(R.drawable.bg_pill_soft)
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = (3 * d).toInt()
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    // ------------------------------------------------------------ Aether quick panel

    private var aetherPanelBuilt = false

    private fun buildAetherQuickPanel() {
        val panel = aetherQuickPanel ?: return
        if (aetherPanelBuilt) return
        aetherPanelBuilt = true
        panel.removeAllViews()
        val d = resources.displayMetrics.density
        val dp = { v: Int -> (v * d).toInt() }

        // ---- Mode label
        panel.addView(TextView(this).apply {
            text = "حالت اتصال"
            textSize = 13f
            setTextColor(0xFF8B949E.toInt())
            setPadding(dp(8), dp(4), dp(8), 0)
        })

        // ---- Mode tabs row (MASQUE | GOOL | WG | MiM)
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            setBackgroundColor(0xFF1A1A2E.toInt())
            setPadding(dp(4), dp(6), dp(4), dp(6))
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(4)
            layoutParams = lp
        }
        fun addModeTab(label: String, mode: String) {
            val selected = store.aetherMode == mode
            tabRow.addView(TextView(this).apply {
                text = label
                textSize = 11f
                maxLines = 1
                setTypeface(typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setTextColor(if (selected) 0xFFFFFFFF.toInt() else 0xFF888888.toInt())
                gravity = android.view.Gravity.CENTER
                setPadding(dp(10), dp(8), dp(10), dp(8))
                if (selected) {
                    val bg = android.graphics.drawable.GradientDrawable()
                    bg.setColor(0xFF6C3AED.toInt())
                    bg.cornerRadius = dp(16).toFloat()
                    background = bg
                }
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                layoutParams = lp
                setOnClickListener {
                    store.aetherMode = mode
                    aetherPanelBuilt = false
                    renderState()
                }
            })
        }
        addModeTab("MASQUE", "masque")
        addModeTab("GOOL", "gool")
        addModeTab("WG", "wg")
        addModeTab("MiM", "mim")
        panel.addView(tabRow)

        // ---- Settings chips row (SCAN | NOISE | NETWORK)
        val chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(8)
            layoutParams = lp
        }
        fun addSettingChip(title: String, value: String, onClick: () -> Unit) {
            chipsRow.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                val bg = android.graphics.drawable.GradientDrawable()
                bg.setColor(0xFF1A1A2E.toInt())
                bg.cornerRadius = dp(8).toFloat()
                background = bg
                setPadding(dp(8), dp(8), dp(8), dp(8))
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                lp.marginStart = dp(3); lp.marginEnd = dp(3)
                layoutParams = lp
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 9f
                    setTextColor(0xFF888888.toInt())
                    gravity = android.view.Gravity.CENTER
                })
                addView(TextView(this@MainActivity).apply {
                    text = value
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(0xFFFFFFFF.toInt())
                    gravity = android.view.Gravity.CENTER
                    setPadding(0, dp(2), 0, 0)
                })
                setOnClickListener { onClick() }
            })
        }
        val scanVal = when (store.aetherScanMode) {
            "turbo" -> "TURBO"; "thorough" -> "THOROUGH"; "stealth" -> "STEALTH"; "ironclad" -> "IRONCLAD"; else -> "BALANCED"
        }
        val noiseVal = when (store.aetherNoiseProfile) {
            "iran" -> "IRAN"; "firewall" -> "FIREWALL"; else -> "OFF"
        }
        val netVal = if (store.aetherForceH2) "HTTP/2" else "AUTO"

        addSettingChip("SCAN", scanVal) { pickAetherScanMode() }
        addSettingChip("NOISE", noiseVal) { pickAetherNoise() }
        addSettingChip("NETWORK", netVal) {
            store.aetherForceH2 = !store.aetherForceH2
            aetherPanelBuilt = false
            renderState()
        }
        panel.addView(chipsRow)

    }

    private fun pickAetherMode() {
        val modes = arrayOf(
            "masque" to "MASQUE — " + getString(R.string.aether_mode_masque_desc),
            "gool" to "Gool — " + getString(R.string.aether_mode_gool_desc),
            "wg" to "WireGuard — " + getString(R.string.aether_mode_wg_desc),
            "mim" to "MiM — " + getString(R.string.aether_mode_mim_desc)
        )
        val labels = modes.map { it.second }.toTypedArray()
        val codes = modes.map { it.first }.toTypedArray()
        val current = codes.indexOf(store.aetherMode).coerceAtLeast(0)
        android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.aether_mode))
            .setSingleChoiceItems(labels, current) { d, i ->
                store.aetherMode = codes[i]
                aetherPanelBuilt = false
                renderState()
                d.dismiss()
            }.show()
    }

    private fun pickAetherScanMode() {
        val modes = arrayOf(
            "turbo" to "Turbo — " + getString(R.string.aether_scan_turbo_desc),
            "balanced" to getString(R.string.aether_scan_balanced) + " — " + getString(R.string.aether_scan_balanced_desc),
            "thorough" to getString(R.string.aether_scan_thorough) + " — " + getString(R.string.aether_scan_thorough_desc),
            "stealth" to "Stealth — " + getString(R.string.aether_scan_stealth_desc),
            "ironclad" to "Ironclad — " + getString(R.string.aether_scan_ironclad_desc)
        )
        val labels = modes.map { it.second }.toTypedArray()
        val codes = modes.map { it.first }.toTypedArray()
        val current = codes.indexOf(store.aetherScanMode).coerceAtLeast(0)
        android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.aether_scan))
            .setSingleChoiceItems(labels, current) { d, i ->
                store.aetherScanMode = codes[i]
                aetherPanelBuilt = false
                renderState()
                d.dismiss()
            }.show()
    }

    private fun pickAetherNoise() {
        val modes = arrayOf(
            "none" to getString(R.string.aether_noise_none),
            "firewall" to "Firewall",
            "iran" to "Iran"
        )
        val labels = modes.map { it.second }.toTypedArray()
        val codes = modes.map { it.first }.toTypedArray()
        val current = codes.indexOf(store.aetherNoiseProfile).coerceAtLeast(0)
        android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.aether_noise))
            .setSingleChoiceItems(labels, current) { d, i ->
                store.aetherNoiseProfile = codes[i]
                aetherPanelBuilt = false
                renderState()
                d.dismiss()
            }.show()
    }

    // ------------------------------------------------------------ Psiphon helpers

    private fun protocolLabel(): String {
        return when (store.psiphonProtocol) {
            "FRONTED-MEEK-CDN-OSSH" -> "CDN-OSSH"
            "FRONTED-MEEK-CDN-HTTP-OSSH" -> "CDN-HTTP-OSSH"
            "FRONTED-MEEK-CDN-QUIC-OSSH" -> "CDN-QUIC-OSSH"
            else -> "خودکار"
        }
    }

    private fun pickPsiphonProtocol() {
        val protocols = arrayOf(
            "auto" to "خودکار (همه پروتکل‌ها)",
            "FRONTED-MEEK-CDN-OSSH" to "CDN-OSSH",
            "FRONTED-MEEK-CDN-HTTP-OSSH" to "CDN-HTTP-OSSH",
            "FRONTED-MEEK-CDN-QUIC-OSSH" to "CDN-QUIC-OSSH"
        )
        val labels = protocols.map { it.second }.toTypedArray()
        val codes = protocols.map { it.first }.toTypedArray()
        val current = codes.indexOf(store.psiphonProtocol).coerceAtLeast(0)
        android.app.AlertDialog.Builder(this).setTitle("پروتکل اتصال")
            .setSingleChoiceItems(labels, current) { d, i ->
                d.dismiss()
                store.psiphonProtocol = codes[i]
                psiphonPanelBuilt = false
                renderState()
            }.show()
    }

    // ------------------------------------------------------------ bottom bar

    /** Builds the bottom bar: menu button + protocol selector, placed by language. */
    private fun setupBottomBar() {
        val bar = findViewById<FrameLayout>(R.id.bottomBar)
        bar.removeAllViews()
        bar.layoutDirection = View.LAYOUT_DIRECTION_LTR // absolute placement; we flip in code

        val menu = ImageView(this).apply {
            setImageResource(R.drawable.ic_menu)
            setColorFilter(getColor(R.color.primary))
            setBackgroundResource(R.drawable.bg_row)
            val p = Ui.dp(this@MainActivity, 9f); setPadding(p, p, p, p)
            setOnClickListener { showDrawer() }
            contentDescription = getString(R.string.nav_more)
        }
        val menuLp = FrameLayout.LayoutParams(Ui.dp(this, 42f), Ui.dp(this, 42f))

        val proto = buildProtocolButton()
        val protoLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 42f)
        )

        val menuLeft = store.language != "en" // Persian → menu on the left
        menuLp.gravity = (if (menuLeft) Gravity.LEFT else Gravity.RIGHT) or Gravity.CENTER_VERTICAL
        protoLp.gravity = (if (menuLeft) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL
        bar.addView(menu, menuLp)
        bar.addView(proto, protoLp)
        menuButton = menu
        protocolButton = proto
        renderProtocol()
    }

    private fun buildProtocolButton(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_pill_soft)
            val h = Ui.dp(this@MainActivity, 12f); val v = Ui.dp(this@MainActivity, 8f)
            setPadding(h, v, h, v)
            setOnClickListener { showProtocolSheet() }
        }
        val icon = ImageView(this).apply { setImageResource(R.drawable.ic_shield_check) }
        protocolIcon = icon
        row.addView(icon, LinearLayout.LayoutParams(Ui.dp(this, 20f), Ui.dp(this, 20f)))
        val label = TextView(this).apply {
            textSize = 13f
            typeface = Ui.bold(this@MainActivity)
            setTextColor(getColor(R.color.text))
            textDirection = View.TEXT_DIRECTION_LTR
            val s = Ui.dp(this@MainActivity, 8f); setPadding(s, 0, s, 0)
        }
        protocolText = label
        row.addView(label)
        val chev = ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron)
            rotation = 90f // point up (toward the sheet that opens above)
            setColorFilter(getColor(R.color.text_secondary))
        }
        row.addView(chev, LinearLayout.LayoutParams(Ui.dp(this, 18f), Ui.dp(this, 18f)))
        return row
    }

    private fun renderProtocol() {
        protocolText?.text = when (store.engine) {
            "openvpn" -> "OpenVPN"
            "psiphon" -> "Psiphon"
            "aether" -> "Aether"
            else -> "V2Ray"
        }
    }

    /** Bottom-sheet protocol chooser. */
    private fun showProtocolSheet() {
        bottomSheet(getString(R.string.protocol), listOf(
            SheetItem(R.drawable.ic_shield_check, 0xFF5BA6EE.toInt(), "V2Ray", null) { switchEngine("v2ray") },
            SheetItem(R.drawable.ic_shield_check, 0xFF43C49E.toInt(), "OpenVPN", null) { switchEngine("openvpn") },
            SheetItem(R.drawable.ic_shield_check, 0xFFE0A23A.toInt(), "Psiphon", null) { switchEngine("psiphon") },
            SheetItem(R.drawable.ic_shield_check, 0xFFCF6EF0.toInt(), "Aether (WARP)", null) { switchEngine("aether") },
        ))
    }

    /** Bottom-sheet menu (replaces the old overflow menu). */
    private fun showDrawer() {
        bottomSheet(getString(R.string.menu), listOf(
            SheetItem(R.drawable.ic_menu, 0xFF5BA6EE.toInt(), getString(R.string.nav_servers), null) { openServers() },
            SheetItem(R.drawable.ic_refresh, 0xFF43C49E.toInt(), getString(R.string.subscriptions), null) { startActivity(Intent(this, SubscriptionsActivity::class.java)) },
            SheetItem(R.drawable.ic_apps, 0xFF9D96E8.toInt(), getString(R.string.per_app), null) { startActivity(Intent(this, AppsActivity::class.java)) },
            SheetItem(R.drawable.ic_shield_check, 0xFFE0A23A.toInt(), getString(R.string.activation), null) { startActivity(Intent(this, ActivationActivity::class.java)) },
            SheetItem(R.drawable.ic_menu, 0xFFB6B6B6.toInt(), getString(R.string.settings), null) { startActivity(Intent(this, SettingsActivity::class.java)) },
            SheetItem(R.drawable.ic_help, 0xFF43C49E.toInt(), getString(R.string.help_title), null) { startActivity(Intent(this, HelpActivity::class.java)) },
            SheetItem(R.drawable.ic_send, 0xFF39B0E5.toInt(), getString(R.string.telegram_channel), null) { Ui.openTelegram(this, "IranUnlocked") },
            SheetItem(R.drawable.ic_send, 0xFF9D96E8.toInt(), getString(R.string.telegram_proxy), null) { startActivity(Intent(this, TelegramProxyActivity::class.java)) },
            SheetItem(R.drawable.ic_refresh, 0xFF5BA6EE.toInt(), getString(R.string.downloads_title), null) { startActivity(Intent(this, DownloadsActivity::class.java)) },
            SheetItem(R.drawable.ic_help, 0xFFE0A23A.toInt(), getString(R.string.feedback_title), null) { startActivity(Intent(this, FeedbackActivity::class.java)) },
            SheetItem(R.drawable.ic_share, 0xFFF0384E.toInt(), getString(R.string.share_app), getString(R.string.share_app_sub)) { shareApp() },
        ))
    }

    private class SheetItem(val icon: Int, val color: Int, val title: String, val sub: String?, val onClick: () -> Unit)

    private fun bottomSheet(title: String, items: List<SheetItem>) {
        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d + 0.5f).toInt()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val bg = android.graphics.drawable.GradientDrawable()
            bg.setColor(getColor(R.color.card))
            bg.cornerRadii = floatArrayOf(dp(24f).toFloat(), dp(24f).toFloat(), dp(24f).toFloat(), dp(24f).toFloat(), 0f, 0f, 0f, 0f)
            background = bg
            setPadding(0, dp(10f), 0, dp(18f))
        }
        // grab handle
        content.addView(View(this).apply {
            setBackgroundColor(getColor(R.color.divider))
        }, LinearLayout.LayoutParams(dp(40f), dp(5f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(12f)
        })
        // title
        content.addView(TextView(this).apply {
            text = title
            textSize = 16f
            typeface = Ui.bold(this@MainActivity)
            setTextColor(getColor(R.color.text))
            setPadding(dp(20f), 0, dp(20f), dp(8f))
        })

        val dlg = android.app.Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)

        for (item in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18f), dp(11f), dp(18f), dp(11f))
                isClickable = true
                setBackgroundResource(R.drawable.bg_row)
                setOnClickListener { dlg.dismiss(); item.onClick() }
            }
            val chip = FrameLayout(this).apply {
                val g = android.graphics.drawable.GradientDrawable()
                g.shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                g.cornerRadius = dp(12f).toFloat()
                g.setColor((item.color and 0x00FFFFFF) or 0x2E000000) // ~18% alpha
                background = g
            }
            val ic = ImageView(this).apply { setImageResource(item.icon); setColorFilter(item.color) }
            chip.addView(ic, FrameLayout.LayoutParams(dp(21f), dp(21f)).apply { gravity = Gravity.CENTER })
            row.addView(chip, LinearLayout.LayoutParams(dp(40f), dp(40f)))

            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val s = dp(14f); setPadding(s, 0, s, 0)
            }
            texts.addView(TextView(this).apply {
                text = item.title; textSize = 15f; typeface = Ui.regular(this@MainActivity)
                setTextColor(getColor(R.color.text))
            })
            item.sub?.let {
                texts.addView(TextView(this).apply {
                    text = it; textSize = 11f; typeface = Ui.regular(this@MainActivity)
                    setTextColor(getColor(R.color.text_secondary))
                })
            }
            row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            content.addView(row)
        }

        dlg.setContentView(content)
        dlg.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setBackgroundDrawableResource(android.R.color.transparent)
        }
        dlg.show()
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

    private fun refreshSubscriptions() {
        if (store.subscriptions().isEmpty()) {
            toast(getString(R.string.no_subs))
            return
        }
        refreshSubIcon.visibility = View.INVISIBLE
        refreshSubProgress.visibility = View.VISIBLE
        updateSubscriptions(silent = false) {
            refreshSubIcon.visibility = View.VISIBLE
            refreshSubProgress.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------ rendering

    private fun renderState() {
        when (VpnState.status) {
            VpnState.Status.CONNECTED -> {
                connectButton.state = ConnectButton.State.ON
                statusText.setText(R.string.connected)
                statusText.setTextColor(getColor(R.color.good))
                // delay IP fetch so tunnel is fully established
                if (lastIpFetchState != VpnState.Status.CONNECTED) {
                    lastIpFetchState = null
                    ipInfoText.text = "⏳"
                    connectedIpRetries = 0
                    main.removeCallbacksAndMessages("ipfetch")
                    main.postDelayed({ lastIpFetchState = null; fetchIpInfo() }, 6000)
                }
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
                lastIpFetchState = null
            }
        }
        // Show connection detail under "در حال اتصال"
        val detail = VpnState.statusDetail
        if (VpnState.status == VpnState.Status.CONNECTING && detail != null) {
            statusDetailText.text = detail
            statusDetailText.visibility = View.VISIBLE
        } else {
            statusDetailText.visibility = View.GONE
        }

        // fetch IP only for STOPPED state; CONNECTED uses delayed fetch above
        if (VpnState.status == VpnState.Status.STOPPED) fetchIpInfo()

        val err = VpnState.lastError
        if (VpnState.status == VpnState.Status.STOPPED && err != null) {
            errorText.text = err
            errorText.visibility = View.VISIBLE
        } else {
            errorText.visibility = View.GONE
        }

        val p = store.profile(store.selectedId)
        // Hide auto-connect and sub-refresh for Psiphon/Aether (they have their own servers)
        val isPsiphon = store.engine == "psiphon"
        val isAether = store.engine == "aether"
        val isServerless = isPsiphon || isAether
        // Compact layout for Psiphon to leave room for quick panel; Aether gets larger button
        if (isPsiphon) {
            val btnSize = Ui.dp(this, 140f)
            connectButton.layoutParams = connectButton.layoutParams.apply { width = btnSize; height = btnSize }
            val telemetryStrip = findViewById<View>(R.id.downWater)?.parent?.parent as? android.view.ViewGroup
            telemetryStrip?.layoutParams?.height = Ui.dp(this, 48f)
            telemetryStrip?.requestLayout()
            serverCard.setPadding(Ui.dp(this, 8f), Ui.dp(this, 8f), Ui.dp(this, 8f), Ui.dp(this, 8f))
            val flagSize = Ui.dp(this, 28f)
            serverFlag.layoutParams = serverFlag.layoutParams.apply { width = flagSize; height = flagSize }
        } else if (isAether) {
            val btnSize = Ui.dp(this, 220f)
            connectButton.layoutParams = connectButton.layoutParams.apply { width = btnSize; height = btnSize }
            val telemetryStrip = findViewById<View>(R.id.downWater)?.parent?.parent as? android.view.ViewGroup
            telemetryStrip?.layoutParams?.height = Ui.dp(this, 68f)
            telemetryStrip?.requestLayout()
            serverCard.setPadding(Ui.dp(this, 10f), Ui.dp(this, 10f), Ui.dp(this, 10f), Ui.dp(this, 10f))
            val flagSize = Ui.dp(this, 32f)
            serverFlag.layoutParams = serverFlag.layoutParams.apply { width = flagSize; height = flagSize }
        } else {
            // Restore default sizes from XML
            val btnSize = Ui.dp(this, 300f)
            connectButton.layoutParams = connectButton.layoutParams.apply { width = btnSize; height = btnSize }
            val telemetryStrip = findViewById<View>(R.id.downWater)?.parent?.parent as? android.view.ViewGroup
            telemetryStrip?.layoutParams?.height = Ui.dp(this, 88f)
            telemetryStrip?.requestLayout()
            serverCard.setPadding(Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f))
            val flagSize = Ui.dp(this, 40f)
            serverFlag.layoutParams = serverFlag.layoutParams.apply { width = flagSize; height = flagSize }
        }

        findViewById<View>(R.id.autoFab)?.visibility = if (isServerless) View.GONE else View.VISIBLE
        findViewById<View>(R.id.autoLabel)?.visibility = if (isServerless) View.GONE else View.VISIBLE
        findViewById<View>(R.id.refreshSubFab)?.visibility = if (isServerless) View.GONE else View.VISIBLE
        findViewById<View>(R.id.refreshSubLabel)?.visibility = if (isServerless) View.GONE else View.VISIBLE

        // Hide server card for Aether (uses Cloudflare, no server selection)
        serverCard.visibility = if (isAether) View.GONE else View.VISIBLE

        if (isAether) {
            buildAetherQuickPanel()
        } else if (isPsiphon) {
            // Psiphon uses its own server network — show branded card
            val region = store.psiphonRegion
            val regionMap = mapOf("US" to "🇺🇸", "GB" to "🇬🇧", "DE" to "🇩🇪", "NL" to "🇳🇱",
                "FR" to "🇫🇷", "JP" to "🇯🇵", "SG" to "🇸🇬", "IN" to "🇮🇳", "CA" to "🇨🇦",
                "CH" to "🇨🇭", "SE" to "🇸🇪", "ES" to "🇪🇸", "IT" to "🇮🇹", "RO" to "🇷🇴",
                "BG" to "🇧🇬", "HK" to "🇭🇰", "AT" to "🇦🇹", "CZ" to "🇨🇿", "FI" to "🇫🇮",
                "NO" to "🇳🇴", "DK" to "🇩🇰")
            val regionNames = mapOf("US" to "آمریکا", "GB" to "بریتانیا", "DE" to "آلمان",
                "NL" to "هلند", "FR" to "فرانسه", "JP" to "ژاپن", "SG" to "سنگاپور",
                "IN" to "هند", "CA" to "کانادا", "CH" to "سوئیس", "SE" to "سوئد",
                "ES" to "اسپانیا", "IT" to "ایتالیا", "RO" to "رومانی", "BG" to "بلغارستان",
                "HK" to "هنگ‌کنگ", "AT" to "اتریش", "CZ" to "چک", "FI" to "فنلاند",
                "NO" to "نروژ", "DK" to "دانمارک")
            serverFlag.emoji = if (region.isNotEmpty()) regionMap[region] ?: "🛡️" else "🛡️"
            serverInfo.text = "Psiphon · " + if (region.isNotEmpty()) (regionNames[region] ?: region) else getString(R.string.psiphon_auto_server)
            serverInfo.setTextColor(0xFFE0A23A.toInt())
            serverInfo.setShadowLayer(0f, 0f, 0f, 0)
            serverCard.setBackgroundResource(R.drawable.bg_ticket)
            buildPsiphonQuickPanel()
        } else if (p == null) {
            serverFlag.emoji = "🌐"
            serverInfo.setText(R.string.tap_choose_server)
            serverInfo.setTextColor(getColor(R.color.text_secondary))
            serverInfo.setShadowLayer(0f, 0f, 0f, 0)
            serverCard.setBackgroundResource(R.drawable.bg_ticket)
        } else {
            val code = p.countryCode
            serverFlag.emoji = Ui.flagEmoji(code)
            val ping = if (p.delay > 0) " · " + getString(R.string.ping_ms, p.delay.toInt()) else ""
            serverInfo.text = Ui.countryName(this, code) + " · " + p.displayProtocol + ping
            tintServerCard(code)
        }
        // Ping: show for V2Ray/OpenVPN, hide for Psiphon/Aether
        val showPing = !isServerless
        pingSection?.visibility = if (showPing) View.VISIBLE else View.GONE
        pingDivider?.visibility = if (showPing) View.VISIBLE else View.GONE
        if (showPing) {
            pingBars?.setPing(if (p != null && p.delay > 0) p.delay else 0)
            pingText.text = if (p != null && p.delay > 0) getString(R.string.ping_ms, p.delay.toInt()) else "—"
            pingText.setTextColor(getColor(when {
                p == null || p.delay <= 0 -> R.color.text
                p.delay < 400 -> R.color.good
                p.delay < 1000 -> R.color.mid
                else -> R.color.bad
            }))
            // Auto-ping selected server if no result yet
            if (p != null && p.delay <= 0 && !testing.contains(p.id)) {
                ping(listOf(p), { pp ->
                    pingBars?.setPing(if (pp.delay > 0) pp.delay else 0)
                    pingText.text = if (pp.delay > 0) getString(R.string.ping_ms, pp.delay.toInt()) else "—"
                    pingText.setTextColor(getColor(when {
                        pp.delay <= 0 -> R.color.text
                        pp.delay < 400 -> R.color.good
                        pp.delay < 1000 -> R.color.mid
                        else -> R.color.bad
                    }))
                })
            }
        }
        // Toggle the ScrollView wrapper for quick panels
        val psiphonScroll = findViewById<View>(R.id.psiphonQuickScroll)
        psiphonScroll?.visibility = if (isPsiphon) View.VISIBLE else View.GONE
        psiphonQuickPanel?.visibility = if (isPsiphon) View.VISIBLE else View.GONE
        val aetherScroll = findViewById<View>(R.id.aetherQuickScroll)
        aetherScroll?.visibility = if (isAether) View.VISIBLE else View.GONE
        renderActivation()
        renderProtocol()
        renderTicker()
    }

    private fun renderActivation() {
        val st = com.iranunlocked.vpn.core.License.status(this)
        val ok = st.valid
        activationText.text = when {
            ok -> getString(R.string.active_short, com.iranunlocked.vpn.core.License.formatDate(this, st.expiresAt))
            st.reason == com.iranunlocked.vpn.core.Activation.Reason.EXPIRED -> getString(R.string.expired_short)
            else -> getString(R.string.not_active_short)
        }
        val days = (st.expiresAt - System.currentTimeMillis() / 1000) / 86400
        val warn = !ok || days <= 5
        val color = getColor(if (warn) R.color.primary else R.color.text_secondary)
        activationText.setTextColor(color)
        activationIcon.setColorFilter(color)
        // Show version
        findViewById<TextView>(R.id.mainVersionText)?.text = packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    }

    private fun renderTicker() {
        if (VpnState.status == VpnState.Status.CONNECTED) {
            val s = (System.currentTimeMillis() - VpnState.connectedAt) / 1000
            timer.text = String.format(Locale.US, "· %02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
            val (rx, tx) = VpnState.traffic()
            downText.text = Ui.formatBytes(rx)
            upText.text = Ui.formatBytes(tx)
            downWater?.setLevel(waterLevel(rx))
            upWater?.setLevel(waterLevel(tx))
        } else {
            timer.text = "· 00:00:00"
            downText.text = "0 B"
            upText.text = "0 B"
            downWater?.setLevel(0f)
            upWater?.setLevel(0f)
        }
    }

    /** Fills the whole server card with a gradient of the flag's colors. */
    private fun tintServerCard(code: String?) {
        val r = Ui.dp(this, 14f).toFloat()
        val grad = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, Ui.flagColors(code))
        grad.cornerRadius = r
        val scrim = android.graphics.drawable.GradientDrawable()  // keeps text readable over light bands
        scrim.setColor(0x4D000000)
        scrim.cornerRadius = r
        scrim.setStroke(Ui.dp(this, 1.5f), 0x55000000)
        serverCard.background = android.graphics.drawable.LayerDrawable(
            arrayOf<android.graphics.drawable.Drawable>(grad, scrim))
        serverInfo.setTextColor(0xFFFFFFFF.toInt())
        serverInfo.setShadowLayer(Ui.dp(this, 3f).toFloat(), 0f, Ui.dp(this, 1f).toFloat(), 0xCC000000.toInt())
    }

    /** Maps bytes to a 0..1 water level: a small floor so it's visible, then rises slowly (caps ~1 GB). */
    private fun waterLevel(bytes: Long): Float {
        if (bytes <= 0) return 0f
        return (0.14 + 0.86 * (bytes.toDouble() / 1_073_741_824.0)).coerceIn(0.0, 1.0).toFloat()
    }

    // ------------------------------------------------------------ IP info

    private var lastIpFetchState: VpnState.Status? = null

    private var lastDisconnectedIp: String? = null
    private var ipRetryCount = 0
    @Volatile private var ipFetchRunning = false

    private fun fetchIpInfo() {
        val current = VpnState.status
        if (current == VpnState.Status.CONNECTING) return
        if (ipFetchRunning) return
        ipFetchRunning = true
        ipInfoText.text = "⏳"
        Thread {
            var result: Triple<String, String, String>? = null
            try {
                result = tryIpApis()
            } catch (_: Exception) {}
            runOnUiThread {
                ipFetchRunning = false
                if (result != null) {
                    val ip = result!!.second
                    if (current == VpnState.Status.STOPPED) lastDisconnectedIp = ip
                    val flag = Ui.flagEmoji(result!!.first)
                    ipInfoText.text = "$flag  $ip  (${result!!.third})"
                    lastIpFetchState = current
                    ipRetryCount = 0
                } else if (VpnState.status == VpnState.Status.CONNECTED) {
                    // Retry indefinitely while connected — proxy may not be ready
                    ipRetryCount++
                    val delay = if (ipRetryCount < 5) 3000L else 5000L
                    ipInfoText.text = "⏳ تلاش ${ipRetryCount}..."
                    main.postDelayed({ fetchIpInfo() }, delay)
                } else {
                    ipInfoText.text = ""
                    ipRetryCount = 0
                }
            }
        }.start()
    }

    /** Try multiple IP APIs with fallback. Returns Triple(countryCode, ip, countryName) or null */
    private fun tryIpApis(): Triple<String, String, String>? {
        val timeout = 8000
        val port = VpnState.socksPort

        // When connected with SOCKS proxy, route IP check through it (app is excluded from VPN)
        if (VpnState.status == VpnState.Status.CONNECTED && port > 0) {
            val proxyResult = fetchIpThroughProxy(port, timeout)
            if (proxyResult != null) return proxyResult
            // If proxy failed, fall through to direct APIs
            android.util.Log.w("IpCheck", "Proxy failed, falling through to direct APIs")
        }

        // Direct HTTP connections (used when disconnected, or as fallback for OpenVPN/proxy failure)
        val apis = listOf<() -> Triple<String, String, String>?>(
            {
                val conn = openConn("https://ipwho.is/", timeout)
                val j = org.json.JSONObject(conn.inputStream.bufferedReader().readText())
                conn.disconnect()
                if (j.optBoolean("success", false))
                    Triple(j.optString("country_code", ""), j.optString("ip", "?"), j.optString("country", ""))
                else null
            },
            {
                val conn = openConn("https://ipapi.co/json/", timeout)
                conn.setRequestProperty("User-Agent", "IranUnlocked")
                val j = org.json.JSONObject(conn.inputStream.bufferedReader().readText())
                conn.disconnect()
                Triple(j.optString("country_code", ""), j.optString("ip", "?"), j.optString("country_name", ""))
            },
            {
                val conn = openConn("http://ip-api.com/json/?fields=query,countryCode,country", timeout)
                val j = org.json.JSONObject(conn.inputStream.bufferedReader().readText())
                conn.disconnect()
                Triple(j.optString("countryCode", ""), j.optString("query", "?"), j.optString("country", ""))
            }
        )
        for (api in apis) {
            try { val r = api(); if (r != null) return r } catch (_: Exception) {}
        }
        return null
    }

    /**
     * Fetch a URL body through the active SOCKS proxy (when connected) so the
     * request goes through the VPN tunnel.  The app excludes itself from the
     * VPN (addDisallowedApplication), so a plain HttpURLConnection always
     * bypasses the tunnel.
     *
     * For HTTPS through SOCKS5, Java's HttpURLConnection resolves DNS locally
     * (before the proxy), which fails when the app has no direct internet.
     * We work around this by using only HTTP APIs when going through the proxy,
     * or falling back to a raw socket request.
     */
    private fun openConn(url: String, timeout: Int): java.net.HttpURLConnection {
        val u = java.net.URL(url)
        val conn = u.openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = timeout
        conn.readTimeout = timeout
        return conn
    }

    /** Fetch IP info through the SOCKS proxy so the request goes through the VPN tunnel. */
    private fun fetchIpThroughProxy(port: Int, timeout: Int): Triple<String, String, String>? {
        val tag = "IpCheck"
        android.util.Log.d(tag, "fetchIpThroughProxy: port=$port timeout=$timeout")
        val proxy = java.net.Proxy(java.net.Proxy.Type.SOCKS, java.net.InetSocketAddress("127.0.0.1", port))

        // Method 1: HttpURLConnection with SOCKS proxy (works for HTTP, not HTTPS)
        val httpApis = listOf(
            "http://ip-api.com/json/?fields=query,countryCode,country",
            "http://ipinfo.io/json",
            "http://ifconfig.me/all.json",
        )
        for (url in httpApis) {
            try {
                android.util.Log.d(tag, "HttpURLConnection via SOCKS: $url")
                val conn = java.net.URL(url).openConnection(proxy) as java.net.HttpURLConnection
                conn.connectTimeout = timeout
                conn.readTimeout = timeout
                conn.setRequestProperty("User-Agent", "curl/7.0")
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                android.util.Log.d(tag, "Response: ${body.take(200)}")
                val j = org.json.JSONObject(body)
                val ip = j.optString("query", j.optString("ip", ""))
                val cc = j.optString("countryCode", j.optString("country_code", j.optString("country", "")))
                val cn = j.optString("country", j.optString("region", ""))
                if (ip.isNotBlank()) {
                    android.util.Log.d(tag, "Got IP=$ip CC=$cc via HttpURLConnection")
                    return Triple(cc, ip, cn)
                }
            } catch (e: Exception) {
                android.util.Log.w(tag, "HttpURLConnection failed $url: ${e.javaClass.simpleName}: ${e.message}")
            }
        }

        // Method 2: Raw socket through SOCKS (fallback)
        val rawApis = listOf(
            Triple("ip-api.com", 80, "GET /json/?fields=query,countryCode,country HTTP/1.1\r\nHost: ip-api.com\r\nConnection: close\r\n\r\n"),
            Triple("httpbin.org", 80, "GET /ip HTTP/1.1\r\nHost: httpbin.org\r\nConnection: close\r\n\r\n"),
        )
        for ((host, httpPort, request) in rawApis) {
            try {
                android.util.Log.d(tag, "Raw socket via SOCKS: $host:$httpPort")
                val sock = java.net.Socket(proxy)
                sock.soTimeout = timeout
                sock.connect(java.net.InetSocketAddress.createUnresolved(host, httpPort), timeout)
                sock.getOutputStream().write(request.toByteArray())
                sock.getOutputStream().flush()
                val response = sock.getInputStream().bufferedReader().readText()
                sock.close()
                android.util.Log.d(tag, "Raw response: ${response.take(200)}")
                val jsonStart = response.indexOf('{')
                if (jsonStart >= 0) {
                    val j = org.json.JSONObject(response.substring(jsonStart))
                    val ip = j.optString("query", j.optString("origin", j.optString("ip", "")))
                    val cc = j.optString("countryCode", j.optString("country_code", ""))
                    val cn = j.optString("country", "")
                    if (ip.isNotBlank()) {
                        android.util.Log.d(tag, "Got IP=$ip via raw socket $host")
                        return Triple(cc, ip, cn)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w(tag, "Raw socket failed $host: ${e.javaClass.simpleName}: ${e.message}")
            }
        }

        // Method 3: Plain text IP via raw socket
        try {
            android.util.Log.d(tag, "Raw socket icanhazip.com")
            val sock = java.net.Socket(proxy)
            sock.soTimeout = timeout
            sock.connect(java.net.InetSocketAddress.createUnresolved("icanhazip.com", 80), timeout)
            sock.getOutputStream().write("GET / HTTP/1.1\r\nHost: icanhazip.com\r\nConnection: close\r\n\r\n".toByteArray())
            sock.getOutputStream().flush()
            val response = sock.getInputStream().bufferedReader().readText()
            sock.close()
            val lines = response.split("\n").map { it.trim() }.filter { it.matches(Regex("\\d+\\.\\d+\\.\\d+\\.\\d+")) }
            if (lines.isNotEmpty()) {
                android.util.Log.d(tag, "Got IP=${lines.first()} via icanhazip")
                return Triple("", lines.first(), "")
            }
        } catch (e: Exception) {
            android.util.Log.w(tag, "icanhazip failed: ${e.javaClass.simpleName}: ${e.message}")
        }

        android.util.Log.w(tag, "All ${httpApis.size + rawApis.size + 1} proxy methods failed on port $port")
        return null
    }

    companion object {
        @Volatile private var autoUpdated = false
        @Volatile private var updateChecked = false
    }
}
