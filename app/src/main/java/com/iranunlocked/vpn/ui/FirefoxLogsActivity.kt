package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import com.iranunlocked.vpn.service.FirefoxApi
import org.json.JSONObject

/**
 * Live log viewer for Firefox Go core — level filter, text filter,
 * auto-scroll, copy, clear. Matches Arman logs_page.dart.
 */
class FirefoxLogsActivity : Activity() {

    private val ctx get() = this as android.content.Context
    private val handler = Handler(Looper.getMainLooper())
    private var autoRefresh = true
    private var followMode = true
    private lateinit var logScroll: ScrollView
    private lateinit var logContainer: LinearLayout
    private var filterLevel = "DEBUG"
    private var filterText = ""
    private val allEntries = mutableListOf<LogEntry>()

    data class LogEntry(val level: String, val message: String, val time: String)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirefoxTheme.applySystemBars(this)
        val t = FirefoxTheme

        val root = t.rootLayout(ctx)
        root.addView(t.topBar(this, LocaleHelper.loc("Logs", "لاگ‌ها")))

        val (scroll, container) = t.scrollContainer(ctx)

        // Filter bar
        val filterRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(t.dp(ctx, 4), t.dp(ctx, 4), t.dp(ctx, 4), t.dp(ctx, 4))
        }

        // Level chips
        val levels = listOf("DEBUG" to LocaleHelper.loc("All", "همه"), "INFO" to "INFO", "WARN" to "WARN", "ERROR" to "ERROR")
        val chipContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        levels.forEach { (level, label) ->
            chipContainer.addView(createLevelChip(label, level))
        }
        filterRow.addView(chipContainer)
        container.addView(filterRow)

        // Text filter
        val filterInput = EditText(ctx).apply {
            hint = LocaleHelper.loc("Filter text...", "فیلتر متن..."); textSize = 13f
            setTextColor(t.textColor(ctx))
            setHintTextColor(t.textSecondary(ctx))
            background = GradientDrawable().apply {
                setColor(t.chipOff(ctx))
                cornerRadius = t.dp(ctx, 8).toFloat()
                if (!t.isDark(ctx)) setStroke(1, t.cardBorder(ctx))
            }
            setPadding(t.dp(ctx, 12), t.dp(ctx, 8), t.dp(ctx, 12), t.dp(ctx, 8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = t.dp(ctx, 4) }
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        filterInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { filterText = s.toString(); renderLogs() }
        })
        container.addView(filterInput)

        // Action bar
        val actionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(t.dp(ctx, 4), 0, t.dp(ctx, 4), t.dp(ctx, 8))
        }
        // Follow toggle
        val followSwitch = Switch(ctx).apply {
            isChecked = followMode
            setOnCheckedChangeListener { _, v -> followMode = v }
        }
        actionRow.addView(TextView(ctx).apply {
            text = LocaleHelper.loc("Follow", "دنبال کردن"); textSize = 12f; setTextColor(t.textSecondary(ctx))
            setPadding(0, 0, t.dp(ctx, 4), 0)
        })
        actionRow.addView(followSwitch)
        actionRow.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        })
        // Copy button
        actionRow.addView(TextView(ctx).apply {
            text = LocaleHelper.loc("Copy", "کپی"); textSize = 12f; setTextColor(t.primaryColor(ctx))
            setPadding(t.dp(ctx, 12), t.dp(ctx, 6), t.dp(ctx, 12), t.dp(ctx, 6))
            setOnClickListener { copyLogs() }
        })
        // Clear button
        actionRow.addView(TextView(ctx).apply {
            text = LocaleHelper.loc("Clear", "پاک"); textSize = 12f; setTextColor(0xFFE53935.toInt())
            setPadding(t.dp(ctx, 12), t.dp(ctx, 6), t.dp(ctx, 12), t.dp(ctx, 6))
            setOnClickListener { allEntries.clear(); renderLogs() }
        })
        container.addView(actionRow)

        // Log card
        val logCard = t.card(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        logScroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        logContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(t.dp(ctx, 8), t.dp(ctx, 8), t.dp(ctx, 8), t.dp(ctx, 8))
        }
        logScroll.addView(logContainer)
        logCard.addView(logScroll)

        // Use a FrameLayout to hold the log card in the scrollable area properly
        val logFrame = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 400)
            )
        }
        logFrame.addView(logCard)
        container.addView(logFrame)

        root.addView(scroll)
        setContentView(root)

        fetchLogs()
        startAutoRefresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        autoRefresh = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun createLevelChip(label: String, level: String): TextView {
        val t = FirefoxTheme
        val selected = filterLevel == level
        return TextView(ctx).apply {
            text = label; textSize = 12f
            setTextColor(if (selected) 0xFFFFFFFF.toInt() else t.textSecondary(ctx))
            background = GradientDrawable().apply {
                setColor(if (selected) t.primaryColor(ctx) else t.chipOff(ctx))
                cornerRadius = t.dp(ctx, 8).toFloat()
            }
            setPadding(t.dp(ctx, 10), t.dp(ctx, 6), t.dp(ctx, 10), t.dp(ctx, 6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = t.dp(ctx, 4) }
            setOnClickListener {
                filterLevel = level
                // Rebuild filter bar - just re-render logs with new filter
                renderLogs()
            }
        }
    }

    private fun startAutoRefresh() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!autoRefresh) return
                fetchLogs()
                handler.postDelayed(this, 2000)
            }
        }, 2000)
    }

    private fun fetchLogs() {
        Thread {
            val result = FirefoxApi.logs()
            runOnUiThread {
                if (result == null) return@runOnUiThread
                allEntries.clear()
                val arr = result.optJSONArray("entries")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val e = arr.getJSONObject(i)
                        allEntries.add(LogEntry(
                            level = e.optString("level", "INFO"),
                            message = e.optString("message", ""),
                            time = e.optString("time", "")
                        ))
                    }
                }
                // If entries not in array format, try raw text
                if (allEntries.isEmpty()) {
                    val text = result.optString("log", result.optString("text", ""))
                    if (text.isNotEmpty()) {
                        text.lines().forEach { line ->
                            if (line.isNotBlank()) {
                                val lvl = when {
                                    line.contains("ERROR") -> "ERROR"
                                    line.contains("WARN") -> "WARN"
                                    line.contains("DEBUG") -> "DEBUG"
                                    else -> "INFO"
                                }
                                allEntries.add(LogEntry(lvl, line, ""))
                            }
                        }
                    }
                }
                renderLogs()
            }
        }.start()
    }

    private fun renderLogs() {
        val t = FirefoxTheme
        logContainer.removeAllViews()
        val levelOrder = listOf("DEBUG", "INFO", "WARN", "ERROR")
        val minIdx = levelOrder.indexOf(filterLevel).coerceAtLeast(0)
        val filtered = allEntries.filter { e ->
            levelOrder.indexOf(e.level) >= minIdx &&
            (filterText.isEmpty() || e.message.contains(filterText, ignoreCase = true))
        }
        if (filtered.isEmpty()) {
            logContainer.addView(t.emptyText(ctx, LocaleHelper.loc("No logs available", "لاگی وجود ندارد")))
            return
        }
        // Keep last 500
        val show = if (filtered.size > 500) filtered.takeLast(500) else filtered
        show.forEach { entry ->
            logContainer.addView(logLine(entry))
        }
        if (followMode) {
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun logLine(entry: LogEntry): TextView {
        val t = FirefoxTheme
        val color = when (entry.level) {
            "ERROR" -> 0xFFE53935.toInt()
            "WARN" -> 0xFFFFA726.toInt()
            "DEBUG" -> t.textSecondary(ctx)
            else -> t.primaryColor(ctx)
        }
        return TextView(ctx).apply {
            val prefix = "${entry.level.padEnd(5)} "
            text = "$prefix${entry.message}"
            textSize = 11f; typeface = Typeface.MONOSPACE
            setTextColor(t.textColor(ctx))
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(0, t.dp(ctx, 1), 0, t.dp(ctx, 1))
        }
    }

    private fun copyLogs() {
        val text = allEntries.joinToString("\n") { "${it.level} ${it.message}" }
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("logs", text))
        Toast.makeText(ctx, LocaleHelper.loc("Copied", "کپی شد"), Toast.LENGTH_SHORT).show()
    }
}
