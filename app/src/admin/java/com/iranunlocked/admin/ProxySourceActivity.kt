package com.iranunlocked.admin

import android.app.AlertDialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui

/** Add / edit / delete the Telegram proxy sources in telegram-proxies.txt (one URL per line). */
class ProxySourceActivity : BaseActivity() {

    private lateinit var container: LinearLayout
    private var entries = mutableListOf<String>() // URLs or proxy links
    private val token by lazy { AdminStore.token(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); finish(); return }
        val (scroll, col) = AdminUi.scroll(this)
        container = col
        setContentView(screen(R.string.admin_proxy_sources, scroll,
            R.drawable.ic_add to { editDialog(null) }))
        load()
    }

    private fun load() {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val text = AdminGit(token).getFile(AdminConfig.SUB_REPO, AdminConfig.TG_PROXIES)?.text ?: ""
                val list = text.lines().map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .toMutableList()
                main.post { entries = list; render() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

    private fun render() {
        container.removeAllViews()
        for ((i, url) in entries.withIndex()) container.addView(row(i, url))
    }

    private fun row(index: Int, url: String): TextView {
        val d = resources.displayMetrics.density
        val t = TextView(this)
        t.text = url; t.textSize = 12f; t.typeface = Ui.regular(this)
        t.setTextColor(getColor(R.color.text))
        t.textDirection = android.view.View.TEXT_DIRECTION_LTR
        t.setBackgroundResource(R.drawable.bg_card)
        t.setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
        t.maxLines = 2; t.ellipsize = android.text.TextUtils.TruncateAt.END
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins((2 * d).toInt(), (5 * d).toInt(), (2 * d).toInt(), (5 * d).toInt())
        t.layoutParams = lp
        t.setOnClickListener { editDialog(index) }
        t.setOnLongClickListener {
            AlertDialog.Builder(this).setTitle(url.take(60))
                .setItems(arrayOf(getString(R.string.edit), getString(R.string.delete))) { _, w ->
                    if (w == 0) editDialog(index) else { entries.removeAt(index); saveAll() }
                }.show()
            true
        }
        return t
    }

    private fun editDialog(index: Int?) {
        val d = resources.displayMetrics.density
        val box = LinearLayout(this); box.orientation = LinearLayout.VERTICAL
        box.setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
        val url = AdminUi.edit(this, getString(R.string.admin_proxy_url_hint),
            index?.let { entries[it] } ?: "", ltr = true)
        box.addView(url)
        AlertDialog.Builder(this)
            .setTitle(if (index == null) R.string.admin_add else R.string.edit)
            .setView(box)
            .setPositiveButton(R.string.admin_save) { _, _ ->
                val u = url.text.toString().trim(); if (u.isEmpty()) return@setPositiveButton
                if (index == null) entries.add(u) else entries[index] = u
                saveAll()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun saveAll() {
        // preserve comment header
        val header = "# --- auto-updating public sources ---\n"
        val content = header + entries.joinToString("\n") + "\n"
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val git = AdminGit(token)
                val sha = git.getFile(AdminConfig.SUB_REPO, AdminConfig.TG_PROXIES)?.sha
                git.putFile(AdminConfig.SUB_REPO, AdminConfig.TG_PROXIES, content, sha, "admin: update proxy sources")
                main.post { toast(getString(R.string.admin_saved)); load() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }
}
