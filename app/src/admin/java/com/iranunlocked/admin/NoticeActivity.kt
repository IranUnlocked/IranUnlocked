package com.iranunlocked.admin

import android.os.Bundle
import android.widget.EditText
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity

/** Edits notice.txt — the floating message shown at the bottom of the main app. Empty = no message. */
class NoticeActivity : BaseActivity() {

    private val token by lazy { AdminStore.token(this) }
    private lateinit var field: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); finish(); return }
        val (scroll, col) = AdminUi.scroll(this)
        col.addView(AdminUi.label(this, getString(R.string.admin_notice_hint)))
        field = AdminUi.edit(this, getString(R.string.admin_notice_hint), "", multiline = true)
        col.addView(field)
        col.addView(AdminUi.button(this, R.string.admin_save) { save() })
        setContentView(screen(R.string.admin_notice, scroll))
        load()
    }

    private fun load() {
        Thread {
            try {
                val text = AdminGit(token).getFile(AdminConfig.SUB_REPO, AdminConfig.NOTICE)?.text ?: ""
                main.post { field.setText(text.trim()) }
            } catch (_: Exception) { }
        }.start()
    }

    private fun save() {
        val content = field.text.toString().trim()
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val git = AdminGit(token)
                val sha = git.getFile(AdminConfig.SUB_REPO, AdminConfig.NOTICE)?.sha
                git.putFile(AdminConfig.SUB_REPO, AdminConfig.NOTICE, content + "\n", sha, "admin: update notice")
                main.post { toast(getString(R.string.admin_notice_saved)); finish() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }
}
