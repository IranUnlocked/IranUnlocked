package com.iranunlocked.vpn.ui

import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.App
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store
import org.json.JSONObject

/**
 * User sends feedback / message to admin.
 * Uses Cloudflare Worker POST /feedback endpoint.
 */
class FeedbackActivity : BaseActivity() {

    private lateinit var messageInput: EditText
    private lateinit var sendBtn: TextView
    private lateinit var statusTv: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (20 * d).toInt())
        scroll.addView(col)

        // header
        val header = TextView(this)
        header.text = getString(R.string.feedback_hint)
        header.textSize = 14f; header.typeface = Ui.regular(this)
        header.setTextColor(getColor(R.color.text_secondary))
        header.setPadding(0, 0, 0, (12 * d).toInt())
        col.addView(header)

        // message input
        messageInput = EditText(this)
        messageInput.hint = getString(R.string.feedback_placeholder)
        messageInput.textSize = 14f; messageInput.typeface = Ui.regular(this)
        messageInput.minLines = 5
        messageInput.setBackgroundResource(R.drawable.bg_card)
        messageInput.setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
        col.addView(messageInput)

        // send button
        sendBtn = TextView(this)
        sendBtn.text = "📩 ${getString(R.string.feedback_send)}"
        sendBtn.textSize = 15f; sendBtn.typeface = Ui.bold(this)
        sendBtn.setTextColor(android.graphics.Color.WHITE)
        sendBtn.setBackgroundResource(R.drawable.bg_accent_button)
        sendBtn.gravity = Gravity.CENTER
        sendBtn.setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
        val sendLp = LinearLayout.LayoutParams(-1, -2)
        sendLp.setMargins(0, (16 * d).toInt(), 0, 0)
        sendBtn.layoutParams = sendLp
        sendBtn.setOnClickListener { send() }
        col.addView(sendBtn)

        // status
        statusTv = TextView(this)
        statusTv.textSize = 13f; statusTv.typeface = Ui.regular(this)
        statusTv.setTextColor(getColor(R.color.text_secondary))
        statusTv.gravity = Gravity.CENTER
        statusTv.setPadding(0, (12 * d).toInt(), 0, 0)
        col.addView(statusTv)

        setContentView(screen(R.string.feedback_title, scroll))

        // pre-fill with log if opened from LogActivity
        intent.getStringExtra("log")?.let { log ->
            val tab = intent.getStringExtra("log_tab") ?: "all"
            messageInput.setText(LocaleHelper.loc("📋 Log attached ($tab):\n\n$log", "📋 لاگ ضمیمه شده ($tab):\n\n$log"))
            messageInput.setSelection(0)
        }
    }

    private fun send() {
        val msg = messageInput.text.toString().trim()
        if (msg.isEmpty()) {
            toast(getString(R.string.feedback_empty))
            return
        }
        sendBtn.isEnabled = false
        statusTv.text = getString(R.string.admin_working)

        Thread {
            try {
                // get worker URL
                val workerUrl = fetchWorkerUrl()

                // build payload
                val body = JSONObject()
                body.put("message", msg)
                body.put("app_version", com.iranunlocked.vpn.BuildConfig.VERSION_NAME)
                body.put("android", android.os.Build.VERSION.SDK_INT)
                body.put("device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")

                val conn = java.net.URL("$workerUrl/feedback").openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 15000; conn.readTimeout = 15000
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                conn.disconnect()

                if (code in 200..299) {
                    main.post {
                        statusTv.text = "✅ ${getString(R.string.feedback_sent)}"
                        messageInput.text.clear()
                        sendBtn.isEnabled = true
                    }
                } else {
                    throw Exception("HTTP $code")
                }
            } catch (e: Exception) {
                main.post {
                    statusTv.text = "❌ ${e.message}"
                    sendBtn.isEnabled = true
                }
            }
        }.start()
    }

    private fun fetchWorkerUrl(): String {
        // try cached
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val cached = prefs.getString("worker_url", null)
        if (!cached.isNullOrBlank()) return cached.trimEnd('/')

        // fetch from Sub repo
        val urls = listOf(
            App.WORKER_URL_FILE,
            App.WORKER_URL_FILE.replace("raw.githubusercontent.com", "cdn.jsdelivr.net/gh/").replace("/refs/heads/main/", "@main/")
        )
        for (url in urls) {
            try {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 10000; conn.readTimeout = 10000
                if (conn.responseCode == 200) {
                    val txt = conn.inputStream.bufferedReader().readText().trim()
                    conn.disconnect()
                    if (txt.startsWith("http")) {
                        prefs.edit().putString("worker_url", txt).apply()
                        return txt.trimEnd('/')
                    }
                }
                conn.disconnect()
            } catch (_: Exception) { }
        }
        throw Exception("Worker URL not available")
    }
}
