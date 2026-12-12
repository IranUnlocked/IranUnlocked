package com.iranunlocked.admin

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui

/** Admin home: a list of management actions. */
class AdminActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (scroll, col) = AdminUi.scroll(this)
        col.addView(item(R.string.admin_code_gen) { open(CodeGenActivity::class.java) })
        col.addView(item(R.string.admin_subs) { open(SubsAdminActivity::class.java) })
        col.addView(item(R.string.admin_ovpn) { open(OvpnAdminActivity::class.java) })
        col.addView(item(R.string.admin_notice) { open(NoticeActivity::class.java) })
        col.addView(item(R.string.admin_server_check) { open(ServerCheckActivity::class.java) })
        col.addView(item(R.string.admin_release) { triggerRelease() })
        col.addView(item(R.string.admin_force) { forceDialog() })
        col.addView(item(R.string.admin_settings) { open(AdminSettingsActivity::class.java) })

        // version label at bottom
        val d = resources.displayMetrics.density
        val ver = TextView(this)
        ver.text = "v${com.iranunlocked.vpn.BuildConfig.VERSION_NAME}"
        ver.textSize = 12f; ver.typeface = Ui.regular(this)
        ver.setTextColor(getColor(R.color.text_secondary))
        ver.gravity = Gravity.CENTER
        ver.setPadding(0, (16 * d).toInt(), 0, (8 * d).toInt())
        col.addView(ver)

        setContentView(screen(R.string.admin_home, scroll))

        checkAdminUpdate()
    }

    /** Auto version check: if a newer admin build exists, offer to open GitHub in the browser. */
    private fun checkAdminUpdate() {
        val token = AdminStore.token(this)
        if (token.isEmpty()) return
        Thread {
            val info = try {
                AdminGit(token).latestRun(AdminConfig.APP_REPO, AdminConfig.ADMIN_WORKFLOW)
            } catch (_: Exception) { null } ?: return@Thread
            if (info.number > com.iranunlocked.vpn.BuildConfig.VERSION_CODE) {
                main.post {
                    if (isFinishing) return@post
                    AlertDialog.Builder(this)
                        .setTitle(R.string.admin_update_available)
                        .setMessage(R.string.admin_update_msg)
                        .setPositiveButton(R.string.admin_open_browser) { _, _ ->
                            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.url))) } catch (_: Exception) {}
                        }
                        .setNegativeButton(R.string.later, null)
                        .show()
                }
            }
        }.start()
    }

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

    private fun triggerRelease() {
        val token = AdminStore.token(this)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); return }
        AlertDialog.Builder(this)
            .setMessage(R.string.admin_release_confirm)
            .setPositiveButton(R.string.admin_release) { _, _ ->
                toast(getString(R.string.admin_working))
                Thread {
                    try {
                        AdminGit(token).dispatchWorkflow(AdminConfig.APP_REPO, AdminConfig.BUILD_WORKFLOW, AdminConfig.BRANCH)
                        main.post { toast(getString(R.string.admin_release_sent)) }
                    } catch (e: Exception) {
                        main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
                    }
                }.start()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
