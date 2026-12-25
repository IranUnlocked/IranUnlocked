package com.iranunlocked.vpn.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.*
import com.iranunlocked.vpn.R
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.*

/**
 * In-app log viewer with per-engine tabs.
 * Logs are stored in a static ring buffer per engine AND persisted to files.
 */
class LogActivity : BaseActivity() {

    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var tabRow: LinearLayout
    private var currentTab = "all"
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
            setBackgroundColor(0xFF111111.toInt())
        }

        // toolbar
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(0xFF1A1A1A.toInt())
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        toolbar.addView(TextView(this).apply {
            text = getString(R.string.log_title)
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        toolbar.addView(TextView(this).apply {
            text = "💾"
            textSize = 16f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { exportLogs() }
        })
        toolbar.addView(TextView(this).apply {
            text = getString(R.string.log_copy)
            setTextColor(0xFFE0A23A.toInt())
            textSize = 14f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { copyLogs() }
        })
        toolbar.addView(TextView(this).apply {
            text = getString(R.string.log_clear)
            setTextColor(0xFFFF5555.toInt())
            textSize = 14f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { clearLogs() }
        })
        toolbar.addView(TextView(this).apply {
            text = "📨"
            textSize = 16f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { sendFeedback() }
        })
        root.addView(toolbar)

        // tab row
        tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(0xFF1A1A2E.toInt())
        }
        root.addView(tabRow)
        buildTabs()

        // log content
        scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        logView = TextView(this).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(0xFF00FF88.toInt())
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        scroll.addView(logView)
        root.addView(scroll)

        setContentView(root)

        // Check intent for engine filter
        intent?.getStringExtra("engine")?.let { currentTab = it; buildTabs() }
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

    private fun buildTabs() {
        tabRow.removeAllViews()
        val tabs = listOf(
            "all" to "همه",
            XRAY to "V2Ray",
            OPENVPN to "OpenVPN",
            PSIPHON to "Psiphon",
            AETHER to "Aether",
            APP to "برنامه"
        )
        for ((key, label) in tabs) {
            val selected = currentTab == key
            tabRow.addView(TextView(this).apply {
                text = label
                textSize = 12f
                setTypeface(typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setTextColor(if (selected) 0xFFFFFFFF.toInt() else 0xFF888888.toInt())
                gravity = android.view.Gravity.CENTER
                setPadding(dp(12), dp(8), dp(12), dp(8))
                if (selected) {
                    val bg = android.graphics.drawable.GradientDrawable()
                    bg.setColor(0xFF6C3AED.toInt())
                    bg.cornerRadius = dp(14).toFloat()
                    background = bg
                }
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                layoutParams = lp
                setOnClickListener {
                    currentTab = key
                    buildTabs()
                    refresh()
                }
            })
        }
    }

    private fun refresh() {
        val text = synchronized(logs) {
            val filtered = if (currentTab == "all") logs.toList()
                else logs.filter { it.first == currentTab }
            if (filtered.isEmpty()) getString(R.string.log_empty)
            else filtered.joinToString("\n") { it.second }
        }
        logView.text = text
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun copyLogs() {
        val text = synchronized(logs) {
            val filtered = if (currentTab == "all") logs.toList()
                else logs.filter { it.first == currentTab }
            filtered.joinToString("\n") { it.second }
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("log", text))
        Toast.makeText(this, getString(R.string.copied), Toast.LENGTH_SHORT).show()
    }

    private fun clearLogs() {
        synchronized(logs) {
            if (currentTab == "all") logs.clear()
            else logs.removeAll { it.first == currentTab }
        }
        refresh()
    }

    private fun exportLogs() {
        try {
            val dir = File(getExternalFilesDir(null), "logs")
            dir.mkdirs()
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val name = if (currentTab == "all") "all" else currentTab
            val file = File(dir, "log_${name}_$ts.txt")
            FileWriter(file).use { w ->
                synchronized(logs) {
                    val filtered = if (currentTab == "all") logs.toList()
                        else logs.filter { it.first == currentTab }
                    filtered.forEach { w.appendLine(it.second) }
                }
            }
            Toast.makeText(this, "ذخیره شد: ${file.name}", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "خطا: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendFeedback() {
        val sb = StringBuilder()
        sb.appendLine("── IranUnlocked Log Feedback ──")
        sb.appendLine("Tab: $currentTab")
        sb.appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        sb.appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        sb.appendLine("Android: ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
        try {
            val ver = packageManager.getPackageInfo(packageName, 0).versionName
            sb.appendLine("App: $ver")
        } catch (_: Exception) {}
        sb.appendLine("────────────────────────")
        synchronized(logs) {
            val filtered = if (currentTab == "all") logs.toList()
                else logs.filter { it.first == currentTab }
            filtered.forEach { sb.appendLine(it.second) }
        }
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, "IranUnlocked - بازخورد لاگ ($currentTab)")
            putExtra(android.content.Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(android.content.Intent.createChooser(intent, "ارسال بازخورد"))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        /** Engine tags */
        const val XRAY = "xray"
        const val PSIPHON = "psiphon"
        const val AETHER = "aether"
        const val OPENVPN = "openvpn"
        const val APP = "app"

        /** Ring buffer: pairs of (engine, message) */
        private val logs = mutableListOf<Pair<String, String>>()
        private const val MAX_LINES = 1000

        private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

        @JvmStatic
        fun append(line: String) {
            // Legacy: auto-detect engine from tag prefix
            val engine = when {
                line.startsWith("[AETHER]") || line.startsWith("❌ [AETHER]") -> AETHER
                line.startsWith("[PSIPHON]") || line.startsWith("❌ [PSIPHON]") || line.startsWith("[PSI]") -> PSIPHON
                line.startsWith("[XRAY]") || line.startsWith("❌ [XRAY]") -> XRAY
                line.startsWith("[OVPN]") || line.startsWith("❌ [OVPN]") -> OPENVPN
                else -> APP
            }
            appendTo(engine, line)
        }

        @JvmStatic
        fun appendTo(engine: String, line: String) {
            val ts = timeFormat.format(Date())
            synchronized(logs) {
                logs.add(engine to "[$ts] $line")
                while (logs.size > MAX_LINES) logs.removeAt(0)
            }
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
