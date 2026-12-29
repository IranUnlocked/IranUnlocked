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
        root.addView(t.topBar(this, "پشتیبان‌گیری"))

        val (scroll, container) = t.scrollContainer(ctx)
        root.addView(scroll)

        // Export section
        container.addView(t.sectionHeader(ctx, "خروجی"))
        val exportCard = t.card(ctx)
        exportCard.addView(t.actionRow(ctx, "📤", "خروجی تنظیمات", "کپی تنظیمات به کلیپ‌بورد") {
            exportBackup()
        })
        exportCard.addView(t.thinDivider(ctx))
        exportCard.addView(t.actionRow(ctx, "📋", "اشتراک‌گذاری", "ارسال فایل پشتیبان") {
            shareBackup()
        })
        container.addView(exportCard)

        // Import section
        container.addView(t.sectionHeader(ctx, "ورودی"))
        val importCard = t.card(ctx)
        importCard.addView(t.actionRow(ctx, "📥", "ورود از کلیپ‌بورد", "بازیابی از متن کپی‌شده") {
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
            text = "پشتیبان شامل تنظیمات اتصال، DNS، WARP، رله، مسیریابی و پروکسی می‌شود. اکانت‌ها شامل نمی‌شوند."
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
                    Toast.makeText(ctx, "خطا در دریافت پشتیبان", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val json = result.toString(2)
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("backup", json))
                Toast.makeText(ctx, "✓ پشتیبان کپی شد", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun shareBackup() {
        Thread {
            val result = FirefoxApi.backup()
            runOnUiThread {
                if (result == null) {
                    Toast.makeText(ctx, "خطا در دریافت پشتیبان", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, result.toString(2))
                    putExtra(Intent.EXTRA_SUBJECT, "IranUnlocked Firefox Backup")
                }
                startActivity(Intent.createChooser(intent, "اشتراک‌گذاری پشتیبان"))
            }
        }.start()
    }

    private fun importFromClipboard() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        if (text.isNullOrBlank()) {
            Toast.makeText(ctx, "کلیپ‌بورد خالی است", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val json = JSONObject(text)
            // First inspect
            Thread {
                val inspect = FirefoxApi.inspectBackup(json)
                runOnUiThread {
                    val info = inspect?.optString("info", "پشتیبان معتبر") ?: "پشتیبان معتبر"
                    AlertDialog.Builder(ctx)
                        .setTitle("بازیابی پشتیبان")
                        .setMessage("آیا می‌خواهید این پشتیبان را وارد کنید؟\n$info")
                        .setPositiveButton("بله") { _, _ ->
                            Thread {
                                val result = FirefoxApi.importBackup(json)
                                runOnUiThread {
                                    if (result != null && result.optInt("_status", 0) in 200..299) {
                                        Toast.makeText(ctx, "✓ بازیابی شد", Toast.LENGTH_SHORT).show()
                                        setResult(RESULT_OK)
                                        finish()
                                    } else {
                                        Toast.makeText(ctx, "خطا در بازیابی", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }.start()
                        }
                        .setNegativeButton("خیر", null)
                        .show()
                }
            }.start()
        } catch (e: Exception) {
            Toast.makeText(ctx, "فرمت نامعتبر", Toast.LENGTH_SHORT).show()
        }
    }
}
