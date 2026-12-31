package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.Context
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.service.FirefoxApi
import org.json.JSONArray
import org.json.JSONObject

/**
 * Full account management for Firefox engine — matches Arman VPN features:
 * - List accounts with quota bars
 * - Enable/disable, activate, reorder, remove
 * - Auto-switch threshold setting
 * - Add new account (browser sign-in)
 * - Data usage summary per account
 */
class FirefoxAccountsActivity : Activity() {

    private lateinit var store: Store
    private lateinit var listContainer: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private var accountsData: JSONArray? = null
    private var thresholdPercent: Int = 95

    private fun isDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private val bgColor get() = if (isDark()) 0xFF121212.toInt() else getColor(R.color.bg)
    private val cardColor get() = if (isDark()) 0xFF1E1E1E.toInt() else getColor(R.color.card)
    private val textColor get() = if (isDark()) Color.WHITE else getColor(R.color.text)
    private val subTextColor get() = if (isDark()) 0xFF888888.toInt() else getColor(R.color.text_secondary)
    private val dividerColor get() = if (isDark()) 0x1AFFFFFF else getColor(R.color.divider)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirefoxTheme.applySystemBars(this)
        store = Store.get(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // ---- Top bar
        val topBar = RelativeLayout(this).apply { setPadding(dp(4), dp(8), dp(4), dp(8)) }
        topBar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(Color.WHITE); setBackgroundColor(0)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { finish() }
        }, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT, RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.ALIGN_PARENT_START); addRule(RelativeLayout.CENTER_VERTICAL) })

        topBar.addView(TextView(this).apply {
            text = LocaleHelper.loc("Accounts", "اکانت‌ها"); textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        }, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT, RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.CENTER_IN_PARENT) })

        // Add account button in top bar
        topBar.addView(TextView(this).apply {
            text = "➕"; textSize = 20f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { showAddAccountWarning() }
        }, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT, RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.ALIGN_PARENT_END); addRule(RelativeLayout.CENTER_VERTICAL) })

        root.addView(topBar)

        // Progress
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2))
            indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFF7C4DFF.toInt())
        }
        root.addView(progressBar)

        // Status
        statusText = TextView(this).apply {
            textSize = 13f; setTextColor(0xFF888888.toInt())
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        root.addView(statusText)

        // Scroll
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(80))
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        setContentView(root)
        loadAccounts()
    }

    private fun loadAccounts() {
        progressBar.visibility = View.VISIBLE
        statusText.text = LocaleHelper.loc("Fetching...", "در حال دریافت...")

        Thread {
            val result = FirefoxApi.accounts()
            runOnUiThread {
                progressBar.visibility = View.GONE
                if (result != null) {
                    accountsData = result.optJSONArray("accounts")
                    thresholdPercent = result.optInt("switch_threshold_percent", 95)
                }

                val apiCount = accountsData?.length() ?: 0
                if (apiCount == 0) {
                    // API returned null/empty — fallback to local accounts
                    val localAccounts = store.firefoxAccounts()
                    if (localAccounts.isNotEmpty()) {
                        val arr = org.json.JSONArray()
                        localAccounts.forEach { acc ->
                            arr.put(org.json.JSONObject().apply {
                                put("id", acc.token)
                                put("email", acc.email)
                                put("enabled", acc.enabled)
                            })
                        }
                        accountsData = arr
                    }
                }
                val count = accountsData?.length() ?: 0
                statusText.text = if (count == 0) LocaleHelper.loc("No accounts added", "اکانتی اضافه نشده") else LocaleHelper.loc("$count accounts", "$count اکانت")
                renderAccounts()
            }
        }.start()
    }

    private fun refreshFromLocal() {
        val localAccounts = store.firefoxAccounts()
        val arr = org.json.JSONArray()
        localAccounts.forEach { acc ->
            arr.put(org.json.JSONObject().apply {
                put("id", acc.token)
                put("email", acc.email)
                put("enabled", acc.enabled)
            })
        }
        accountsData = arr
        val count = arr.length()
        statusText.text = if (count == 0) LocaleHelper.loc("No accounts added", "اکانتی اضافه نشده") else LocaleHelper.loc("$count accounts", "$count اکانت")
        renderAccounts()
    }

    private fun showEmptyState() {
        listContainer.removeAllViews()
        val c = card()
        c.addView(TextView(this).apply {
            text = LocaleHelper.loc("To use Firefox VPN, first add a Firefox account.\n\n", "برای استفاده از Firefox VPN ابتدا یک اکانت Firefox اضافه کنید.\n\n") +
                    LocaleHelper.loc("If you don't have an account, create one at accounts.firefox.com.", "اگر اکانت ندارید از accounts.firefox.com بسازید.")
            textSize = 14f; setTextColor(subTextColor)
            setPadding(dp(16), dp(20), dp(16), dp(12))
            gravity = Gravity.CENTER
        })
        c.addView(actionButton(LocaleHelper.loc("Add Account", "افزودن اکانت")) { showAddAccountWarning() })
        listContainer.addView(c)
    }

    private fun renderAccounts() {
        listContainer.removeAllViews()
        val accounts = accountsData ?: return

        if (accounts.length() == 0) {
            showEmptyState()
            return
        }

        for (i in 0 until accounts.length()) {
            val acc = accounts.getJSONObject(i)
            listContainer.addView(buildAccountCard(acc, i, accounts.length()))
        }

        // ---- Auto-switch threshold (only if >1 account)
        if (accounts.length() > 1) {
            listContainer.addView(sectionHeader(LocaleHelper.loc("Auto Switch", "سوییچ خودکار")))
            val thresholdCard = card()
            thresholdCard.addView(buildThresholdRow())
            thresholdCard.addView(thinDivider())
            thresholdCard.addView(TextView(this).apply {
                text = LocaleHelper.loc("When an account reaches its usage threshold, it switches to the next account.", "وقتی مصرف هر اکانت به آستانه تعیین‌شده برسد، به اکانت بعدی سوییچ می‌شود.")
                textSize = 12f; setTextColor(subTextColor)
                setPadding(dp(14), dp(8), dp(14), dp(12))
            })
            listContainer.addView(thresholdCard)
        }

        // ---- Data usage link
        listContainer.addView(sectionHeader(LocaleHelper.loc("Data Usage", "مصرف داده")))
        val usageCard = card()
        usageCard.addView(actionRowNav("📊", LocaleHelper.loc("View Data Usage", "مشاهده مصرف داده"), LocaleHelper.loc("Daily Details", "جزئیات روزانه")) {
            startActivity(Intent(this, FirefoxUsageActivity::class.java))
        })
        listContainer.addView(usageCard)

        // ---- Info note
        listContainer.addView(infoNote(
            LocaleHelper.loc("Each account has a separate monthly quota. ", "هر اکانت سهمیه ماهانه جداگانه دارد. ") +
            LocaleHelper.loc("By adding multiple accounts, you'll have more data available.", "با افزودن چند اکانت، حجم بیشتری در اختیار خواهید داشت.")
        ))
    }

    private fun buildAccountCard(acc: JSONObject, index: Int, total: Int): View {
        val id = acc.optString("id", "")
        val email = acc.optString("email", id)
        val name = acc.optString("name", email)
        val enabled = acc.optBoolean("enabled", true)
        val active = acc.optBoolean("active", false)
        val position = acc.optInt("position", index + 1)
        val status = acc.optString("status", "ready")
        val reason = acc.optString("reason", "")
        val usage = acc.optJSONObject("usage")

        val c = card()

        // Active border
        if (active) {
            c.background = GradientDrawable().apply {
                setColor(cardColor)
                cornerRadius = dp(12).toFloat()
                setStroke(2, 0xFF7C4DFF.toInt())
            }
        }

        // ---- Header row: position + name + status pill
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(4))
        }

        // Position number
        headerRow.addView(TextView(this).apply {
            text = "$position"
            textSize = 16f; setTextColor(0xFF7C4DFF.toInt())
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(10) }
            background = GradientDrawable().apply {
                setStroke(1, 0xFF7C4DFF.toInt())
                cornerRadius = dp(14).toFloat()
                setColor(0x117C4DFF)
            }
        })

        // Name + email column
        val nameCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        nameCol.addView(TextView(this).apply {
            text = name; textSize = 14f
            setTextColor(if (enabled) textColor else subTextColor)
            maxLines = 1
        })
        if (name != email && email.isNotEmpty()) {
            nameCol.addView(TextView(this).apply {
                text = email; textSize = 11f; setTextColor(subTextColor)
                maxLines = 1
            })
        }
        headerRow.addView(nameCol)

        // Status pill
        headerRow.addView(statusPill(active, enabled, status))
        c.addView(headerRow)

        // Reason text
        if (reason.isNotEmpty()) {
            c.addView(TextView(this).apply {
                text = reason; textSize = 12f; setTextColor(0xFFFF9800.toInt())
                setPadding(dp(52), dp(0), dp(14), dp(4))
            })
        }

        // ---- Usage bar
        if (usage != null) {
            val usedBytes = usage.optLong("used_bytes", 0)
            val limitBytes = usage.optLong("limit_bytes", 0)
            val unlimited = usage.optBoolean("unlimited", false)
            val resetAt = usage.optString("reset_at", "")

            c.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4)) })

            if (unlimited) {
                c.addView(quotaBar(100.0, true))
                c.addView(TextView(this).apply {
                    text = LocaleHelper.loc("∞ Unlimited", "∞ نامحدود")
                    textSize = 12f; setTextColor(0xFF7C4DFF.toInt())
                    setPadding(dp(52), dp(4), dp(14), dp(4))
                })
            } else if (limitBytes > 0) {
                val percent = (usedBytes.toDouble() / limitBytes * 100).coerceIn(0.0, 100.0)
                c.addView(quotaBar(percent, false))
                val usedStr = formatBytes(usedBytes)
                val limitStr = formatBytes(limitBytes)
                var label = LocaleHelper.loc("$usedStr of $limitStr", "$usedStr از $limitStr")
                if (resetAt.isNotEmpty()) label += LocaleHelper.loc(" · Reset ${resetAt.take(10)}", " · بازنشانی ${resetAt.take(10)}")
                c.addView(TextView(this).apply {
                    text = label; textSize = 11f; setTextColor(subTextColor)
                    setPadding(dp(52), dp(4), dp(14), dp(4))
                })
            }
        }

        // ---- Action buttons
        c.addView(thinDivider())
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(8))
        }

        // Enable/disable switch
        val sw = Switch(this).apply { isChecked = enabled }
        sw.setOnCheckedChangeListener { _, v ->
            // Save locally first — works regardless of core status
            val accounts = store.firefoxAccounts().toMutableList()
            val idx = accounts.indexOfFirst { it.token == id }
            if (idx >= 0) {
                accounts[idx] = accounts[idx].copy(enabled = v)
                store.saveFirefoxAccounts(accounts)
            }
            // Also notify Go core if running (best effort)
            Thread { FirefoxApi.enableAccount(id, v) }.start()
            // Refresh UI from local store (don't re-fetch API — it may return stale data)
            refreshFromLocal()
        }
        actionsRow.addView(sw)

        actionsRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        // Activate button
        if (!active && enabled && status == "ready") {
            actionsRow.addView(smallButton(LocaleHelper.loc("Activation", "فعال‌سازی")) {
                Thread {
                    FirefoxApi.activateAccount(id)
                    runOnUiThread { loadAccounts() }
                }.start()
            })
        }

        // Move up
        if (index > 0) {
            actionsRow.addView(TextView(this).apply {
                text = "▲"; textSize = 16f; setTextColor(subTextColor)
                setPadding(dp(10), dp(4), dp(4), dp(4))
                setOnClickListener { moveAccount(index, index - 1) }
            })
        }
        // Move down
        if (index < total - 1) {
            actionsRow.addView(TextView(this).apply {
                text = "▼"; textSize = 16f; setTextColor(subTextColor)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                setOnClickListener { moveAccount(index, index + 1) }
            })
        }

        // Delete
        actionsRow.addView(TextView(this).apply {
            text = "🗑"; textSize = 16f
            setPadding(dp(10), dp(4), dp(4), dp(4))
            setOnClickListener { confirmRemove(id, name) }
        })

        c.addView(actionsRow)
        return c
    }

    private fun moveAccount(from: Int, to: Int) {
        val accounts = accountsData ?: return
        val ids = mutableListOf<String>()
        for (i in 0 until accounts.length()) ids.add(accounts.getJSONObject(i).optString("id", ""))
        val item = ids.removeAt(from)
        ids.add(to, item)
        Thread {
            FirefoxApi.orderAccounts(ids)
            runOnUiThread { loadAccounts() }
        }.start()
    }

    private fun confirmRemove(id: String, name: String) {
        AlertDialog.Builder(this)
            .setTitle(LocaleHelper.loc("Delete Account", "حذف اکانت"))
            .setMessage(LocaleHelper.loc("Are you sure you want to delete $name?", "آیا از حذف $name مطمئنید؟"))
            .setPositiveButton(LocaleHelper.loc("Delete", "حذف")) { _, _ ->
                Thread {
                    FirefoxApi.removeAccount(id)
                    // Also remove from local file
                    val local = store.firefoxAccounts().toMutableList()
                    local.removeAll { it.email == name || it.token == id }
                    store.saveFirefoxAccounts(local)
                    runOnUiThread { loadAccounts() }
                }.start()
            }
            .setNegativeButton(LocaleHelper.loc("Cancel", "انصراف"), null)
            .show()
    }

    private fun buildThresholdRow(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(8))
        }
        row.addView(TextView(this).apply {
            text = "🔄"; textSize = 18f
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(10) }
            gravity = Gravity.CENTER
        })
        row.addView(TextView(this).apply {
            text = LocaleHelper.loc("Switch Threshold", "آستانه سوییچ"); textSize = 14f; setTextColor(textColor)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(this).apply {
            text = "${thresholdPercent}%"; textSize = 14f; setTextColor(0xFF7C4DFF.toInt())
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                setStroke(1, 0xFF7C4DFF.toInt())
                cornerRadius = dp(10).toFloat(); setColor(0)
            }
            setOnClickListener { showThresholdDialog() }
        })
        return row
    }

    private fun showThresholdDialog() {
        val input = EditText(this).apply {
            setText("$thresholdPercent")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle(LocaleHelper.loc("Auto Switch Threshold (%)", "آستانه سوییچ خودکار (%)"))
            .setMessage(LocaleHelper.loc("When an account reaches this percentage of usage, it switches to the next account.", "وقتی مصرف هر اکانت به این درصد برسد، به اکانت بعدی سوییچ می‌شود."))
            .setView(input)
            .setPositiveButton(LocaleHelper.loc("Save", "ذخیره")) { _, _ ->
                val value = input.text.toString().toIntOrNull() ?: 95
                val clamped = value.coerceIn(1, 100)
                Thread {
                    val settings = FirefoxApi.getSettings()
                    if (settings != null) {
                        val accounts = settings.optJSONObject("accounts") ?: JSONObject()
                        accounts.put("switch_threshold_percent", clamped)
                        settings.put("accounts", accounts)
                        FirefoxApi.putSettings(settings)
                    }
                    runOnUiThread {
                        thresholdPercent = clamped
                        loadAccounts()
                    }
                }.start()
            }
            .setNegativeButton(LocaleHelper.loc("Cancel", "انصراف"), null)
            .show()
    }

    // ---- Quota bar

    private fun quotaBar(percent: Double, unlimited: Boolean): View {
        val outer = FrameLayout(this).apply {
            setPadding(dp(52), dp(0), dp(14), dp(0))
        }
        val track = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(6))
            background = GradientDrawable().apply {
                setColor(if (isDark()) 0xFF2A2A2A.toInt() else 0xFFE0E0E0.toInt()); cornerRadius = dp(3).toFloat()
            }
        }
        outer.addView(track)

        val fillColor = when {
            unlimited -> 0xFF7C4DFF.toInt()
            percent > 90 -> 0xFFF44336.toInt()
            percent > 70 -> 0xFFFF9800.toInt()
            else -> 0xFF4CAF50.toInt()
        }
        val fill = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                0, dp(6) // width set after layout
            )
            background = GradientDrawable().apply {
                setColor(fillColor); cornerRadius = dp(3).toFloat()
            }
        }
        outer.addView(fill)
        outer.post {
            val w = track.width
            fill.layoutParams.width = (w * (if (unlimited) 100.0 else percent) / 100.0).toInt().coerceAtLeast(dp(2))
            fill.requestLayout()
        }

        // Threshold marker
        if (!unlimited && thresholdPercent in 1..99) {
            val marker = View(this).apply {
                setBackgroundColor(0xAAFFFFFF.toInt())
                layoutParams = FrameLayout.LayoutParams(dp(1), dp(10))
            }
            outer.addView(marker)
            outer.post {
                val x = (track.width * thresholdPercent / 100.0).toInt()
                marker.translationX = x.toFloat()
                marker.translationY = -dp(2).toFloat()
            }
        }

        return outer
    }

    // ---- Status pill

    private fun statusPill(active: Boolean, enabled: Boolean, status: String): View {
        val (text, color) = when {
            !enabled -> LocaleHelper.loc("Disabled", "غیرفعال") to subTextColor
            active -> LocaleHelper.loc("Active ⚡", "فعال ⚡") to 0xFF4CAF50.toInt()
            status == "ready" -> LocaleHelper.loc("Ready", "آماده") to 0xFF7C4DFF.toInt()
            status == "reauth_required" -> LocaleHelper.loc("Sign-in required", "نیاز به ورود") to 0xFFF44336.toInt()
            status == "reserved" -> LocaleHelper.loc("Reserved", "رزرو") to 0xFFFF9800.toInt()
            else -> status to subTextColor
        }
        return TextView(this).apply {
            this.text = text; textSize = 11f; setTextColor(color)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                setStroke(1, color); cornerRadius = dp(10).toFloat(); setColor(0x11FFFFFF)
            }
        }
    }

    // ---- UI helpers

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes >= 1L shl 30 -> String.format("%.1f GB", bytes.toDouble() / (1L shl 30))
            bytes >= 1L shl 20 -> String.format("%.1f MB", bytes.toDouble() / (1L shl 20))
            bytes >= 1L shl 10 -> String.format("%.0f KB", bytes.toDouble() / (1L shl 10))
            else -> "$bytes B"
        }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(cardColor); cornerRadius = dp(12).toFloat()
            if (!isDark()) setStroke(1, dividerColor)
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
    }

    private fun thinDivider(): View = View(this).apply {
        setBackgroundColor(dividerColor)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
            marginStart = dp(16); marginEnd = dp(16)
        }
    }

    private fun sectionHeader(text: String): TextView = TextView(this).apply {
        this.text = text; textSize = 13f; setTextColor(subTextColor)
        setPadding(dp(16), dp(14), dp(16), dp(4))
    }

    private fun actionRowNav(icon: String, title: String, subtitle: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setOnClickListener { onClick() }
        }
        row.addView(TextView(this).apply { text = icon; textSize = 20f; setPadding(0, 0, dp(12), 0) })
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply { text = title; textSize = 14f; setTextColor(textColor) })
        col.addView(TextView(this).apply { text = subtitle; textSize = 12f; setTextColor(subTextColor) })
        row.addView(col)
        row.addView(TextView(this).apply { text = "›"; textSize = 20f; setTextColor(subTextColor) })
        return row
    }

    private fun actionButton(text: String, onClick: () -> Unit): View {
        return TextView(this).apply {
            this.text = text; textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(12))
            background = GradientDrawable().apply {
                setColor(0xFF7C4DFF.toInt()); cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(14), dp(4), dp(14), dp(14)) }
            setOnClickListener { onClick() }
        }
    }

    private fun smallButton(text: String, onClick: () -> Unit): View {
        return TextView(this).apply {
            this.text = text; textSize = 12f; setTextColor(0xFF7C4DFF.toInt())
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                setStroke(1, 0xFF7C4DFF.toInt()); cornerRadius = dp(10).toFloat(); setColor(0)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun infoNote(text: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        addView(TextView(this@FirefoxAccountsActivity).apply {
            this.text = "ℹ️"; textSize = 14f; setPadding(0, 0, dp(8), 0)
        })
        addView(TextView(this@FirefoxAccountsActivity).apply {
            this.text = text; textSize = 12f; setTextColor(subTextColor)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK) loadAccounts()
    }

    private fun showAddAccountWarning() {
        val prefs = getSharedPreferences("firefox_prefs", Context.MODE_PRIVATE)
        val warned = prefs.getBoolean("login_warning_shown", false)
        if (warned) {
            startActivityForResult(Intent(this, FirefoxLoginActivity::class.java), 1001)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(LocaleHelper.loc("⚠️ Warning", "⚠️ هشدار"))
            .setMessage(LocaleHelper.loc("It is recommended not to use your main Mozilla/Firefox account.\n\nUsing this service may result in your account being blocked by Firefox.\n\nPlease create a new, separate account.", "توصیه می‌شود از اکانت اصلی Mozilla/Firefox خود استفاده نکنید.\n\nاستفاده از این سرویس ممکن است منجر به مسدود شدن اکانت شما از سمت Firefox شود.\n\nلطفاً یک اکانت جدید و جداگانه بسازید."))
            .setPositiveButton(LocaleHelper.loc("Got it, continue", "متوجه شدم، ادامه")) { _, _ ->
                prefs.edit().putBoolean("login_warning_shown", true).apply()
                startActivityForResult(Intent(this, FirefoxLoginActivity::class.java), 1001)
            }
            .setNegativeButton(LocaleHelper.loc("Cancel", "انصراف"), null)
            .show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
