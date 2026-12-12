package com.iranunlocked.admin

import android.app.AlertDialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui

/** Add / delete / rename the OpenVPN configs listed in ovpn/index.txt (one .ovpn filename per line). */
class OvpnAdminActivity : BaseActivity() {

    private lateinit var container: LinearLayout
    private var entries = mutableListOf<String>() // filenames
    private val token by lazy { AdminStore.token(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); finish(); return }
        val (scroll, col) = AdminUi.scroll(this)
        container = col
        setContentView(screen(R.string.admin_ovpn, scroll,
            R.drawable.ic_add to { addDialog() }))
        load()
    }

    private fun git() = AdminGit(token)

    private fun load() {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val text = git().getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)?.text ?: ""
                val list = text.lines().map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }.toMutableList()
                main.post { entries = list; render() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

    private fun render() {
        container.removeAllViews()
        for (name in entries.toList()) container.addView(row(name))
    }

    private fun row(name: String): TextView {
        val d = resources.displayMetrics.density
        val t = TextView(this)
        t.text = name; t.textSize = 14f; t.typeface = Ui.regular(this)
        t.setTextColor(getColor(R.color.text))
        t.textDirection = android.view.View.TEXT_DIRECTION_LTR
        t.setBackgroundResource(R.drawable.bg_card)
        t.setPadding((14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2); lp.setMargins((2 * d).toInt(), (5 * d).toInt(), (2 * d).toInt(), (5 * d).toInt())
        t.layoutParams = lp
        t.setOnClickListener {
            AlertDialog.Builder(this).setTitle(name)
                .setItems(arrayOf(getString(R.string.admin_rename), getString(R.string.delete))) { _, w ->
                    if (w == 0) renameDialog(name) else delete(name)
                }.show()
        }
        return t
    }

    private fun addDialog() {
        val d = resources.displayMetrics.density
        val box = LinearLayout(this); box.orientation = LinearLayout.VERTICAL
        box.setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
        val name = AdminUi.edit(this, "server.ovpn", "", ltr = true)
        val cfg = AdminUi.edit(this, getString(R.string.admin_config_text), "", multiline = true, ltr = true)
        box.addView(name); box.addView(cfg)
        AlertDialog.Builder(this).setTitle(R.string.admin_add).setView(box)
            .setPositiveButton(R.string.admin_save) { _, _ ->
                val fn = normalize(name.text.toString()); val text = cfg.text.toString().trim()
                if (fn.isEmpty() || text.isEmpty()) return@setPositiveButton
                add(fn, text)
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun renameDialog(old: String) {
        val d = resources.displayMetrics.density
        val box = LinearLayout(this); box.orientation = LinearLayout.VERTICAL
        box.setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
        val name = AdminUi.edit(this, "server.ovpn", old, ltr = true)
        box.addView(name)
        AlertDialog.Builder(this).setTitle(R.string.admin_rename).setView(box)
            .setPositiveButton(R.string.admin_save) { _, _ ->
                val nn = normalize(name.text.toString())
                if (nn.isEmpty() || nn == old) return@setPositiveButton
                rename(old, nn)
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun normalize(n: String): String {
        var s = n.trim()
        if (s.isNotEmpty() && !s.endsWith(".ovpn", true) && !s.endsWith(".conf", true)) s += ".ovpn"
        return s
    }

    private fun add(fn: String, text: String) {
        run("admin: add $fn") { git ->
            git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn, text, null, "admin: add $fn")
            if (fn !in entries) entries.add(fn)
            saveIndex(git)
        }
    }

    private fun delete(fn: String) {
        run("admin: delete $fn") { git ->
            val f = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn)
            if (f != null) git.deleteFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn, f.sha, "admin: delete $fn")
            entries.remove(fn)
            saveIndex(git)
        }
    }

    private fun rename(old: String, nn: String) {
        run("admin: rename $old → $nn") { git ->
            val f = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + old) ?: error("not found")
            git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + nn, f.text, null, "admin: add $nn")
            git.deleteFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + old, f.sha, "admin: remove $old")
            entries = entries.map { if (it == old) nn else it }.toMutableList()
            saveIndex(git)
        }
    }

    /** Rewrites ovpn/index.txt from [entries]. Must run on the worker thread. */
    private fun saveIndex(git: AdminGit) {
        val content = entries.joinToString("\n") + "\n"
        val sha = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)?.sha
        git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX, content, sha, "admin: update ovpn index")
    }

    private fun run(msg: String, block: (AdminGit) -> Unit) {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                block(git())
                main.post { toast(getString(R.string.admin_saved)); load() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }
}
