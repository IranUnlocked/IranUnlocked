package com.iranunlocked.admin

import android.app.AlertDialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui

/** Add / edit / delete the V2Ray subscription links in free-subs.txt (format: name|url per line). */
class SubsAdminActivity : BaseActivity() {

    private lateinit var container: LinearLayout
    private var entries = mutableListOf<Pair<String, String>>() // name, url
    private val token by lazy { AdminStore.token(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); finish(); return }
        val (scroll, col) = AdminUi.scroll(this)
        container = col
        setContentView(screen(R.string.admin_subs, scroll,
            R.drawable.ic_add to { editDialog(null) }))
        load()
    }

    private fun load() {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val text = AdminGit(token).getFile(AdminConfig.SUB_REPO, AdminConfig.FREE_SUBS)?.text ?: ""
                val list = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
                    .map { val p = it.split("|", limit = 2); (p.getOrNull(0) ?: "").trim() to (p.getOrNull(1) ?: p[0]).trim() }
                    .toMutableList()
                main.post { entries = list; render() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

    private fun render() {
        container.removeAllViews()
        for ((i, e) in entries.withIndex()) container.addView(row(i, e.first, e.second))
    }

    private fun row(index: Int, name: String, url: String): TextView {
        val d = resources.displayMetrics.density
        val t = TextView(this)
        t.text = "$name\n$url"; t.textSize = 13f; t.typeface = Ui.regular(this)
        t.setTextColor(getColor(R.color.text))
        t.setBackgroundResource(R.drawable.bg_card)
        t.setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2); lp.setMargins((2 * d).toInt(), (5 * d).toInt(), (2 * d).toInt(), (5 * d).toInt())
        t.layoutParams = lp
        t.setOnClickListener { editDialog(index) }
        t.setOnLongClickListener {
            AlertDialog.Builder(this).setTitle(name)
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
        val name = AdminUi.edit(this, getString(R.string.admin_name_hint), index?.let { entries[it].first } ?: "")
        val url = AdminUi.edit(this, getString(R.string.admin_url_hint), index?.let { entries[it].second } ?: "", ltr = true)
        box.addView(name); box.addView(url)
        AlertDialog.Builder(this)
            .setTitle(if (index == null) R.string.admin_add else R.string.edit)
            .setView(box)
            .setPositiveButton(R.string.admin_save) { _, _ ->
                val u = url.text.toString().trim(); if (u.isEmpty()) return@setPositiveButton
                val n = name.text.toString().trim().ifEmpty { "Sub" }
                if (index == null) entries.add(n to u) else entries[index] = n to u
                saveAll()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun saveAll() {
        val content = entries.joinToString("\n") { "${it.first}|${it.second}" } + "\n"
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val git = AdminGit(token)
                val sha = git.getFile(AdminConfig.SUB_REPO, AdminConfig.FREE_SUBS)?.sha
                git.putFile(AdminConfig.SUB_REPO, AdminConfig.FREE_SUBS, content, sha, "admin: update free subs")
                main.post { toast(getString(R.string.admin_saved)); load() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }
}
