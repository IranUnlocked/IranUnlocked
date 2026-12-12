package com.iranunlocked.admin

import android.app.AlertDialog
import android.content.Intent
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
        col.addView(item(R.string.admin_settings) { open(AdminSettingsActivity::class.java) })
        setContentView(screen(R.string.admin_home, scroll))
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
