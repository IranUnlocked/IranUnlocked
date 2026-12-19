package com.iranunlocked.admin

import android.content.Context
import android.content.Intent
import android.net.VpnService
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

/**
 * Connects briefly to each selected OpenVPN config and flags the ones whose data is exhausted
 * (rejected with an auth / username-password error) so they can be removed from GitHub.
 * Supports selective testing via checkboxes and keeps the screen on during test.
 */
class ServerCheckActivity : BaseActivity() {

    private lateinit var progress: TextView
    private lateinit var rows: LinearLayout
    private lateinit var selectAllCb: CheckBox
    private val token by lazy { AdminStore.token(this) }
    private val dead = mutableListOf<String>()
    private val resultViews = mutableMapOf<String, TextView>()
    private val selected = linkedSetOf<String>()
    private var allNames = listOf<String>()
    @Volatile private var running = false
    @Volatile private var cancelled = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var cancelBtn: TextView? = null

    private val ALIVE = 0; private val DEAD = 1; private val OTHER = 2

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); finish(); return }
        val (scroll, col) = AdminUi.scroll(this)
        val d = resources.displayMetrics.density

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
        col.addView(selRow)

        col.addView(AdminUi.button(this, R.string.admin_check_start) { prepareAndStart() })

        progress = TextView(this)
        progress.textSize = 13f; progress.gravity = Gravity.CENTER
        progress.setTextColor(getColor(R.color.text_secondary))
        progress.setPadding(0, Ui.dp(this, 12f), 0, Ui.dp(this, 8f))
        col.addView(progress)
        rows = LinearLayout(this); rows.orientation = LinearLayout.VERTICAL
        col.addView(rows)
        setContentView(screen(R.string.admin_server_check, scroll))
        loadConfigList()
    }

    private fun loadConfigList() {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val index = AdminGit(token).getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)?.text ?: ""
                val names = index.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
                main.post {
                    allNames = names
                    selected.addAll(names)
                    selectAllCb.isChecked = true
                    renderCheckboxes()
                }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
            }
        }.start()
    }

    private fun renderCheckboxes() {
        rows.removeAllViews(); resultViews.clear()
        val d = resources.displayMetrics.density
        for (name in allNames) {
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
                selectAllCb.isChecked = selected.size == allNames.size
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
        selected.clear()
        if (checked) selected.addAll(allNames)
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
        dead.clear()
        store.autoReconnect = false
        store.killSwitch = false
        store.engine = "openvpn"

        // keep screen on during test
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // acquire wake lock so CPU stays on even when activity is in background
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "IranUnlocked:ServerCheck").apply { acquire(30 * 60 * 1000L) }
        } catch (_: SecurityException) { /* missing permission — test runs without wake lock */ }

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
            setOnClickListener {
                cancelled = true
                this.isEnabled = false
                this.text = "در حال لغو…"
            }
        }
        rows.addView(btn)
        cancelBtn = btn

        Thread {
            var tested = 0
            try {
                toTest.forEachIndexed { i, name ->
                    if (cancelled) return@forEachIndexed
                    main.post {
                        progress.text = "در حال تست ${i + 1} از ${toTest.size}"
                        addResultRow(name)
                    }
                    val verdict = testOne(name)
                    tested = i + 1
                    if (verdict == DEAD) dead.add(name)
                    main.post { resultViews[name]?.text = "$name — ${label(verdict)}" }
                }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
            } finally {
                wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null
                main.post {
                    running = false
                    cancelBtn?.let { (it.parent as? LinearLayout)?.removeView(it) }; cancelBtn = null
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    val msg = if (cancelled) "لغو شد — $tested از ${toTest.size} تست شد — ${dead.size} خراب"
                        else "تمام شد — ${dead.size} سرور خراب"
                    progress.text = msg
                    if (dead.isNotEmpty()) rows.addView(
                        AdminUi.buttonText(this, getString(R.string.admin_remove_dead, dead.size)) { removeDead() })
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
        val text = try { com.iranunlocked.vpn.core.CfgCrypt.open(httpGet(ovpnUrl(name))) } catch (_: Exception) { return OTHER }
        if (!OvpnConfig.looksLikeOvpn(text)) return OTHER
        val p = OvpnConfig.toProfile(text, name)
        p.subscriptionId = "admincheck"
        OvpnConfig.save(this, p.id, text)
        store.saveProfiles(store.profiles() + p)
        store.selectedId = p.id
        var verdict = OTHER
        try {
            Tunnel.start(this)
            // wait until it starts connecting (leaves STOPPED), up to 6s
            var w = 0
            while (VpnState.status == VpnState.Status.STOPPED && w < 15) { Thread.sleep(400); w++ }
            // then wait for a result, up to 16s
            val deadline = System.currentTimeMillis() + 16_000
            while (System.currentTimeMillis() < deadline) {
                when (VpnState.status) {
                    VpnState.Status.CONNECTED -> { verdict = ALIVE; break }
                    VpnState.Status.STOPPED -> { verdict = if (isAuth(VpnState.lastError)) DEAD else OTHER; break }
                    else -> {}
                }
                Thread.sleep(400)
            }
        } finally {
            Tunnel.stop(this)
            var w = 0
            while (VpnState.status != VpnState.Status.STOPPED && w < 20) { Thread.sleep(300); w++ }
            OvpnConfig.delete(this, p.id)
            store.saveProfiles(store.profiles().filter { it.id != p.id })
            store.selectedId = null
        }
        return verdict
    }

    private fun isAuth(err: String?): Boolean {
        if (err == null) return false
        if (err == getString(R.string.ovpn_auth_failed)) return true
        val e = err.lowercase()
        return e.contains("auth") || e.contains("verification") || err.contains("رمز") || err.contains("کاربری")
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
                main.post { toast(getString(R.string.admin_saved)); finish() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

    override fun onDestroy() {
        cancelled = true
        wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null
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
