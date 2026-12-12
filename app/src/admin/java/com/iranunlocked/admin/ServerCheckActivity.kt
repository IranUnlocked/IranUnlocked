package com.iranunlocked.admin

import android.content.Intent
import android.net.VpnService
import android.os.Bundle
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
 * Connects briefly to each OpenVPN config from the index and flags the ones whose data is exhausted
 * (they reject the username/password). The flagged configs can then be removed from GitHub.
 */
class ServerCheckActivity : BaseActivity() {

    private lateinit var container: LinearLayout
    private val token by lazy { AdminStore.token(this) }
    private val dead = mutableListOf<String>()      // filenames rejected with auth error
    private val resultViews = mutableMapOf<String, TextView>()
    @Volatile private var running = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); finish(); return }
        val (scroll, col) = AdminUi.scroll(this)
        container = col
        col.addView(AdminUi.button(this, R.string.admin_check_start) { prepareAndStart() })
        setContentView(screen(R.string.admin_server_check, scroll))
    }

    private fun prepareAndStart() {
        if (running) return
        val intent = VpnService.prepare(this)
        if (intent != null) startActivityForResult(intent, 991) else startCheck()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 991 && resultCode == RESULT_OK) startCheck()
    }

    private fun addRow(name: String, status: String) {
        val d = resources.displayMetrics.density
        val t = TextView(this)
        t.text = "$name — $status"; t.textSize = 13f; t.typeface = Ui.regular(this)
        t.setTextColor(getColor(R.color.text))
        t.textDirection = android.view.View.TEXT_DIRECTION_LTR
        t.setBackgroundResource(R.drawable.bg_card)
        t.setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2); lp.setMargins((2 * d).toInt(), (4 * d).toInt(), (2 * d).toInt(), (4 * d).toInt())
        t.layoutParams = lp
        container.addView(t)
        resultViews[name] = t
    }

    private fun startCheck() {
        running = true
        dead.clear(); resultViews.clear()
        container.removeAllViews()
        // deterministic behaviour while testing
        store.autoReconnect = false
        store.killSwitch = false
        store.engine = "openvpn"
        toast(getString(R.string.admin_working))

        Thread {
            try {
                val index = AdminGit(token).getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)?.text ?: ""
                val names = index.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
                for (name in names) {
                    main.post { addRow(name, "…") }
                    val verdict = testOne(name)
                    if (verdict == DEAD) dead.add(name)
                    main.post { resultViews[name]?.text = "$name — ${label(verdict)}" }
                }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
            } finally {
                main.post {
                    running = false
                    if (dead.isNotEmpty()) container.addView(
                        AdminUi.buttonText(this, getString(R.string.admin_remove_dead, dead.size)) { removeDead() })
                }
            }
        }.start()
    }

    private val ALIVE = 0; private val DEAD = 1; private val OTHER = 2
    private fun label(v: Int) = when (v) { ALIVE -> "✅"; DEAD -> "🔑 یوزر/پس"; else -> "⚠️" }

    /** Connects to one config and classifies it. Blocking — call off the main thread. */
    private fun testOne(name: String): Int {
        val text = try { httpGet(ovpnUrl(name)) } catch (_: Exception) { return OTHER }
        if (!OvpnConfig.looksLikeOvpn(text)) return OTHER
        val p = OvpnConfig.toProfile(text, name)
        p.subscriptionId = "admincheck"
        OvpnConfig.save(this, p.id, text)
        store.saveProfiles(store.profiles() + p)
        store.selectedId = p.id
        var verdict = OTHER
        try {
            Tunnel.start(this)
            // wait until it starts connecting
            var w = 0
            while (VpnState.status == VpnState.Status.STOPPED && w < 12) { Thread.sleep(400); w++ }
            val deadline = System.currentTimeMillis() + 28_000
            while (System.currentTimeMillis() < deadline) {
                when (VpnState.status) {
                    VpnState.Status.CONNECTED -> { verdict = ALIVE; break }
                    VpnState.Status.STOPPED -> { verdict = if (isAuth(VpnState.lastError)) DEAD else OTHER; break }
                    else -> {}
                }
                Thread.sleep(500)
            }
        } finally {
            Tunnel.stop(this)
            var w = 0
            while (VpnState.status != VpnState.Status.STOPPED && w < 15) { Thread.sleep(300); w++ }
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
