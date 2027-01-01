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

        // check PIN lock
        if (AdminStore.appPin(this).isNotEmpty() && !AdminLockActivity.unlocked) {
            startActivity(Intent(this, AdminLockActivity::class.java))
            finish()
            return
        }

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

        // ---- server stats card
        val serverCard = loadServerCard()
        if (serverCard != null) col.addView(serverCard)

        // ---- expiring users card (loaded async)
        val expiringCard = LinearLayout(this)
        expiringCard.orientation = LinearLayout.VERTICAL
        expiringCard.visibility = View.GONE
        val ecLp = LinearLayout.LayoutParams(-1, -2)
        ecLp.setMargins((2 * d).toInt(), (4 * d).toInt(), (2 * d).toInt(), (8 * d).toInt())
        expiringCard.layoutParams = ecLp
        col.addView(expiringCard)
        loadExpiringUsers(expiringCard)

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
        col.addView(item("📋 لاگ فعالیت‌ها") { open(AdminLogActivity::class.java) })
        col.addView(item("📡 تنظیمات پینگ سرورها") { showPingSettings() })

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

    // ------------------------------------------------------------ expiring users

    private fun loadExpiringUsers(container: LinearLayout) {
        val workerUrl = AdminStore.workerUrl(this)
        if (workerUrl.isEmpty()) return
        Thread {
            try {
                val conn = AdminStore.adminConn(this, "api/activations")
                conn.connectTimeout = 10000; conn.readTimeout = 10000
                val body = conn.inputStream.bufferedReader().readText()
                val arr = org.json.JSONArray(body)
                val now = System.currentTimeMillis() / 1000
                val threeDays = 3 * 86400
                data class Exp(val device: String, val name: String, val daysLeft: Int)
                val expiring = mutableListOf<Exp>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    if (!o.optBoolean("active", false)) continue
                    val exp = o.optLong("expiresAt", 0)
                    if (exp <= 0) continue
                    val left = ((exp - now) / 86400).toInt()
                    if (left in 0..3) {
                        val fn = o.optString("firstName", "")
                        val ln = o.optString("lastName", "")
                        val name = "$fn $ln".trim().ifEmpty { o.optString("username", "—") }
                        expiring.add(Exp(o.optString("device", ""), name, left))
                    }
                }
                if (expiring.isEmpty()) return@Thread
                expiring.sortBy { it.daysLeft }
                main.post {
                    if (isFinishing) return@post
                    val d = resources.displayMetrics.density
                    container.setBackgroundResource(R.drawable.bg_card)
                    container.setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())

                    val title = TextView(this)
                    title.text = "⏰ ${expiring.size} کاربر نزدیک انقضا (≤۳ روز)"
                    title.textSize = 14f; title.typeface = Ui.bold(this)
                    title.setTextColor(android.graphics.Color.parseColor("#E74C3C"))
                    container.addView(title)

                    for (e in expiring) {
                        val tv = TextView(this)
                        val dayStr = if (e.daysLeft == 0) "امروز!" else "${e.daysLeft} روز"
                        tv.text = "${e.name} — $dayStr"
                        tv.textSize = 12f; tv.typeface = Ui.regular(this)
                        tv.setTextColor(getColor(R.color.text))
                        tv.setPadding(0, (3 * d).toInt(), 0, 0)
                        container.addView(tv)
                    }
                    container.visibility = View.VISIBLE
                }
            } catch (_: Exception) {}
        }.start()
    }

    // ------------------------------------------------------------ server stats card

    private fun loadServerCard(): View? {
        val prefs = getSharedPreferences("admin_server_check", MODE_PRIVATE)
        val time = prefs.getLong("time", 0)
        if (time == 0L) return null
        val total = prefs.getInt("total", 0)
        val alive = prefs.getInt("alive", 0)
        val dead = prefs.getInt("dead", 0)
        val noResp = prefs.getInt("noResponse", 0)
        val d = resources.displayMetrics.density

        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(R.drawable.bg_card)
        card.setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins((2 * d).toInt(), (8 * d).toInt(), (2 * d).toInt(), (4 * d).toInt())
        card.layoutParams = lp

        val title = TextView(this)
        title.text = "🖥 وضعیت سرورها"; title.textSize = 14f; title.typeface = Ui.bold(this)
        title.setTextColor(getColor(R.color.text))
        card.addView(title)

        val sdf = java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.US)
        sdf.timeZone = java.util.TimeZone.getTimeZone("Asia/Tehran")
        val info = TextView(this)
        info.text = "✅ $alive سالم  —  🔑 $dead خراب  —  ⚠️ $noResp بی‌پاسخ  —  📊 $total کل\nآخرین بررسی: ${sdf.format(java.util.Date(time))}"
        info.textSize = 12f; info.typeface = Ui.regular(this)
        info.setTextColor(getColor(R.color.text_secondary))
        info.setPadding(0, (4 * d).toInt(), 0, 0)
        card.addView(info)

        return card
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
                    val conn = AdminStore.adminConn(this, "stats-json")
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

    private fun item(res: Int, onClick: () -> Unit): View = item(getString(res), onClick)
    private fun item(label: String, onClick: () -> Unit): View {
        val d = resources.displayMetrics.density
        val t = TextView(this)
        t.text = label; t.textSize = 15f; t.typeface = Ui.bold(this)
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

    private fun showPingSettings() {
        val enabled = ServerPingService.isEnabled(this)
        val interval = ServerPingService.intervalHours(this)
        val lastRun = ServerPingService.lastRun(this)
        val lastResult = ServerPingService.lastResult(this)

        val d = resources.displayMetrics.density
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (16 * d).toInt(), (20 * d).toInt(), (8 * d).toInt())
        }

        // Status
        val statusTv = TextView(this).apply {
            text = if (enabled) "✅ فعال — هر $interval ساعت" else "🔴 غیرفعال"
            textSize = 14f; typeface = Ui.bold(this@AdminActivity)
            setTextColor(getColor(R.color.text))
        }
        col.addView(statusTv)

        if (lastRun > 0) {
            val fmt = java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.US)
            fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Tehran")
            val info = TextView(this).apply {
                text = "آخرین اجرا: ${fmt.format(java.util.Date(lastRun))}\n$lastResult"
                textSize = 12f; typeface = Ui.regular(this@AdminActivity)
                setTextColor(getColor(R.color.text_secondary))
                setPadding(0, (8 * d).toInt(), 0, 0)
            }
            col.addView(info)
        }

        val intervals = arrayOf("۱ ساعت", "۳ ساعت", "۶ ساعت", "۱۲ ساعت", "۲۴ ساعت")
        val intervalValues = intArrayOf(1, 3, 6, 12, 24)
        val currentIdx = intervalValues.indexOf(interval).coerceAtLeast(0)

        val options = mutableListOf<String>()
        if (enabled) {
            options.add("غیرفعال کردن")
            options.add("تغییر بازه (${ intervals[currentIdx] })")
            options.add("اجرای فوری")
        } else {
            options.add("فعال کردن")
        }

        AlertDialog.Builder(this)
            .setTitle("📡 پینگ خودکار سرورها")
            .setView(col)
            .setItems(options.toTypedArray()) { _, w ->
                if (enabled) {
                    when (w) {
                        0 -> {
                            ServerPingService.setEnabled(this, false)
                            toast("پینگ غیرفعال شد")
                            AdminLog.log(this, "غیرفعالسازی پینگ خودکار")
                        }
                        1 -> {
                            AlertDialog.Builder(this)
                                .setTitle("بازه پینگ")
                                .setSingleChoiceItems(intervals, currentIdx) { dlg, idx ->
                                    ServerPingService.setInterval(this, intervalValues[idx])
                                    toast("بازه: ${intervals[idx]}")
                                    AdminLog.log(this, "تغییر بازه پینگ", intervals[idx])
                                    dlg.dismiss()
                                }.show()
                        }
                        2 -> {
                            ServerPingService.runNow(this)
                            toast("پینگ شروع شد…")
                        }
                    }
                } else {
                    // Enable with default 6h
                    ServerPingService.setEnabled(this, true)
                    toast("پینگ فعال شد (هر ${ intervals[currentIdx] })")
                    AdminLog.log(this, "فعالسازی پینگ خودکار", intervals[currentIdx])
                }
            }
            .setNegativeButton("بستن", null)
            .show()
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
