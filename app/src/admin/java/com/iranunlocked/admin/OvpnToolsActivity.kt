package com.iranunlocked.admin

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui

/**
 * Standalone OpenVPN config editor — works with LOCAL files, not GitHub.
 * Pick a folder OR individual files → edit fields, check duplicates, test connection.
 */
class OvpnToolsActivity : BaseActivity() {

    private lateinit var container: LinearLayout
    private val REQ_FOLDER = 500
    private val REQ_FILES  = 501
    private val REQ_AMB    = 502
    private val REQ_EXPORT_FOLDER = 503
    private var treeUri: Uri? = null
    private var configs = mutableListOf<OvpnFile>()
    private val selected = linkedSetOf<Int>() // indices
    private val token by lazy { AdminStore.token(this) }

    data class OvpnFile(
        val docId: String,
        var displayName: String,
        var content: String,
        val uri: Uri
    ) {
        val server: String get() {
            val line = content.lineSequence().map { it.trim() }
                .firstOrNull { it.startsWith("remote ") } ?: return ""
            return line.split(Regex("\\s+")).getOrNull(1) ?: ""
        }
        val port: String get() {
            val line = content.lineSequence().map { it.trim() }
                .firstOrNull { it.startsWith("remote ") } ?: return "1194"
            return line.split(Regex("\\s+")).getOrNull(2) ?: "1194"
        }
        val proto: String get() {
            val line = content.lineSequence().map { it.trim() }
                .firstOrNull { it.startsWith("proto ") } ?: return "udp"
            return line.split(Regex("\\s+")).getOrNull(1) ?: "udp"
        }
        val friendlyName: String get() =
            content.lineSequence()
                .firstOrNull { it.startsWith("# OVPN_FRIENDLY_PROFILE_NAME=") }
                ?.substringAfter('=')?.trim() ?: ""
        val username: String get() {
            val match = Regex("(?s)<auth-user-pass>(.*?)</auth-user-pass>").find(content) ?: return ""
            val lines = match.groupValues[1].lines().map { it.trim() }.filter { it.isNotEmpty() }
            return lines.getOrNull(0) ?: ""
        }
        val password: String get() {
            val match = Regex("(?s)<auth-user-pass>(.*?)</auth-user-pass>").find(content) ?: return ""
            val lines = match.groupValues[1].lines().map { it.trim() }.filter { it.isNotEmpty() }
            return lines.getOrNull(1) ?: ""
        }
        val hasPersistKey: Boolean get() = content.lineSequence().any { it.trim() == "persist-key" }
        val hasPersistTun: Boolean get() = content.lineSequence().any { it.trim() == "persist-tun" }
        val hasInlineAuth: Boolean get() = content.contains("<auth-user-pass>")

        /** Fingerprint for duplicate detection: server + username + password */
        val fingerprint: Triple<String, String, String> get() =
            Triple(server.lowercase(), username, password)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (scroll, col) = AdminUi.scroll(this)
        container = col
        setContentView(screen(R.string.admin_ovpn_tools, scroll))
        showPickFolder()
    }

