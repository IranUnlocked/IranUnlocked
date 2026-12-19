package com.iranunlocked.admin

import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui
import org.json.JSONArray
import org.json.JSONObject

/**
 * Admin: view and manage user feedback messages.
 * Uses Cloudflare Worker GET/DELETE /feedback endpoints.
 */
class FeedbackAdminActivity : BaseActivity() {

    private data class FeedbackMsg(val id: String, val message: String, val appVersion: String, val device: String, val date: String)

    private lateinit var container: LinearLayout
    private val workerUrl by lazy { AdminStore.workerUrl(this).trimEnd('/') }
    private val webhookSecret by lazy { AdminStore.webhookSecret(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (scroll, col) = AdminUi.scroll(this)
        container = col
        setContentView(screen(R.string.admin_feedback, scroll))
        load()
    }

    private fun load() {
        container.removeAllViews()
        val d = resources.displayMetrics.density
        val prog = ProgressBar(this)
        prog.setPadding(0, (40 * d).toInt(), 0, 0)
        container.addView(prog, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })

        Thread {
            try {
                val conn = java.net.URL("$workerUrl/feedback?key=$webhookSecret").openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 15000; conn.readTimeout = 15000
                conn.setRequestProperty("Accept", "application/json")
                val code = conn.responseCode
                if (code != 200) { conn.disconnect(); throw Exception("HTTP $code") }
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()

                val arr = JSONArray(body)
                val msgs = mutableListOf<FeedbackMsg>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    msgs.add(FeedbackMsg(
                        id = o.getString("id"),
                        message = o.getString("message"),
                        appVersion = o.optString("app_version", "?"),
                        device = o.optString("device", "?"),
                        date = o.optString("date", "")
                    ))
                }
                main.post { render(msgs) }
            } catch (e: Exception) {
                main.post {
                    container.removeAllViews()
                    val tv = TextView(this)
                    tv.text = "❌ ${e.message}"
                    tv.textSize = 14f; tv.typeface = Ui.regular(this)
                    tv.setTextColor(getColor(R.color.text_secondary))
                    tv.gravity = Gravity.CENTER
                    tv.setPadding(0, (40 * resources.displayMetrics.density).toInt(), 0, 0)
                    container.addView(tv)
                }
            }
        }.start()
    }

    private fun render(msgs: List<FeedbackMsg>) {
        container.removeAllViews()
        val d = resources.displayMetrics.density

        // refresh button
        container.addView(AdminUi.buttonText(this, "🔄 بارگذاری مجدد") { load() })

        if (msgs.isEmpty()) {
            val tv = TextView(this)
            tv.text = "بازخوردی وجود ندارد"
            tv.textSize = 14f; tv.typeface = Ui.regular(this)
            tv.setTextColor(getColor(R.color.text_secondary))
            tv.gravity = Gravity.CENTER
            tv.setPadding(0, (32 * d).toInt(), 0, 0)
            container.addView(tv)
            return
        }

        val countTv = TextView(this)
        countTv.text = "${msgs.size} پیام"
        countTv.textSize = 13f; countTv.typeface = Ui.regular(this)
        countTv.setTextColor(getColor(R.color.text_secondary))
        countTv.setPadding((8 * d).toInt(), (4 * d).toInt(), 0, (4 * d).toInt())
        container.addView(countTv)

        for (msg in msgs) {
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.setBackgroundResource(R.drawable.bg_card)
            card.setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.setMargins((2 * d).toInt(), (6 * d).toInt(), (2 * d).toInt(), (6 * d).toInt())
            card.layoutParams = lp

            // message text
            val msgTv = TextView(this)
            msgTv.text = msg.message
            msgTv.textSize = 14f; msgTv.typeface = Ui.regular(this)
            msgTv.setTextColor(getColor(R.color.text))
            card.addView(msgTv)

            // meta info
            val metaTv = TextView(this)
            metaTv.text = "📱 ${msg.device}  •  v${msg.appVersion}  •  ${msg.date}"
            metaTv.textSize = 11f; metaTv.typeface = Ui.regular(this)
            metaTv.setTextColor(getColor(R.color.text_secondary))
            metaTv.setPadding(0, (6 * d).toInt(), 0, 0)
            card.addView(metaTv)

            // delete button
            val delBtn = TextView(this)
            delBtn.text = "🗑 حذف"
            delBtn.textSize = 13f; delBtn.typeface = Ui.bold(this)
            delBtn.setTextColor(android.graphics.Color.parseColor("#E53935"))
            delBtn.setPadding(0, (8 * d).toInt(), 0, 0)
            delBtn.setOnClickListener { confirmDelete(msg) }
            card.addView(delBtn)

            container.addView(card)
        }
    }

    private fun confirmDelete(msg: FeedbackMsg) {
        AlertDialog.Builder(this)
            .setTitle("حذف پیام؟")
            .setMessage(msg.message.take(100))
            .setPositiveButton("🗑 حذف") { _, _ -> deleteFeedback(msg.id) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun deleteFeedback(id: String) {
        toast("در حال حذف...")
        Thread {
            try {
                val conn = java.net.URL("$workerUrl/feedback/$id?key=$webhookSecret").openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "DELETE"
                conn.connectTimeout = 15000; conn.readTimeout = 15000
                val code = conn.responseCode
                conn.disconnect()
                if (code !in 200..299) throw Exception("HTTP $code")
                main.post { toast("✅ حذف شد"); load() }
            } catch (e: Exception) {
                main.post { toast("❌ ${e.message}") }
            }
        }.start()
    }
}
