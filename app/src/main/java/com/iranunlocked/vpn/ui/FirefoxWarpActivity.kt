package com.iranunlocked.vpn.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import com.iranunlocked.vpn.service.FirefoxApi
import org.json.JSONObject

/**
 * WARP status and test activity — matches Arman warp_details.dart.
 * Shows WARP state, path (network → WARP → exit), test, log.
 */
class FirefoxWarpActivity : Activity() {

    private val ctx get() = this as android.content.Context
    private val handler = Handler(Looper.getMainLooper())
    private var autoRefresh = true
    private lateinit var contentContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val t = FirefoxTheme

        val root = t.rootLayout(ctx)
        root.addView(t.topBar(this, "WARP"))

        val (scroll, container) = t.scrollContainer(ctx)
        root.addView(scroll)

        contentContainer = container
        setContentView(root)

        refreshWarp()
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
                refreshWarp()
                handler.postDelayed(this, 5000)
            }
        }, 5000)
    }

    private fun refreshWarp() {
        Thread {
            val result = FirefoxApi.warpStatus()
            runOnUiThread { buildUI(result) }
        }.start()
    }

    private fun buildUI(warp: JSONObject?) {
        val t = FirefoxTheme
        contentContainer.removeAllViews()

        if (warp == null) {
            contentContainer.addView(stateCard("WARP در دسترس نیست", "", 0xFF888888.toInt(), false))
            return
        }

        val available = warp.optBoolean("available", false)
        val on = warp.optBoolean("on", false)
        val only = warp.optBoolean("only", false)
        val active = warp.optBoolean("active", false)

        if (!available) {
            contentContainer.addView(stateCard("WARP در دسترس نیست", "", 0xFF888888.toInt(), false))
            return
        }

        // Status card
        val statusText = when {
            active -> "فعال و متصل"
            on || only -> "فعال — در حال اتصال"
            else -> "غیرفعال"
        }
        val statusColor = when {
            active -> 0xFFF38020.toInt() // WARP orange
            on || only -> t.primaryColor(ctx)
            else -> 0xFF888888.toInt()
        }
        contentContainer.addView(stateCard(statusText, "", statusColor, active || on))

        // Path visualization
        if (on || only || active) {
            contentContainer.addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 12))
            })

            val pathCard = t.card(ctx).apply {
                setPadding(t.dp(ctx, 14), t.dp(ctx, 12), t.dp(ctx, 14), t.dp(ctx, 12))
            }
            pathCard.addView(TextView(ctx).apply {
                text = "مسیر اتصال"; textSize = 14f; setTextColor(t.textColor(ctx))
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, t.dp(ctx, 12))
            })

            // Network step
            val network = warp.optString("network", "")
            val networkCountry = warp.optString("network_country", "")
            pathCard.addView(pathStep("شبکه", if (network.isEmpty()) "—" else network, true, 0xFF4CAF50.toInt()))

            // WARP step
            val colo = warp.optString("colo", "")
            val coloName = warp.optString("colo_name", colo)
            val latency = warp.optString("latency", "")
            pathCard.addView(pathStep("WARP", if (coloName.isEmpty()) "—" else coloName,
                active, 0xFFF38020.toInt(), latency))

            contentContainer.addView(pathCard)

            // Test button
            contentContainer.addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 8))
            })
            contentContainer.addView(t.primaryButton(ctx, "تست WARP") { runWarpTest() })
        }

        // WARP log
        val lines = warp.optJSONArray("lines")
        if (lines != null && lines.length() > 0) {
            contentContainer.addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 12))
            })
            contentContainer.addView(t.sectionHeader(ctx, "لاگ WARP"))
            val logCard = t.card(ctx)
            val logText = StringBuilder()
            for (i in 0 until lines.length()) {
                if (logText.isNotEmpty()) logText.append("\n")
                logText.append(lines.getString(i))
            }
            logCard.addView(TextView(ctx).apply {
                text = logText.toString(); textSize = 11f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(t.textColor(ctx))
                setPadding(t.dp(ctx, 10), t.dp(ctx, 10), t.dp(ctx, 10), t.dp(ctx, 10))
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            })
            contentContainer.addView(logCard)
        }
    }

    private fun stateCard(title: String, detail: String, color: Int, active: Boolean): View {
        val t = FirefoxTheme
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor((color and 0x00FFFFFF) or 0x1A000000)
                cornerRadius = t.dp(ctx, 16).toFloat()
            }
            setPadding(t.dp(ctx, 14), t.dp(ctx, 14), t.dp(ctx, 14), t.dp(ctx, 14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = t.dp(ctx, 8) }
        }
        // Icon circle
        container.addView(View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor((color and 0x00FFFFFF) or 0x28000000)
            }
            layoutParams = LinearLayout.LayoutParams(t.dp(ctx, 42), t.dp(ctx, 42)).apply {
                marginEnd = t.dp(ctx, 14)
            }
        })
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(ctx).apply {
            text = title; textSize = 15f; setTextColor(color)
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        if (detail.isNotEmpty()) {
            col.addView(TextView(ctx).apply {
                text = detail; textSize = 12f; setTextColor(t.textSecondary(ctx))
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            })
        }
        container.addView(col)
        return container
    }

    private fun pathStep(label: String, value: String, lit: Boolean, color: Int, detail: String = ""): View {
        val t = FirefoxTheme
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, t.dp(ctx, 12))
        }
        // Dot
        row.addView(View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (lit) color else t.textSecondary(ctx))
            }
            layoutParams = LinearLayout.LayoutParams(t.dp(ctx, 12), t.dp(ctx, 12)).apply {
                marginEnd = t.dp(ctx, 12)
                topMargin = t.dp(ctx, 4)
            }
        })
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(ctx).apply {
            text = label; textSize = 11f; setTextColor(t.textSecondary(ctx))
        })
        col.addView(TextView(ctx).apply {
            text = value; textSize = 14f
            setTextColor(if (lit) t.textColor(ctx) else t.textSecondary(ctx))
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        })
        if (detail.isNotEmpty()) {
            col.addView(TextView(ctx).apply {
                text = detail; textSize = 11f; setTextColor(t.textSecondary(ctx))
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            })
        }
        row.addView(col)
        return row
    }

    private fun runWarpTest() {
        val t = FirefoxTheme
        // Add testing indicator
        contentContainer.addView(t.emptyText(ctx, "در حال تست..."))

        Thread {
            val result = FirefoxApi.warpTest()
            runOnUiThread {
                refreshWarp() // Rebuild everything with test result
                if (result != null) {
                    val ok = result.optBoolean("ok", false)
                    if (ok) {
                        val country = result.optString("country", "")
                        val ms = result.optInt("ms", 0)
                        val ip = result.optString("ip", "")
                        val colo = result.optString("colo", "")
                        Toast.makeText(ctx, "✓ WARP: $country  ${ms}ms  $ip", Toast.LENGTH_LONG).show()
                    } else {
                        val error = result.optString("error", "خطای ناشناخته")
                        Toast.makeText(ctx, "✗ $error", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.start()
    }
}
