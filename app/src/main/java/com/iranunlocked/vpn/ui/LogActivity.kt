package com.iranunlocked.vpn.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.*
import com.iranunlocked.vpn.R

/**
 * Simple in-app log viewer for debugging Psiphon and other engines.
 * Logs are stored in a static ring buffer.
 */
class LogActivity : BaseActivity() {

    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
            setBackgroundColor(0xFF111111.toInt())
        }

        // toolbar
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(0xFF1A1A1A.toInt())
        }
        val title = TextView(this).apply {
            text = getString(R.string.log_title)
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val copyBtn = TextView(this).apply {
            text = getString(R.string.log_copy)
            setTextColor(0xFFE0A23A.toInt())
            textSize = 14f
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { copyLogs() }
        }
        val clearBtn = TextView(this).apply {
            text = getString(R.string.log_clear)
            setTextColor(0xFFFF5555.toInt())
            textSize = 14f
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { clearLogs() }
        }
        toolbar.addView(title)
        toolbar.addView(copyBtn)
        toolbar.addView(clearBtn)
        root.addView(toolbar)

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
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val text = synchronized(logs) {
            if (logs.isEmpty()) getString(R.string.log_empty)
            else logs.joinToString("\n")
        }
        logView.text = text
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun copyLogs() {
        val text = synchronized(logs) { logs.joinToString("\n") }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("log", text))
        Toast.makeText(this, getString(R.string.copied), Toast.LENGTH_SHORT).show()
    }

    private fun clearLogs() {
        synchronized(logs) { logs.clear() }
        refresh()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private val logs = mutableListOf<String>()
        private const val MAX_LINES = 500

        @JvmStatic
        fun append(line: String) {
            synchronized(logs) {
                logs.add(line)
                while (logs.size > MAX_LINES) logs.removeAt(0)
            }
        }

        @JvmStatic
        fun appendError(line: String) {
            append("❌ $line")
        }
    }
}