    // ---- initial screen: pick folder or files
    private fun showPickFolder() {
        container.removeAllViews()
        val info = TextView(this).apply {
            text = "فایل‌های کانفیگ را از فولدر یا تکی انتخاب کنید"
            textSize = 14f; typeface = Ui.regular(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text))
            gravity = Gravity.CENTER
            val dd = resources.displayMetrics.density
            setPadding((16 * dd).toInt(), (32 * dd).toInt(), (16 * dd).toInt(), (16 * dd).toInt())
        }
        container.addView(info)
        container.addView(AdminUi.buttonText(this, "📂  انتخاب فولدر") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER)
        })
        container.addView(AdminUi.buttonText(this, "📄  انتخاب فایل‌ها") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            startActivityForResult(intent, REQ_FILES)
        })
        container.addView(AdminUi.buttonText(this, "📦  وارد کردن .amb (AmirWeb)") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(intent, REQ_AMB)
        })
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            REQ_FOLDER -> { treeUri = data.data ?: return; loadFolder() }
            REQ_FILES  -> loadPickedFiles(data)
            REQ_AMB    -> loadAmbFile(data)
            REQ_EXPORT_FOLDER -> {
                val uri = data.data ?: return
                exportPending?.let { doExport(uri, it) }
                exportPending = null
            }
        }
    }

    // ---- load individually picked files
    private fun loadPickedFiles(data: Intent) {
        container.removeAllViews()
        container.addView(AdminUi.label(this, getString(R.string.admin_working)))

        Thread {
            val list = mutableListOf<OvpnFile>()
            val uris = mutableListOf<Uri>()

            // single or multiple selection
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
            } else {
                data.data?.let { uris.add(it) }
            }

            for (uri in uris) {
                val name = getFileName(uri) ?: uri.lastPathSegment ?: "unknown"
                val text = try {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                } catch (_: Exception) { "" }
                if (text.isNotBlank()) {
                    list.add(OvpnFile("", name, text, uri))
                }
            }

            main.post {
                configs.addAll(list) // append to existing
                selected.clear()
                if (configs.isEmpty()) {
                    container.removeAllViews()
                    container.addView(AdminUi.label(this, "فایل قابل خواندن پیدا نشد"))
                    showPickFolder()
                } else {
                    render()
                }
            }
        }.start()
    }

    private fun getFileName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return null
    }

    // ---- load all .ovpn files from folder
    private fun loadFolder() {
        val tree = treeUri ?: return
        container.removeAllViews()
        container.addView(AdminUi.label(this, getString(R.string.admin_working)))

        Thread {
            try {
                val docId = DocumentsContract.getTreeDocumentId(tree)
                val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
                val list = mutableListOf<OvpnFile>()

                contentResolver.query(
                    childUri, arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                    ), null, null, null
                )?.use { c ->
                    val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (c.moveToNext()) {
                        val mime = if (mimeCol >= 0) c.getString(mimeCol) ?: "" else ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                        val name = if (nameCol >= 0) c.getString(nameCol) ?: "" else ""
                        // accept all text-based config files
                        val ext = name.substringAfterLast('.', "").lowercase()
                        val textExts = setOf("ovpn", "conf", "cfg", "txt", "config", "ini", "json", "yaml", "yml", "toml", "properties", "xml")
                        val textMimes = mime.startsWith("text/") || mime == "application/octet-stream" || mime == "application/json"
                        if (ext !in textExts && !textMimes) continue
                        val id = c.getString(idCol)
                        val fileUri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        val text = try {
                            contentResolver.openInputStream(fileUri)?.bufferedReader()?.use { it.readText() } ?: ""
                        } catch (_: Exception) { "" }
                        if (text.isNotBlank()) list.add(OvpnFile(id, name, text, fileUri))
                    }
                }

                main.post {
                    configs.addAll(list) // append to existing
                    selected.clear()
                    if (configs.isEmpty()) {
                        container.removeAllViews()
                        container.addView(AdminUi.label(this, "فایل .ovpn پیدا نشد"))
                        container.addView(AdminUi.buttonText(this, "📂  انتخاب فولدر دیگه") {
                            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER)
                        })
                    } else {
                        render()
                    }
                }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
            }
        }.start()
    }

    // ---- render file list with actions
    private fun render() {
        container.removeAllViews()
        val d = resources.displayMetrics.density

        // header
        container.addView(AdminUi.label(this, "${configs.size} فایل پیدا شد"))

        // select all / deselect
        val allSelected = selected.size == configs.size
        container.addView(AdminUi.buttonText(this, if (allSelected) "☐ لغو انتخاب همه" else "☑ انتخاب همه") {
            if (allSelected) selected.clear() else selected.addAll(configs.indices)
            render()
        })

        // action buttons
        container.addView(AdminUi.buttonText(this, "🔍  بررسی تکراری‌ها") { checkDuplicates() })
        container.addView(AdminUi.buttonText(this, "🔌  تست اتصال همه") { testAllConnections() })
        container.addView(AdminUi.buttonText(this, "🌐  شناسایی سرورها (IP/شرکت/کشور)") { identifyServers() })

        if (selected.isNotEmpty()) {
            container.addView(AdminUi.buttonText(this, "✏️  رینیم گروهی ${selected.size} فایل") {
                batchRenameDialog()
            })
            container.addView(AdminUi.buttonText(this, "☁️  ارسال ${selected.size} فایل به ساب GitHub") {
                confirmUploadToSub()
            })
            container.addView(AdminUi.buttonText(this, "📥  دریافت ${selected.size} فایل") {
                exportSelectedConfigs()
            })
            container.addView(AdminUi.buttonText(this, "🔒  حذف persist-key/tun از ${selected.size} فایل") {
                removePersistFromSelected()
            })
            container.addView(AdminUi.buttonText(this, "🔑  حذف یوزر/پس از ${selected.size} فایل") {
                removeAuthFromSelected()
            })
            container.addView(AdminUi.buttonText(this, "🔐  ذخیره یوزر/پس در ${selected.size} فایل") {
                embedAuthDialog()
            })
        }

        // add more files
        container.addView(AdminUi.buttonText(this, "📂  اضافه از فولدر") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER)
        })
        container.addView(AdminUi.buttonText(this, "📄  اضافه تک فایل") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            startActivityForResult(intent, REQ_FILES)
        })
        container.addView(AdminUi.buttonText(this, "📦  وارد کردن .amb") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(intent, REQ_AMB)
        })

        // file list
        for ((i, cfg) in configs.withIndex()) {
            container.addView(fileRow(i, cfg))
        }
    }

    private fun fileRow(index: Int, cfg: OvpnFile): LinearLayout {
        val d = resources.displayMetrics.density
        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.setBackgroundResource(R.drawable.bg_card)
        row.setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        val lp = LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        lp.setMargins((2 * d).toInt(), (5 * d).toInt(), (2 * d).toInt(), (5 * d).toInt())
        row.layoutParams = lp

        // top: checkbox + filename
        val topRow = LinearLayout(this)
        topRow.orientation = LinearLayout.HORIZONTAL
        topRow.gravity = Gravity.CENTER_VERTICAL

        val cb = CheckBox(this)
        cb.isChecked = index in selected
        cb.setOnClickListener {
            if (cb.isChecked) selected.add(index) else selected.remove(index)
            render()
        }
        topRow.addView(cb)

        val nameTv = TextView(this).apply {
            text = cfg.displayName; textSize = 14f; typeface = Ui.bold(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text))
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding((6 * d).toInt(), 0, 0, 0)
        }
        topRow.addView(nameTv, LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(topRow)

        // details
        val details = StringBuilder()
        details.append("سرور: ${cfg.server}:${cfg.port} (${cfg.proto})")
        if (cfg.friendlyName.isNotEmpty()) details.append("\nاسم: ${cfg.friendlyName}")
        if (cfg.username.isNotEmpty()) details.append("\nیوزر: ${cfg.username}")
        if (cfg.hasPersistKey) details.append("  |  persist-key ✓")
        if (cfg.hasInlineAuth) details.append("  |  auth inline ✓")

        val detailTv = TextView(this).apply {
            text = details.toString(); textSize = 11f; typeface = Ui.regular(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text_secondary))
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding((32 * d).toInt(), (2 * d).toInt(), 0, 0)
        }
        row.addView(detailTv)

        // tap to edit
        row.setOnClickListener { showEditDialog(index) }

        return row
    }

    // ---- edit single config dialog
    private fun showEditDialog(index: Int) {
        val cfg = configs[index]
        val d = resources.displayMetrics.density
        val box = LinearLayout(this); box.orientation = LinearLayout.VERTICAL
        box.setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)

        box.addView(AdminUi.label(this, "نام فایل"))
        val etFileName = AdminUi.edit(this, "server.ovpn", cfg.displayName, ltr = true)
        box.addView(etFileName)

        box.addView(AdminUi.label(this, "اسم نمایشی"))
        val etName = AdminUi.edit(this, "اسم سرور", cfg.friendlyName, ltr = true)
        box.addView(etName)

        box.addView(AdminUi.label(this, "آدرس سرور"))
        val etServer = AdminUi.edit(this, "server.com", cfg.server, ltr = true)
        box.addView(etServer)

        box.addView(AdminUi.label(this, "پورت"))
        val etPort = AdminUi.edit(this, "1194", cfg.port, ltr = true)
        etPort.inputType = InputType.TYPE_CLASS_NUMBER
        box.addView(etPort)

        box.addView(AdminUi.label(this, "پروتکل"))
        val etProto = AdminUi.edit(this, "udp", cfg.proto, ltr = true)
        box.addView(etProto)

        box.addView(AdminUi.label(this, "نام کاربری"))
        val etUser = AdminUi.edit(this, "username", cfg.username, ltr = true)
        box.addView(etUser)

        box.addView(AdminUi.label(this, "رمز عبور"))
        val etPass = AdminUi.edit(this, "password", cfg.password, ltr = true)
        box.addView(etPass)

        val cbInline = CheckBox(this).apply {
            text = "ذخیره یوزر/پس در فایل (دیگه پرسیده نشه)"
            isChecked = cfg.hasInlineAuth || cfg.username.isNotEmpty()
            textSize = 13f; typeface = Ui.regular(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text))
        }
        box.addView(cbInline)

        val cbPersistKey = CheckBox(this).apply {
            text = "نگه‌داشتن کلید (persist-key) — کلید رمزنگاری بعد قطع حفظ بشه"
            isChecked = cfg.hasPersistKey
            textSize = 12f; typeface = Ui.regular(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text))
        }
        box.addView(cbPersistKey)

        val cbPersistTun = CheckBox(this).apply {
            text = "نگه‌داشتن تونل (persist-tun) — تونل بعد قطع باز بمونه"
            isChecked = cfg.hasPersistTun
            textSize = 12f; typeface = Ui.regular(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text))
        }
        box.addView(cbPersistTun)

        // test button inside dialog
        val testBtn = AdminUi.buttonText(this, "🔌 تست اتصال") {
            testSingleConnection(etServer.text.toString().trim(), etPort.text.toString().trim().toIntOrNull() ?: 1194)
        }
        box.addView(testBtn)

        val scroll = ScrollView(this); scroll.addView(box)

        AlertDialog.Builder(this).setTitle(cfg.displayName).setView(scroll)
            .setPositiveButton("💾 ذخیره") { _, _ ->
                val newFileName = etFileName.text.toString().trim()
                val newContent = applyEdits(
                    cfg.content,
                    etName.text.toString().trim(),
                    etServer.text.toString().trim(),
                    etPort.text.toString().trim(),
                    etProto.text.toString().trim(),
                    etUser.text.toString().trim(),
                    etPass.text.toString().trim(),
                    cbInline.isChecked,
                    cbPersistKey.isChecked,
                    cbPersistTun.isChecked
                )
                // rename file if name changed
                if (newFileName.isNotEmpty() && newFileName != cfg.displayName) {
                    renameFile(index, newFileName)
                }
                saveFile(index, newContent)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---- rename file on device
    private fun renameFile(index: Int, newName: String) {
        try {
            val cfg = configs[index]
            val result = DocumentsContract.renameDocument(contentResolver, cfg.uri, newName)
            if (result != null) {
                configs[index] = cfg.copy(displayName = newName, uri = result)
                toast("📝 نام فایل تغییر کرد: $newName")
            }
        } catch (e: Exception) {
            toast("⚠️ تغییر نام فایل نشد: ${e.message}")
        }
    }

    // ---- apply edits to config text
    private fun applyEdits(
        text: String, friendly: String, server: String, port: String,
        proto: String, user: String, pass: String,
        inlineAuth: Boolean, persistKey: Boolean, persistTun: Boolean
    ): String {
        val out = mutableListOf<String>()
        var foundFriendly = false
        var foundRemote = false
        var foundProto = false
        var foundPersistKey = false
        var foundPersistTun = false
        var inAuthBlock = false

        for (line in text.lines()) {
            val t = line.trim()

            // skip old inline auth block
            if (t == "<auth-user-pass>") { inAuthBlock = true; continue }
            if (inAuthBlock) { if (t == "</auth-user-pass>") inAuthBlock = false; continue }

            // friendly name
            if (t.startsWith("# OVPN_FRIENDLY_PROFILE_NAME=")) {
                out.add("# OVPN_FRIENDLY_PROFILE_NAME=$friendly")
                foundFriendly = true; continue
            }
            // remote
            if (t.startsWith("remote ") && !foundRemote) {
                val parts = t.split(Regex("\\s+"))
                val protoSuffix = if (parts.size >= 4) " ${parts[3]}" else ""
                out.add("remote $server $port$protoSuffix")
                foundRemote = true; continue
            }
            // proto
            if (t.startsWith("proto ") && !foundProto) {
                out.add("proto $proto"); foundProto = true; continue
            }
            // persist-key
            if (t == "persist-key") { foundPersistKey = true; if (!persistKey) continue }
            // persist-tun
            if (t == "persist-tun") { foundPersistTun = true; if (!persistTun) continue }
            // auth-user-pass directive
            if (t == "auth-user-pass") continue

            out.add(line)
        }

        // add missing
        if (!foundFriendly && friendly.isNotEmpty()) {
            val idx = out.indexOfFirst { it.trim() == "client" }
            if (idx >= 0) out.add(idx + 1, "# OVPN_FRIENDLY_PROFILE_NAME=$friendly")
            else out.add(0, "# OVPN_FRIENDLY_PROFILE_NAME=$friendly")
        }
        if (persistKey && !foundPersistKey) out.add("persist-key")
        if (persistTun && !foundPersistTun) out.add("persist-tun")

        // auth
        if (inlineAuth && user.isNotEmpty()) {
            out.add("auth-user-pass")
            out.add("<auth-user-pass>")
            out.add(user)
            out.add(pass)
            out.add("</auth-user-pass>")
        } else if (user.isNotEmpty() || pass.isNotEmpty()) {
            out.add("auth-user-pass")
        }

        return out.joinToString("\n")
    }

    // ---- save file back to device
    private fun saveFile(index: Int, newContent: String) {
        try {
            contentResolver.openOutputStream(configs[index].uri, "wt")?.use { os ->
                os.write(newContent.toByteArray())
            }
            configs[index] = configs[index].copy(content = newContent)
            toast("✅ ${configs[index].displayName} ذخیره شد")
            render()
        } catch (e: Exception) {
            toast("❌ خطا: ${e.message}")
        }
    }

    // ---- check duplicates across all configs
    private fun checkDuplicates() {
        val groups = configs.groupBy { it.fingerprint }
        val duplicates = groups.filter { it.value.size > 1 }

        if (duplicates.isEmpty()) {
            toast("✅ کانفیگ تکراری پیدا نشد")
            return
        }

        val sb = StringBuilder()
        var totalDup = 0
        for ((key, cfgs) in duplicates) {
            sb.append("🔴 سرور: ${key.first}")
            if (key.second.isNotEmpty()) sb.append(" | یوزر: ${key.second}")
            sb.append("\nفایل‌ها:\n")
            for (c in cfgs) sb.append("  • ${c.displayName}\n")
            sb.append("\n")
            totalDup += cfgs.size - 1
        }

        val d = resources.displayMetrics.density
        val tv = TextView(this).apply {
            text = sb.toString().trim(); textSize = 13f
            typeface = Ui.regular(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text))
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
        }
        val scroll = ScrollView(this); scroll.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("$totalDup کانفیگ تکراری پیدا شد")
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .setNeutralButton("🗑 حذف تکراری‌ها") { _, _ -> deleteDuplicates(duplicates) }
            .show()
    }

    private fun deleteDuplicates(duplicates: Map<Triple<String, String, String>, List<OvpnFile>>) {
        var deleted = 0
        val toRemove = mutableSetOf<Int>()
        for ((_, cfgs) in duplicates) {
            // keep first, delete the rest
            for (i in 1 until cfgs.size) {
                val idx = configs.indexOf(cfgs[i])
                if (idx >= 0) {
                    try {
                        android.provider.DocumentsContract.deleteDocument(contentResolver, cfgs[i].uri)
                        toRemove.add(idx)
                        deleted++
                    } catch (_: Exception) {}
                }
            }
        }
        // remove from list in reverse order to keep indices valid
        for (idx in toRemove.sortedDescending()) {
            configs.removeAt(idx)
        }
        selected.clear()
        toast("✅ $deleted فایل تکراری حذف شد")
        render()
    }

    // ---- test connection to all servers
    private fun testAllConnections() {
        toast("تست اتصال شروع شد...")
        Thread {
            val results = mutableListOf<String>()
            for ((i, cfg) in configs.withIndex()) {
                main.post { toast("تست ${i + 1} / ${configs.size}: ${cfg.server}") }
                val port = cfg.port.toIntOrNull() ?: 1194
                if (cfg.server.isEmpty()) {
                    results.add("⚠️ ${cfg.displayName}: سرور خالی")
                    continue
                }
                val start = System.currentTimeMillis()
                try {
                    val socket = java.net.Socket()
                    socket.connect(java.net.InetSocketAddress(cfg.server, port), 5000)
                    val ms = System.currentTimeMillis() - start
                    socket.close()
                    results.add("✅ ${cfg.displayName}: ${ms}ms")
                } catch (e: Exception) {
                    val ms = System.currentTimeMillis() - start
                    results.add("❌ ${cfg.displayName}: ${e.message ?: "timeout"} (${ms}ms)")
                }
            }
            main.post { showTestResults(results) }
        }.start()
    }

    private fun showTestResults(results: List<String>) {
        val ok = results.count { it.startsWith("✅") }
        val fail = results.count { it.startsWith("❌") }

        val d = resources.displayMetrics.density
        val tv = TextView(this).apply {
            text = results.joinToString("\n"); textSize = 12f
            typeface = Ui.regular(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text))
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
        }
        val scroll = ScrollView(this); scroll.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("✅ $ok موفق  |  ❌ $fail ناموفق")
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun testSingleConnection(server: String, port: Int) {
        if (server.isEmpty()) { toast("آدرس سرور خالیه"); return }
        toast("تست $server:$port ...")
        Thread {
            val start = System.currentTimeMillis()
            try {
                val socket = java.net.Socket()
                socket.connect(java.net.InetSocketAddress(server, port), 5000)
                val ms = System.currentTimeMillis() - start
                socket.close()
                val ip = try { java.net.InetAddress.getByName(server).hostAddress } catch (_: Exception) { "?" }
                main.post { toast("✅ اتصال موفق — ${ms}ms\nIP: $ip") }
            } catch (e: Exception) {
                val ms = System.currentTimeMillis() - start
                main.post { toast("❌ خطا — ${ms}ms\n${e.message ?: "timeout"}") }
            }
        }.start()
    }

    // ---- batch operations on selected

    private fun removePersistFromSelected() {
        var count = 0
        for (i in selected) {
            val cfg = configs[i]
            val newContent = cfg.content.lines()
                .filter { it.trim() != "persist-key" && it.trim() != "persist-tun" }
                .joinToString("\n")
            if (newContent != cfg.content) {
                try {
                    contentResolver.openOutputStream(cfg.uri, "wt")?.use { it.write(newContent.toByteArray()) }
                    configs[i] = cfg.copy(content = newContent)
                    count++
                } catch (_: Exception) {}
            }
        }
        toast("✅ persist-key/tun از $count فایل حذف شد")
        render()
    }

    private fun removeAuthFromSelected() {
        var count = 0
        for (i in selected) {
            val cfg = configs[i]
            val lines = cfg.content.lines().toMutableList()
            val out = mutableListOf<String>()
            var inBlock = false
            for (line in lines) {
                val t = line.trim()
                if (t == "<auth-user-pass>") { inBlock = true; continue }
                if (inBlock) { if (t == "</auth-user-pass>") inBlock = false; continue }
                out.add(line)
            }
            val newContent = out.joinToString("\n")
            if (newContent != cfg.content) {
                try {
                    contentResolver.openOutputStream(cfg.uri, "wt")?.use { it.write(newContent.toByteArray()) }
                    configs[i] = cfg.copy(content = newContent)
                    count++
                } catch (_: Exception) {}
            }
        }
        toast("✅ یوزر/پس از $count فایل حذف شد")
        render()
    }

    private fun embedAuthDialog() {
        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val userInput = EditText(this).apply {
            hint = "Username"; textSize = 14f; typeface = Ui.regular(this@OvpnToolsActivity)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        val passInput = EditText(this).apply {
            hint = "Password"; textSize = 14f; typeface = Ui.regular(this@OvpnToolsActivity)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        col.addView(userInput)
        col.addView(passInput)

        AlertDialog.Builder(this)
            .setTitle("ذخیره یوزر/پس در ${selected.size} فایل")
            .setMessage("یوزرنیم و پسورد تو فایل‌های انتخابی ذخیره می‌شود و دیگه درخواست نمی‌شود.")
            .setView(col)
            .setPositiveButton("🔐 ذخیره") { _, _ ->
                val user = userInput.text.toString().trim()
                val pass = passInput.text.toString().trim()
                if (user.isEmpty() || pass.isEmpty()) { toast("یوزر یا پس خالیه"); return@setPositiveButton }
                embedAuthInSelected(user, pass)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun embedAuthInSelected(user: String, pass: String) {
        var count = 0
        for (i in selected) {
            val cfg = configs[i]
            val lines = cfg.content.lines().toMutableList()

            // 1) remove existing <auth-user-pass> block if any
            val out = mutableListOf<String>()
            var inBlock = false
            for (line in lines) {
                val t = line.trim()
                if (t == "<auth-user-pass>") { inBlock = true; continue }
                if (inBlock) { if (t == "</auth-user-pass>") inBlock = false; continue }
                out.add(line)
            }

            // 2) remove standalone "auth-user-pass" directive (without inline block)
            val cleaned = out.filter { it.trim() != "auth-user-pass" }.toMutableList()

            // 3) add inline auth-user-pass block
            cleaned.add("<auth-user-pass>")
            cleaned.add(user)
            cleaned.add(pass)
            cleaned.add("</auth-user-pass>")

            val newContent = cleaned.joinToString("\n")
            try {
                contentResolver.openOutputStream(cfg.uri, "wt")?.use { it.write(newContent.toByteArray()) }
                configs[i] = cfg.copy(content = newContent)
                count++
            } catch (_: Exception) {}
        }
        toast("✅ یوزر/پس در $count فایل ذخیره شد")
        render()
    }

    // ---- upload selected configs to GitHub Sub repo (encrypted)

    private fun confirmUploadToSub() {
        val list = selected.map { configs[it] }
        val names = list.joinToString("\n") { "• ${it.displayName}" }
        AlertDialog.Builder(this)
            .setTitle("ارسال ${list.size} فایل به ساب GitHub")
            .setMessage("فایل‌ها رمزنگاری و آپلود می‌شوند:\n\n$names")
            .setPositiveButton("☁️ ارسال") { _, _ -> uploadToSub(list) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun uploadToSub(list: List<OvpnFile>) {
        toast("در حال ارسال...")
        Thread {
            try {
                val git = AdminGit(token)
                // load current index
                val indexData = try {
                    git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)
                } catch (_: Exception) { null }
                val entries = (indexData?.text ?: "").lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()

                for ((i, cfg) in list.withIndex()) {
                    val fileName = normalizeFileName(cfg.displayName)
                    val enc = com.iranunlocked.vpn.core.CfgCrypt.encrypt(cfg.content)
                    git.putFile(
                        AdminConfig.SUB_REPO,
                        AdminConfig.OVPN_DIR + fileName,
                        enc, null,
                        "admin: add $fileName"
                    )
                    if (fileName !in entries) entries.add(fileName)
                    main.post { toast("${i + 1} / ${list.size}: $fileName ✅") }
                }

                // update index
                val newIndex = entries.joinToString("\n") + "\n"
                val indexSha = try {
                    git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)?.sha
                } catch (_: Exception) { null }
                git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX, newIndex, indexSha, "admin: update ovpn index")

                main.post { toast("✅ ${list.size} فایل به ساب ارسال شد") }
            } catch (e: Exception) {
                main.post { toast("❌ خطا: ${e.message ?: ""}") }
            }
        }.start()
    }

    // ---- identify servers: resolve IP, lookup ISP/org/country via ip-api.com

    private fun identifyServers() {
        toast("شناسایی سرورها شروع شد...")
        Thread {
            val results = mutableListOf<String>()
            val seen = mutableSetOf<String>() // avoid duplicate lookups for same server
            for (cfg in configs) {
                val server = cfg.server
                if (server.isEmpty()) continue
                if (server in seen) continue
                seen.add(server)

                main.post { toast("بررسی $server ...") }

                try {
                    // resolve hostname to IP
                    val ip = java.net.InetAddress.getByName(server).hostAddress ?: server

                    // query ipwho.is (free, HTTPS, no key needed)
                    val url = java.net.URL("https://ipwho.is/$ip")
                    val conn = url.openConnection() as javax.net.ssl.HttpsURLConnection
                    conn.connectTimeout = 5000
                    conn.readTimeout = 5000
                    val json = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()

                    val obj = org.json.JSONObject(json)
                    if (obj.optBoolean("success", false)) {
                        val country = obj.optString("country", "?")
                        val countryCode = obj.optString("country_code", "?")
                        val connObj = obj.optJSONObject("connection")
                        val isp = connObj?.optString("isp", "?") ?: "?"
                        val org = connObj?.optString("org", "?") ?: "?"
                        val asn = "AS${connObj?.optInt("asn", 0) ?: 0}"
                        val realIp = obj.optString("ip", ip)

                        val sb = StringBuilder()
                        sb.append("📍 $server")
                        if (server != realIp) sb.append(" → $realIp")
                        sb.append("\n   🏳 کشور: $country ($countryCode)")
                        sb.append("\n   🏢 ISP: $isp")
                        if (org != isp) sb.append("\n   🏭 سازمان: $org")
                        sb.append("\n   🔗 AS: $asn")

                        // try to detect known VPN providers
                        val lower = "$isp $org $asn".lowercase()
                        val provider = detectProvider(lower)
                        if (provider != null) sb.append("\n   🛡️ سرویس: $provider")

                        results.add(sb.toString())
                    } else {
                        results.add("⚠️ $server → اطلاعاتی یافت نشد")
                    }

                    // ip-api rate limit: max 45/min for free
                    Thread.sleep(1500)
                } catch (e: Exception) {
                    results.add("❌ $server → ${e.message ?: "خطا"}")
                }
            }
            main.post { showIdentifyResults(results) }
        }.start()
    }

    private fun detectProvider(text: String): String? {
        val providers = mapOf(
            "windscribe" to "Windscribe",
            "ghost" to "GhostPath / GhostVPN",
            "vpngate" to "VPN Gate",
            "mullvad" to "Mullvad",
            "nordvpn" to "NordVPN",
            "expressvpn" to "ExpressVPN",
            "surfshark" to "Surfshark",
            "protonvpn" to "ProtonVPN",
            "proton" to "ProtonVPN",
            "cyberghost" to "CyberGhost",
            "private internet" to "PIA",
            "pia" to "PIA",
            "ipvanish" to "IPVanish",
            "tunnelbear" to "TunnelBear",
            "hotspot shield" to "Hotspot Shield",
            "hola" to "Hola VPN",
            "hide.me" to "Hide.me",
            "vypr" to "VyprVPN",
            "strongvpn" to "StrongVPN",
            "astrill" to "Astrill",
            "torguard" to "TorGuard",
            "perfect privacy" to "Perfect Privacy",
            "ovpn.com" to "OVPN",
            "azirevpn" to "AzireVPN",
            "airvpn" to "AirVPN",
            "m247" to "M247 (زیرساخت VPN)",
            "datacamp" to "DataCamp (زیرساخت VPN)",
            "choopa" to "Choopa/Vultr (VPS)",
            "digitalocean" to "DigitalOcean (VPS)",
            "amazon" to "AWS (VPS)",
            "hetzner" to "Hetzner (VPS)",
            "ovh" to "OVH (VPS)",
            "linode" to "Linode (VPS)",
            "contabo" to "Contabo (VPS)",
        )
        for ((key, name) in providers) {
            if (key in text) return name
        }
        return null
    }

    private fun showIdentifyResults(results: List<String>) {
        val d = resources.displayMetrics.density
        val tv = TextView(this).apply {
            text = results.joinToString("\n\n"); textSize = 12f
            typeface = Ui.regular(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text))
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
        }
        val scroll = ScrollView(this); scroll.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("🌐 شناسایی ${results.size} سرور")
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    // ---- AMB import

    private fun loadAmbFile(data: Intent) {
        val uri = data.data ?: return
        val raw = try {
            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
        } catch (e: Exception) { toast("❌ خطا در خواندن فایل: ${e.message}"); return }

        if (raw.isBlank()) { toast("فایل خالیه"); return }

        // Check if locked (needs password)
        val cleaned = raw.trim().replace("amir://v1/", "").replace(Regex("\\s"), "")
        val bytes = try {
            android.util.Base64.decode(
                cleaned.replace('-', '+').replace('_', '/'),
                android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP
            )
        } catch (_: Exception) { toast("❌ فایل AMB نیست"); return }

        if (bytes.size < 114 || String(bytes, 0, 4, Charsets.UTF_8) != "AWT1") {
            toast("❌ فایل AMB نیست"); return
        }

        val locked = bytes[4].toInt() == 1
        if (locked) {
            showAmbPasswordDialog(raw)
        } else {
            val reader = AdminStore.ambReaderKey(this).ifEmpty { null }
            val pub = AdminStore.ambPublisherKey(this).ifEmpty { null }
            decodeAmb(raw, null, reader, pub)
        }
    }

    private fun showAmbPasswordDialog(raw: String) {
        val d = resources.displayMetrics.density
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (16 * d).toInt(), (20 * d).toInt(), (8 * d).toInt())
        }

        // Password
        val savedPass = AdminStore.ambPassword(this)
        col.addView(AdminUi.label(this, "رمز عبور فایل .amb"))
        val etPass = AdminUi.edit(this, "password", savedPass, ltr = true)
        col.addView(etPass)

        // AW_READER key
        val savedReader = AdminStore.ambReaderKey(this)
        col.addView(AdminUi.label(this, "کلید خوانش (AW_READER)"))
        val etReader = AdminUi.edit(this, "base64url (خالی = پیش‌فرض)", savedReader, ltr = true)
        etReader.textSize = 11f
        col.addView(etReader)

        // Publisher public key
        val savedPub = AdminStore.ambPublisherKey(this)
        col.addView(AdminUi.label(this, "کلید پابلیشر (JWK JSON)"))
        val etPub = AdminUi.edit(this, "{\"kty\":\"EC\",...} (خالی = پیش‌فرض)", savedPub, ltr = true)
        etPub.textSize = 11f
        etPub.minLines = 2
        col.addView(etPub)

        // Save checkbox
        val cbSave = CheckBox(this).apply {
            text = "ذخیره کلیدها برای دفعات بعد"
            isChecked = true
            textSize = 13f; typeface = Ui.regular(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text))
        }
        col.addView(cbSave)

        AlertDialog.Builder(this)
            .setTitle("📦 رمزگشایی AMB")
            .setView(ScrollView(this).also { it.addView(col) })
            .setPositiveButton("🔓 دیکد") { _, _ ->
                val pw = etPass.text.toString().trim()
                val reader = etReader.text.toString().trim().ifEmpty { null }
                val pub = etPub.text.toString().trim().ifEmpty { null }

                // Save keys if requested
                if (cbSave.isChecked) {
                    AdminStore.setAmbPassword(this, pw)
                    AdminStore.setAmbReaderKey(this, reader ?: "")
                    AdminStore.setAmbPublisherKey(this, pub ?: "")
                }

                decodeAmb(raw, pw.ifEmpty { null }, reader, pub)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun decodeAmb(raw: String, password: String?, readerKey: String? = null, publisherJwk: String? = null) {
        container.removeAllViews()
        val progress = ProgressBar(this).apply {
            isIndeterminate = true
            val lp = LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
            lp.gravity = Gravity.CENTER
            layoutParams = lp
        }
        container.addView(AdminUi.label(this, "در حال رمزگشایی... (ممکنه ۳۰ ثانیه طول بکشه)"))
        container.addView(progress)

        Thread {
            try {
                val result = AmbDecoder.decode(raw, password, readerKey, publisherJwk)

                val ovpnConfigs = result.configs.filter { it.type == "OpenVPN" }
                val wgConfigs = result.configs.filter { it.type == "WireGuard" }

                val newFiles = ovpnConfigs.mapIndexed { i, cfg ->
                    val safeName = cfg.name.replace(Regex("[^a-zA-Z0-9._@\\-\\[\\]()🇦-🇿 ]"), "_")
                        .take(60) + ".ovpn"
                    OvpnFile("", safeName, cfg.config, Uri.EMPTY)
                }

                main.post {
                    configs.addAll(newFiles)
                    selected.clear()
                    // Select the newly added ones
                    val startIdx = configs.size - newFiles.size
                    for (i in startIdx until configs.size) selected.add(i)

                    val sb = StringBuilder()
                    sb.append("✅ رمزگشایی موفق!")
                    sb.append("\n📋 ${result.configs.size} کانفیگ کلی")
                    sb.append("\n🔑 امضا: ${if (result.signatureValid) "✅ تأیید" else "❌ نامعتبر"}")
                    if (ovpnConfigs.isNotEmpty()) sb.append("\n🛡 ${ovpnConfigs.size} OpenVPN")
                    if (wgConfigs.isNotEmpty()) sb.append("\n📡 ${wgConfigs.size} WireGuard (فقط نمایش)")

                    // Show WireGuard info if any
                    if (wgConfigs.isNotEmpty()) {
                        sb.append("\n\n--- WireGuard (غیرقابل ارسال) ---")
                        for (cfg in wgConfigs) {
                            val endpoint = Regex("Endpoint\\s*=\\s*([^\\s]+)").find(cfg.config)?.groupValues?.get(1) ?: "?"
                            sb.append("\n• ${cfg.name} → $endpoint")
                        }
                    }

                    toast(sb.toString())
                    render()
                }
            } catch (e: Exception) {
                main.post {
                    container.removeAllViews()
                    container.addView(AdminUi.label(this, "❌ رمزگشایی ناموفق:\n${e.message}"))
                    showPickFolder()
                }
            }
        }.start()
    }

    // ---- batch rename

    private fun batchRenameDialog() {
        val d = resources.displayMetrics.density
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (16 * d).toInt(), (20 * d).toInt(), (8 * d).toInt())
        }

        col.addView(AdminUi.label(this, "الگوی نام فایل"))
        val etPattern = AdminUi.edit(this, "IU-Server-{n}", "IU-Server-{n}", ltr = true)
        col.addView(etPattern)

        col.addView(AdminUi.label(this, "شماره شروع"))
        val etStart = AdminUi.edit(this, "1", "1", ltr = true)
        etStart.inputType = InputType.TYPE_CLASS_NUMBER
        col.addView(etStart)

        col.addView(AdminUi.label(this, "اسم نمایشی (FRIENDLY_NAME)"))
        val etFriendly = AdminUi.edit(this, "خالی = نام فایل", "", ltr = true)
        col.addView(etFriendly)

        // Preview
        val previewTv = TextView(this).apply {
            textSize = 11f; typeface = Ui.regular(this@OvpnToolsActivity)
            setTextColor(getColor(R.color.text_secondary))
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding((4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt(), (4 * d).toInt())
        }
        fun updatePreview() {
            val pattern = etPattern.text.toString()
            val start = etStart.text.toString().toIntOrNull() ?: 1
            val sb = StringBuilder("پیش‌نمایش:\n")
            val sorted = selected.sorted()
            for ((i, idx) in sorted.withIndex()) {
                val num = start + i
                val name = pattern.replace("{n}", "$num")
                    .replace("{server}", configs[idx].server)
                    .replace("{proto}", configs[idx].proto)
                    .replace("{port}", configs[idx].port)
                sb.append("  ${configs[idx].displayName} → $name.ovpn\n")
                if (i >= 4) { sb.append("  ...و ${sorted.size - 5} تای دیگه"); break }
            }
            previewTv.text = sb.toString()
        }
        updatePreview()

        val tw = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { updatePreview() }
        }
        etPattern.addTextChangedListener(tw)
        etStart.addTextChangedListener(tw)

        col.addView(previewTv)

        AlertDialog.Builder(this)
            .setTitle("✏️ رینیم گروهی ${selected.size} فایل")
            .setView(ScrollView(this).also { it.addView(col) })
            .setPositiveButton("✏️ تغییر نام") { _, _ ->
                val pattern = etPattern.text.toString().trim()
                val start = etStart.text.toString().toIntOrNull() ?: 1
                val friendly = etFriendly.text.toString().trim()
                batchRename(pattern, start, friendly)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun batchRename(pattern: String, start: Int, friendly: String) {
        val sorted = selected.sorted()
        var count = 0
        for ((i, idx) in sorted.withIndex()) {
            val num = start + i
            val cfg = configs[idx]
            val newName = pattern.replace("{n}", "$num")
                .replace("{server}", cfg.server)
                .replace("{proto}", cfg.proto)
                .replace("{port}", cfg.port)
            val fileName = "$newName.ovpn"

            // Update friendly name in config content
            var content = cfg.content
            val friendlyName = friendly.ifEmpty { newName }
            content = if (content.contains("# OVPN_FRIENDLY_PROFILE_NAME=")) {
                content.replace(
                    Regex("# OVPN_FRIENDLY_PROFILE_NAME=.*"),
                    "# OVPN_FRIENDLY_PROFILE_NAME=$friendlyName"
                )
            } else {
                val lines = content.lines().toMutableList()
                val clientIdx = lines.indexOfFirst { it.trim() == "client" }
                if (clientIdx >= 0) lines.add(clientIdx + 1, "# OVPN_FRIENDLY_PROFILE_NAME=$friendlyName")
                else lines.add(0, "# OVPN_FRIENDLY_PROFILE_NAME=$friendlyName")
                lines.joinToString("\n")
            }

            // Try to rename on disk if uri is valid
            if (cfg.uri != Uri.EMPTY) {
                try {
                    val result = DocumentsContract.renameDocument(contentResolver, cfg.uri, fileName)
                    if (result != null) {
                        configs[idx] = cfg.copy(displayName = fileName, content = content, uri = result)
                        // Also save content changes
                        contentResolver.openOutputStream(result, "wt")?.use { it.write(content.toByteArray()) }
                        count++
                        continue
                    }
                } catch (_: Exception) {}
            }

            // For AMB-imported files (uri = EMPTY), just update in-memory
            configs[idx] = cfg.copy(displayName = fileName, content = content)
            count++
        }

        toast("✏️ $count فایل تغییر نام داده شد")
        render()
    }

    private fun exportSelectedConfigs() {
        val list = selected.map { configs[it] }
        // Save to Download folder via SAF — ask user to pick a folder
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        exportPending = list
        startActivityForResult(intent, REQ_EXPORT_FOLDER)
    }

    private var exportPending: List<OvpnFile>? = null

    private fun doExport(treeUri: Uri, list: List<OvpnFile>) {
        contentResolver.takePersistableUriPermission(treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri,
            DocumentsContract.getTreeDocumentId(treeUri))
        var count = 0
        for (cfg in list) {
            val fileName = normalizeFileName(cfg.displayName)
            val fileUri = DocumentsContract.createDocument(contentResolver, docUri,
                "application/octet-stream", fileName) ?: continue
            contentResolver.openOutputStream(fileUri)?.use { it.write(cfg.content.toByteArray()) }
            count++
        }
        toast("✅ $count فایل ذخیره شد")
    }

    private fun normalizeFileName(name: String): String {
        var n = name.trim()
        if (!n.endsWith(".ovpn", true) && !n.endsWith(".conf", true)) {
            n = n.substringBeforeLast('.') + ".ovpn"
        }
        return n.replace(Regex("[^a-zA-Z0-9._@\\-]"), "_")
    }
}
