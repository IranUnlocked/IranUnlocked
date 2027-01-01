package com.iranunlocked.admin

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui

/**
 * Manage the OpenVPN configs in ovpn/index.txt: add (by pasted text or by picking a .ovpn file),
 * rename, delete one, or multi-select several and delete them together.
 */
class OvpnAdminActivity : BaseActivity() {

    private lateinit var container: LinearLayout
    private lateinit var searchBox: EditText
    private var entries = mutableListOf<String>()            // filenames
    private val selected = linkedSetOf<String>()             // checked filenames
    private val token by lazy { AdminStore.token(this) }
    private var searchQuery = ""
    private val REQ_FILE = 992
    private val REQ_FOLDER = 993

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (token.isEmpty()) { toast(getString(R.string.admin_need_token)); finish(); return }
        val (scroll, col) = AdminUi.scroll(this)
        container = col

        // Add search box at top
        val d = resources.displayMetrics.density
        searchBox = EditText(this).apply {
            hint = "🔍 جستجو در کانفیگ‌ها..."
            textSize = 14f
            typeface = Ui.regular(this@OvpnAdminActivity)
            setTextColor(getColor(R.color.text))
            setHintTextColor(getColor(R.color.text_secondary))
            setBackgroundResource(R.drawable.bg_card)
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString()?.trim()?.lowercase() ?: ""
                    render()
                }
            })
        }
        val searchLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        searchLp.bottomMargin = (8 * d).toInt()
        container.addView(searchBox, searchLp)

        setContentView(screen(R.string.admin_ovpn, scroll,
            R.drawable.ic_add to { addChooser() },
            R.drawable.ic_shield_check to { confirmEncryptAll() }))
        load()
    }

    private fun git() = AdminGit(token)

    private fun load() {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val text = git().getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)?.text ?: ""
                val list = text.lines().map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }.toMutableList()
                main.post { entries = list; selected.retainAll(entries.toSet()); render() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

    private fun render() {
        // Keep search box, remove everything after it
        while (container.childCount > 1) container.removeViewAt(1)

        val filtered = if (searchQuery.isEmpty()) entries else entries.filter {
            it.lowercase().contains(searchQuery)
        }

        // server count
        if (entries.isNotEmpty()) {
            val d = resources.displayMetrics.density
            val countTv = TextView(this)
            countTv.text = if (searchQuery.isEmpty()) {
                "📊 تعداد سرورها: ${entries.size}"
            } else {
                "📊 نتایج: ${filtered.size} از ${entries.size}"
            }
            countTv.textSize = 14f; countTv.typeface = Ui.bold(this)
            countTv.setTextColor(getColor(R.color.text))
            countTv.setPadding((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (4 * d).toInt())
            container.addView(countTv)
        }
        // select all / deselect all
        if (filtered.isNotEmpty()) {
            val allSelected = selected.containsAll(filtered)
            val label = if (allSelected) "☐ لغو انتخاب همه" else "☑ انتخاب همه"
            container.addView(AdminUi.buttonText(this, label) {
                if (allSelected) selected.removeAll(filtered.toSet()) else selected.addAll(filtered)
                render()
            })
        }
        if (selected.isNotEmpty()) {
            container.addView(AdminUi.buttonText(this, getString(R.string.admin_encrypt_selected, selected.size)) { confirmEncryptSelected() })
            container.addView(AdminUi.buttonText(this, getString(R.string.admin_decrypt_selected, selected.size)) { confirmDecryptSelected() })
            container.addView(AdminUi.buttonText(this, getString(R.string.admin_delete_selected, selected.size)) { confirmDeleteSelected() })
            container.addView(AdminUi.buttonText(this, "📥 دانلود ${selected.size} انتخاب‌شده") { downloadSelected() })
        }
        // backup / compare buttons
        if (entries.isNotEmpty() && searchQuery.isEmpty()) {
            container.addView(AdminUi.buttonText(this, "📦 بکاپ ZIP (${entries.size} کانفیگ)") { exportZip() })
        }
        if (selected.size == 2) {
            container.addView(AdminUi.buttonText(this, "🔍 مقایسه ۲ انتخاب‌شده") { compareTwo() })
        }
        // duplicate check button
        if (entries.size >= 2 && searchQuery.isEmpty()) {
            container.addView(AdminUi.buttonText(this, "🔍 بررسی تکراری‌ها") { checkDuplicates() })
        }
        for (name in filtered) container.addView(row(name))
    }

    private fun row(name: String): LinearLayout {
        val d = resources.displayMetrics.density
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setBackgroundResource(R.drawable.bg_card)
        row.setPadding((10 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2); lp.setMargins((2 * d).toInt(), (5 * d).toInt(), (2 * d).toInt(), (5 * d).toInt())
        row.layoutParams = lp

        val cb = CheckBox(this)
        cb.isChecked = name in selected
        cb.setOnClickListener {
            if (cb.isChecked) selected.add(name) else selected.remove(name)
            render()
        }
        row.addView(cb)

        val t = TextView(this)
        t.text = name; t.textSize = 14f; t.typeface = Ui.regular(this)
        t.setTextColor(getColor(R.color.text))
        t.textDirection = android.view.View.TEXT_DIRECTION_LTR
        t.setPadding((8 * d).toInt(), 0, 0, 0)
        t.setOnClickListener {
            AlertDialog.Builder(this).setTitle(name)
                .setItems(arrayOf(getString(R.string.admin_ovpn_edit), getString(R.string.admin_rename), getString(R.string.admin_view_decoded), getString(R.string.admin_download), "🔌 تست سریع", getString(R.string.delete))) { _, w ->
                    when (w) {
                        0 -> editConfig(name)
                        1 -> renameDialog(name)
                        2 -> viewDecoded(name)
                        3 -> downloadConfig(name)
                        4 -> quickTest(name)
                        5 -> delete(listOf(name))
                    }
                }.show()
        }
        row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        return row
    }

    // ------------------------------------------------------------ add

    private fun addChooser() {
        AlertDialog.Builder(this).setTitle(R.string.admin_add)
            .setItems(arrayOf(getString(R.string.admin_add_text), getString(R.string.admin_add_file), getString(R.string.import_ovpn_folder))) { _, w ->
                when (w) {
                    0 -> addTextDialog()
                    1 -> pickFile()
                    2 -> pickFolder()
                }
            }.show()
    }

    private fun addTextDialog(prefillName: String = "", prefillText: String = "") {
        val d = resources.displayMetrics.density
        val box = LinearLayout(this); box.orientation = LinearLayout.VERTICAL
        box.setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
        val name = AdminUi.edit(this, "server.ovpn", prefillName, ltr = true)
        val cfg = AdminUi.edit(this, getString(R.string.admin_config_text), prefillText, multiline = true, ltr = true)
        box.addView(name); box.addView(cfg)
        AlertDialog.Builder(this).setTitle(R.string.admin_add).setView(box)
            .setPositiveButton(R.string.admin_save) { _, _ ->
                val fn = normalize(name.text.toString()); val text = cfg.text.toString().trim()
                if (fn.isEmpty() || text.isEmpty()) return@setPositiveButton
                add(fn, text)
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun pickFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        startActivityForResult(i, REQ_FILE)
    }

    private fun pickFolder() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                addTextDialog(prefillName = displayName(uri), prefillText = text)
            } catch (e: Exception) { toast(getString(R.string.admin_error, e.message ?: "")) }
        }
        if (requestCode == REQ_FOLDER && resultCode == RESULT_OK) {
            val treeUri = data?.data ?: return
            importFolder(treeUri)
        }
    }

    private fun importFolder(treeUri: Uri) {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val git = git()
                val docId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                val childUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                val files = mutableListOf<Pair<String, String>>() // name to content
                contentResolver.query(childUri, arrayOf(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                ), null, null, null)?.use { c ->
                    val idCol = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (c.moveToNext()) {
                        val mime = if (mimeCol >= 0) c.getString(mimeCol) ?: "" else ""
                        if (mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) continue
                        val name = if (nameCol >= 0) c.getString(nameCol) ?: "" else ""
                        if (name.endsWith(".ovpn", ignoreCase = true) || name.endsWith(".conf", ignoreCase = true)) {
                            val id = c.getString(idCol)
                            val fileUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            val text = contentResolver.openInputStream(fileUri)?.bufferedReader()?.use { it.readText() } ?: ""
                            if (text.isNotBlank()) files.add(name to text)
                        }
                    }
                }
                if (files.isEmpty()) {
                    main.post { toast(getString(R.string.nothing_found)) }
                    return@Thread
                }
                for ((i, pair) in files.withIndex()) {
                    val (fn, text) = pair
                    val enc = com.iranunlocked.vpn.core.CfgCrypt.encrypt(text)
                    git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn, enc, null, "admin: add $fn")
                    if (fn !in entries) entries.add(fn)
                    main.post { toast("${i + 1} / ${files.size}") }
                }
                saveIndex(git)
                main.post { toast(getString(R.string.admin_saved)); selected.clear(); load() }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
            }
        }.start()
    }

    private fun displayName(uri: Uri): String {
        var name = "server.ovpn"
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) name = c.getString(i)
        }
        return name
    }

    // ------------------------------------------------------------ rename / delete

    private fun renameDialog(old: String) {
        val d = resources.displayMetrics.density
        val box = LinearLayout(this); box.orientation = LinearLayout.VERTICAL
        box.setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
        val name = AdminUi.edit(this, "server.ovpn", old, ltr = true)
        box.addView(name)
        AlertDialog.Builder(this).setTitle(R.string.admin_rename).setView(box)
            .setPositiveButton(R.string.admin_save) { _, _ ->
                val nn = normalize(name.text.toString())
                if (nn.isEmpty() || nn == old) return@setPositiveButton
                rename(old, nn)
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun confirmDeleteSelected() {
        val list = selected.toList()
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.admin_delete_selected, list.size) + "؟")
            .setPositiveButton(R.string.delete) { _, _ -> delete(list) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun normalize(n: String): String {
        var s = n.trim()
        if (s.isNotEmpty() && !s.endsWith(".ovpn", true) && !s.endsWith(".conf", true)) s += ".ovpn"
        return s
    }

    private fun confirmDecryptSelected() {
        val list = selected.toList()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.admin_decrypt_selected, list.size))
            .setMessage(getString(R.string.admin_decrypt_selected, list.size) + "؟")
            .setPositiveButton(R.string.admin_save) { _, _ -> decryptList(list) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** Decrypts the given list of configs on GitHub (replaces encrypted with plaintext). */
    private fun decryptList(list: List<String>) {
        toast(getString(R.string.admin_working))
        Thread {
            val git = git()
            var done = 0
            var failed = 0
            for ((i, fn) in list.withIndex()) {
                try {
                    val f = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn) ?: continue
                    if (com.iranunlocked.vpn.core.CfgCrypt.isEncrypted(f.text)) {
                        val plain = com.iranunlocked.vpn.core.CfgCrypt.decrypt(f.text)
                        if (plain != null) {
                            git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn,
                                plain, f.sha, "admin: decrypt $fn")
                            done++
                        } else failed++
                    }
                    main.post { toast("${i + 1} / ${list.size}") }
                } catch (e: Exception) {
                    failed++
                    main.post { toast("⚠️ $fn: ${e.message?.take(80) ?: "error"}") }
                }
            }
            val d = done; val f = failed
            main.post { toast(getString(R.string.admin_decrypt_done, d) + if (f > 0) " ($f ❌)" else ""); load() }
        }.start()
    }

    private fun confirmEncryptSelected() {
        val list = selected.toList()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.admin_encrypt_selected, list.size))
            .setMessage(getString(R.string.admin_encrypt_selected, list.size) + "؟")
            .setPositiveButton(R.string.admin_save) { _, _ -> encryptList(list) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun confirmEncryptAll() {
        AlertDialog.Builder(this)
            .setTitle(R.string.admin_encrypt_all)
            .setMessage(R.string.admin_encrypt_all)
            .setPositiveButton(R.string.admin_save) { _, _ -> encryptAll() }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** Encrypts any still-plaintext config in the index (one-off migration). */
    private fun encryptAll() = encryptList(entries.toList())

    /** Encrypts the given list of configs (skips already-encrypted ones). */
    private fun encryptList(list: List<String>) {
        toast(getString(R.string.admin_working))
        Thread {
            val git = git()
            var done = 0
            var failed = 0
            for ((i, fn) in list.withIndex()) {
                try {
                    val f = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn) ?: continue
                    if (!com.iranunlocked.vpn.core.CfgCrypt.isEncrypted(f.text)) {
                        git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn,
                            com.iranunlocked.vpn.core.CfgCrypt.encrypt(f.text), f.sha, "admin: encrypt $fn")
                        done++
                    }
                    main.post { toast("${i + 1} / ${list.size}") }
                } catch (e: Exception) {
                    failed++
                    main.post { toast("⚠️ $fn: ${e.message?.take(80) ?: "error"}") }
                }
            }
            val d = done; val f = failed
            main.post { toast(getString(R.string.admin_encrypt_done, d) + if (f > 0) " ($f ❌)" else ""); load() }
        }.start()
    }

    private fun downloadConfig(name: String) {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val raw = git().getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + name)?.text ?: ""
                val plain = com.iranunlocked.vpn.core.CfgCrypt.open(raw)
                val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                val file = java.io.File(dir, name)
                file.writeText(plain)
                main.post { toast("${getString(R.string.admin_downloaded)}: ${file.absolutePath}") }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

    private fun quickTest(name: String) {
        val intent = android.content.Intent(this, ServerCheckActivity::class.java)
        intent.putExtra("quick_test", name)
        startActivity(intent)
    }

    private fun exportZip() {
        toast("در حال ساخت بکاپ…")
        Thread {
            try {
                val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                val sdf = java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", java.util.Locale.US)
                sdf.timeZone = java.util.TimeZone.getTimeZone("Asia/Tehran")
                val zipFile = java.io.File(dir, "ovpn-backup-${sdf.format(java.util.Date())}.zip")
                val git = git()
                java.util.zip.ZipOutputStream(zipFile.outputStream()).use { zos ->
                    for (name in entries) {
                        try {
                            val raw = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + name)?.text ?: continue
                            val plain = com.iranunlocked.vpn.core.CfgCrypt.open(raw)
                            zos.putNextEntry(java.util.zip.ZipEntry(name))
                            zos.write(plain.toByteArray())
                            zos.closeEntry()
                        } catch (_: Exception) {}
                    }
                }
                AdminLog.log(this, "بکاپ ZIP", "${entries.size} کانفیگ → ${zipFile.name}")
                main.post { toast("✅ ذخیره شد: ${zipFile.name}") }
            } catch (e: Exception) { main.post { toast("خطا: ${e.message}") } }
        }.start()
    }

    private fun compareTwo() {
        val list = selected.toList()
        if (list.size != 2) return
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val git = git()
                val a = com.iranunlocked.vpn.core.CfgCrypt.open(git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + list[0])?.text ?: "")
                val b = com.iranunlocked.vpn.core.CfgCrypt.open(git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + list[1])?.text ?: "")
                val linesA = a.lines(); val linesB = b.lines()
                val onlyA = linesA.filter { it.trim().isNotEmpty() && it !in linesB }
                val onlyB = linesB.filter { it.trim().isNotEmpty() && it !in linesA }
                val common = linesA.filter { it.trim().isNotEmpty() && it in linesB }
                val sb = StringBuilder()
                sb.appendLine("── مشترک (${common.size} خط) ──")
                common.forEach { sb.appendLine(it) }
                if (onlyA.isNotEmpty()) { sb.appendLine("\n── فقط ${list[0]} (${onlyA.size} خط) ──"); onlyA.forEach { sb.appendLine(it) } }
                if (onlyB.isNotEmpty()) { sb.appendLine("\n── فقط ${list[1]} (${onlyB.size} خط) ──"); onlyB.forEach { sb.appendLine(it) } }
                main.post {
                    AlertDialog.Builder(this)
                        .setTitle("مقایسه ${list[0]} و ${list[1]}")
                        .setMessage(sb.toString())
                        .setPositiveButton(getString(R.string.ok), null)
                        .show()
                }
            } catch (e: Exception) { main.post { toast("خطا: ${e.message}") } }
        }.start()
    }

    private fun downloadSelected() {
        val list = selected.toList()
        toast("در حال دانلود ${list.size} فایل…")
        Thread {
            val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            var ok = 0; var fail = 0
            for (name in list) {
                try {
                    val raw = git().getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + name)?.text ?: continue
                    val plain = com.iranunlocked.vpn.core.CfgCrypt.open(raw)
                    java.io.File(dir, name).writeText(plain)
                    ok++
                } catch (_: Exception) { fail++ }
            }
            val msg = "✅ $ok دانلود شد" + if (fail > 0) " — ⚠️ $fail خطا" else ""
            main.post { toast(msg) }
        }.start()
    }

    private fun add(fn: String, text: String) {
        val enc = com.iranunlocked.vpn.core.CfgCrypt.encrypt(text)
        run("admin: add $fn") { git ->
            git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn, enc, null, "admin: add $fn")
            if (fn !in entries) entries.add(fn)
            saveIndex(git)
            AdminLog.log(this, "افزودن کانفیگ", fn)
        }
    }

    private fun delete(names: List<String>) {
        run("admin: delete ${names.size}") { git ->
            for (fn in names) {
                val f = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn)
                if (f != null) git.deleteFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn, f.sha, "admin: delete $fn")
                entries.remove(fn); selected.remove(fn)
            }
            saveIndex(git)
            AdminLog.log(this, "حذف کانفیگ", "${names.size} فایل: ${names.joinToString(", ")}")
        }
    }

    private fun rename(old: String, nn: String) {
        run("admin: rename $old → $nn") { git ->
            val f = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + old) ?: error("not found")
            git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + nn, f.text, null, "admin: add $nn")
            git.deleteFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + old, f.sha, "admin: remove $old")
            entries = entries.map { if (it == old) nn else it }.toMutableList()
            selected.remove(old)
            saveIndex(git)
            AdminLog.log(this, "تغییر نام کانفیگ", "$old → $nn")
        }
    }

    private fun viewDecoded(name: String) {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val raw = git().getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + name)?.text ?: ""
                val plain = com.iranunlocked.vpn.core.CfgCrypt.open(raw)
                main.post {
                    val d = resources.displayMetrics.density
                    val tv = TextView(this)
                    tv.text = plain; tv.textSize = 11f; tv.typeface = android.graphics.Typeface.MONOSPACE
                    tv.setTextColor(getColor(R.color.text))
                    tv.textDirection = android.view.View.TEXT_DIRECTION_LTR
                    tv.setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
                    tv.setTextIsSelectable(true)
                    val scroll = android.widget.ScrollView(this)
                    scroll.addView(tv)
                    AlertDialog.Builder(this).setTitle(name).setView(scroll)
                        .setPositiveButton(R.string.close, null).show()
                }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

    private fun saveIndex(git: AdminGit) {
        val content = entries.joinToString("\n") + "\n"
        val sha = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)?.sha
        git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX, content, sha, "admin: update ovpn index")
    }

    private fun run(msg: String, block: (AdminGit) -> Unit) {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                block(git())
                main.post { toast(getString(R.string.admin_saved)); selected.clear(); load() }
            } catch (e: Exception) { main.post { toast(getString(R.string.admin_error, e.message ?: "")) } }
        }.start()
    }

    // ------------------------------------------------------------ edit config

    private val REQ_EDIT = 994

    private fun editConfig(name: String) {
        startActivityForResult(
            Intent(this, OvpnEditActivity::class.java).putExtra(OvpnEditActivity.EXTRA_FILENAME, name),
            REQ_EDIT
        )
    }

    // ------------------------------------------------------------ duplicate check

    /** Data class holding key fields of a parsed ovpn config */
    private data class ConfigFingerprint(
        val server: String,
        val port: String,
        val username: String,
        val password: String,
        val fileName: String
    )

    private fun checkDuplicates() {
        toast(getString(R.string.admin_working))
        Thread {
            try {
                val git = git()
                val fingerprints = mutableListOf<ConfigFingerprint>()
                for ((i, fn) in entries.withIndex()) {
                    main.post { toast("بررسی ${i + 1} / ${entries.size}") }
                    try {
                        val raw = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn)?.text ?: continue
                        val plain = com.iranunlocked.vpn.core.CfgCrypt.open(raw)
                        val remote = extractRemote(plain)
                        val auth = extractAuth(plain)
                        fingerprints.add(ConfigFingerprint(remote.first, remote.second, auth.first, auth.second, fn))
                    } catch (_: Exception) {}
                }

                // group by server+user+pass
                val groups = fingerprints.groupBy { Triple(it.server.lowercase(), it.username, it.password) }
                val duplicates = groups.filter { it.value.size > 1 }

                main.post {
                    if (duplicates.isEmpty()) {
                        toast("✅ کانفیگ تکراری پیدا نشد")
                    } else {
                        showDuplicatesDialog(duplicates)
                    }
                }
            } catch (e: Exception) {
                main.post { toast(getString(R.string.admin_error, e.message ?: "")) }
            }
        }.start()
    }

    private fun showDuplicatesDialog(duplicates: Map<Triple<String, String, String>, List<ConfigFingerprint>>) {
        val sb = StringBuilder()
        var totalDup = 0
        for ((key, configs) in duplicates) {
            sb.append("🔴 سرور: ${key.first}")
            if (key.second.isNotEmpty()) sb.append(" | یوزر: ${key.second}")
            sb.append("\nفایل‌ها:\n")
            for (c in configs) sb.append("  • ${c.fileName}\n")
            sb.append("\n")
            totalDup += configs.size - 1 // extra copies
        }

        val d = resources.displayMetrics.density
        val tv = TextView(this)
        tv.text = sb.toString().trim()
        tv.textSize = 13f
        tv.typeface = Ui.regular(this)
        tv.setTextColor(getColor(R.color.text))
        tv.textDirection = android.view.View.TEXT_DIRECTION_LTR
        tv.setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
        val scroll = ScrollView(this)
        scroll.addView(tv)

        AlertDialog.Builder(this)
            .setTitle("$totalDup کانفیگ تکراری پیدا شد")
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .setNeutralButton("🗑 حذف تکراری‌ها") { _, _ -> deleteDuplicates(duplicates) }
            .show()
    }

    private fun deleteDuplicates(duplicates: Map<Triple<String, String, String>, List<ConfigFingerprint>>) {
        toast("در حال حذف تکراری‌ها...")
        Thread {
            try {
                val git = git()
                var deleted = 0
                val toRemove = mutableListOf<String>()

                for ((_, cfgs) in duplicates) {
                    // keep first, delete the rest
                    for (i in 1 until cfgs.size) {
                        val fn = cfgs[i].fileName
                        try {
                            // get current sha then delete from GitHub
                            val fileData = git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn)
                            if (fileData != null) {
                                git.deleteFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_DIR + fn, fileData.sha, "admin: remove duplicate $fn")
                                toRemove.add(fn)
                                deleted++
                            }
                        } catch (_: Exception) {}
                    }
                }

                // update index: remove deleted files
                if (toRemove.isNotEmpty()) {
                    entries.removeAll(toRemove.toSet())
                    val newIndex = entries.joinToString("\n") + "\n"
                    val indexSha = try {
                        git.getFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX)?.sha
                    } catch (_: Exception) { null }
                    git.putFile(AdminConfig.SUB_REPO, AdminConfig.OVPN_INDEX, newIndex, indexSha, "admin: update index after duplicate removal")
                }

                main.post {
                    toast("✅ $deleted فایل تکراری از GitHub حذف شد")
                    render()
                }
            } catch (e: Exception) {
                main.post { toast("❌ خطا: ${e.message ?: ""}") }
            }
        }.start()
    }

    // ------------------------------------------------------------ test connection

    private fun extractRemote(text: String): Pair<String, String> {
        val line = text.lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("remote ") } ?: return "" to ""
        val parts = line.split(Regex("\\s+"))
        return (parts.getOrNull(1) ?: "") to (parts.getOrNull(2) ?: "1194")
    }

    private fun extractAuth(text: String): Pair<String, String> {
        val match = Regex("(?s)<auth-user-pass>(.*?)</auth-user-pass>").find(text) ?: return "" to ""
        val lines = match.groupValues[1].lines().map { it.trim() }.filter { it.isNotEmpty() }
        return (lines.getOrNull(0) ?: "") to (lines.getOrNull(1) ?: "")
    }
}
