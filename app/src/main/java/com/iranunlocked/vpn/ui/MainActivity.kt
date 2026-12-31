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
import android.content.res.Configuration
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.service.VpnState
import java.util.Locale

class MainActivity : BaseActivity() {

    private fun isDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES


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

        // Register cross-process receivers for Firefox (:firefox process)
        VpnState.registerCrossProcess(this)
        LogActivity.registerCrossProcessLogs(this)
        com.iranunlocked.vpn.service.Tunnel.refreshFirefoxState(this)

        connectButton = findViewById(R.id.connectButton)
        connectButton.engine = store.engine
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
        // Rebuild Firefox panel so server subtitle refreshes after returning from servers page
        if (store.engine == "firefox") firefoxPanelBuilt = false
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
    private var restrictionCheckDone = false
    private fun checkRestriction() {
        if (restrictionCheckDone) return
        restrictionCheckDone = true
        Thread {
            val blocked = try {
                val sock = java.net.Socket()
                sock.connect(java.net.InetSocketAddress("google.com", 443), 5000)
                sock.close()
                false
            } catch (_: Exception) { true }
            if (blocked) {
                runOnUiThread {
                    if (isFinishing || store.engine != "psiphon") return@runOnUiThread
                    android.app.AlertDialog.Builder(this)
                        .setMessage(R.string.restriction_detected)
                        .setPositiveButton(R.string.enable) { _, _ ->
                            if (store.engine != "psiphon") return@setPositiveButton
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
        connectButton.engine = e
        psiphonPanelBuilt = false
        aetherPanelBuilt = false
        firefoxPanelBuilt = false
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

        // ---- Row 1: Restriction mode (toggle) | Beast mode (toggle)
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // Restriction toggle
        val restrictCell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setBackgroundColor(if (store.psiphonRestrictionMode) 0x1AFF5722.toInt() else 0)
            setPadding(0, dp(2f), dp(4f), dp(2f))
        }
        restrictCell.addView(TextView(this).apply {
            text = "🛡️ محدودیت شدید"
            textSize = 12f; setTextColor(getColor(R.color.text))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val restrictSwitch = android.widget.Switch(this).apply {
            isChecked = store.psiphonRestrictionMode
            setOnCheckedChangeListener { _, c ->
                store.psiphonRestrictionMode = c
                restrictCell.setBackgroundColor(if (c) 0x1AFF5722.toInt() else 0)
                if (c) {
                    store.psiphonBeastMode = true
                    store.psiphonProtocol = "FRONTED-MEEK-CDN-OSSH"
                    if (store.psiphonCdnEdgeIps.isBlank() && store.cachedEdgeIps.isNotBlank())
                        store.psiphonCdnEdgeIps = store.cachedEdgeIps
                    if (store.psiphonCdnSniHostnames.isBlank() && store.cachedSniList.isNotBlank())
                        store.psiphonCdnSniHostnames = store.cachedSniList
                    Toast.makeText(this@MainActivity, R.string.restriction_mode_on, Toast.LENGTH_SHORT).show()
                    psiphonPanelBuilt = false
                    buildPsiphonQuickPanel()
                } else {
                    Toast.makeText(this@MainActivity, R.string.restriction_mode_off, Toast.LENGTH_SHORT).show()
                }
            }
        }
        restrictCell.addView(restrictSwitch)
        row1.addView(restrictCell)

        // Divider between columns
        row1.addView(View(this).apply {
            setBackgroundColor(getColor(R.color.divider))
        }, LinearLayout.LayoutParams(dp(1f), LinearLayout.LayoutParams.MATCH_PARENT).apply {
            leftMargin = dp(4f); rightMargin = dp(4f)
        })

        // Beast toggle
        val beastCell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(4f), dp(2f), 0, dp(2f))
        }
        beastCell.addView(TextView(this).apply {
            text = getString(R.string.psiphon_beast_mode)
            textSize = 12f; setTextColor(getColor(R.color.text))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        beastCell.addView(android.widget.Switch(this).apply {
            isChecked = store.psiphonBeastMode
            setOnCheckedChangeListener { _, c -> store.psiphonBeastMode = c }
        })
        row1.addView(beastCell)
        panel.addView(row1)

        // ---- Divider
        panel.addView(View(this).apply {
            setBackgroundColor(getColor(R.color.divider))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            topMargin = dp(2f); bottomMargin = dp(2f)
        })

        // ---- Row 2: Protocol (chip) | CDN IPs (chip)
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row2.addView(quickChip("پروتکل: ${protocolLabel()}") { pickPsiphonProtocol() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4f)
            }
        })
        row2.addView(quickChip(
            "CDN: " + (if (store.psiphonCdnEdgeIps.isBlank()) "پیش‌فرض" else "${store.psiphonCdnEdgeIps.lines().filter { it.isNotBlank() }.size} IP")
        ) { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4f)
            }
        })
        panel.addView(row2)

        // ---- Row 3: SNI Scanner | Reset
        val row3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row3.addView(quickChip("🔍 " + getString(R.string.psiphon_sni_scanner)) {
            startActivity(Intent(this@MainActivity, SniScannerActivity::class.java))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4f)
            }
        })
        row3.addView(quickChip("↺ بازنشانی") {
            store.psiphonRestrictionMode = false
            store.psiphonBeastMode = false
            store.psiphonProtocol = "auto"
            store.psiphonCdnEdgeIps = ""
            store.psiphonCdnSniHostnames = ""
            store.psiphonRegion = ""
            Toast.makeText(this@MainActivity, "تنظیمات سایفون بازنشانی شد", Toast.LENGTH_SHORT).show()
            psiphonPanelBuilt = false
            buildPsiphonQuickPanel()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4f)
            }
        })
        panel.addView(row3)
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
            gravity = Gravity.CENTER
            setPadding((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = (2 * d).toInt()
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    // ------------------------------------------------------------ Aether quick panel

    private var aetherPanelBuilt = false

    // ---- Firefox quick panel (reuses aetherQuickPanel view)
    private var firefoxPanelBuilt = false

    private fun buildFirefoxQuickPanel() {
        val panel = aetherQuickPanel ?: return
        if (firefoxPanelBuilt) return
        firefoxPanelBuilt = true
        panel.removeAllViews()
        panel.visibility = View.VISIBLE
        (panel.parent as? View)?.let {
            it.visibility = View.VISIBLE
            // Firefox builds its own cards — remove parent card bg & padding
            it.background = null
            panel.setPadding(0, 0, 0, 0)
        }

        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d + 0.5f).toInt()
        val dark = isDark()

        // ── Tile helper ──
        data class TileInfo(val iconRes: Int, val label: String,
                            val iconBg: Int, val iconFg: Int, val onClick: () -> Unit)

        data class TileAccent(val dark: Int, val light: Int)
        // Order matches tiles: server, accounts, settings
        val tileAccents = listOf(
            TileAccent(0xFF5DCAA5.toInt(), 0xFF1D9E75.toInt()),  // teal — server
            TileAccent(0xFFAFA9EC.toInt(), 0xFF534AB7.toInt()),  // purple — accounts
            TileAccent(0xFFF0997B.toInt(), 0xFFD85A30.toInt())   // coral — settings
        )

        // ── Resolve selected server name + ping for tile ──
        val foxCountryCode = store.firefoxRoutingCountry
        var foxServerName = when (foxCountryCode) {
            "", "auto" -> "پیشنهادی"
            "fastest" -> "سریع‌ترین"
            else -> foxCountryCode.uppercase()
        }
        var foxPing = 0
        // Try to get the name & ping from cached locations
        if (foxCountryCode.length == 2) {
            val cached = store.cachedFirefoxLocations()
            if (cached != null) {
                try {
                    val obj = org.json.JSONObject(cached)
                    val arr = obj.optJSONArray("locations")
                    if (arr != null) for (i in 0 until arr.length()) {
                        val loc = arr.getJSONObject(i)
                        if (loc.optString("code", "").equals(foxCountryCode, true)) {
                            foxServerName = loc.optString("name", foxServerName)
                            foxPing = loc.optInt("ping_ms", 0)
                            break
                        }
                    }
                } catch (_: Exception) {}
            }
        }
        // Build flag emoji
        val foxFlag = if (foxCountryCode.length == 2) {
            val f = 0x1F1E6 + (foxCountryCode[0].uppercaseChar() - 'A')
            val s = 0x1F1E6 + (foxCountryCode[1].uppercaseChar() - 'A')
            String(intArrayOf(f, s), 0, 2) + " "
        } else ""
        val serverSubtitle = foxFlag + foxServerName + if (foxPing > 0) "  ·  ${foxPing}ms" else ""

        val tiles = listOf(
            TileInfo(
                R.drawable.ic_tile_server, "انتخاب سرور",
                if (dark) 0xFF1A1A1A.toInt() else 0xFFF5F5F5.toInt(),
                if (dark) tileAccents[0].dark else tileAccents[0].light
            ) { startActivity(android.content.Intent(this, FirefoxServersActivity::class.java)) },
            TileInfo(
                R.drawable.ic_tile_accounts, "مدیریت اکانت‌ها",
                if (dark) 0xFF1A1A1A.toInt() else 0xFFF5F5F5.toInt(),
                if (dark) tileAccents[1].dark else tileAccents[1].light
            ) { startActivity(android.content.Intent(this, FirefoxAccountsActivity::class.java)) },
            TileInfo(
                R.drawable.ic_tile_settings, "تنظیمات بیشتر",
                if (dark) 0xFF1A1A1A.toInt() else 0xFFF5F5F5.toInt(),
                if (dark) tileAccents[2].dark else tileAccents[2].light
            ) { startActivity(android.content.Intent(this, FirefoxSettingsActivity::class.java)) }
        )

        // ══════ Tiles Row ══════
        val tilesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
        }

        for ((idx, info) in tiles.withIndex()) {
            val accentColor = if (dark) tileAccents[idx].dark else tileAccents[idx].light

            // Outer wrapper for clipping the accent line
            val tileWrap = android.widget.FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).also {
                    it.marginStart = dp(5f); it.marginEnd = dp(5f)
                }
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) {
                        o.setRoundRect(0, 0, v.width, v.height, dp(14f).toFloat())
                    }
                }
            }

            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                val bg = android.graphics.drawable.GradientDrawable()
                bg.cornerRadius = dp(14f).toFloat()
                bg.setColor(if (dark) 0xFF1A1A1A.toInt() else 0xFFF7F7F7.toInt())
                bg.setStroke(1, if (dark) 0xFF252525.toInt() else 0xFFE0E0E0.toInt())
                background = bg
                setPadding(dp(8f), dp(16f), dp(8f), dp(14f))
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT)
                setOnClickListener { info.onClick() }
                val attrs = intArrayOf(android.R.attr.selectableItemBackground)
                val ta = this@MainActivity.obtainStyledAttributes(attrs)
                foreground = ta.getDrawable(0); ta.recycle()
            }

            // Icon (no circle bg, just colored icon)
            tile.addView(android.widget.ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28f), dp(28f)).also {
                    it.gravity = android.view.Gravity.CENTER
                }
                setImageResource(info.iconRes)
                setColorFilter(accentColor)
            })

            // Label
            tile.addView(android.widget.TextView(this).apply {
                text = info.label; textSize = 12f
                setTextColor(if (dark) 0xFF888888.toInt() else 0xFF555555.toInt())
                gravity = android.view.Gravity.CENTER
                maxLines = 2
                setPadding(0, dp(8f), 0, if (idx == 0) 0 else dp(4f))
            })

            // Subtitle for server tile (first tile, idx=0)
            if (idx == 0) {
                tile.addView(android.widget.TextView(this).apply {
                    text = serverSubtitle; textSize = 10f
                    setTextColor(accentColor)
                    gravity = android.view.Gravity.CENTER
                    maxLines = 1
                    setPadding(0, dp(2f), 0, dp(2f))
                })
            } else {
                // Spacer to match server tile height
                tile.addView(android.widget.TextView(this).apply {
                    text = " "; textSize = 10f
                    setPadding(0, dp(2f), 0, dp(2f))
                })
            }

            tileWrap.addView(tile)

            // Accent line at bottom center
            val lineW = dp(40f)
            val lineH = dp(2f)
            tileWrap.addView(View(this).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(lineW, lineH,
                    android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL).also {
                    it.bottomMargin = dp(0f)
                }
                val lineBg = android.graphics.drawable.GradientDrawable()
                lineBg.cornerRadius = dp(2f).toFloat()
                lineBg.setColor(accentColor)
                background = lineBg
            })

            tilesRow.addView(tileWrap)
        }

        panel.addView(tilesRow)
    }

    private fun buildAetherQuickPanel() {
        val panel = aetherQuickPanel ?: return
        if (aetherPanelBuilt) return
        aetherPanelBuilt = true
        panel.removeAllViews()
        // Restore parent card bg/padding (Firefox removes them)
        (panel.parent as? View)?.setBackgroundResource(R.drawable.bg_card)
        panel.setPadding(Ui.dp(this, 10f), Ui.dp(this, 10f), Ui.dp(this, 10f), Ui.dp(this, 10f))
        val d = resources.displayMetrics.density
        val dp = { v: Int -> (v * d).toInt() }

        // ---- Mode label
        panel.addView(TextView(this).apply {
            text = "حالت اتصال"
            textSize = 13f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(dp(8), dp(4), dp(8), 0)
        })

        // ---- Mode tabs row (MASQUE | GOOL | WG | MiM)
        val dark = isDark()
        val tabBg = if (dark) 0xFF1A1A2E.toInt() else getColor(R.color.chip_off)
        val chipBg = if (dark) 0xFF1A1A2E.toInt() else getColor(R.color.chip_off)
        val selColor = 0xFF6C3AED.toInt()
        val selText = 0xFFFFFFFF.toInt()
        val unselText = if (dark) 0xFF888888.toInt() else 0xFF555555.toInt()
        val chipValText = if (dark) 0xFFFFFFFF.toInt() else 0xFF222222.toInt()
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            val g = android.graphics.drawable.GradientDrawable()
            g.setColor(tabBg); g.cornerRadius = dp(12).toFloat()
            background = g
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
                setTextColor(if (selected) selText else unselText)
                gravity = android.view.Gravity.CENTER
                setPadding(dp(10), dp(8), dp(10), dp(8))
                if (selected) {
                    val bg = android.graphics.drawable.GradientDrawable()
                    bg.setColor(selColor)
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
                bg.setColor(chipBg)
                bg.cornerRadius = dp(8).toFloat()
                background = bg
                setPadding(dp(8), dp(8), dp(8), dp(8))
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                lp.marginStart = dp(3); lp.marginEnd = dp(3)
                layoutParams = lp
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 9f
                    setTextColor(unselText)
                    gravity = android.view.Gravity.CENTER
                })
                addView(TextView(this@MainActivity).apply {
                    text = value
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(chipValText)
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
            "firefox" -> "Firefox"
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
            SheetItem(R.drawable.ic_shield_check, 0xFFFF6633.toInt(), "Firefox", null) { switchEngine("firefox") },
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
                    ipRetryCount = 0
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
        val isFirefox = store.engine == "firefox"
        val isServerless = isPsiphon || isAether || isFirefox
        // ---- Dynamic sizing for ALL protocols based on screen height ----
        val dm = resources.displayMetrics
        val screenDp = dm.heightPixels / dm.density
        // Fixed chrome: toolbar(46) + statusLine(18) + ipInfo(18) + activationRow(32) + bottomBar(56) + margins(16)
        val chromeDp = 46f + 18f + 18f + 32f + 56f + 16f   // = 186
        // Per-protocol extra content height
        val hasServerCard = !isAether && !isFirefox
        val hasFooterFabs = !isServerless
        val serverCardDp = if (hasServerCard) 56f else 0f   // server ticket
        val footerDp = if (hasFooterFabs) 44f else 0f       // auto-connect + refresh row
        val panelDp = when {
            isFirefox -> 140f   // 3 tiles row
            isPsiphon -> 120f   // 2-col layout: toggles row + chips row + SNI row
            isAether -> 180f    // mode tabs + chips
            else -> 0f
        }
        val teleDp = 76f  // telemetry strip
        val availForBtn = screenDp - chromeDp - serverCardDp - footerDp - panelDp - teleDp
        // Clamp: small phones get at least 80dp, large phones max 240dp
        val btnDp = availForBtn.coerceIn(80f, 240f)
        val btnSize = Ui.dp(this, btnDp)
        connectButton.layoutParams = connectButton.layoutParams.apply { width = btnSize; height = btnSize }
        val telemetryStrip = findViewById<View>(R.id.downWater)?.parent?.parent as? android.view.ViewGroup
        telemetryStrip?.layoutParams?.height = Ui.dp(this, teleDp)
        // Clip water wave animations to card's rounded corners
        telemetryStrip?.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) {
                o.setRoundRect(0, 0, v.width, v.height, Ui.dp(this@MainActivity, 24f).toFloat())
            }
        }
        telemetryStrip?.clipToOutline = true
        telemetryStrip?.requestLayout()
        // Server card sizing
        if (hasServerCard) {
            val pad = if (btnDp < 120f) 8f else 12f
            serverCard.setPadding(Ui.dp(this, pad), Ui.dp(this, pad), Ui.dp(this, pad), Ui.dp(this, pad))
            val flagDp = if (btnDp < 120f) 28f else 36f
            serverFlag.layoutParams = serverFlag.layoutParams.apply {
                width = Ui.dp(this@MainActivity, flagDp); height = Ui.dp(this@MainActivity, flagDp)
            }
        }

        findViewById<View>(R.id.autoFab)?.visibility = if (isServerless) View.GONE else View.VISIBLE
        findViewById<View>(R.id.autoLabel)?.visibility = if (isServerless) View.GONE else View.VISIBLE
        findViewById<View>(R.id.refreshSubFab)?.visibility = if (isServerless) View.GONE else View.VISIBLE
        findViewById<View>(R.id.refreshSubLabel)?.visibility = if (isServerless) View.GONE else View.VISIBLE

        serverCard.visibility = if (isAether || isFirefox) View.GONE else View.VISIBLE

        if (isFirefox) {
            buildFirefoxQuickPanel()
        } else if (isAether) {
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
        aetherScroll?.visibility = if (isAether || isFirefox) View.VISIBLE else View.GONE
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
                    ipRetryCount++
                    val delay = if (ipRetryCount <= 2) 2000L else if (ipRetryCount < 8) 3000L else 5000L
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
        // Use shorter timeout on early retries — tunnel may not be fully ready yet
        val timeout = if (ipRetryCount <= 2) 5000 else 10000
        val tag = "IpCheck"

        if (VpnState.status == VpnState.Status.CONNECTED) {
            // Strategy depends on engine:
            // - OpenVPN: app is INSIDE VPN (excludeSelf=false), so direct HTTP goes through tunnel
            // - V2Ray/Aether/Psiphon: app is OUTSIDE VPN, use SOCKS proxy on localhost
            val port = VpnState.socksPort
            if (port > 0) {
                // Engine has a SOCKS port → app is excluded from VPN
                // Strategy 1: Use VPN network binding (most reliable)
                val vpnNet = findVpnNetwork()
                if (vpnNet != null) {
                    android.util.Log.d(tag, "Trying VPN network binding (app excluded, port=$port)")
                    val netResult = fetchIpViaNetwork(vpnNet, timeout)
                    if (netResult != null) return netResult
                    android.util.Log.w(tag, "VPN network binding failed, trying SOCKS")
                }
                // Strategy 2: Raw SOCKS proxy
                android.util.Log.d(tag, "Using SOCKS proxy on port $port")
                val proxyResult = fetchIpThroughSocks(port, timeout)
                if (proxyResult != null) return proxyResult
                android.util.Log.w(tag, "SOCKS proxy fetch also failed")
            } else {
                // No SOCKS port (OpenVPN) → app is inside VPN → direct HTTP works
                android.util.Log.d(tag, "No SOCKS port, using direct HTTP (app inside VPN)")
                val directResult = fetchIpDirect(timeout)
                if (directResult != null) return directResult
                android.util.Log.w(tag, "Direct HTTP fetch failed")
            }
            return null  // don't fall through — would show real IP
        }

        // Disconnected: use direct HTTPS to show real IP
        return fetchIpDirect(timeout)
    }

    /** Find the VPN network from ConnectivityManager */
    private fun findVpnNetwork(): android.net.Network? {
        val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        return cm.allNetworks.firstOrNull { net ->
            cm.getNetworkCapabilities(net)?.hasTransport(
                android.net.NetworkCapabilities.TRANSPORT_VPN
            ) == true
        }
    }

    /** Fetch IP using Network.openConnection() — goes through VPN even if app is excluded */
    private fun fetchIpViaNetwork(network: android.net.Network, timeout: Int): Triple<String, String, String>? {
        val tag = "IpCheck"
        val apis = listOf(
            "https://ipwho.is/",
            "https://ipapi.co/json/",
            "https://api.ipify.org?format=json",
            "https://ip-api.com/json/?fields=query,countryCode,country",
        )
        for (url in apis) {
            try {
                android.util.Log.d(tag, "Network.openConnection: $url")
                val conn = network.openConnection(java.net.URL(url)) as java.net.HttpURLConnection
                conn.connectTimeout = timeout
                conn.readTimeout = timeout
                conn.setRequestProperty("User-Agent", "IranUnlocked/1.0")
                val code = conn.responseCode
                if (code != 200) {
                    android.util.Log.w(tag, "HTTP $code from $url")
                    conn.disconnect()
                    continue
                }
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                android.util.Log.d(tag, "Response: ${body.take(200)}")
                val parsed = parseIpResponse(url, body)
                if (parsed != null) {
                    android.util.Log.d(tag, "✅ Got IP=${parsed.second} CC=${parsed.first} via VPN network")
                    return parsed
                }
            } catch (e: Exception) {
                android.util.Log.w(tag, "Network.openConnection failed $url: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return null
    }

    /** Parse IP API response — handles multiple API formats */
    private fun parseIpResponse(url: String, body: String): Triple<String, String, String>? {
        val j = org.json.JSONObject(body)
        val ip = j.optString("query",
                 j.optString("ip",
                 j.optString("origin", "")))
        if (ip.isBlank()) return null
        val cc = j.optString("country_code",
                 j.optString("countryCode", ""))
        val cn = j.optString("country",
                 j.optString("country_name", ""))
        return Triple(cc, ip, cn)
    }

    /** Fallback: fetch IP through SOCKS proxy on localhost */
    private fun fetchIpThroughSocks(port: Int, timeout: Int): Triple<String, String, String>? {
        val tag = "IpCheck"
        android.util.Log.d(tag, "SOCKS fetch on 127.0.0.1:$port")
        // Use raw socket through SOCKS to avoid DNS/HTTPS issues when app is excluded from VPN
        // ip-api.com resolves to 208.95.112.1 — plain HTTP, no SSL needed
        val hosts = listOf(
            Triple("208.95.112.1", "ip-api.com", "/json/?fields=query,countryCode,country"),
            Triple("34.117.59.81", "ipinfo.io", "/json"),
        )
        for ((ip, host, path) in hosts) {
            try {
                val sock = java.net.Socket()
                sock.connect(java.net.InetSocketAddress("127.0.0.1", port), timeout)
                sock.soTimeout = timeout

                // SOCKS5 handshake
                val out = sock.getOutputStream()
                val inp = sock.getInputStream()
                out.write(byteArrayOf(0x05, 0x01, 0x00))  // SOCKS5, 1 method, no auth
                out.flush()
                val authResp = ByteArray(2)
                inp.read(authResp)
                if (authResp[0] != 0x05.toByte() || authResp[1] != 0x00.toByte()) {
                    android.util.Log.w(tag, "SOCKS5 auth failed for $host")
                    sock.close(); continue
                }

                // Connect to target IP:80
                val ipBytes = java.net.InetAddress.getByName(ip).address
                out.write(byteArrayOf(0x05, 0x01, 0x00, 0x01))  // CONNECT, IPv4
                out.write(ipBytes)
                out.write(byteArrayOf(0x00, 0x50))  // port 80
                out.flush()
                val connResp = ByteArray(10)
                inp.read(connResp)
                if (connResp[1] != 0x00.toByte()) {
                    android.util.Log.w(tag, "SOCKS5 connect failed for $host: ${connResp[1]}")
                    sock.close(); continue
                }

                // Send HTTP request
                val req = "GET $path HTTP/1.1\r\nHost: $host\r\nUser-Agent: curl/7.0\r\nConnection: close\r\n\r\n"
                out.write(req.toByteArray())
                out.flush()
                val response = inp.bufferedReader().readText()
                sock.close()

                // Extract body after headers
                val body = response.substringAfter("\r\n\r\n", "").trim()
                if (body.isNotEmpty()) {
                    android.util.Log.d(tag, "SOCKS got response from $host: ${body.take(100)}")
                    val parsed = parseIpResponse("http://$host$path", body)
                    if (parsed != null) return parsed
                }
            } catch (e: Exception) {
                android.util.Log.w(tag, "SOCKS raw failed $host: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return null
    }

    /** Direct HTTPS fetch for real IP when disconnected */
    private fun fetchIpDirect(timeout: Int): Triple<String, String, String>? {
        val apis = listOf(
            "https://ipwho.is/",
            "https://ipapi.co/json/",
            "https://ip-api.com/json/?fields=query,countryCode,country",
        )
        for (url in apis) {
            try {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = timeout
                conn.readTimeout = timeout
                conn.setRequestProperty("User-Agent", "IranUnlocked/1.0")
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val parsed = parseIpResponse(url, body)
                if (parsed != null) return parsed
            } catch (_: Exception) {}
        }
        return null
    }

    companion object {
        @Volatile private var autoUpdated = false
        @Volatile private var updateChecked = false
    }
}
