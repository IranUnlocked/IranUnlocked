package com.iranunlocked.admin

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui

/** Admin home: a list of management actions. */
class AdminActivity : BaseActivity() {

    private lateinit var statsRow: LinearLayout
    private lateinit var totalTv: TextView
    private lateinit var activeTv: TextView
    private lateinit var downloadsTv: TextView
    private lateinit var actRow: LinearLayout
    private lateinit var actTotalTv: TextView
    private lateinit var actActiveTv: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (scroll, col) = AdminUi.scroll(this)
        val d = resources.displayMetrics.density

        // ---- stats dashboard
        statsRow = LinearLayout(this)
        statsRow.orientation = LinearLayout.HORIZONTAL
        statsRow.gravity = Gravity.CENTER
        val statsLp = LinearLayout.LayoutParams(-1, -2)
        statsLp.setMargins((2 * d).toInt(), (8 * d).toInt(), (2 * d).toInt(), (8 * d).toInt())
        statsRow.layoutParams = statsLp

        totalTv = statCard(getString(R.string.admin_stat_total), "…", "#5BA6EE")
        activeTv = statCard(getString(R.string.admin_stat_active), "…", "#43C49E")
        downloadsTv = statCard(getString(R.string.admin_stat_downloads), "…", "#EF9F27")

        val cardLp = LinearLayout.LayoutParams(0, -2, 1f)
        cardLp.setMargins((4 * d).toInt(), 0, (4 * d).toInt(), 0)
        statsRow.addView(totalTv, LinearLayout.LayoutParams(cardLp))
        statsRow.addView(activeTv, LinearLayout.LayoutParams(cardLp))
        statsRow.addView(downloadsTv, LinearLayout.LayoutParams(cardLp))
        col.addView(statsRow)

        // ---- activation stats row
        actRow = LinearLayout(this)
        actRow.orientation = LinearLayout.HORIZONTAL
        actRow.gravity = Gravity.CENTER
        val actLp = LinearLayout.LayoutParams(-1, -2)
        actLp.setMargins((2 * d).toInt(), (4 * d).toInt(), (2 * d).toInt(), (8 * d).toInt())
        actRow.layoutParams = actLp

        actTotalTv = statCard(getString(R.string.admin_stat_act_total), "…", "#5BA6EE")
        actActiveTv = statCard(getString(R.string.admin_stat_act_active), "…", "#43C49E")

        val actCardLp = LinearLayout.LayoutParams(0, -2, 1f)
        actCardLp.setMargins((4 * d).toInt(), 0, (4 * d).toInt(), 0)
        actRow.addView(actTotalTv, LinearLayout.LayoutParams(actCardLp))
        actRow.addView(actActiveTv, LinearLayout.LayoutParams(actCardLp))
        col.addView(actRow)

        // ---- menu items
        col.addView(item(R.string.admin_code_gen) { open(CodeGenActivity::class.java) })
        col.addView(item(R.string.admin_subs) { open(SubsAdminActivity::class.java) })
        col.addView(item(R.string.admin_ovpn) { open(OvpnAdminActivity::class.java) })
        col.addView(item(R.string.admin_ovpn_tools) { open(OvpnToolsActivity::class.java) })
        col.addView(item(R.string.admin_notice) { open(NoticeActivity::class.java) })
        col.addView(item(R.string.admin_server_check) { open(ServerCheckActivity::class.java) })
        col.addView(item(R.string.admin_proxy_sources) { open(ProxySourceActivity::class.java) })
        col.addView(item(R.string.admin_activations) { open(ActivationAdminActivity::class.java) })
        col.addView(item(R.string.admin_downloads) { open(DownloadsAdminActivity::class.java) })
        col.addView(item(R.string.admin_feedback) { open(FeedbackAdminActivity::class.java) })
        col.addView(item(R.string.admin_force) { forceDialog() })
        col.addView(item(R.string.admin_check_update) { manualCheckUpdate() })
        col.addView(item(R.string.admin_settings) { open(AdminSettingsActivity::class.java) })

        // version label at bottom
        val ver = TextView(this)
        ver.text = "v${com.iranunlocked.vpn.BuildConfig.VERSION_NAME}"
        ver.textSize = 12f; ver.typeface = Ui.regular(this)
        ver.setTextColor(getColor(R.color.text_secondary))
        ver.gravity = Gravity.CENTER
        ver.setPadding(0, (16 * d).toInt(), 0, (8 * d).toInt())
        col.addView(ver)

        setContentView(screen(R.string.admin_home, scroll))

