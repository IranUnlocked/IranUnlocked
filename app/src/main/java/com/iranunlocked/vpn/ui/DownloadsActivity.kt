package com.iranunlocked.vpn.ui

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.App
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store
import org.json.JSONArray

/**
 * User-facing downloads page.
 * Fetches the downloads/index.json from the Sub repo and shows available files.
 */
class DownloadsActivity : BaseActivity() {

    private data class DlItem(val fileName: String, val title: String, val description: String, val size: Long, val date: String)

    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        container.setPadding((12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt(), (20 * d).toInt())
        scroll.addView(container)
        setContentView(screen(R.string.downloads_title, scroll))
        loadIndex()
    }

    private fun loadIndex() {
        container.removeAllViews()
        val d = resources.displayMetrics.density
        val prog = ProgressBar(this)
        prog.setPadding(0, (40 * d).toInt(), 0, 0)
        container.addView(prog, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })

        Thread {
            try {
                val indexUrl = DOWNLOADS_INDEX_URL
                val body = fetchRaw(indexUrl)
                val arr = JSONArray(body)
                val items = mutableListOf<DlItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    items.add(DlItem(
                        o.getString("fileName"),
                        o.optString("title", o.getString("fileName")),
                        o.optString("description", ""),
                        o.optLong("size", 0),
                        o.optString("date", "")
                    ))
                }
                main.post { render(items) }
            } catch (e: Exception) {
                main.post { showError(e.message ?: "خطا") }
            }
        }.start()
    }

    private fun render(items: List<DlItem>) {
        container.removeAllViews()
        val d = resources.displayMetrics.density

        if (items.isEmpty()) {
            val tv = TextView(this)
            tv.text = getString(R.string.downloads_empty)
            tv.textSize = 14f; tv.typeface = Ui.regular(this)
            tv.setTextColor(getColor(R.color.text_secondary))
            tv.gravity = Gravity.CENTER
            tv.setPadding(0, (40 * d).toInt(), 0, 0)
            container.addView(tv)
            return
        }

        for (item in items) {
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.setBackgroundResource(R.drawable.bg_card)
            card.setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.setMargins((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
            card.layoutParams = lp

            val titleTv = TextView(this)
            titleTv.text = "📦 ${item.title}"
            titleTv.textSize = 15f; titleTv.typeface = Ui.bold(this)
            titleTv.setTextColor(getColor(R.color.text))
            card.addView(titleTv)

            val infoTv = TextView(this)
            val sizeStr = formatSize(item.size)
            infoTv.text = "${item.fileName}  •  $sizeStr  •  ${item.date}"
            infoTv.textSize = 12f; infoTv.typeface = Ui.regular(this)
            infoTv.setTextColor(getColor(R.color.text_secondary))
            card.addView(infoTv)

            if (item.description.isNotEmpty()) {
                val descTv = TextView(this)
                descTv.text = item.description
                descTv.textSize = 13f; descTv.typeface = Ui.regular(this)
                descTv.setTextColor(getColor(R.color.text))
                descTv.setPadding(0, (4 * d).toInt(), 0, 0)
                card.addView(descTv)
            }

            val dlBtn = TextView(this)
            dlBtn.text = "⬇️ ${getString(R.string.downloads_download)}"
            dlBtn.textSize = 14f; dlBtn.typeface = Ui.bold(this)
            dlBtn.setTextColor(getColor(R.color.accent))
            dlBtn.setPadding(0, (10 * d).toInt(), 0, 0)
            dlBtn.setOnClickListener { downloadFile(item) }
            card.addView(dlBtn)

            container.addView(card)
        }
    }

    private fun downloadFile(item: DlItem) {
        try {
            val url = DOWNLOADS_BASE_URL + java.net.URLEncoder.encode(item.fileName, "UTF-8").replace("+", "%20")
            val request = DownloadManager.Request(Uri.parse(url))
            request.setTitle(item.title)
            request.setDescription(item.fileName)
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, item.fileName)
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            toast("⬇️ دانلود شروع شد: ${item.title}")
        } catch (e: Exception) {
            toast("❌ ${e.message}")
        }
    }

    private fun showError(msg: String) {
        container.removeAllViews()
        val d = resources.displayMetrics.density
        val tv = TextView(this)
        tv.text = "❌ $msg"
        tv.textSize = 14f; tv.typeface = Ui.regular(this)
        tv.setTextColor(getColor(R.color.text_secondary))
        tv.gravity = Gravity.CENTER
        tv.setPadding(0, (40 * d).toInt(), 0, 0)
        container.addView(tv)
    }

    private fun fetchRaw(url: String): String {
        val urls = listOf(url, url.replace("raw.githubusercontent.com", "cdn.jsdelivr.net/gh/").replace("/refs/heads/main/", "@main/"))
        var last: Exception? = null
        for (u in urls) {
            try {
                val conn = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 15000; conn.readTimeout = 20000
                conn.setRequestProperty("User-Agent", "IranUnlocked")
                val code = conn.responseCode
                if (code != 200) { conn.disconnect(); throw Exception("HTTP $code"); }
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                return body
            } catch (e: Exception) { last = e }
        }
        throw last ?: Exception("fetch failed")
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1_048_576 -> "${bytes / 1_048_576} MB"
        bytes >= 1024 -> "${bytes / 1024} KB"
        bytes > 0 -> "$bytes B"
        else -> ""
    }

    companion object {
        private const val DOWNLOADS_INDEX_URL = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/downloads/index.json"
        private const val DOWNLOADS_BASE_URL = "https://raw.githubusercontent.com/IranUnlocked/Sub/refs/heads/main/downloads/"
    }
}
