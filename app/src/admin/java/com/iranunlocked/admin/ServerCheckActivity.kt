package com.iranunlocked.admin

import android.content.Context
import android.content.Intent
import android.util.Log
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.Gravity
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import com.iranunlocked.vpn.App
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.core.OvpnConfig
import com.iranunlocked.vpn.service.Tunnel
import com.iranunlocked.vpn.service.VpnState
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.HorizontalScrollView

/**
 * Connects briefly to each selected OpenVPN config and flags the ones whose data is exhausted
 * (rejected with an auth / username-password error) so they can be removed from GitHub.
 *
 * Features:
 * - Search bar to filter servers by name
 * - Segment filters: first/second half, or quarters (Q1-Q4) of the list
 * - Percentage-based quick-select buttons (25%, 50%, 75%, 100%)
 * - Robust tunnel stop with 25s timeout + 2s cooldown
 * - Foreground notification keeps process alive
 * - Screen + CPU stay on via FLAG_KEEP_SCREEN_ON + PARTIAL_WAKE_LOCK
 */
class ServerCheckActivity : BaseActivity() {

    private lateinit var progress: TextView
    private lateinit var rows: LinearLayout
    private lateinit var selectAllCb: CheckBox
    private lateinit var selectionContainer: LinearLayout
    private val token by lazy { AdminStore.token(this) }
    private val dead = mutableListOf<String>()
    private val noResponse = mutableListOf<String>()
    private val resultViews = mutableMapOf<String, TextView>()
    private val selected = linkedSetOf<String>()
    private var allNames = listOf<String>()
    private var filteredNames = listOf<String>()
    private var searchQuery = ""
    private var activeSegment = "all"
    @Volatile private var running = false
    @Volatile private var cancelled = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var cancelBtn: TextView? = null
    private var timerView: TextView? = null
    private var timerStartMs = 0L
    private val timerHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val timerRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            val elapsed = (System.currentTimeMillis() - timerStartMs) / 1000
            val m = elapsed / 60; val s = elapsed % 60
            timerView?.text = "⏱ %02d:%02d".format(m, s)
            timerHandler.postDelayed(this, 1000)
        }
    }

    private val ALIVE = 0; private val DEAD = 1; private val OTHER = 2

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); finish(); return }
        val (scroll, col) = AdminUi.scroll(this)
        val d = resources.displayMetrics.density

        // ── selection controls container ──
        selectionContainer = LinearLayout(this)
        selectionContainer.orientation = LinearLayout.VERTICAL
        col.addView(selectionContainer)

        // ── Search bar ──
        val searchBox = EditText(this).apply {
            hint = "🔍 جستجوی سرور..."
            textSize = 14f; typeface = Ui.regular(this@ServerCheckActivity)
            setTextColor(getColor(R.color.text))
            setHintTextColor(getColor(R.color.text_secondary))
            setBackgroundResource(R.drawable.bg_card)
            setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.setMargins((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (4 * d).toInt())
            layoutParams = lp
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    applyFilters()
                }
            })
        }
        selectionContainer.addView(searchBox)

        // ── Segment filter buttons ──
        val segScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.setMargins((4 * d).toInt(), (4 * d).toInt(), (4 * d).toInt(), (4 * d).toInt())
            layoutParams = lp
        }
        val segRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((4 * d).toInt(), 0, (4 * d).toInt(), 0)
        }
        val segments = listOf(
            "all" to "همه",
            "first_half" to "نیمه اول",
            "second_half" to "نیمه دوم",
            "q1" to "ربع ۱",
            "q2" to "ربع ۲",
            "q3" to "ربع ۳",
            "q4" to "ربع ۴"
        )
        val segBtns = mutableMapOf<String, TextView>()
        for ((key, label) in segments) {
            val btn = TextView(this).apply {
                text = label; textSize = 12f; typeface = Ui.bold(this@ServerCheckActivity)
                gravity = Gravity.CENTER
                setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
                val lp = LinearLayout.LayoutParams(-2, -2)
                lp.setMargins((3 * d).toInt(), 0, (3 * d).toInt(), 0)
                layoutParams = lp
                setOnClickListener {
                    activeSegment = key
                    updateSegmentStyle(segBtns)
                    applyFilters()
                }
            }
            segBtns[key] = btn
            segRow.addView(btn)
        }
        segScroll.addView(segRow)
        selectionContainer.addView(segScroll)
        this.segBtns = segBtns
        updateSegmentStyle(segBtns)

        // select all checkbox
        val selRow = LinearLayout(this)
        selRow.orientation = LinearLayout.HORIZONTAL
        selRow.gravity = Gravity.CENTER_VERTICAL
        selRow.setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (4 * d).toInt())
        selectAllCb = CheckBox(this)
        selectAllCb.setOnClickListener { toggleSelectAll(selectAllCb.isChecked) }
        selRow.addView(selectAllCb)
        val selLabel = TextView(this)
        selLabel.text = getString(R.string.admin_select_all)
        selLabel.textSize = 14f; selLabel.typeface = Ui.bold(this)
        selLabel.setTextColor(getColor(R.color.text))
        selLabel.setPadding((8 * d).toInt(), 0, 0, 0)
        selLabel.setOnClickListener { selectAllCb.performClick() }
        selRow.addView(selLabel)
        selectionContainer.addView(selRow)

        // percentage quick-select buttons row
        val pctRow = LinearLayout(this)
        pctRow.orientation = LinearLayout.HORIZONTAL
        pctRow.gravity = Gravity.CENTER
        pctRow.setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
        for (pct in listOf(25, 50, 75, 100)) {
            val btn = TextView(this)
            btn.text = "$pct%"
            btn.textSize = 13f; btn.typeface = Ui.bold(this)
            btn.setTextColor(getColor(R.color.text))
            btn.setBackgroundResource(R.drawable.bg_card)
            btn.gravity = Gravity.CENTER
            btn.setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
            val lp = LinearLayout.LayoutParams(0, -2, 1f)
            lp.setMargins((4 * d).toInt(), 0, (4 * d).toInt(), 0)
            btn.layoutParams = lp
            btn.setOnClickListener { selectPercentage(pct) }
            pctRow.addView(btn)
        }
        selectionContainer.addView(pctRow)

        col.addView(AdminUi.button(this, R.string.admin_check_start) { prepareAndStart() })

        progress = TextView(this)
        progress.textSize = 13f; progress.gravity = Gravity.CENTER
        progress.setTextColor(getColor(R.color.text_secondary))
        progress.setPadding(0, Ui.dp(this, 12f), 0, Ui.dp(this, 8f))
        col.addView(progress)
        rows = LinearLayout(this); rows.orientation = LinearLayout.VERTICAL
        col.addView(rows)
        setContentView(screen(R.string.admin_server_check, scroll))

        val quickTest = intent.getStringExtra("quick_test")
        if (quickTest != null) {
            // direct single-server test mode
            allNames = listOf(quickTest)
            filteredNames = allNames
            selected.clear(); selected.add(quickTest)
            selectionContainer.visibility = android.view.View.GONE
            progress.text = "تست سریع: $quickTest"
            prepareAndStart()
        } else {
            loadConfigList()
        }
    }

    private var segBtns = mutableMapOf<String, TextView>()

    private fun updateSegmentStyle(btns: Map<String, TextView>) {
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        for ((key, btn) in btns) {
            if (key == activeSegment) {
                btn.setBackgroundResource(R.drawable.bg_card)
                btn.setTextColor(if (dark) 0xFF93B4F4.toInt() else 0xFF1A56DB.toInt())
            } else {
                btn.background = null
                btn.setTextColor(getColor(R.color.text_secondary))
            }
        }
    }

    private fun applyFilters() {
        var list = allNames
        // segment filter
        when (activeSegment) {
            "first_half" -> list = list.take(list.size / 2)
            "second_half" -> list = list.drop(list.size / 2)
            "q1" -> list = list.take(list.size / 4)
            "q2" -> { val q = list.size / 4; list = list.drop(q).take(q) }
            "q3" -> { val q = list.size / 4; list = list.drop(q * 2).take(q) }
            "q4" -> list = list.drop(list.size * 3 / 4)
        }
        // search filter
        if (searchQuery.isNotEmpty()) {
            list = list.filter { it.contains(searchQuery, ignoreCase = true) }
        }
        filteredNames = list
        // keep selected only within filtered
        selected.retainAll(filteredNames.toSet())
        selected.addAll(filteredNames)
        selectAllCb.isChecked = selected.containsAll(filteredNames) && filteredNames.isNotEmpty()
        renderCheckboxes()
        progress.text = "${filteredNames.size} سرور (${selected.size} انتخاب شده)"
    }

    private fun selectPercentage(pct: Int) {
        val base = filteredNames.ifEmpty { allNames }
        if (base.isEmpty()) return
        selected.clear()
        val count = if (pct >= 100) base.size else (base.size * pct / 100).coerceAtLeast(1)
        if (count >= base.size) {
            selected.addAll(base)
        } else {
            val step = base.size.toDouble() / count
            for (i in 0 until count) {
                selected.add(base[(i * step).toInt()])
            }
        }
        selectAllCb.isChecked = selected.size == base.size
        renderCheckboxes()
        progress.text = "${selected.size} از ${base.size} سرور انتخاب شد ($pct%)"
    }

    private fun loadConfigList() {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val index = AdminGit(token).getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)?.text ?: ""
                val names = index.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
                main.post {
                    allNames = names
                    filteredNames = names
                    selected.addAll(names)
                    selectAllCb.isChecked = true
                    renderCheckboxes()
                    progress.text = "${names.size} سرور بارگذاری شد"
                }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
            }
        }.start()
    }

    private fun renderCheckboxes() {
        rows.removeAllViews(); resultViews.clear()
        val d = resources.displayMetrics.density
        for (name in filteredNames) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setBackgroundResource(R.drawable.bg_card)
            row.setPadding((10 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.setMargins((2 * d).toInt(), (4 * d).toInt(), (2 * d).toInt(), (4 * d).toInt())
            row.layoutParams = lp

            val cb = CheckBox(this)
            cb.isChecked = name in selected
            cb.setOnClickListener {
                if (cb.isChecked) selected.add(name) else selected.remove(name)
                selectAllCb.isChecked = selected.containsAll(filteredNames.toSet()) && filteredNames.isNotEmpty()
            }
            row.addView(cb)

            val t = TextView(this)
            t.text = name; t.textSize = 13f; t.typeface = Ui.regular(this)
            t.setTextColor(getColor(R.color.text))
            t.textDirection = android.view.View.TEXT_DIRECTION_LTR
            t.setPadding((8 * d).toInt(), 0, 0, 0)
            row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            resultViews[name] = t
            rows.addView(row)
        }
    }

    private fun toggleSelectAll(checked: Boolean) {
        if (checked) {
            selected.addAll(filteredNames)
        } else {
            selected.removeAll(filteredNames.toSet())
        }
        renderCheckboxes()
    }

    private fun prepareAndStart() {
        if (running) return
        if (selected.isEmpty()) { toast(getString(R.string.admin_select_configs)); return }
        val intent = VpnService.prepare(this)
        if (intent != null) startActivityForResult(intent, 991) else startCheck()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 991 && resultCode == RESULT_OK) startCheck()
    }

    private fun startCheck() {
        running = true
        cancelled = false
        dead.clear(); noResponse.clear()
        store.autoReconnect = false
        store.killSwitch = false
        store.engine = "openvpn"

        // keep screen on during test
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // acquire wake lock so CPU stays on even when activity is in background
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "IranUnlocked:ServerCheck"
            ).apply { acquire(60 * 60 * 1000L) } // 1 hour max
        } catch (_: SecurityException) { }

        // show persistent notification to keep process alive in background
        showForegroundNotification("تست سلامت شروع شد…")

        // hide selection controls during test
        selectionContainer.visibility = android.view.View.GONE

        // re-render as result list (remove checkboxes)
        rows.removeAllViews(); resultViews.clear()
        val toTest = selected.toList()

        // cancel button
        val btn = TextView(this).apply {
            text = "⛔ لغو بررسی"
            textSize = 14f; typeface = Ui.bold(this@ServerCheckActivity)
            setTextColor(getColor(R.color.text))
            val d = resources.displayMetrics.density
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
            setBackgroundResource(R.drawable.bg_card)
            gravity = Gravity.CENTER
            setOnClickListener {
                cancelled = true
                this.isEnabled = false
                this.text = "در حال لغو…"
            }
        }
        rows.addView(btn)
        cancelBtn = btn

        // timer
        val tv = TextView(this).apply {
            textSize = 16f; typeface = Ui.bold(this@ServerCheckActivity)
            setTextColor(getColor(R.color.text))
            gravity = Gravity.CENTER
            text = "⏱ 00:00"
            val d2 = resources.displayMetrics.density
            setPadding(0, (8 * d2).toInt(), 0, (8 * d2).toInt())
        }
        rows.addView(tv)
        timerView = tv
        timerStartMs = System.currentTimeMillis()
        timerHandler.post(timerRunnable)

        Thread {
            var tested = 0
            var alive = 0
            try {
                toTest.forEachIndexed { i, name ->
                    if (cancelled) return@forEachIndexed
                    main.post {
                        progress.text = "در حال تست ${i + 1} از ${toTest.size}  —  ✅$alive  🔑${dead.size}"
                        addResultRow(name)
                    }
                    updateNotification("تست ${i + 1} از ${toTest.size}  —  ✅$alive  🔑${dead.size}")
                    val verdict = testOne(name)
                    tested = i + 1
                    when (verdict) { DEAD -> dead.add(name); OTHER -> noResponse.add(name); ALIVE -> alive++ }
                    main.post { resultViews[name]?.text = "$name — ${label(verdict)}" }
                }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
            } finally {
                releaseWakeLock()
                cancelNotification()
                main.post {
                    running = false
                    timerHandler.removeCallbacks(timerRunnable)
                    val elapsed = (System.currentTimeMillis() - timerStartMs) / 1000
                    val em = elapsed / 60; val es = elapsed % 60
                    timerView?.text = "⏱ %02d:%02d (پایان)".format(em, es)
                    cancelBtn?.let { (it.parent as? LinearLayout)?.removeView(it) }; cancelBtn = null
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    selectionContainer.visibility = android.view.View.VISIBLE
                    val noResp = tested - alive - dead.size
                    val msg = if (cancelled) "لغو شد — $tested از ${toTest.size} تست شد — ✅$alive  🔑${dead.size}"
                        else "تمام شد — ✅$alive سالم  —  🔑${dead.size} خراب  —  ⚠️$noResp بی‌پاسخ"
                    progress.text = msg
                    if (!cancelled) saveLastCheck(toTest.size, alive, dead.size, noResp)
                    if (dead.isNotEmpty()) {
                        rows.addView(AdminUi.buttonText(this, "🗑 حذف ${dead.size} خراب") { removeDead() })
                        rows.addView(AdminUi.buttonText(this, "🔄 بررسی دوباره ${dead.size} خراب") { retestList(dead.toList()) })
                    }
                    if (noResponse.isNotEmpty()) {
                        rows.addView(AdminUi.buttonText(this, "🗑 حذف ${noResponse.size} بی‌پاسخ") { removeNoResponse() })
                        rows.addView(AdminUi.buttonText(this, "🔄 بررسی دوباره ${noResponse.size} بی‌پاسخ") { retestList(noResponse.toList()) })
                    }
                }
            }
        }.start()
    }

    private fun label(v: Int) = when (v) { ALIVE -> "✅ سالم"; DEAD -> "🔑 یوزر/پس"; else -> "⚠️ بی‌پاسخ" }

    private fun addResultRow(name: String) {
        val d = resources.displayMetrics.density
        val t = TextView(this)
        t.text = "$name — ⏳"; t.textSize = 13f; t.typeface = Ui.regular(this)
        t.setTextColor(getColor(R.color.text))
        t.textDirection = android.view.View.TEXT_DIRECTION_LTR
        t.setBackgroundResource(R.drawable.bg_card)
        t.setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2); lp.setMargins((2 * d).toInt(), (4 * d).toInt(), (2 * d).toInt(), (4 * d).toInt())
        t.layoutParams = lp
        rows.addView(t)
        resultViews[name] = t
    }

    /** Connects to one config and classifies it. Blocking — call off the main thread. */
    private fun testOne(name: String): Int {
        // ensure VPN is fully stopped before starting
        ensureStopped()

        val text = try { com.iranunlocked.vpn.core.CfgCrypt.open(httpGet(ovpnUrl(name))) } catch (_: Exception) { return OTHER }
        if (!OvpnConfig.looksLikeOvpn(text)) return OTHER
        val p = OvpnConfig.toProfile(text, name)
        p.subscriptionId = "admincheck"
        OvpnConfig.save(this, p.id, text)
        store.saveProfiles(store.profiles() + p)
        store.selectedId = p.id

        // reset last error before connecting
        VpnState.lastError = null

        var verdict = OTHER
        try {
            Tunnel.start(this)
            // wait until it starts connecting (leaves STOPPED), up to 8s
            var w = 0
            while (VpnState.status == VpnState.Status.STOPPED && w < 20) { Thread.sleep(400); w++ }
            // then wait for a result, up to 20s
            val deadline = System.currentTimeMillis() + 20_000
            while (System.currentTimeMillis() < deadline) {
                if (cancelled) break
                when (VpnState.status) {
                    VpnState.Status.CONNECTED -> { verdict = ALIVE; break }
                    VpnState.Status.STOPPED -> { verdict = if (isAuth(VpnState.lastError)) DEAD else OTHER; break }
                    else -> {}
                }
                Thread.sleep(400)
            }
        } finally {
            Tunnel.stop(this)
            // wait up to 25s for full stop
            var w = 0
            while (VpnState.status != VpnState.Status.STOPPED && w < 50) { Thread.sleep(500); w++ }
            // extra cooldown to let VPN interface fully release
            Thread.sleep(2000)
            // cleanup — profile may already be removed by OpenVpnService.removeAndTryNext()
            try { OvpnConfig.delete(this, p.id) } catch (_: Exception) {}
            store.saveProfiles(store.profiles().filter { it.id != p.id })
            store.selectedId = null
        }
        return verdict
    }

    /** Make absolutely sure VPN is stopped before starting next test */
    private fun ensureStopped() {
        if (VpnState.status != VpnState.Status.STOPPED) {
            Tunnel.stop(this)
            var w = 0
            while (VpnState.status != VpnState.Status.STOPPED && w < 50) { Thread.sleep(500); w++ }
            Thread.sleep(1000)
        }
    }

    private fun isAuth(err: String?): Boolean {
        if (err == null) return false
        if (err == getString(R.string.ovpn_auth_failed)) return true
        val e = err.lowercase()
        return e.contains("auth") || e.contains("verification") || err.contains("رمز") || err.contains("کاربری")
    }

    /** Re-run health check on a specific list of servers */
    private fun retestList(names: List<String>) {
        if (running || names.isEmpty()) return
        running = true; cancelled = false
        dead.clear(); noResponse.clear()
        rows.removeAllViews(); resultViews.clear()
        selectionContainer.visibility = android.view.View.GONE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "IranUnlocked:ServerCheck"
            ).apply { acquire(60 * 60 * 1000L) }
        } catch (_: SecurityException) { }
        showForegroundNotification("بررسی دوباره ${names.size} سرور…")
        progress.text = "بررسی دوباره ${names.size} سرور…"

        // timer for retest
        val d = resources.displayMetrics.density
        val tv = TextView(this).apply {
            textSize = 16f; typeface = Ui.bold(this@ServerCheckActivity)
            setTextColor(getColor(R.color.text))
            gravity = Gravity.CENTER
            text = "⏱ 00:00"
            setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
        }
        rows.addView(tv)
        timerView = tv
        timerStartMs = System.currentTimeMillis()
        timerHandler.post(timerRunnable)

        Thread {
            var tested = 0; var alive = 0
            try {
                names.forEachIndexed { i, name ->
                    if (cancelled) return@forEachIndexed
                    main.post {
                        progress.text = "بررسی دوباره ${i + 1} از ${names.size}  —  ✅$alive  🔑${dead.size}"
                        addResultRow(name)
                    }
                    updateNotification("بررسی دوباره ${i + 1} از ${names.size}")
                    val verdict = testOne(name)
                    tested = i + 1
                    when (verdict) { DEAD -> dead.add(name); OTHER -> noResponse.add(name); ALIVE -> alive++ }
                    main.post { resultViews[name]?.text = "$name — ${label(verdict)}" }
                }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
            } finally {
                releaseWakeLock(); cancelNotification()
                main.post {
                    running = false
                    timerHandler.removeCallbacks(timerRunnable)
                    val elapsed = (System.currentTimeMillis() - timerStartMs) / 1000
                    val em = elapsed / 60; val es = elapsed % 60
                    timerView?.text = "⏱ %02d:%02d (پایان)".format(em, es)
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    selectionContainer.visibility = android.view.View.VISIBLE
                    val msg = "تمام شد — ✅$alive سالم  —  🔑${dead.size} خراب  —  ⚠️${noResponse.size} بی‌پاسخ"
                    progress.text = msg
                    if (dead.isNotEmpty()) {
                        rows.addView(AdminUi.buttonText(this, "🗑 حذف ${dead.size} خراب") { removeDead() })
                        rows.addView(AdminUi.buttonText(this, "🔄 بررسی دوباره ${dead.size} خراب") { retestList(dead.toList()) })
                    }
                    if (noResponse.isNotEmpty()) {
                        rows.addView(AdminUi.buttonText(this, "🗑 حذف ${noResponse.size} بی‌پاسخ") { removeNoResponse() })
                        rows.addView(AdminUi.buttonText(this, "🔄 بررسی دوباره ${noResponse.size} بی‌پاسخ") { retestList(noResponse.toList()) })
                    }
                }
            }
        }.start()
    }

    // ── Foreground Service helpers ──

    private fun showForegroundNotification(text: String) {
        try {
            val intent = Intent(this, HealthCheckService::class.java).putExtra("text", text)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (e: Exception) {
            Log.w("ServerCheck", "Failed to start foreground service", e)
        }
    }

    private fun updateNotification(text: String) {
        try { showForegroundNotification(text) } catch (_: Exception) { }
    }

    private fun cancelNotification() {
        try { stopService(Intent(this, HealthCheckService::class.java)) } catch (_: Exception) { }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null
    }

    private fun removeDead() {
        val list = dead.toList()
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val git = AdminGit(token)
                for (name in list) {
                    val f = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + name)
                    if (f != null) git.deleteFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + name, f.sha, "admin: remove exhausted $name")
                }
                val idx = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)
                if (idx != null) {
                    val kept = idx.text.lines().map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") && it !in list }
                    git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX, kept.joinToString("\n") + "\n", idx.sha, "admin: prune exhausted servers")
                }
                AdminLog.log(this, "حذف سرور خراب", "${list.size} سرور: ${list.joinToString(", ")}")
                main.post { toast(getString(R.string.admin_saved)); finish() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

    private fun removeNoResponse() {
        val list = noResponse.toList()
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val git = AdminGit(token)
                for (name in list) {
                    val f = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + name)
                    if (f != null) git.deleteFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + name, f.sha, "admin: remove no-response $name")
                }
                val idx = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)
                if (idx != null) {
                    val kept = idx.text.lines().map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") && it !in list }
                    git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX, kept.joinToString("\n") + "\n", idx.sha, "admin: prune no-response servers")
                }
                AdminLog.log(this, "حذف سرور بی‌پاسخ", "${list.size} سرور: ${list.joinToString(", ")}")
                main.post { toast(getString(R.string.admin_saved)); finish() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

    private fun saveLastCheck(total: Int, alive: Int, dead: Int, noResponse: Int) {
        getSharedPreferences("admin_server_check", MODE_PRIVATE).edit()
            .putLong("time", System.currentTimeMillis())
            .putInt("total", total)
            .putInt("alive", alive)
            .putInt("dead", dead)
            .putInt("noResponse", noResponse)
            .apply()
    }

    override fun onDestroy() {
        cancelled = true
        timerHandler.removeCallbacks(timerRunnable)
        releaseWakeLock()
        cancelNotification()
        super.onDestroy()
    }

    private fun ovpnUrl(name: String): String {
        val enc = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        return App.DEFAULT_OVPN_SUB.substringBeforeLast('/') + "/" + enc
    }

    private fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000; c.readTimeout = 20000
            c.setRequestProperty("User-Agent", "IranUnlocked-Admin")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
