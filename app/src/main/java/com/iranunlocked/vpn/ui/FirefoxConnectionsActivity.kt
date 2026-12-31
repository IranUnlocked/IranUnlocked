package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import com.iranunlocked.vpn.service.FirefoxApi

/**
 * Active connections view for Firefox engine — shows open/closed proxy connections
 * with destination, route, protocol, traffic, duration.
 * Design matches Arman VPN connections_view.dart.
 */
class FirefoxConnectionsActivity : Activity() {

    private val ctx get() = this as android.content.Context
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var listContainer: LinearLayout
    private var autoRefresh = true

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirefoxTheme.applySystemBars(this)
        val t = FirefoxTheme

        val root = t.rootLayout(ctx)
        root.addView(t.topBar(this, LocaleHelper.loc("Connections", "اتصالات")))

        val (scroll, container) = t.scrollContainer(ctx)
        root.addView(scroll)

        // Clear button
        val clearRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(t.dp(ctx, 8), t.dp(ctx, 4), t.dp(ctx, 8), t.dp(ctx, 4))
        }
        clearRow.addView(TextView(ctx).apply {
            text = LocaleHelper.loc("Clear", "پاک کردن")
            textSize = 13f; setTextColor(t.primaryColor(ctx))
            setPadding(t.dp(ctx, 12), t.dp(ctx, 8), t.dp(ctx, 12), t.dp(ctx, 8))
            setOnClickListener { clearConnections() }
        })
        container.addView(clearRow)

        listContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        container.addView(listContainer)

        setContentView(root)
        refreshConnections()
        startAutoRefresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        autoRefresh = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun startAutoRefresh() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!autoRefresh) return
                refreshConnections()
                handler.postDelayed(this, 2000)
            }
        }, 2000)
    }

    private fun refreshConnections() {
        Thread {
            val result = FirefoxApi.connections()
            runOnUiThread {
                listContainer.removeAllViews()
                if (result == null) {
                    listContainer.addView(FirefoxTheme.emptyText(ctx, LocaleHelper.loc("Failed to fetch", "دریافت نشد")))
                    return@runOnUiThread
                }
                val arr = result.optJSONArray("connections")
                if (arr == null || arr.length() == 0) {
                    listContainer.addView(FirefoxTheme.emptyText(ctx, LocaleHelper.loc("No active connections", "اتصال فعالی وجود ندارد")))
                    return@runOnUiThread
                }

                val t = FirefoxTheme
                val card = t.card(ctx)
                for (i in 0 until arr.length()) {
                    if (i > 0) card.addView(t.thinDivider(ctx))
                    val conn = arr.getJSONObject(i)
                    card.addView(connectionRow(conn))
                }
                listContainer.addView(card)
            }
        }.start()
    }

    private fun connectionRow(conn: org.json.JSONObject): View {
        val t = FirefoxTheme
        val dark = t.isDark(ctx)
        val target = conn.optString("target", "—")
        val route = conn.optString("route", "—")
        val network = conn.optString("network", "")
        val open = conn.optBoolean("open", false)
        val up = conn.optLong("up", 0)
        val down = conn.optLong("down", 0)

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(t.dp(ctx, 14), t.dp(ctx, 10), t.dp(ctx, 14), t.dp(ctx, 10))
            alpha = if (open) 1f else 0.6f
        }

        // Target
        val targetRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (open) {
            targetRow.addView(View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFF4CAF50.toInt())
                }
                layoutParams = LinearLayout.LayoutParams(t.dp(ctx, 8), t.dp(ctx, 8)).apply {
                    marginEnd = t.dp(ctx, 8)
                }
            })
        }
        targetRow.addView(TextView(ctx).apply {
            text = target; textSize = 13f; typeface = Typeface.MONOSPACE
            setTextColor(t.textColor(ctx))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        })

        // Route badge
        val (routeLabel, routeColor) = when (route) {
            "vpn" -> "VPN" to 0xFF4CAF50.toInt()
            "direct" -> LocaleHelper.loc("Direct", "مستقیم") to 0xFF3E8AF0.toInt()
            "warp" -> "WARP" to 0xFFF38020.toInt()
            "blocked" -> LocaleHelper.loc("Blocked", "مسدود") to 0xFF888888.toInt()
            "failed" -> LocaleHelper.loc("Error", "خطا") to 0xFFE53935.toInt()
            else -> route to 0xFF888888.toInt()
        }
        targetRow.addView(TextView(ctx).apply {
            text = routeLabel; textSize = 11f; setTextColor(routeColor)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                setColor((routeColor and 0x00FFFFFF) or 0x24000000)
                cornerRadius = t.dp(ctx, 6).toFloat()
            }
            setPadding(t.dp(ctx, 8), t.dp(ctx, 2), t.dp(ctx, 8), t.dp(ctx, 2))
        })
        row.addView(targetRow)

        // Details line
        val details = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, t.dp(ctx, 4), 0, 0)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        if (network.isNotEmpty()) {
            details.addView(TextView(ctx).apply {
                text = network.uppercase(); textSize = 11f
                setTextColor(t.textSecondary(ctx))
                setPadding(0, 0, t.dp(ctx, 12), 0)
            })
        }
        details.addView(TextView(ctx).apply {
            text = "↑ ${formatBytes(up)}  ↓ ${formatBytes(down)}"
            textSize = 11f; setTextColor(t.textSecondary(ctx))
            typeface = Typeface.MONOSPACE
        })
        row.addView(details)

        return row
    }

    private fun clearConnections() {
        Thread {
            FirefoxApi.clearConnections()
            runOnUiThread { refreshConnections() }
        }.start()
    }

    companion object {
        fun formatBytes(bytes: Long): String {
            return when {
                bytes < 1024 -> "${bytes}B"
                bytes < 1024 * 1024 -> "${"%.1f".format(bytes / 1024.0)}KB"
                bytes < 1024 * 1024 * 1024 -> "${"%.1f".format(bytes / (1024.0 * 1024))}MB"
                else -> "${"%.2f".format(bytes / (1024.0 * 1024 * 1024))}GB"
            }
        }
    }
}
