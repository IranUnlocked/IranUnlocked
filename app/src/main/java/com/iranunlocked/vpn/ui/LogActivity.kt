package com.iranunlocked.vpn.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.iranunlocked.vpn.R
import java.text.SimpleDateFormat
import java.util.*

/**
 * Professional log viewer with card-based entries, search, source/level filters.
 */
class LogActivity : BaseActivity() {

    private lateinit var logContainer: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var sourceTabInner: FlowLayout
    private lateinit var levelTabRow: FlowLayout
    private lateinit var searchInput: EditText
    private lateinit var emptyLabel: TextView

    private var currentSource = "all"
    private var currentLevel = "all"
    private var searchQuery = ""

    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0D1117.toInt())
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // ── Header ──
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@LogActivity).apply {
                text = getString(R.string.log_title)
                setTextColor(0xFFE6EDF3.toInt())
                textSize = 22f
                setTypeface(typeface, Typeface.BOLD)
            })
            addView(TextView(this@LogActivity).apply {
                text = LocaleHelper.loc("Engine and app logs", "لاگ موتورها و برنامه")
                setTextColor(0xFF8B949E.toInt())
                textSize = 13f
            })
        })
        // Action buttons row
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        btnRow.addView(makeIconBtn("📋", 0xFF30363D.toInt()) { copyLog() })
        btnRow.addView(makeIconBtn("📤", 0xFF30363D.toInt()) { shareLog() })
        btnRow.addView(makeIconBtn("🗑", 0xFF30363D.toInt()) { clearLog() })
        btnRow.addView(makeIconBtn("📨", 0xFF238636.toInt()) { sendFeedback() })
        headerRow.addView(btnRow)
        header.addView(headerRow)
        root.addView(header)

        // ── Search bar ──
        val searchWrap = FrameLayout(this).apply {
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        searchInput = EditText(this).apply {
            hint = LocaleHelper.loc("Search...", "جستجو...")
            setHintTextColor(0xFF484F58.toInt())
            setTextColor(0xFFE6EDF3.toInt())
            textSize = 14f
            setPadding(dp(40), dp(10), dp(14), dp(10))
            isSingleLine = true
            val bg = GradientDrawable().apply {
                setColor(0xFF161B22.toInt())
                cornerRadius = dp(10).toFloat()
                setStroke(1, 0xFF30363D.toInt())
            }
            background = bg
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    refresh()
                }
            })
        }
        searchWrap.addView(searchInput)
        // Search icon
        searchWrap.addView(TextView(this).apply {
            text = "🔍"
            textSize = 14f
            setPadding(dp(12), dp(10), 0, 0)
        })
        root.addView(searchWrap)

        // ── Source filter chips (wrapping) ──
        sourceTabInner = FlowLayout(this).apply {
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        root.addView(sourceTabInner)

        // ── Level filter chips (wrapping) ──
        levelTabRow = FlowLayout(this).apply {
            setPadding(dp(12), dp(2), dp(12), dp(8))
        }
        root.addView(levelTabRow)

        buildSourceTabs()
        buildLevelTabs()

        // ── Log entries ──
        scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        logContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(80))
        }
        emptyLabel = TextView(this).apply {
            text = getString(R.string.log_empty)
            setTextColor(0xFF484F58.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(60), dp(20), dp(60))
            visibility = View.GONE
        }
        logContainer.addView(emptyLabel)
        scrollView.addView(logContainer)
        root.addView(scrollView)

        setContentView(root)

        intent?.getStringExtra("engine")?.let { currentSource = it; buildSourceTabs() }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refreshRunnable)
    }

    // ── Source tabs ──
    private fun buildSourceTabs() {
        sourceTabInner.removeAllViews()
        val tabs = listOf(
            "all" to LocaleHelper.loc("All", "همه"),
            XRAY to "V2Ray",
            OPENVPN to "OpenVPN",
            PSIPHON to "Psiphon",
            AETHER to "Aether",
            FIREFOX to "Firefox",
            APP to LocaleHelper.loc("App", "برنامه")
        )
        for ((key, label) in tabs) {
            sourceTabInner.addView(makeFilterTab(label, currentSource == key) {
                currentSource = key
                buildSourceTabs()
                refresh()
            })
        }
    }

    // ── Level tabs ──
    private fun buildLevelTabs() {
        levelTabRow.removeAllViews()
        val tabs = listOf(
            "all" to LocaleHelper.loc("All", "همه"),
            "error" to LocaleHelper.loc("Error", "خطا"),
            "warn" to LocaleHelper.loc("Warning", "هشدار"),
            "info" to LocaleHelper.loc("Info", "اطلاعات")
        )
        for ((key, label) in tabs) {
            val tab = makeFilterTab(label, currentLevel == key) {
                currentLevel = key
                buildLevelTabs()
                refresh()
            }
            levelTabRow.addView(tab)
        }
    }

    private fun makeFilterTab(label: String, selected: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (selected) 0xFFFFFFFF.toInt() else 0xFF8B949E.toInt())
            setPadding(dp(14), dp(7), dp(14), dp(7))
            val bg = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                if (selected) setColor(0xFF238636.toInt())
                else setColor(0xFF21262D.toInt())
            }
            background = bg
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(dp(3), 0, dp(3), 0)
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    private fun makeIconBtn(icon: String, bgColor: Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = icon
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(8))
            val bg = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(10).toFloat()
            }
            background = bg
            val lp = LinearLayout.LayoutParams(dp(40), dp(40))
            lp.setMargins(dp(6), 0, 0, 0)
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    // ── Refresh ──
    private fun refresh() {
        val entries = synchronized(logs) {
            var filtered = logs.toList()
            // Source filter
            if (currentSource != "all") filtered = filtered.filter { it.engine == currentSource }
            // Level filter
            if (currentLevel != "all") filtered = filtered.filter {
                when (currentLevel) {
                    "error" -> it.level == LogEntry.LEVEL_ERROR
                    "warn" -> it.level == LogEntry.LEVEL_WARN
                    "info" -> it.level == LogEntry.LEVEL_INFO
                    else -> true
                }
            }
            // Search filter
            if (searchQuery.isNotEmpty()) {
                val q = searchQuery.lowercase()
                filtered = filtered.filter { it.message.lowercase().contains(q) }
            }
            filtered.takeLast(200)  // show last 200 entries max for performance
        }

        // Remove old cards (keep emptyLabel at index 0)
        while (logContainer.childCount > 1) logContainer.removeViewAt(1)

        if (entries.isEmpty()) {
            emptyLabel.visibility = View.VISIBLE
        } else {
            emptyLabel.visibility = View.GONE
            for (entry in entries) {
                logContainer.addView(buildLogCard(entry))
            }
        }
        scrollView.post { scrollView.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun buildLogCard(entry: LogEntry): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            val bg = GradientDrawable().apply {
                setColor(0xFF161B22.toInt())
                cornerRadius = dp(10).toFloat()
            }
            background = bg
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, dp(4), 0, dp(4))
            layoutParams = lp
        }

        // Left accent bar via a wrapper
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, dp(4), 0, dp(4))
            layoutParams = lp
        }

        // Accent bar
        val accentColor = when (entry.level) {
            LogEntry.LEVEL_ERROR -> 0xFFDA3633.toInt()
            LogEntry.LEVEL_WARN -> 0xFFD29922.toInt()
            else -> 0xFF238636.toInt()
        }
        val accent = View(this).apply {
            val bg = GradientDrawable().apply {
                setColor(accentColor)
                cornerRadius = dp(2).toFloat()
            }
            background = bg
            layoutParams = LinearLayout.LayoutParams(dp(4), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                setMargins(0, 0, dp(12), 0)
            }
        }
        wrapper.addView(accent)

        // Content column
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        // Message text
        content.addView(TextView(this).apply {
            text = entry.message
            setTextColor(0xFFE6EDF3.toInt())
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        })

        // Meta row: time + source tag
        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        metaRow.addView(TextView(this).apply {
            text = entry.time
            setTextColor(0xFF484F58.toInt())
            textSize = 11f
        })
        // Source badge
        val sourceLabel = when (entry.engine) {
            XRAY -> "V2Ray"
            OPENVPN -> "OpenVPN"
            PSIPHON -> "Psiphon"
            AETHER -> "Aether"
            FIREFOX -> "Firefox"
            APP -> LocaleHelper.loc("App", "برنامه")
            else -> entry.engine
        }
        val badgeBg = when (entry.engine) {
            XRAY -> 0xFF1F6FEB.toInt()
            OPENVPN -> 0xFF8B5CF6.toInt()
            PSIPHON -> 0xFFD29922.toInt()
            AETHER -> 0xFF238636.toInt()
            FIREFOX -> 0xFFE05D44.toInt()
            APP -> 0xFF484F58.toInt()
            else -> 0xFF484F58.toInt()
        }
        metaRow.addView(TextView(this).apply {
            text = sourceLabel
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 10f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            val bg = GradientDrawable().apply {
                setColor(badgeBg)
                cornerRadius = dp(6).toFloat()
            }
            background = bg
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(dp(10), 0, 0, 0)
            layoutParams = lp
        })
        // Level badge
        if (entry.level != LogEntry.LEVEL_INFO) {
            val lvlLabel = when (entry.level) {
                LogEntry.LEVEL_ERROR -> "ERROR"
                LogEntry.LEVEL_WARN -> "WARN"
                else -> ""
            }
            val lvlColor = when (entry.level) {
                LogEntry.LEVEL_ERROR -> 0xFFDA3633.toInt()
                LogEntry.LEVEL_WARN -> 0xFFD29922.toInt()
                else -> 0xFF484F58.toInt()
            }
            if (lvlLabel.isNotEmpty()) {
                metaRow.addView(TextView(this).apply {
                    text = lvlLabel
                    setTextColor(lvlColor)
                    textSize = 10f
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    val bg = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = dp(6).toFloat()
                        setStroke(1, lvlColor)
                    }
                    background = bg
                    val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    lp.setMargins(dp(6), 0, 0, 0)
                    layoutParams = lp
                })
            }
        }

        content.addView(metaRow)
        wrapper.addView(content)
        card.addView(wrapper)
        return card
    }

    private fun buildLogText(): String {
        val sb = StringBuilder()
        synchronized(logs) {
            var filtered = logs.toList()
            if (currentSource != "all") filtered = filtered.filter { it.engine == currentSource }
            if (currentLevel != "all") filtered = filtered.filter {
                when (currentLevel) {
                    "error" -> it.level == LogEntry.LEVEL_ERROR
                    "warn" -> it.level == LogEntry.LEVEL_WARN
                    else -> true
                }
            }
            filtered.forEach { sb.appendLine("[${it.time}] [${it.engine}] ${it.message}") }
        }
        return sb.toString()
    }

    private fun copyLog() {
        val text = buildLogText()
        if (text.isBlank()) { android.widget.Toast.makeText(this, LocaleHelper.loc("No logs", "لاگی نیست"), android.widget.Toast.LENGTH_SHORT).show(); return }
        val clip = android.content.ClipData.newPlainText("log", text)
        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(clip)
        android.widget.Toast.makeText(this, LocaleHelper.loc("Copied ✓", "کپی شد ✓"), android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun shareLog() {
        val text = buildLogText()
        if (text.isBlank()) { android.widget.Toast.makeText(this, LocaleHelper.loc("No logs", "لاگی نیست"), android.widget.Toast.LENGTH_SHORT).show(); return }
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_TEXT, text)
        }
        startActivity(android.content.Intent.createChooser(intent, LocaleHelper.loc("Share log", "اشتراک لاگ")))
    }

    private fun clearLog() {
        synchronized(logs) { logs.clear() }
        refresh()
        android.widget.Toast.makeText(this, LocaleHelper.loc("Cleared ✓", "پاک شد ✓"), android.widget.Toast.LENGTH_SHORT).show()
    }

    // ── Send feedback ──
    private fun sendFeedback() {
        val sb = StringBuilder()
        sb.appendLine("Tab: $currentSource | Level: $currentLevel")
        sb.appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        sb.appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        sb.appendLine("Android: ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
        try {
            val ver = packageManager.getPackageInfo(packageName, 0).versionName
            sb.appendLine("App: $ver")
        } catch (_: Exception) {}
        sb.appendLine("────────────────────────")
        synchronized(logs) {
            var filtered = logs.toList()
            if (currentSource != "all") filtered = filtered.filter { it.engine == currentSource }
            if (currentLevel != "all") filtered = filtered.filter {
                when (currentLevel) {
                    "error" -> it.level == LogEntry.LEVEL_ERROR
                    "warn" -> it.level == LogEntry.LEVEL_WARN
                    else -> true
                }
            }
            filtered.forEach { sb.appendLine("[${it.time}] [${it.engine}] ${it.message}") }
        }
        val intent = android.content.Intent(this, FeedbackActivity::class.java)
        intent.putExtra("log", sb.toString())
        intent.putExtra("log_tab", currentSource)
        startActivity(intent)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ── Log entry data class ──
    data class LogEntry(
        val engine: String,
        val message: String,
        val time: String,
        val level: Int
    ) {
        companion object {
            const val LEVEL_INFO = 0
            const val LEVEL_WARN = 1
            const val LEVEL_ERROR = 2
        }
    }

    companion object {
        /** Engine tags */
        const val XRAY = "xray"
        const val PSIPHON = "psiphon"
        const val AETHER = "aether"
        const val OPENVPN = "openvpn"
        const val FIREFOX = "firefox"
        const val APP = "app"

        /** Ring buffer */
        private val logs = mutableListOf<LogEntry>()
        private const val MAX_LINES = 1000

        private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        private fun detectLevel(msg: String): Int {
            val l = msg.lowercase()
            return when {
                l.contains("❌") || l.contains("error") || l.contains("failed") || l.contains("fatal") || l.contains("exception") -> LogEntry.LEVEL_ERROR
                l.contains("⚠") || l.contains("warn") || l.contains("timeout") || l.contains("retry") -> LogEntry.LEVEL_WARN
                else -> LogEntry.LEVEL_INFO
            }
        }

        @JvmStatic
        fun append(line: String) {
            val engine = when {
                line.startsWith("[AETHER]") || line.startsWith("❌ [AETHER]") -> AETHER
                line.startsWith("[PSIPHON]") || line.startsWith("❌ [PSIPHON]") || line.startsWith("[PSI]") -> PSIPHON
                line.startsWith("[XRAY]") || line.startsWith("❌ [XRAY]") -> XRAY
                line.startsWith("[OVPN]") || line.startsWith("❌ [OVPN]") -> OPENVPN
                else -> APP
            }
            appendTo(engine, line)
        }

        /** Action for cross-process log broadcast (Firefox runs in :firefox process). */
        const val ACTION_LOG = "com.iranunlocked.vpn.LOG_ENTRY"

        private var appContext: android.content.Context? = null

        /** Call from Application.onCreate or any activity to enable cross-process log receiving. */
        @JvmStatic
        fun initContext(ctx: android.content.Context) {
            appContext = ctx.applicationContext
        }

        private var logReceiver: android.content.BroadcastReceiver? = null

        /** Register receiver to get log lines from :firefox process. Call once from main process. */
        @JvmStatic
        fun registerCrossProcessLogs(ctx: android.content.Context) {
            initContext(ctx)
            if (logReceiver != null) return
            logReceiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
                    val eng = intent.getStringExtra("engine") ?: return
                    val msg = intent.getStringExtra("message") ?: return
                    val ts = intent.getStringExtra("time") ?: timeFormat.format(Date())
                    val level = intent.getIntExtra("level", LogEntry.LEVEL_INFO)
                    synchronized(logs) {
                        logs.add(LogEntry(eng, msg, ts, level))
                        while (logs.size > MAX_LINES) logs.removeAt(0)
                    }
                }
            }
            val filter = android.content.IntentFilter(ACTION_LOG)
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                ctx.applicationContext.registerReceiver(logReceiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
            } else {
                ctx.applicationContext.registerReceiver(logReceiver, filter)
            }
        }

        @JvmStatic
        fun appendTo(engine: String, line: String) {
            val ts = timeFormat.format(Date())
            val level = detectLevel(line)
            synchronized(logs) {
                logs.add(LogEntry(engine, line, ts, level))
                while (logs.size > MAX_LINES) logs.removeAt(0)
            }
            // Broadcast to main process if we're in :firefox process
            broadcastLog(engine, line, ts, level)
        }

        private fun broadcastLog(engine: String, msg: String, ts: String, level: Int) {
            val ctx = appContext ?: return
            try {
                val intent = android.content.Intent(ACTION_LOG).apply {
                    setPackage(ctx.packageName)
                    putExtra("engine", engine)
                    putExtra("message", msg)
                    putExtra("time", ts)
                    putExtra("level", level)
                }
                ctx.sendBroadcast(intent)
            } catch (_: Exception) {}
        }

        @JvmStatic
        fun appendError(line: String) {
            append("❌ $line")
        }

        @JvmStatic
        fun appendErrorTo(engine: String, line: String) {
            appendTo(engine, "❌ $line")
        }
    }
}

/** Simple flow/wrap layout – children wrap to next line when they exceed width */
class FlowLayout(context: Context) : ViewGroup(context) {
    private val hGap = (4 * context.resources.displayMetrics.density).toInt()
    private val vGap = (4 * context.resources.displayMetrics.density).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxWidth = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        var x = 0; var y = 0; var lineH = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            measureChild(child, widthMeasureSpec, heightMeasureSpec)
            val cw = child.measuredWidth; val ch = child.measuredHeight
            if (x + cw > maxWidth && x > 0) { x = 0; y += lineH + vGap; lineH = 0 }
            x += cw + hGap; lineH = maxOf(lineH, ch)
        }
        y += lineH
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            resolveSize(y + paddingTop + paddingBottom, heightMeasureSpec)
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxWidth = r - l - paddingLeft - paddingRight
        var x = 0; var y = 0; var lineH = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val cw = child.measuredWidth; val ch = child.measuredHeight
            if (x + cw > maxWidth && x > 0) { x = 0; y += lineH + vGap; lineH = 0 }
            child.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + cw, paddingTop + y + ch)
            x += cw + hGap; lineH = maxOf(lineH, ch)
        }
    }
}
