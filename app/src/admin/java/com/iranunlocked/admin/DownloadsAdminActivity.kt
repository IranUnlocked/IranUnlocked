package com.iranunlocked.admin

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui
import org.json.JSONArray
import org.json.JSONObject

/**
 * Admin: manage downloadable files for end users.
 * Files are stored in GitHub Sub repo under downloads/ with an index.json manifest.
 */
class DownloadsAdminActivity : BaseActivity() {

    private data class DlItem(val fileName: String, val title: String, val description: String, val size: Long, val date: String)

    private lateinit var container: LinearLayout
    private val items = mutableListOf<DlItem>()
    private val token by lazy { AdminStore.token(this) }
    private val REQ_FILE = 880

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (scroll, col) = AdminUi.scroll(this)
        container = col
        setContentView(screen(R.string.admin_downloads, scroll))
        loadIndex()
    }

    // ---- load index from GitHub
    private fun loadIndex() {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val git = AdminGit(token)
                val data = git.getFile(AdminConfig.SUB_REPO, AdminConfig.DOWNLOADS_INDEX)
                if (data != null) {
                    val arr = JSONArray(data.text)
                    items.clear()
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
                }
                main.post { render() }
            } catch (e: Exception) {
                main.post { toast("❌ ${e.message}"); render() }
            }
        }.start()
    }

    private fun render() {
        container.removeAllViews()
        val d = resources.displayMetrics.density

        // add button
        container.addView(AdminUi.buttonText(this, "➕ افزودن فایل") { pickFile() })

        if (items.isEmpty()) {
            val tv = TextView(this)
            tv.text = "فایلی وجود ندارد"
            tv.textSize = 14f; tv.typeface = Ui.regular(this)
            tv.setTextColor(getColor(R.color.text_secondary))
            tv.gravity = Gravity.CENTER
            tv.setPadding(0, (32 * d).toInt(), 0, 0)
            container.addView(tv)
            return
        }

        for ((idx, item) in items.withIndex()) {
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.setBackgroundResource(R.drawable.bg_card)
            card.setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.setMargins((2 * d).toInt(), (6 * d).toInt(), (2 * d).toInt(), (6 * d).toInt())
            card.layoutParams = lp

            val titleTv = TextView(this)
            titleTv.text = "📦 ${item.title}"
            titleTv.textSize = 15f; titleTv.typeface = Ui.bold(this)
            titleTv.setTextColor(getColor(R.color.text))
            card.addView(titleTv)

            val infoTv = TextView(this)
            val sizeStr = if (item.size > 0) formatSize(item.size) else "?"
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

            // buttons row
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, (8 * d).toInt(), 0, 0)

            val editBtn = TextView(this)
            editBtn.text = "✏️ ویرایش"; editBtn.textSize = 13f; editBtn.typeface = Ui.bold(this)
            editBtn.setTextColor(getColor(R.color.accent))
            editBtn.setPadding((8 * d).toInt(), (6 * d).toInt(), (16 * d).toInt(), (6 * d).toInt())
            editBtn.setOnClickListener { editItem(idx) }
            row.addView(editBtn)

            val delBtn = TextView(this)
            delBtn.text = "🗑 حذف"; delBtn.textSize = 13f; delBtn.typeface = Ui.bold(this)
            delBtn.setTextColor(android.graphics.Color.parseColor("#E53935"))
            delBtn.setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
            delBtn.setOnClickListener { confirmDelete(idx) }
            row.addView(delBtn)

            card.addView(row)
            container.addView(card)
        }
    }

    // ---- pick file from device
    private fun pickFile() {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(android.content.Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        startActivityForResult(intent, REQ_FILE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILE && resultCode == RESULT_OK && data?.data != null) {
            uploadFile(data.data!!)
        }
    }

    private fun uploadFile(uri: Uri) {
        val cursor = contentResolver.query(uri, null, null, null, null)
        var displayName = "file"
        var fileSize = 0L
        cursor?.use {
            if (it.moveToFirst()) {
                val nameIdx = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) displayName = it.getString(nameIdx)
                val sizeIdx = it.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (sizeIdx >= 0) fileSize = it.getLong(sizeIdx)
            }
        }

        // ask for title and description
        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        val nameTv = TextView(this)
        nameTv.text = "فایل: $displayName (${formatSize(fileSize)})"
        nameTv.textSize = 13f; nameTv.typeface = Ui.regular(this)
        nameTv.setTextColor(getColor(R.color.text))
        col.addView(nameTv)

        val titleInput = EditText(this).apply {
            hint = "عنوان"; textSize = 14f; typeface = Ui.regular(this@DownloadsAdminActivity)
            setText(displayName.substringBeforeLast('.'))
        }
        col.addView(titleInput)

        val descInput = EditText(this).apply {
            hint = "توضیحات (اختیاری)"; textSize = 14f; typeface = Ui.regular(this@DownloadsAdminActivity)
            minLines = 2
        }
        col.addView(descInput)

        AlertDialog.Builder(this)
            .setTitle("آپلود فایل")
            .setView(col)
            .setPositiveButton("☁️ آپلود") { _, _ ->
                val title = titleInput.text.toString().trim().ifEmpty { displayName }
                val desc = descInput.text.toString().trim()
                doUpload(uri, displayName, title, desc, fileSize)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun doUpload(uri: Uri, fileName: String, title: String, description: String, size: Long) {
        toast("در حال آپلود...")
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw Exception("خواندن فایل ناموفق")
                val git = AdminGit(token)
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)

                // upload file (use putFileRaw for binary)
                val path = AdminConfig.DOWNLOADS_DIR + fileName
                val existing = try { git.getFile(AdminConfig.SUB_REPO, path)?.sha } catch (_: Exception) { null }
                val body = JSONObject()
                    .put("message", "admin: upload $fileName")
                    .put("content", b64)
                    .put("branch", AdminConfig.BRANCH)
                if (existing != null) body.put("sha", existing)
                val url = "https://api.github.com/repos/${AdminConfig.SUB_REPO}/contents/" +
                    path.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "PUT"
                conn.connectTimeout = 30000; conn.readTimeout = 60000
                conn.setRequestProperty("Authorization", "Bearer $token")
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                conn.disconnect()
                if (code !in 200..299) throw Exception("HTTP $code")

                // update index
                val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                val newItem = DlItem(fileName, title, description, size, today)
                items.removeAll { it.fileName == fileName } // replace if exists
                items.add(0, newItem)
                saveIndex(git)

                main.post { toast("✅ آپلود شد"); render() }
            } catch (e: Exception) {
                main.post { toast("❌ ${e.message}") }
            }
        }.start()
    }

    // ---- edit item metadata
    private fun editItem(idx: Int) {
        val item = items[idx]
        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        val titleInput = EditText(this).apply {
            hint = "عنوان"; textSize = 14f; typeface = Ui.regular(this@DownloadsAdminActivity)
            setText(item.title)
        }
        col.addView(titleInput)

        val descInput = EditText(this).apply {
            hint = "توضیحات"; textSize = 14f; typeface = Ui.regular(this@DownloadsAdminActivity)
            setText(item.description); minLines = 2
        }
        col.addView(descInput)

        AlertDialog.Builder(this)
            .setTitle("ویرایش: ${item.fileName}")
            .setView(col)
            .setPositiveButton("💾 ذخیره") { _, _ ->
                val title = titleInput.text.toString().trim().ifEmpty { item.fileName }
                val desc = descInput.text.toString().trim()
                items[idx] = item.copy(title = title, description = desc)
                toast("در حال ذخیره...")
                Thread {
                    try {
                        saveIndex(AdminGit(token))
                        main.post { toast("✅ ذخیره شد"); render() }
                    } catch (e: Exception) {
                        main.post { toast("❌ ${e.message}") }
                    }
                }.start()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---- delete item
    private fun confirmDelete(idx: Int) {
        val item = items[idx]
        AlertDialog.Builder(this)
            .setTitle("حذف ${item.title}؟")
            .setMessage("فایل از GitHub و لیست دانلودها حذف می‌شود.")
            .setPositiveButton("🗑 حذف") { _, _ -> deleteItem(idx) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun deleteItem(idx: Int) {
        val item = items[idx]
        toast("در حال حذف...")
        Thread {
            try {
                val git = AdminGit(token)
                val path = AdminConfig.DOWNLOADS_DIR + item.fileName
                val sha = git.getFile(AdminConfig.SUB_REPO, path)?.sha
                if (sha != null) git.deleteFile(AdminConfig.SUB_REPO, path, sha, "admin: remove ${item.fileName}")
                items.removeAt(idx)
                saveIndex(git)
                main.post { toast("✅ حذف شد"); render() }
            } catch (e: Exception) {
                main.post { toast("❌ ${e.message}") }
            }
        }.start()
    }

    // ---- save index.json to GitHub
    private fun saveIndex(git: AdminGit) {
        val arr = JSONArray()
        for (item in items) {
            arr.put(JSONObject().apply {
                put("fileName", item.fileName)
                put("title", item.title)
                put("description", item.description)
                put("size", item.size)
                put("date", item.date)
            })
        }
        val sha = try { git.getFile(AdminConfig.SUB_REPO, AdminConfig.DOWNLOADS_INDEX)?.sha } catch (_: Exception) { null }
        git.putFile(AdminConfig.SUB_REPO, AdminConfig.DOWNLOADS_INDEX, arr.toString(2), sha, "admin: update downloads index")
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1_048_576 -> "${bytes / 1_048_576} MB"
        bytes >= 1024 -> "${bytes / 1024} KB"
        else -> "$bytes B"
    }
}