        checkAdminUpdate()
        loadStats()
    }

    // ------------------------------------------------------------ stats dashboard

    private fun statCard(label: String, value: String, colorHex: String): TextView {
        val d = resources.displayMetrics.density
        val tv = TextView(this)
        tv.textSize = 12f
        tv.typeface = Ui.bold(this)
        tv.gravity = Gravity.CENTER
        tv.setBackgroundResource(R.drawable.bg_card)
        tv.setPadding((8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt())
        tv.text = "$value\n$label"
        tv.setTextColor(android.graphics.Color.parseColor(colorHex))
        return tv
    }

    private fun updateStatCard(tv: TextView, value: String, label: String, colorHex: String) {
        tv.text = "$value\n$label"
        tv.setTextColor(android.graphics.Color.parseColor(colorHex))
    }

    private fun loadStats() {
        // Load download count from GitHub
        val token = AdminStore.token(this)
        if (token.isNotEmpty()) {
            Thread {
                try {
                    val downloads = AdminGit(token).releaseDownloads(AdminConfig.APP_REPO)
                    main.post {
                        if (!isFinishing) updateStatCard(downloadsTv, "$downloads", getString(R.string.admin_stat_downloads), "#EF9F27")
                    }
                } catch (_: Exception) {}
            }.start()
        }

        // Load bot stats from worker
        val workerUrl = AdminStore.workerUrl(this)
        val whSecret = AdminStore.webhookSecret(this)
        if (workerUrl.isNotEmpty() && whSecret.isNotEmpty()) {
            Thread {
                try {
                    val url = "${workerUrl.trimEnd('/')}/stats-json?key=$whSecret"
                    val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 10000
                    conn.readTimeout = 10000
                    conn.setRequestProperty("User-Agent", "IranUnlocked-Admin")
                    val code = conn.responseCode
                    if (code in 200..299) {
                        val json = conn.inputStream.bufferedReader().use { it.readText() }
                        val obj = org.json.JSONObject(json)
                        val total = obj.optInt("total", 0)
                        val active = obj.optInt("active", 0)
                        val actTotal = obj.optInt("actTotal", 0)
                        val actActive = obj.optInt("actActive", 0)
                        main.post {
                            if (!isFinishing) {
                                updateStatCard(totalTv, "$total", getString(R.string.admin_stat_total), "#5BA6EE")
                                updateStatCard(activeTv, "$active", getString(R.string.admin_stat_active), "#43C49E")
                                updateStatCard(actTotalTv, "$actTotal", getString(R.string.admin_stat_act_total), "#5BA6EE")
                                updateStatCard(actActiveTv, "$actActive", getString(R.string.admin_stat_act_active), "#43C49E")
                            }
                        }
                    }
                    conn.disconnect()
                } catch (_: Exception) {}
            }.start()
        }
    }

    // ------------------------------------------------------------ update check

    /** Auto version check: if a newer admin build exists, offer to open GitHub in the browser. */
    private fun checkAdminUpdate() {
        val token = AdminStore.token(this)
        if (token.isEmpty()) return
        doCheckUpdate(token, false)
    }

    private fun manualCheckUpdate() {
        val token = AdminStore.token(this)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); return }
        toast(getString(R.string.admin_working))
        doCheckUpdate(token, true)
    }

    private fun doCheckUpdate(token: String, manual: Boolean) {
        Thread {
            val info = try {
                AdminGit(token).latestRun(AdminConfig.APP_REPO, AdminConfig.ADMIN_WORKFLOW)
            } catch (_: Exception) { null }
            main.post {
                if (isFinishing) return@post
                if (info != null && info.number > com.iranunlocked.vpn.BuildConfig.VERSION_CODE) {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.admin_update_available)
                        .setMessage(R.string.admin_update_msg)
                        .setPositiveButton(R.string.admin_open_browser) { _, _ ->
                            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.url))) } catch (_: Exception) {}
                        }
                        .setNegativeButton(R.string.later, null)
                        .show()
                } else if (manual) {
                    toast(getString(R.string.admin_no_update))
                }
            }
        }.start()
    }

    // ------------------------------------------------------------ menu actions

    private fun open(cls: Class<*>) = startActivity(Intent(this, cls))

    private fun item(res: Int, onClick: () -> Unit): View {
        val d = resources.displayMetrics.density
        val t = TextView(this)
        t.setText(res); t.textSize = 15f; t.typeface = Ui.bold(this)
        t.setTextColor(getColor(R.color.text))
        t.gravity = Gravity.CENTER_VERTICAL
        t.setBackgroundResource(R.drawable.bg_card)
        t.setPadding((18 * d).toInt(), (18 * d).toInt(), (18 * d).toInt(), (18 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2); lp.setMargins((2 * d).toInt(), (6 * d).toInt(), (2 * d).toInt(), (6 * d).toInt())
        t.layoutParams = lp
        t.setOnClickListener { onClick() }
        return t
    }

    private fun forceDialog() {
        val token = AdminStore.token(this)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); return }
        AlertDialog.Builder(this).setTitle(R.string.admin_force)
            .setItems(arrayOf(getString(R.string.admin_force_latest), getString(R.string.admin_force_clear))) { _, w ->
                writeMin(token, if (w == 0) -1 else 0)
            }.show()
    }

    /** Writes min-version.txt. value < 0 means "use the latest user build number". */
    private fun writeMin(token: String, value: Int) {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val git = AdminGit(token)
                val v = if (value < 0) (git.latestRun(AdminConfig.APP_REPO, AdminConfig.BUILD_WORKFLOW)?.number ?: 0) else value
                val sha = git.getFile(AdminConfig.SUB_REPO, AdminConfig.MIN_VERSION)?.sha
                git.putFile(AdminConfig.SUB_REPO, AdminConfig.MIN_VERSION, "$v\n", sha, "admin: set min version $v")
                main.post { toast(getString(R.string.admin_force_done)) }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

}
