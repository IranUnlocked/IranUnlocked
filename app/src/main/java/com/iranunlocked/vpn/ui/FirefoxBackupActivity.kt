package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.Context
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import com.iranunlocked.vpn.service.FirefoxApi
import org.json.JSONObject

/**
 * Backup/Restore for Firefox engine — export settings as JSON,
 * import from clipboard or file. Matches Arman backup.dart.
 */
class FirefoxBackupActivity : Activity() {

    private val ctx get() = this as android.content.Context

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirefoxTheme.applySystemBars(this)
        val t = FirefoxTheme

        val root = t.rootLayout(ctx)
        root.addView(t.topBar(this, LocaleHelper.loc("Backup", "پشتیبان‌گیری")))

        val (scroll, container) = t.scrollContainer(ctx)
        root.addView(scroll)

        // Export section
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Export", "خروجی")))
        val exportCard = t.card(ctx)
        exportCard.addView(t.actionRow(ctx, "📤", LocaleHelper.loc("Export Settings", "خروجی تنظیمات"), LocaleHelper.loc("Copy settings to clipboard", "کپی تنظیمات به کلیپ‌بورد")) {
            exportBackup()
        })
        exportCard.addView(t.thinDivider(ctx))
        exportCard.addView(t.actionRow(ctx, "📋", LocaleHelper.loc("Share", "اشتراک‌گذاری"), LocaleHelper.loc("Send backup file", "ارسال فایل پشتیبان")) {
            shareBackup()
        })
        container.addView(exportCard)

        // Import section
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Import", "ورودی")))
        val importCard = t.card(ctx)
        importCard.addView(t.actionRow(ctx, "📥", LocaleHelper.loc("Import from clipboard", "ورود از کلیپ‌بورد"), LocaleHelper.loc("Restore from copied text", "بازیابی از متن کپی‌شده")) {
            importFromClipboard()
        })
        container.addView(importCard)

        // Info
        container.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 16))
        })
        val infoCard = t.card(ctx).apply {
            setPadding(t.dp(ctx, 14), t.dp(ctx, 14), t.dp(ctx, 14), t.dp(ctx, 14))
        }
        infoCard.addView(TextView(ctx).apply {
            text = LocaleHelper.loc("Backup includes connection, DNS, WARP, relay, routing and proxy settings. Accounts are not included.", "پشتیبان شامل تنظیمات اتصال، DNS، WARP، رله، مسیریابی و پروکسی می‌شود. اکانت‌ها شامل نمی‌شوند.")
            textSize = 13f; setTextColor(t.textSecondary(ctx))
            setLineSpacing(0f, 1.3f)
        })
        container.addView(infoCard)

        setContentView(root)
    }

    private fun exportBackup() {
        Thread {
            val result = FirefoxApi.backup()
            runOnUiThread {
                if (result == null) {
                    Toast.makeText(ctx, LocaleHelper.loc("Error getting backup", "خطا در دریافت پشتیبان"), Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val json = result.toString(2)
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("backup", json))
                Toast.makeText(ctx, LocaleHelper.loc("✓ Backup copied", "✓ پشتیبان کپی شد"), Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun shareBackup() {
        Thread {
            val result = FirefoxApi.backup()
            runOnUiThread {
                if (result == null) {
                    Toast.makeText(ctx, LocaleHelper.loc("Error getting backup", "خطا در دریافت پشتیبان"), Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, result.toString(2))
                    putExtra(Intent.EXTRA_SUBJECT, "IranUnlocked Firefox Backup")
                }
                startActivity(Intent.createChooser(intent, LocaleHelper.loc("Share backup", "اشتراک‌گذاری پشتیبان")))
            }
        }.start()
    }

    private fun importFromClipboard() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        if (text.isNullOrBlank()) {
            Toast.makeText(ctx, LocaleHelper.loc("Clipboard is empty", "کلیپ‌بورد خالی است"), Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val json = JSONObject(text)
            // First inspect
            Thread {
                val inspect = FirefoxApi.inspectBackup(json)
                runOnUiThread {
                    val info = inspect?.optString("info", LocaleHelper.loc("Valid backup", "پشتیبان معتبر")) ?: LocaleHelper.loc("Valid backup", "پشتیبان معتبر")
                    AlertDialog.Builder(ctx)
                        .setTitle(LocaleHelper.loc("Restore Backup", "بازیابی پشتیبان"))
                        .setMessage(LocaleHelper.loc("Do you want to import this backup?\n$info", "آیا می‌خواهید این پشتیبان را وارد کنید؟\n$info"))
                        .setPositiveButton(LocaleHelper.loc("Yes", "بله")) { _, _ ->
                            Thread {
                                val result = FirefoxApi.importBackup(json)
                                runOnUiThread {
                                    if (result != null && result.optInt("_status", 0) in 200..299) {
                                        Toast.makeText(ctx, LocaleHelper.loc("✓ Restored", "✓ بازیابی شد"), Toast.LENGTH_SHORT).show()
                                        setResult(RESULT_OK)
                                        finish()
                                    } else {
                                        Toast.makeText(ctx, LocaleHelper.loc("Error restoring", "خطا در بازیابی"), Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }.start()
                        }
                        .setNegativeButton(LocaleHelper.loc("No", "خیر"), null)
                        .show()
                }
            }.start()
        } catch (e: Exception) {
            Toast.makeText(ctx, LocaleHelper.loc("Invalid format", "فرمت نامعتبر"), Toast.LENGTH_SHORT).show()
        }
    }
}
