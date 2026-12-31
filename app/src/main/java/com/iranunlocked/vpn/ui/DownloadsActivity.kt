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

    private data class DlItem(val fileName: String, val title: String, val description: String,
                              val size: Long, val date: String, val folder: String = "")

    private lateinit var container: LinearLayout
    private var allItems = listOf<DlItem>()
    private var currentFolder = ""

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
                val body = fetchRaw(DOWNLOADS_INDEX_URL)
                val arr = JSONArray(body)
                val items = mutableListOf<DlItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    items.add(DlItem(
                        o.getString("fileName"),
                        o.optString("title", o.getString("fileName")),
                        o.optString("description", ""),
                        o.optLong("size", 0),
                        o.optString("date", ""),
                        o.optString("folder", "")
                    ))
                }
                allItems = items
                main.post { render() }
            } catch (e: Exception) {
                main.post { showError(e.message ?: LocaleHelper.loc("Error", "خطا")) }
            }
        }.start()
    }

    private fun render() {
        container.removeAllViews()
        val d = resources.displayMetrics.density

        if (allItems.isEmpty()) {
            val tv = TextView(this).apply {
                text = getString(R.string.downloads_empty)
                textSize = 14f; typeface = Ui.regular(this@DownloadsActivity)
                setTextColor(getColor(R.color.text_secondary))
                gravity = Gravity.CENTER
                setPadding(0, (40 * d).toInt(), 0, 0)
            }
            container.addView(tv)
            return
        }

        // breadcrumb
        if (currentFolder.isNotEmpty()) {
            val breadcrumb = TextView(this).apply {
                text = LocaleHelper.loc("🔙 Back  ‹  📁 $currentFolder", "🔙 بازگشت  ‹  📁 $currentFolder")
                textSize = 14f; typeface = Ui.bold(this@DownloadsActivity)
                setTextColor(getColor(R.color.accent))
                setPadding((8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
                setOnClickListener { currentFolder = ""; render() }
            }
            container.addView(breadcrumb)
        }

        // show folders at root
        if (currentFolder.isEmpty()) {
            val folders = allItems.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted()
            for (folder in folders) {
                val folderCard = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_card)
                    setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                        setMargins((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
                    }
                    setOnClickListener { currentFolder = folder; render() }
                }

                val icon = TextView(this).apply {
                    text = "📁"; textSize = 22f
                    setPadding(0, 0, (12 * d).toInt(), 0)
                }
                folderCard.addView(icon)

                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                }

                val name = TextView(this).apply {
                    text = folder
                    textSize = 15f; typeface = Ui.bold(this@DownloadsActivity)
                    setTextColor(getColor(R.color.text))
                }
                info.addView(name)

                val count = allItems.count { it.folder == folder }
                val countTv = TextView(this).apply {
                    text = LocaleHelper.loc("$count files", "$count فایل")
                    textSize = 12f; typeface = Ui.regular(this@DownloadsActivity)
                    setTextColor(getColor(R.color.text_secondary))
                }
                info.addView(countTv)
                folderCard.addView(info)

                val arrow = TextView(this).apply {
                    text = "›"; textSize = 20f
                    setTextColor(getColor(R.color.text_secondary))
                }
                folderCard.addView(arrow)

                container.addView(folderCard)
            }
        }

        // show items for current view
        val visibleItems = allItems.filter { it.folder == currentFolder }

        for (item in visibleItems) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    setMargins((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
                }
            }

            val titleTv = TextView(this).apply {
                text = "📄 ${item.title}"
                textSize = 15f; typeface = Ui.bold(this@DownloadsActivity)
                setTextColor(getColor(R.color.text))
            }
            card.addView(titleTv)

            val sizeStr = formatSize(item.size)
            val infoTv = TextView(this).apply {
                text = "${item.fileName}  •  $sizeStr  •  ${item.date}"
                textSize = 12f; typeface = Ui.regular(this@DownloadsActivity)
                setTextColor(getColor(R.color.text_secondary))
            }
            card.addView(infoTv)

            if (item.description.isNotEmpty()) {
                val descTv = TextView(this).apply {
                    text = item.description
                    textSize = 13f; typeface = Ui.regular(this@DownloadsActivity)
                    setTextColor(getColor(R.color.text))
                    setPadding(0, (4 * d).toInt(), 0, 0)
                }
                card.addView(descTv)
            }

            val dlBtn = TextView(this).apply {
                text = "⬇️ ${getString(R.string.downloads_download)}"
                textSize = 14f; typeface = Ui.bold(this@DownloadsActivity)
                setTextColor(getColor(R.color.accent))
                setPadding(0, (10 * d).toInt(), 0, 0)
                setOnClickListener {
                    text = LocaleHelper.loc("⏳ Downloading...", "⏳ در حال دانلود...")
                    setTextColor(getColor(R.color.text_secondary))
                    isEnabled = false
                    downloadFile(item)
                    postDelayed({
                        text = LocaleHelper.loc("✅ Downloaded — Downloads folder", "✅ دانلود شد — پوشه Downloads")
                        setTextColor(getColor(R.color.good))
                    }, 2000)
                }
            }
            card.addView(dlBtn)

            container.addView(card)
        }

        if (visibleItems.isEmpty() && currentFolder.isNotEmpty()) {
            val tv = TextView(this).apply {
                text = LocaleHelper.loc("This folder is empty", "این فولدر خالی است")
                textSize = 14f; typeface = Ui.regular(this@DownloadsActivity)
                setTextColor(getColor(R.color.text_secondary))
                gravity = Gravity.CENTER
                setPadding(0, (32 * d).toInt(), 0, 0)
            }
            container.addView(tv)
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
            toast(LocaleHelper.loc("⬇️ Download started\n📂 Downloads/${item.fileName}", "⬇️ دانلود شروع شد\n📂 پوشه Downloads/${item.fileName}"))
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
