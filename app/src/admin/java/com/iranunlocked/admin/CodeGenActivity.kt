package com.iranunlocked.admin

import android.app.DatePickerDialog
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Enter a user's device code, pick an expiry date, generate a signed activation code offline. */
class CodeGenActivity : BaseActivity() {

    private val cal = Calendar.getInstance()
    private lateinit var dateView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cal.add(Calendar.DAY_OF_YEAR, 30)

        val (scroll, col) = AdminUi.scroll(this)

        col.addView(AdminUi.label(this, getString(R.string.admin_device_code)))
        val dev = AdminUi.edit(this, "ABCDE-FGHJK", "", multiline = false, ltr = true)
        col.addView(dev)

        col.addView(AdminUi.label(this, getString(R.string.admin_days)))
        dateView = TextView(this)
        dateView.textSize = 15f; dateView.typeface = Ui.bold(this)
        dateView.gravity = Gravity.CENTER
        dateView.setTextColor(getColor(R.color.text))
        dateView.setBackgroundResource(R.drawable.bg_card)
        dateView.setPadding(Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f))
        dateView.setOnClickListener { pickDate() }
        col.addView(dateView)
        refreshDate()

        val result = TextView(this)
        result.textSize = 13f
        result.setTextIsSelectable(true)
        result.typeface = android.graphics.Typeface.MONOSPACE
        result.setTextColor(getColor(R.color.text))
        result.textDirection = android.view.View.TEXT_DIRECTION_LTR
        result.visibility = android.view.View.GONE

        col.addView(AdminUi.button(this, R.string.admin_generate) {
            val key = AdminStore.privateKey(this)
            if (key.isEmpty()) { toast(getString(R.string.admin_need_key)); return@button }
            val device = AdminSigner.deviceBytes(dev.text.toString())
            if (device == null) { toast(getString(R.string.admin_error, getString(R.string.admin_device_code))); return@button }
            try {
                val expiry = expirySeconds()
                val code = AdminSigner.makeCode(key, device, expiry)
                result.visibility = android.view.View.VISIBLE
                result.text = code
                copy(code)
                toast(getString(R.string.admin_copied))
            } catch (e: Exception) {
                toast(getString(R.string.admin_error, e.message ?: ""))
            }
        })

        col.addView(result)
        AdminUi.margin(result, this, 16f, 0f)
        setContentView(screen(R.string.admin_code_gen, scroll))
    }

    private fun refreshDate() {
        dateView.text = SimpleDateFormat("yyyy/MM/dd", Locale.US).format(cal.time)
    }

    private fun pickDate() {
        DatePickerDialog(this, { _, y, m, d ->
            cal.set(y, m, d); refreshDate()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    /** End of the chosen day, local time. */
    private fun expirySeconds(): Long {
        val c = cal.clone() as Calendar
        c.set(Calendar.HOUR_OF_DAY, 23); c.set(Calendar.MINUTE, 59); c.set(Calendar.SECOND, 59)
        return c.timeInMillis / 1000
    }

    private fun copy(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("code", text))
    }
}
