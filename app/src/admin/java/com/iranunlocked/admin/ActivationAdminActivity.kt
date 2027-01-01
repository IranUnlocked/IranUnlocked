package com.iranunlocked.admin

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.Toast
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.BaseActivity
import com.iranunlocked.vpn.ui.Ui
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar

/**
 * Admin: manage Worker-based activations (list, revoke, extend).
 */
class ActivationAdminActivity : BaseActivity() {

    data class Item(val device: String, val expiresAt: Long, val userId: Long, val firstName: String, val lastName: String, val username: String, val createdAt: Long, val active: Boolean)

    private lateinit var container: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var searchBox: EditText
    private lateinit var bulkBar: LinearLayout
    private val items = mutableListOf<Item>()
    private val selected = mutableSetOf<String>() // device codes
    private var searchQuery = ""
    private var selectMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }
        searchBox = EditText(this).apply {
            hint = "🔍 جستجو (کد دستگاه، آیدی تلگرام)..."
            textSize = 14f
            typeface = Ui.regular(this@ActivationAdminActivity)
            setTextColor(getColor(R.color.text))
            setHintTextColor(getColor(R.color.text_secondary))
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(14), dp(10), dp(14), dp(10))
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
        searchLp.bottomMargin = dp(8)
        root.addView(searchBox, searchLp)

        progress = ProgressBar(this)
        root.addView(progress, LinearLayout.LayoutParams(dp(40), dp(40)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        // Bulk action bar (hidden by default)
        bulkBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
            visibility = View.GONE
        }
        val bulkStyle = { label: String, onClick: () -> Unit ->
            AdminUi.buttonText(this, label, onClick).apply {
                textSize = 12f
                val p = dp(8)
                setPadding(p, dp(6), p, dp(6))
                val lp2 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp2.setMargins(dp(2), 0, dp(2), 0)
                layoutParams = lp2
            }
        }
        bulkBar.addView(bulkStyle("📅 تمدید") { bulkExtend() })
        bulkBar.addView(bulkStyle("❌ لغو") { bulkRevoke() })
        bulkBar.addView(bulkStyle("☑️ همه") { selectAll() })
        bulkBar.addView(bulkStyle("✖ لغو انتخاب") { exitSelectMode() })
        root.addView(bulkBar)

        container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(container, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(screen(R.string.admin_activations, scroll))

        load()
    }

    private fun dp(v: Int) = Ui.dp(this, v.toFloat())

    private fun formatDateTime(epochSec: Long): String {
        val sdf = java.text.SimpleDateFormat("yyyy/MM/dd  HH:mm", java.util.Locale.US)
        sdf.timeZone = java.util.TimeZone.getDefault()
        return sdf.format(java.util.Date(epochSec * 1000))
    }

    private fun load() {
        val workerUrl = AdminStore.workerUrl(this)
        val whSecret = AdminStore.webhookSecret(this)
        if (workerUrl.isEmpty() || whSecret.isEmpty()) {
            progress.visibility = View.GONE
            toast("ابتدا Worker URL و Webhook Secret را در تنظیمات وارد کنید")
            return
        }
        Thread {
            try {
                val conn = AdminStore.adminConn(this, "api/activations")
                conn.connectTimeout = 15000; conn.readTimeout = 15000
                val body = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(body)
                val arr = json.getJSONArray("items")
                items.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    items.add(Item(
                        device = o.getString("device"),
                        expiresAt = o.optLong("expiresAt", 0),
                        userId = o.optLong("userId", 0),
                        firstName = o.optString("firstName", ""),
                        lastName = o.optString("lastName", ""),
                        username = o.optString("username", ""),
                        createdAt = o.optLong("createdAt", 0),
                        active = o.optBoolean("active", false)
                    ))
                }
                main.post {
                    progress.visibility = View.GONE
                    render()
                }
            } catch (e: Exception) {
                main.post {
                    progress.visibility = View.GONE
                    toast("خطا: ${e.message}")
                }
            }
        }.start()
    }

    private fun render() {
        container.removeAllViews()

        // Summary
        val active = items.count { it.active }
        val expired = items.size - active
        val summary = TextView(this).apply {
            text = "کل: ${items.size}  |  فعال: $active  |  منقضی: $expired"
            textSize = 14f
            typeface = Ui.bold(this@ActivationAdminActivity)
            setTextColor(getColor(R.color.text))
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(16))
        }
        container.addView(summary)

        // Filter by search query
        val filtered = if (searchQuery.isEmpty()) items else items.filter { item ->
            item.device.lowercase().contains(searchQuery) ||
            item.userId.toString().contains(searchQuery)
        }

        // Update summary for filtered
        val activeF = filtered.count { it.active }
        val expiredF = filtered.size - activeF
        summary.text = if (searchQuery.isEmpty()) {
            "کل: ${items.size}  |  فعال: $active  |  منقضی: $expired"
        } else {
            "نتایج: ${filtered.size} از ${items.size}  |  فعال: $activeF  |  منقضی: $expiredF"
        }

        // Sort: active first, then by expiry descending
        val sorted = filtered.sortedWith(compareByDescending<Item> { it.active }.thenByDescending { it.expiresAt })
        for (item in sorted) {
            container.addView(createRow(item))
        }
    }

    private fun createRow(item: Item): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(8)

        // Device code with format XXXXX-XXXXX
        val code = if (item.device.length == 10) item.device.substring(0, 5) + "-" + item.device.substring(5) else item.device
        val deviceTv = TextView(this).apply {
            text = code
            textSize = 15f
            typeface = android.graphics.Typeface.MONOSPACE
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(getColor(R.color.text))
        }
        row.addView(deviceTv)

        // Status + expiry
        val now = System.currentTimeMillis() / 1000
        val expStr = if (item.expiresAt > 0) formatDateTime(item.expiresAt) else "—"
        val daysLeft = if (item.expiresAt > now) ((item.expiresAt - now) / 86400).toInt() else 0
        val statusStr = if (item.active) "✅ فعال — تا $expStr ($daysLeft روز)" else "❌ منقضی — $expStr"
        val statusTv = TextView(this).apply {
            text = statusStr
            textSize = 12f
            typeface = Ui.regular(this@ActivationAdminActivity)
            setTextColor(getColor(if (item.active) R.color.good else R.color.bad))
            setPadding(0, dp(4), 0, 0)
        }
        row.addView(statusTv)

        // Telegram user info
        val nameParts = listOfNotNull(
            item.firstName.ifEmpty { null },
            item.lastName.ifEmpty { null }
        )
        val displayName = nameParts.joinToString(" ")
        val userInfo = buildString {
            if (displayName.isNotEmpty()) append(displayName)
            if (item.username.isNotEmpty()) {
                if (isNotEmpty()) append("  •  ")
                append("@${item.username}")
            }
            if (item.userId > 0) {
                if (isNotEmpty()) append("  •  ")
                append("ID: ${item.userId}")
            }
        }
        // activation date (createdAt)
        if (item.createdAt > 0) {
            val createdStr = formatDateTime(item.createdAt)
            val createdTv = TextView(this).apply {
                text = "📅 فعال‌سازی: $createdStr"
                textSize = 11f
                typeface = Ui.regular(this@ActivationAdminActivity)
                setTextColor(getColor(R.color.text_secondary))
                setPadding(0, dp(2), 0, 0)
            }
            row.addView(createdTv)
        }

        if (userInfo.isNotEmpty()) {
            val userTv = TextView(this).apply {
                text = userInfo
                textSize = 12f
                textDirection = View.TEXT_DIRECTION_LTR
                setTextColor(getColor(R.color.text_secondary))
                setPadding(0, dp(2), 0, 0)
            }
            // Tap on user info copies @username (or numeric ID as fallback)
            userTv.setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                if (item.username.isNotEmpty()) {
                    cm.setPrimaryClip(ClipData.newPlainText("Telegram Username", "@${item.username}"))
                    Toast.makeText(this, "یوزرنیم کپی شد: @${item.username}", Toast.LENGTH_SHORT).show()
                } else if (item.userId > 0) {
                    cm.setPrimaryClip(ClipData.newPlainText("Telegram ID", item.userId.toString()))
                    Toast.makeText(this, "آیدی تلگرام کپی شد: ${item.userId}", Toast.LENGTH_SHORT).show()
                }
            }
            row.addView(userTv)
        }

        // Selection indicator
        val checkMark = TextView(this).apply {
            text = if (selected.contains(item.device)) "☑" else ""
            textSize = 18f
            gravity = Gravity.END
            setTextColor(getColor(R.color.text))
        }
        row.addView(checkMark)

        // Click -> menu or toggle selection
        row.setOnClickListener {
            if (selectMode) {
                toggleSelect(item.device)
            } else {
                showMenu(item)
            }
        }
        row.setOnLongClickListener {
            if (!selectMode) {
                selectMode = true
                bulkBar.visibility = View.VISIBLE
            }
            toggleSelect(item.device)
            true
        }
        row.layoutParams = lp
        return row
    }

    private fun toggleSelect(device: String) {
        if (selected.contains(device)) selected.remove(device) else selected.add(device)
        updateBulkBar()
        render()
    }

    private fun updateBulkBar() {
        if (selected.isEmpty() && selectMode) exitSelectMode()
    }

    private fun exitSelectMode() {
        selectMode = false
        selected.clear()
        bulkBar.visibility = View.GONE
        render()
    }

    private fun selectAll() {
        val filtered = if (searchQuery.isEmpty()) items else items.filter { item ->
            item.device.lowercase().contains(searchQuery) || item.userId.toString().contains(searchQuery)
        }
        if (selected.size == filtered.size) {
            selected.clear()
        } else {
            selected.clear()
            selected.addAll(filtered.map { it.device })
        }
        render()
    }

    private fun bulkExtend() {
        if (selected.isEmpty()) return
        val input = android.widget.EditText(this)
        input.hint = "تعداد روز"
        input.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        input.setText("30")
        AlertDialog.Builder(this)
            .setTitle("تمدید ${selected.size} کاربر")
            .setView(input)
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                val days = input.text.toString().toIntOrNull() ?: 30
                bulkExtendRun(days)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun bulkExtendRun(days: Int) {
        val devices = selected.toList()
        progress.visibility = View.VISIBLE
        Thread {
            var ok = 0; var fail = 0
            for (dev in devices) {
                try {
                    val conn = AdminStore.adminConn(this, "api/extend")
                    conn.requestMethod = "POST"
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.doOutput = true
                    conn.connectTimeout = 15000; conn.readTimeout = 15000
                    conn.outputStream.use { it.write("""{"device":"$dev","days":$days}""".toByteArray()) }
                    val body = conn.inputStream.bufferedReader().readText()
                    if (JSONObject(body).optBoolean("ok", false)) ok++ else fail++
                } catch (_: Exception) { fail++ }
            }
            val finalOk = ok; val finalFail = fail
            main.post {
                progress.visibility = View.GONE
                toast("تمدید شد: $finalOk  |  خطا: $finalFail")
                AdminLog.log(this, "تمدید گروهی", "${devices.size} کاربر، $days روز — OK=$finalOk, Fail=$finalFail")
                exitSelectMode()
                load()
            }
        }.start()
    }

    private fun bulkRevoke() {
        if (selected.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("لغو ${selected.size} کاربر")
            .setMessage("فعال‌سازی ${selected.size} کاربر لغو شود؟")
            .setPositiveButton(getString(R.string.ok)) { _, _ -> bulkRevokeRun() }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun bulkRevokeRun() {
        val devices = selected.toList()
        progress.visibility = View.VISIBLE
        Thread {
            var ok = 0; var fail = 0
            for (dev in devices) {
                try {
                    val conn = AdminStore.adminConn(this, "api/revoke")
                    conn.requestMethod = "POST"
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.doOutput = true
                    conn.connectTimeout = 15000; conn.readTimeout = 15000
                    conn.outputStream.use { it.write("""{"device":"$dev"}""".toByteArray()) }
                    val body = conn.inputStream.bufferedReader().readText()
                    if (JSONObject(body).optBoolean("ok", false)) ok++ else fail++
                } catch (_: Exception) { fail++ }
            }
            val finalOk = ok; val finalFail = fail
            main.post {
                progress.visibility = View.GONE
                toast("لغو شد: $finalOk  |  خطا: $finalFail")
                AdminLog.log(this, "لغو گروهی", "${devices.size} کاربر — OK=$finalOk, Fail=$finalFail")
                exitSelectMode()
                load()
            }
        }.start()
    }

    private fun showMenu(item: Item) {
        val code = if (item.device.length == 10) item.device.substring(0, 5) + "-" + item.device.substring(5) else item.device
        val optionsList = mutableListOf(
            getString(R.string.admin_extend_30),
            getString(R.string.admin_extend_custom),
            "📅 تنظیم تاریخ انقضا",
            getString(R.string.admin_revoke)
        )
        if (item.userId > 0) optionsList.add("کپی آیدی تلگرام")
        AlertDialog.Builder(this)
            .setTitle(code)
            .setItems(optionsList.toTypedArray()) { _, w ->
                when (w) {
                    0 -> extend(item, 30)
                    1 -> showExtendDialog(item)
                    2 -> showDatePicker(item)
                    3 -> confirmRevoke(item)
                    4 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Telegram ID", item.userId.toString()))
                        toast("آیدی تلگرام کپی شد: ${item.userId}")
                    }
                }
            }
            .show()
    }

    private fun showExtendDialog(item: Item) {
        val input = android.widget.EditText(this)
        input.hint = "تعداد روز"
        input.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        input.setText("30")
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.admin_extend_custom))
            .setView(input)
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                val days = input.text.toString().toIntOrNull() ?: 30
                extend(item, days)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showDatePicker(item: Item) {
        val cal = Calendar.getInstance()
        // default to current expiry if set
        if (item.expiresAt > 0) cal.timeInMillis = item.expiresAt * 1000
        DatePickerDialog(this, { _, y, m, d ->
            val chosen = Calendar.getInstance()
            chosen.set(y, m, d, 23, 59, 59)
            val expiresAt = chosen.timeInMillis / 1000
            val now = System.currentTimeMillis() / 1000
            if (expiresAt < now) {
                // confirm reducing / setting to past
                AlertDialog.Builder(this)
                    .setTitle("تاریخ گذشته")
                    .setMessage("تاریخ انتخاب‌شده قبل از امروز است. اعتبار کاربر غیرفعال خواهد شد. ادامه می‌دهید؟")
                    .setPositiveButton(getString(R.string.ok)) { _, _ -> setExpiry(item, expiresAt) }
                    .setNegativeButton(getString(R.string.cancel), null)
                    .show()
            } else {
                setExpiry(item, expiresAt)
            }
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun setExpiry(item: Item, expiresAt: Long) {
        Thread {
            try {
                val conn = AdminStore.adminConn(this, "api/extend")
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.connectTimeout = 15000; conn.readTimeout = 15000
                conn.outputStream.use { it.write("""{"device":"${item.device}","expiresAt":$expiresAt}""".toByteArray()) }
                val body = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(body)
                main.post {
                    if (json.optBoolean("ok", false)) {
                        toast("تاریخ انقضا تنظیم شد")
                        AdminLog.log(this, "تنظیم انقضا", "device=${item.device}")
                        load()
                    } else {
                        toast("خطا: ${json.optString("error", "unknown")}")
                    }
                }
            } catch (e: Exception) {
                main.post { toast("خطا: ${e.message}") }
            }
        }.start()
    }

    private fun extend(item: Item, days: Int) {
        Thread {
            try {
                val conn = AdminStore.adminConn(this, "api/extend")
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.connectTimeout = 15000; conn.readTimeout = 15000
                conn.outputStream.use { it.write("""{"device":"${item.device}","days":$days}""".toByteArray()) }
                val body = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(body)
                main.post {
                    if (json.optBoolean("ok", false)) {
                        toast("تمدید شد ($days روز)")
                        AdminLog.log(this, "تمدید فعالسازی", "device=${item.device}, days=$days")
                        load() // reload
                    } else {
                        toast("خطا: ${json.optString("error", "unknown")}")
                    }
                }
            } catch (e: Exception) {
                main.post { toast("خطا: ${e.message}") }
            }
        }.start()
    }

    private fun confirmRevoke(item: Item) {
        val code = if (item.device.length == 10) item.device.substring(0, 5) + "-" + item.device.substring(5) else item.device
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.admin_revoke))
            .setMessage("فعال‌سازی $code لغو شود؟")
            .setPositiveButton(getString(R.string.ok)) { _, _ -> revoke(item) }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun revoke(item: Item) {
        Thread {
            try {
                val conn = AdminStore.adminConn(this, "api/revoke")
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.connectTimeout = 15000; conn.readTimeout = 15000
                conn.outputStream.use { it.write("""{"device":"${item.device}"}""".toByteArray()) }
                val body = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(body)
                main.post {
                    if (json.optBoolean("ok", false)) {
                        toast("لغو شد")
                        AdminLog.log(this, "لغو فعالسازی", "device=${item.device}")
                        load() // reload
                    } else {
                        toast("خطا")
                    }
                }
            } catch (e: Exception) {
                main.post { toast("خطا: ${e.message}") }
            }
        }.start()
    }
}
