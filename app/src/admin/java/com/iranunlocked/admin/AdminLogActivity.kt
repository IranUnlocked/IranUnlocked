package com.iranunlocked.admin

import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui

/** Shows admin activity log entries. */
class AdminLogActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (scroll, col) = AdminUi.scroll(this)

        val entries = AdminLog.entries(this)

        if (entries.isEmpty()) {
            val tv = TextView(this).apply {
                text = "لاگی ثبت نشده"
                textSize = 14f; typeface = Ui.regular(this@AdminLogActivity)
                setTextColor(getColor(R.color.text_secondary))
                gravity = Gravity.CENTER
                setPadding(0, dp(32), 0, 0)
            }
            col.addView(tv)
        } else {
            // clear button
            col.addView(AdminUi.buttonText(this, "🗑 پاک کردن لاگ") {
                AlertDialog.Builder(this)
                    .setTitle("پاک کردن لاگ؟")
                    .setMessage("تمام ${entries.size} ورودی حذف می‌شود.")
                    .setPositiveButton("حذف") { _, _ ->
                        AdminLog.clear(this)
                        recreate()
                    }
                    .setNegativeButton(getString(R.string.cancel), null)
                    .show()
            })

            for (e in entries) {
                val d = resources.displayMetrics.density
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_card)
                    setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
                    val lp = LinearLayout.LayoutParams(-1, -2)
                    lp.setMargins((2 * d).toInt(), (4 * d).toInt(), (2 * d).toInt(), (4 * d).toInt())
                    layoutParams = lp
                }
                val time = TextView(this).apply {
                    text = AdminLog.formatTime(e.time)
                    textSize = 11f; typeface = Ui.regular(this@AdminLogActivity)
                    setTextColor(getColor(R.color.text_secondary))
                    textDirection = android.view.View.TEXT_DIRECTION_LTR
                }
                val action = TextView(this).apply {
                    text = e.action
                    textSize = 14f; typeface = Ui.bold(this@AdminLogActivity)
                    setTextColor(getColor(R.color.text))
                }
                card.addView(time)
                card.addView(action)
                if (e.detail.isNotEmpty()) {
                    val detail = TextView(this).apply {
                        text = e.detail
                        textSize = 12f; typeface = Ui.regular(this@AdminLogActivity)
                        setTextColor(getColor(R.color.text_secondary))
                        textDirection = android.view.View.TEXT_DIRECTION_LTR
                    }
                    card.addView(detail)
                }
                col.addView(card)
            }
        }

        setContentView(screen(R.string.admin_log, scroll))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
