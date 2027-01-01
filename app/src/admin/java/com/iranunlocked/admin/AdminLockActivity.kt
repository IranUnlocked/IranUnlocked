package com.iranunlocked.admin

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui

/**
 * Lock screen: if a PIN is set, this activity shows before AdminActivity.
 * After 5 wrong attempts, the app closes.
 */
class AdminLockActivity : BaseActivity() {

    private var attempts = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER
        root.setPadding((32 * d).toInt(), (64 * d).toInt(), (32 * d).toInt(), (32 * d).toInt())

        val icon = TextView(this)
        icon.text = "🔒"
        icon.textSize = 48f
        icon.gravity = Gravity.CENTER
        root.addView(icon)

        val title = TextView(this)
        title.text = "رمز ورود ادمین"
        title.textSize = 18f; title.typeface = Ui.bold(this)
        title.setTextColor(getColor(R.color.text))
        title.gravity = Gravity.CENTER
        title.setPadding(0, (16 * d).toInt(), 0, (24 * d).toInt())
        root.addView(title)

        val input = EditText(this)
        input.hint = "رمز عبور"
        input.textSize = 18f; input.typeface = Ui.regular(this)
        input.setTextColor(getColor(R.color.text))
        input.setHintTextColor(getColor(R.color.text_secondary))
        input.setBackgroundResource(R.drawable.bg_card)
        input.setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
        input.gravity = Gravity.CENTER
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        input.imeOptions = EditorInfo.IME_ACTION_DONE
        val ilp = LinearLayout.LayoutParams(-1, -2)
        ilp.setMargins(0, 0, 0, (16 * d).toInt())
        root.addView(input, ilp)

        val error = TextView(this)
        error.textSize = 13f; error.typeface = Ui.regular(this)
        error.setTextColor(android.graphics.Color.parseColor("#E74C3C"))
        error.gravity = Gravity.CENTER
        error.setPadding(0, 0, 0, (12 * d).toInt())
        root.addView(error)

        val btn = AdminUi.buttonText(this, "ورود") {
            check(input.text.toString(), error)
        }
        root.addView(btn)

        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                check(input.text.toString(), error)
                true
            } else false
        }

        setContentView(root)
    }

    private fun check(entered: String, error: TextView) {
        val pin = AdminStore.appPin(this)
        if (entered == pin) {
            unlocked = true
            startActivity(Intent(this, AdminActivity::class.java))
            finish()
        } else {
            attempts++
            if (attempts >= 5) {
                error.text = "تعداد تلاش بیش از حد! برنامه بسته می‌شود."
                error.postDelayed({ finishAffinity() }, 1500)
            } else {
                error.text = "رمز اشتباه است (${5 - attempts} تلاش باقیمانده)"
            }
        }
    }

    override fun onBackPressed() {
        finishAffinity()
    }

    companion object {
        /** Set to true after successful unlock; reset when process dies. */
        var unlocked = false
    }
}
