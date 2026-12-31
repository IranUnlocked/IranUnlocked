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
        root.addView(t.topBar(this, "Backup"))

        val (scroll, container) = t.scrollContainer(ctx)
        root.addView(scroll)

        // Export section
        container.addView(t.sectionHeader(ctx, "Export"))
        val exportCard = t.card(ctx)
        exportCard.addView(t.actionRow(ctx, "📤", "Export Settings", "Copy settings to clipboard") {
            exportBackup()
        })
        exportCard.addView(t.thinDivider(ctx))
        exportCard.addView(t.actionRow(ctx, "📋", "Share", "Send backup file") {
            shareBackup()
        })
        container.addView(exportCard)

        // Import section
        container.addView(t.sectionHeader(ctx, "Import"))
        val importCard = t.card(ctx)
        importCard.addView(t.actionRow(ctx, "📥", "Import from clipboard", "Restore from copied text") {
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
            text = "Backup includes connection, DNS, WARP, relay, routing and proxy settings. Accounts are not included."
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
                    Toast.makeText(ctx, "Error getting backup", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val json = result.toString(2)
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("backup", json))
                Toast.makeText(ctx, "✓ Backup copied", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun shareBackup() {
        Thread {
            val result = FirefoxApi.backup()
            runOnUiThread {
                if (result == null) {
                    Toast.makeText(ctx, "Error getting backup", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, result.toString(2))
                    putExtra(Intent.EXTRA_SUBJECT, "IranUnlocked Firefox Backup")
                }
                startActivity(Intent.createChooser(intent, "Share backup"))
            }
        }.start()
    }

    private fun importFromClipboard() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        if (text.isNullOrBlank()) {
            Toast.makeText(ctx, "Clipboard is empty", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val json = JSONObject(text)
            // First inspect
            Thread {
                val inspect = FirefoxApi.inspectBackup(json)
                runOnUiThread {
                    val info = inspect?.optString("info", "Valid backup") ?: "Valid backup"
                    AlertDialog.Builder(ctx)
                        .setTitle("Restore Backup")
                        .setMessage("Do you want to import this backup?\n$info")
                        .setPositiveButton("Yes") { _, _ ->
                            Thread {
                                val result = FirefoxApi.importBackup(json)
                                runOnUiThread {
                                    if (result != null && result.optInt("_status", 0) in 200..299) {
                                        Toast.makeText(ctx, "✓ Restored", Toast.LENGTH_SHORT).show()
                                        setResult(RESULT_OK)
                                        finish()
                                    } else {
                                        Toast.makeText(ctx, "Error restoring", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }.start()
                        }
                        .setNegativeButton("No", null)
                        .show()
                }
            }.start()
        } catch (e: Exception) {
            Toast.makeText(ctx, "Invalid format", Toast.LENGTH_SHORT).show()
        }
    }
}
