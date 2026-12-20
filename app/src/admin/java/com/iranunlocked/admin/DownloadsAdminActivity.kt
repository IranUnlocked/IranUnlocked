package com.iranunlocked.admin

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui
import org.json.JSONArray
import org.json.JSONObject

/**
 * Admin: manage downloadable files for end users.
 * Files are stored in GitHub Sub repo under downloads/ with an index.json manifest.
 * Supports folders: each item has an optional "folder" field.
 */
class DownloadsAdminActivity : BaseActivity() {

    private data class DlItem(val fileName: String, val title: String, val description: String,
                              val size: Long, val date: String, val folder: String = "")

    private lateinit var container: LinearLayout
    private val items = mutableListOf<DlItem>()
    private val folders = mutableListOf<String>()
    private var currentFolder = "" // empty = root
    private val token by lazy { AdminStore.token(this) }
    private val REQ_FILE = 880
    private val REQ_FOLDER = 881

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
                            o.optString("date", ""),
                            o.optString("folder", "")
                        ))
                    }
                    // collect unique folders
                    folders.clear()
                    folders.addAll(items.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted())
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

        // action buttons row
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.setMargins(0, (8 * d).toInt(), 0, (4 * d).toInt())
            layoutParams = lp
        }

        val addFileBtn = TextView(this).apply {
            text = "➕ افزودن فایل"; textSize = 14f; typeface = Ui.bold(this@DownloadsAdminActivity)
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(getColor(R.color.primary))
            setPadding((12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 0, (4 * d).toInt(), 0) }
            setOnClickListener { pickFile() }
        }
        actionsRow.addView(addFileBtn)

        val pickFolderBtn = TextView(this).apply {
            text = "📂 انتخاب فولدر"; textSize = 14f; typeface = Ui.bold(this@DownloadsAdminActivity)
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(getColor(R.color.primary))
            setPadding((12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins((4 * d).toInt(), 0, (4 * d).toInt(), 0) }
            setOnClickListener { pickFolder() }
        }
        actionsRow.addView(pickFolderBtn)

        val addFolderBtn = TextView(this).apply {
            text = "📁 ساخت فولدر"; textSize = 14f; typeface = Ui.bold(this@DownloadsAdminActivity)
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(getColor(R.color.accent))
            setPadding((12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins((4 * d).toInt(), 0, 0, 0) }
            setOnClickListener { createFolder() }
        }
        actionsRow.addView(addFolderBtn)
        container.addView(actionsRow)

        // breadcrumb / current folder indicator
        if (currentFolder.isNotEmpty()) {
            val breadcrumb = TextView(this).apply {
                text = "🔙 بازگشت  ‹  📁 $currentFolder"
                textSize = 14f; typeface = Ui.bold(this@DownloadsAdminActivity)
                setTextColor(getColor(R.color.accent))
                setPadding((12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
                setOnClickListener { currentFolder = ""; render() }
            }
            container.addView(breadcrumb)
        }

        // show folders at root level
        if (currentFolder.isEmpty() && folders.isNotEmpty()) {
            for (folder in folders) {
                val folderCard = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_card)
                    setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                        setMargins((2 * d).toInt(), (6 * d).toInt(), (2 * d).toInt(), (6 * d).toInt())
                    }
                }

                val folderIcon = TextView(this).apply {
                    text = "📁"
                    textSize = 24f
                    setPadding(0, 0, (12 * d).toInt(), 0)
                }
                folderCard.addView(folderIcon)

                val folderInfo = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                }

                val folderName = TextView(this).apply {
                    text = folder
                    textSize = 15f; typeface = Ui.bold(this@DownloadsAdminActivity)
                    setTextColor(getColor(R.color.text))
                }
                folderInfo.addView(folderName)

                val count = items.count { it.folder == folder }
                val countTv = TextView(this).apply {
                    text = "$count فایل"
                    textSize = 12f; typeface = Ui.regular(this@DownloadsAdminActivity)
                    setTextColor(getColor(R.color.text_secondary))
                }
                folderInfo.addView(countTv)
                folderCard.addView(folderInfo)

                // delete folder button
                val delFolderBtn = TextView(this).apply {
                    text = "🗑"; textSize = 18f
                    setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt())
                    setOnClickListener { confirmDeleteFolder(folder) }
                }
                folderCard.addView(delFolderBtn)

                folderCard.setOnClickListener { currentFolder = folder; render() }
                container.addView(folderCard)
            }
        }

        // filter items for current view
        val visibleItems = items.filter { it.folder == currentFolder }

        if (visibleItems.isEmpty()) {
            val tv = TextView(this).apply {
                text = if (currentFolder.isEmpty()) "فایلی وجود ندارد" else "این فولدر خالی است"
                textSize = 14f; typeface = Ui.regular(this@DownloadsAdminActivity)
                setTextColor(getColor(R.color.text_secondary))
                gravity = Gravity.CENTER
                setPadding(0, (32 * d).toInt(), 0, 0)
            }
            container.addView(tv)
            return
        }

        for (item in visibleItems) {
            val idx = items.indexOf(item)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    setMargins((2 * d).toInt(), (6 * d).toInt(), (2 * d).toInt(), (6 * d).toInt())
                }
            }

            val titleTv = TextView(this).apply {
                text = "📄 ${item.title}"
                textSize = 15f; typeface = Ui.bold(this@DownloadsAdminActivity)
                setTextColor(getColor(R.color.text))
            }
            card.addView(titleTv)

            val sizeStr = if (item.size > 0) formatSize(item.size) else "?"
            val infoTv = TextView(this).apply {
                text = "${item.fileName}  •  $sizeStr  •  ${item.date}"
                textSize = 12f; typeface = Ui.regular(this@DownloadsAdminActivity)
                setTextColor(getColor(R.color.text_secondary))
            }
            card.addView(infoTv)

            if (item.description.isNotEmpty()) {
                val descTv = TextView(this).apply {
                    text = item.description
                    textSize = 13f; typeface = Ui.regular(this@DownloadsAdminActivity)
                    setTextColor(getColor(R.color.text))
                    setPadding(0, (4 * d).toInt(), 0, 0)
                }
                card.addView(descTv)
            }

            // buttons row
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (8 * d).toInt(), 0, 0)
            }

            val editBtn = TextView(this).apply {
                text = "✏️ ویرایش"; textSize = 13f; typeface = Ui.bold(this@DownloadsAdminActivity)
                setTextColor(getColor(R.color.accent))
                setPadding((8 * d).toInt(), (6 * d).toInt(), (16 * d).toInt(), (6 * d).toInt())
                setOnClickListener { editItem(idx) }
            }
            row.addView(editBtn)

            val moveBtn = TextView(this).apply {
                text = "📁 انتقال"; textSize = 13f; typeface = Ui.bold(this@DownloadsAdminActivity)
                setTextColor(getColor(R.color.primary))
                setPadding((8 * d).toInt(), (6 * d).toInt(), (16 * d).toInt(), (6 * d).toInt())
                setOnClickListener { moveItem(idx) }
            }
            row.addView(moveBtn)

            val delBtn = TextView(this).apply {
                text = "🗑 حذف"; textSize = 13f; typeface = Ui.bold(this@DownloadsAdminActivity)
                setTextColor(android.graphics.Color.parseColor("#E53935"))
                setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
                setOnClickListener { confirmDelete(idx) }
            }
            row.addView(delBtn)

            card.addView(row)
            container.addView(card)
        }
    }

    // ---- create folder
    private fun createFolder() {
        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        val nameInput = EditText(this).apply {
            hint = "نام فولدر"; textSize = 14f; typeface = Ui.regular(this@DownloadsAdminActivity)
        }
        col.addView(nameInput)

        AlertDialog.Builder(this)
            .setTitle("📁 ساخت فولدر")
            .setView(col)
            .setPositiveButton("ساخت") { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isNotEmpty() && name !in folders) {
                    folders.add(name)
                    folders.sort()
                    render()
                } else if (name in folders) {
                    toast("این فولدر وجود دارد")
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---- move item to folder
    private fun moveItem(idx: Int) {
        val item = items[idx]
        val options = mutableListOf("📂 بدون فولدر (ریشه)")
        for (f in folders) options.add("📁 $f")

        AlertDialog.Builder(this)
            .setTitle("انتقال: ${item.title}")
            .setItems(options.toTypedArray()) { _, which ->
                val newFolder = if (which == 0) "" else folders[which - 1]
                items[idx] = item.copy(folder = newFolder)
                toast("در حال ذخیره...")
                Thread {
                    try {
                        saveIndex(AdminGit(token))
                        main.post { toast("✅ منتقل شد"); render() }
                    } catch (e: Exception) {
                        main.post { toast("❌ ${e.message}") }
                    }
                }.start()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---- delete folder (moves items to root)
    private fun confirmDeleteFolder(folder: String) {
        val count = items.count { it.folder == folder }
        AlertDialog.Builder(this)
            .setTitle("حذف فولدر «$folder»؟")
            .setMessage("$count فایل به ریشه منتقل می‌شود.")
            .setPositiveButton("🗑 حذف") { _, _ ->
                // move items to root
                for (i in items.indices) {
                    if (items[i].folder == folder) items[i] = items[i].copy(folder = "")
                }
                folders.remove(folder)
                toast("در حال ذخیره...")
                Thread {
                    try {
                        saveIndex(AdminGit(token))
                        main.post { toast("✅ فولدر حذف شد"); render() }
                    } catch (e: Exception) {
                        main.post { toast("❌ ${e.message}") }
                    }
                }.start()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---- pick file from device
    private fun pickFile() {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(android.content.Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        startActivityForResult(intent, REQ_FILE)
    }

    // ---- pick folder from device (upload all files inside)
    private fun pickFolder() {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE)
        startActivityForResult(intent, REQ_FOLDER)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            REQ_FILE -> data.data?.let { uploadFile(it) }
            REQ_FOLDER -> data.data?.let { handleFolderPick(it) }
        }
    }

    // ---- handle picked folder: list files and upload them all
    private fun handleFolderPick(treeUri: Uri) {
        val docId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val files = mutableListOf<Pair<String, Uri>>() // displayName -> uri

        contentResolver.query(childrenUri, arrayOf(
            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
        ), null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val idIdx = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val mimeIdx = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val mime = cursor.getString(mimeIdx)
                // skip sub-directories
                if (mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) continue
                val name = cursor.getString(nameIdx)
                val childDocId = cursor.getString(idIdx)
                val childUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, childDocId)
                files.add(name to childUri)
            }
        }

        if (files.isEmpty()) {
            toast("فولدر خالی است")
            return
        }

        AlertDialog.Builder(this)
            .setTitle("📂 آپلود فولدر")
            .setMessage("${files.size} فایل پیدا شد.\nهمه آپلود شوند؟")
            .setPositiveButton("☁️ آپلود همه") { _, _ ->
                uploadMultipleFiles(files)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun uploadMultipleFiles(files: List<Pair<String, Uri>>) {
        toast("در حال آپلود ${files.size} فایل...")
        Thread {
            val git = AdminGit(token)
            var success = 0
            var failed = 0
            val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

            for ((displayName, uri) in files) {
                try {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    val path = AdminConfig.DOWNLOADS_DIR + displayName
                    val existing = try { git.getFile(AdminConfig.SUB_REPO, path)?.sha } catch (_: Exception) { null }
                    val body = JSONObject()
                        .put("message", "admin: upload $displayName")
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
                    if (code !in 200..299) { failed++; continue }

                    val title = displayName.substringBeforeLast('.')
                    val newItem = DlItem(displayName, title, "", bytes.size.toLong(), today, currentFolder)
                    items.removeAll { it.fileName == displayName }
                    items.add(0, newItem)
                    success++

                    main.post { toast("آپلود شد: $displayName ($success/${files.size})") }
                } catch (e: Exception) {
                    failed++
                    main.post { toast("❌ $displayName: ${e.message}") }
                }
            }

            // save index once after all uploads
            try { saveIndex(git) } catch (_: Exception) {}

            main.post {
                toast("✅ $success آپلود شد" + if (failed > 0) " • $failed ناموفق" else "")
                render()
            }
        }.start()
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

        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        val nameTv = TextView(this).apply {
            text = "فایل: $displayName (${formatSize(fileSize)})"
            textSize = 13f; typeface = Ui.regular(this@DownloadsAdminActivity)
            setTextColor(getColor(R.color.text))
        }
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

        // folder selector
        val folderOptions = mutableListOf("بدون فولدر (ریشه)") + folders
        var selectedFolder = currentFolder

        val folderLabel = TextView(this).apply {
            text = "📁 فولدر: ${if (selectedFolder.isEmpty()) "ریشه" else selectedFolder}"
            textSize = 14f; typeface = Ui.bold(this@DownloadsAdminActivity)
            setTextColor(getColor(R.color.primary))
            setPadding(0, (12 * d).toInt(), 0, 0)
            setOnClickListener {
                AlertDialog.Builder(this@DownloadsAdminActivity)
                    .setTitle("انتخاب فولدر")
                    .setItems(folderOptions.toTypedArray()) { _, which ->
                        selectedFolder = if (which == 0) "" else folders[which - 1]
                        this.text = "📁 فولدر: ${if (selectedFolder.isEmpty()) "ریشه" else selectedFolder}"
                    }
                    .show()
            }
        }
        col.addView(folderLabel)

        AlertDialog.Builder(this)
            .setTitle("آپلود فایل")
            .setView(col)
            .setPositiveButton("☁️ آپلود") { _, _ ->
                val title = titleInput.text.toString().trim().ifEmpty { displayName }
                val desc = descInput.text.toString().trim()
                doUpload(uri, displayName, title, desc, fileSize, selectedFolder)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun doUpload(uri: Uri, fileName: String, title: String, description: String, size: Long, folder: String) {
        toast("در حال آپلود...")
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw Exception("خواندن فایل ناموفق")
                val git = AdminGit(token)
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)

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

                val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                val newItem = DlItem(fileName, title, description, size, today, folder)
                items.removeAll { it.fileName == fileName }
                items.add(0, newItem)
                if (folder.isNotEmpty() && folder !in folders) { folders.add(folder); folders.sort() }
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
                // clean up empty folders
                folders.removeAll { f -> items.none { it.folder == f } }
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
                if (item.folder.isNotEmpty()) put("folder", item.folder)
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
