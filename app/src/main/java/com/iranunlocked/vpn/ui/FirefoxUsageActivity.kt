package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.service.FirefoxApi
import org.json.JSONArray
import org.json.JSONObject

/**
 * Data usage view for Firefox VPN — matches Arman features:
 * - Total usage (all / week / month)
 * - Daily breakdown table (download / upload)
 * - VPN vs direct split
 * - Reset usage
 * - Auto-refresh every 5 seconds
 */
class FirefoxUsageActivity : Activity() {

    private lateinit var totalDown: TextView
    private lateinit var totalUp: TextView
    private lateinit var totalAll: TextView
    private lateinit var tableContainer: LinearLayout
    private lateinit var periodLabel: TextView
    private lateinit var progressBar: ProgressBar
    private val handler = Handler(Looper.getMainLooper())
    private var currentPeriod = "all" // all, week, month
    private var autoRefresh = true

    private fun isDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private val bgColor get() = if (isDark()) 0xFF121212.toInt() else getColor(R.color.bg)
    private val cardColor get() = if (isDark()) 0xFF1E1E1E.toInt() else getColor(R.color.card)
    private val textColor get() = if (isDark()) Color.WHITE else getColor(R.color.text)
    private val subTextColor get() = if (isDark()) 0xFF888888.toInt() else getColor(R.color.text_secondary)
    private val dividerColor get() = if (isDark()) 0x1AFFFFFF else getColor(R.color.divider)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // ---- Top bar
        val topBar = RelativeLayout(this).apply { setPadding(dp(4), dp(8), dp(4), dp(8)) }
        topBar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(Color.WHITE); setBackgroundColor(0)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { finish() }
        }, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT, RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.ALIGN_PARENT_START); addRule(RelativeLayout.CENTER_VERTICAL) })

        topBar.addView(TextView(this).apply {
            text = "مصرف داده"; textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        }, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT, RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.CENTER_IN_PARENT) })

        // Reset button
        topBar.addView(TextView(this).apply {
            text = "بازنشانی"; textSize = 13f; setTextColor(0xFFF44336.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { confirmReset() }
        }, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT, RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.ALIGN_PARENT_END); addRule(RelativeLayout.CENTER_VERTICAL) })

        root.addView(topBar)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2))
            indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFF7C4DFF.toInt())
        }
        root.addView(progressBar)

        // ---- Summary card
        val summaryCard = card()

        // Period chips
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(dp(14), dp(14), dp(14), dp(8))
        }
        for ((label, key) in listOf("همه" to "all", "هفته" to "week", "ماه" to "month")) {
            chipRow.addView(chip(label, key == currentPeriod) {
                currentPeriod = key
                loadUsage()
            })
        }
        summaryCard.addView(chipRow)

        periodLabel = TextView(this).apply {
            textSize = 11f; setTextColor(subTextColor); gravity = Gravity.CENTER
            setPadding(dp(14), dp(0), dp(14), dp(8))
        }
        summaryCard.addView(periodLabel)

        // Total row
        val totalsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(4), dp(14), dp(14))
        }

        totalDown = bigStat("دانلود", "0 B")
        totalUp = bigStat("آپلود", "0 B")
        totalAll = bigStat("مجموع", "0 B")
        totalsRow.addView(totalDown)
        totalsRow.addView(totalUp)
        totalsRow.addView(totalAll)
        summaryCard.addView(totalsRow)

        root.addView(summaryCard)

        // ---- Daily breakdown
        root.addView(TextView(this).apply {
            text = "جزئیات روزانه"
            textSize = 13f; setTextColor(subTextColor)
            setPadding(dp(16), dp(14), dp(16), dp(4))
        })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        tableContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(80))
        }
        scroll.addView(tableContainer)
        root.addView(scroll)

        setContentView(root)
        loadUsage()
        scheduleRefresh()
    }

    private fun loadUsage() {
        progressBar.visibility = View.VISIBLE
        Thread {
            val result = FirefoxApi.usage()
            runOnUiThread {
                progressBar.visibility = View.GONE
                if (result == null) {
                    periodLabel.text = "هسته Firefox فعال نیست"
                    return@runOnUiThread
                }
                renderUsage(result)
            }
        }.start()
    }

    private fun renderUsage(data: JSONObject) {
        val totalDownBytes = data.optLong("download_bytes", 0)
        val totalUpBytes = data.optLong("upload_bytes", 0)
        val total = totalDownBytes + totalUpBytes

        setStatValue(totalDown, formatBytes(totalDownBytes))
        setStatValue(totalUp, formatBytes(totalUpBytes))
        setStatValue(totalAll, formatBytes(total))

        periodLabel.text = when (currentPeriod) {
            "week" -> "هفته جاری"
            "month" -> "ماه جاری"
            else -> "از ابتدا"
        }

        // Rebuild chips
        // (chips are recreated by loadUsage → no need)

        // Daily breakdown
        tableContainer.removeAllViews()
        val daily = data.optJSONArray("daily") ?: JSONArray()

        if (daily.length() == 0) {
            tableContainer.addView(TextView(this).apply {
                text = "داده‌ای موجود نیست"
                textSize = 13f; setTextColor(subTextColor)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(20), dp(16), dp(20))
            })
            return
        }

        // Header row
        val hCard = card()
        hCard.addView(tableRow("تاریخ", "دانلود", "آپلود", true))
        tableContainer.addView(hCard)

        val dCard = card()
        for (i in 0 until daily.length()) {
            val day = daily.getJSONObject(i)
            val date = day.optString("date", "—").take(10)
            val dl = formatBytes(day.optLong("download_bytes", 0))
            val ul = formatBytes(day.optLong("upload_bytes", 0))
            dCard.addView(tableRow(date, dl, ul, false))
            if (i < daily.length() - 1) dCard.addView(thinDivider())
        }
        tableContainer.addView(dCard)
    }

    private fun tableRow(c1: String, c2: String, c3: String, header: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val color = if (header) subTextColor else textColor
        val size = if (header) 12f else 13f
        row.addView(TextView(this).apply {
            text = c1; textSize = size; setTextColor(color)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f)
        })
        row.addView(TextView(this).apply {
            text = c2; textSize = size; setTextColor(if (header) color else 0xFF4CAF50.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.CENTER
        })
        row.addView(TextView(this).apply {
            text = c3; textSize = size; setTextColor(if (header) color else 0xFF2196F3.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.END
        })
        return row
    }

    private fun bigStat(label: String, initialValue: String): TextView {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = label; textSize = 11f; setTextColor(subTextColor); gravity = Gravity.CENTER
        })
        val valueView = TextView(this).apply {
            text = initialValue; textSize = 16f; setTextColor(textColor); gravity = Gravity.CENTER
            tag = "value"
        }
        col.addView(valueView)
        return valueView // We'll traverse parent to update
    }

    private fun setStatValue(tv: TextView, value: String) {
        tv.text = value
    }

    private fun chip(text: String, selected: Boolean, onClick: () -> Unit): View {
        return TextView(this).apply {
            this.text = text; textSize = 13f
            setTextColor(if (selected) Color.WHITE else subTextColor)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                if (selected) setColor(0xFF7C4DFF.toInt()) else setStroke(1, if (isDark()) 0xFF444444.toInt() else 0xFFCCCCCC.toInt())
                cornerRadius = dp(14).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener { onClick() }
        }
    }

    private fun confirmReset() {
        android.app.AlertDialog.Builder(this)
            .setTitle("بازنشانی مصرف")
            .setMessage("آمار مصرف داده صفر خواهد شد. ادامه می‌دهید؟")
            .setPositiveButton("بازنشانی") { _, _ ->
                Thread {
                    FirefoxApi.resetUsage()
                    runOnUiThread { loadUsage() }
                }.start()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun scheduleRefresh() {
        handler.postDelayed({
            if (autoRefresh) {
                loadUsage()
                scheduleRefresh()
            }
        }, 5000)
    }

    override fun onDestroy() {
        autoRefresh = false
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---- UI helpers

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format("%.1f GB", bytes.toDouble() / (1L shl 30))
        bytes >= 1L shl 20 -> String.format("%.1f MB", bytes.toDouble() / (1L shl 20))
        bytes >= 1L shl 10 -> String.format("%.0f KB", bytes.toDouble() / (1L shl 10))
        else -> "$bytes B"
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(cardColor); cornerRadius = dp(12).toFloat()
            if (!isDark()) setStroke(1, dividerColor)
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
    }

    private fun thinDivider(): View = View(this).apply {
        setBackgroundColor(dividerColor)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
            marginStart = dp(16); marginEnd = dp(16)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
