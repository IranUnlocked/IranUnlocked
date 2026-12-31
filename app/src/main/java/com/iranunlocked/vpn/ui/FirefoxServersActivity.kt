package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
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

/**
 * Server/location selection for the Firefox engine.
 * Redesigned to match Arman VPN style: section headers, radio buttons,
 * colored icon badges, green ping chips.
 */
class FirefoxServersActivity : Activity() {

    private lateinit var store: Store
    private lateinit var listContainer: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var answeredText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var testBtn: LinearLayout
    private var locations: JSONArray? = null
    private var pingRan = false
    private val ctx get() = this as android.content.Context
    private val t get() = FirefoxTheme

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirefoxTheme.applySystemBars(this)
        store = Store.get(this)

        val root = t.rootLayout(ctx)
        root.addView(t.topBar(this, "Servers"))

        // ---- Progress
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 2))
            indeterminateTintList = ColorStateList.valueOf(t.primaryColor(ctx))
        }
        root.addView(progressBar)

        // ---- Scrollable list
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(t.dp(ctx, 16), 0, t.dp(ctx, 16), t.dp(ctx, 80))
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        setContentView(root)
        loadLocations()
    }

    private fun loadLocations() {
        progressBar.visibility = View.VISIBLE
        listContainer.removeAllViews()

        // Placeholder while loading
        listContainer.addView(sectionHeader("Auto"))
        listContainer.addView(t.card(ctx).apply {
            addView(t.emptyText(ctx, "Fetching..."))
        })

        Thread {
            val tag = "FirefoxServers"
            // Ensure Go core is running in main process so API is reachable
            val dataDir = java.io.File(filesDir, "firefox-data").absolutePath
            java.io.File(dataDir).mkdirs()
            FirefoxApi.ensureCoreRunning(dataDir)
            var result = FirefoxApi.locations()
            android.util.Log.d(tag, "API locations result: ${if (result != null) "OK (${result.toString().length} chars)" else "null"}")
            // Cache successful result; fallback to cache when core not running
            if (result != null) {
                store.cacheFirefoxLocations(result.toString())
            } else {
                val cached = store.cachedFirefoxLocations()
                android.util.Log.d(tag, "Cache fallback: ${if (cached != null) "OK (${cached.length} chars)" else "null"}")
                if (cached != null) {
                    try { result = org.json.JSONObject(cached) } catch (_: Exception) {}
                }
            }
            runOnUiThread {
                progressBar.visibility = View.GONE
                if (result == null) {
                    listContainer.removeAllViews()
                    listContainer.addView(sectionHeader("Auto"))
                    listContainer.addView(t.card(ctx).apply {
                        addView(t.emptyText(ctx, "Firefox core is not active\nTo view servers, first add a Firefox account and connect."))
                    })
                    return@runOnUiThread
                }

                locations = result.optJSONArray("locations")
                if (locations == null || locations!!.length() == 0) {
                    listContainer.removeAllViews()
                    listContainer.addView(sectionHeader("Auto"))
                    listContainer.addView(t.card(ctx).apply {
                        addView(t.emptyText(ctx, "No servers found\nFirst add a Firefox account from Firefox Settings and connect."))
                    })
                    return@runOnUiThread
                }

                renderLocations()

                // Auto-ping only on first load, not after ping refresh
                if (!pingRan && FirefoxApi.isAvailable()) {
                    pingRan = true
                    runPing()
                }
            }
        }.start()
    }

    private fun renderLocations() {
        listContainer.removeAllViews()
        val current = store.firefoxRoutingCountry.lowercase()

        // ============ Automatic section ============
        listContainer.addView(sectionHeader("Auto"))

        val topCard = t.card(ctx)

        // Recommended row
        topCard.addView(autoRow(
            iconText = "✦", iconBg = 0xFFE8E0F0.toInt(), iconFg = 0xFF6B4FA0.toInt(),
            darkIconBg = 0xFF2A2540.toInt(), darkIconFg = 0xFFB09CE0.toInt(),
            title = "Recommended",
            subtitle = "Mozilla selects the best location.",
            selected = current.isEmpty()
        ) { selectLocation("") })

        topCard.addView(t.thinDivider(ctx))

        // Fastest row
        topCard.addView(autoRow(
            iconText = "⚡", iconBg = 0xFFFDE8F0.toInt(), iconFg = 0xFFD04080.toInt(),
            darkIconBg = 0xFF3A1A2A.toInt(), darkIconFg = 0xFFF080A0.toInt(),
            title = "Fastest",
            subtitle = "Location with the lowest latency per connection.",
            selected = current == "fastest"
        ) { selectLocation("fastest") })

        listContainer.addView(topCard)

        // ============ Locations section ============
        val locs = locations ?: return

        // Sort locations by ping (lowest first, 0=no ping → at the end)
        val sorted = (0 until locs.length()).map { locs.getJSONObject(it) }
            .sortedWith(compareBy {
                val p = it.optInt("ping_ms", 0)
                if (p <= 0) Int.MAX_VALUE else p
            })
        val sortedArray = JSONArray(sorted)
        locations = sortedArray

        val totalCount = sortedArray.length()
        var answeredCount = 0
        for (i in 0 until totalCount) {
            if (sortedArray.getJSONObject(i).optInt("ping_ms", 0) > 0) answeredCount++
        }

        // Section header with "Test real delay" button
        listContainer.addView(locationsSectionHeader(answeredCount, totalCount))

        // Locations card
        val locsCard = t.card(ctx)
        for (i in 0 until totalCount) {
            if (i > 0) locsCard.addView(t.thinDivider(ctx))
            val loc = sortedArray.getJSONObject(i)
            val code = loc.optString("code", "")
            val name = loc.optString("name", code)
            val ping = loc.optInt("ping_ms", 0)
            val flag = countryFlag(code)

            locsCard.addView(locationRow(flag, name, ping, code.equals(current, true)) {
                selectLocation(code)
            })
        }
        listContainer.addView(locsCard)
    }

    // ---- Section header (like "Automatic", "Locations")
    private fun sectionHeader(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(t.primaryColor(ctx))
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(t.dp(ctx, 4), t.dp(ctx, 20), 0, t.dp(ctx, 8))
        }
    }

    // ---- Locations section header with test button
    private fun locationsSectionHeader(answered: Int, total: Int): LinearLayout {
        val dark = t.isDark(ctx)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, t.dp(ctx, 8), 0, 0)
        }

        // Row: "Locations" + "Test real delay"
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(t.dp(ctx, 4), t.dp(ctx, 12), t.dp(ctx, 4), t.dp(ctx, 4))
        }

        row.addView(TextView(this).apply {
            text = "Locations"
            textSize = 14f
            setTextColor(t.primaryColor(ctx))
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        // Test button with icon
        testBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(t.dp(ctx, 8), t.dp(ctx, 4), t.dp(ctx, 8), t.dp(ctx, 4))
            setOnClickListener { runPing() }
        }
        testBtn.addView(TextView(this).apply {
            text = "↻"
            textSize = 16f
            setTextColor(t.textColor(ctx))
            setPadding(0, 0, t.dp(ctx, 4), 0)
        })
        testBtn.addView(TextView(this).apply {
            text = "Test Real Latency"
            textSize = 13f
            setTextColor(t.textColor(ctx))
        })
        row.addView(testBtn)
        header.addView(row)

        // Answered count
        if (answered > 0 || total > 0) {
            answeredText = TextView(this).apply {
                text = "$answered of $total answered"
                textSize = 12f
                setTextColor(t.textSecondary(ctx))
                setPadding(t.dp(ctx, 4), 0, 0, t.dp(ctx, 8))
            }
            header.addView(answeredText)
        }

        return header
    }

    // ---- Auto row (Recommended / Fastest) with colored icon badge
    private fun autoRow(iconText: String, iconBg: Int, iconFg: Int,
                        darkIconBg: Int, darkIconFg: Int,
                        title: String, subtitle: String,
                        selected: Boolean, onClick: () -> Unit): View {
        val dark = t.isDark(ctx)
        val primary = t.primaryColor(ctx)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(t.dp(ctx, 14), t.dp(ctx, 14), t.dp(ctx, 14), t.dp(ctx, 14))
            setOnClickListener { onClick() }
        }

        // Colored icon badge
        val iconSize = t.dp(ctx, 42)
        row.addView(TextView(this).apply {
            text = iconText; textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(if (dark) darkIconFg else iconFg)
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                marginEnd = t.dp(ctx, 12)
            }
            background = GradientDrawable().apply {
                cornerRadius = t.dp(ctx, 12).toFloat()
                setColor(if (dark) darkIconBg else iconBg)
            }
        })

        // Text column
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = title; textSize = 15f
            setTextColor(t.textColor(ctx))
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = subtitle; textSize = 12f
            setTextColor(t.textSecondary(ctx))
            setPadding(0, t.dp(ctx, 2), 0, 0)
        })
        row.addView(col)

        // Radio button
        row.addView(radioCircle(selected))

        return row
    }

    // ---- Location row (flag + name + ping + radio)
    private fun locationRow(flag: String, name: String, pingMs: Int,
                            selected: Boolean, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(t.dp(ctx, 14), t.dp(ctx, 13), t.dp(ctx, 14), t.dp(ctx, 13))
            setOnClickListener { onClick() }
        }

        // Flag
        row.addView(TextView(this).apply {
            text = flag; textSize = 24f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(t.dp(ctx, 40), t.dp(ctx, 32)).apply {
                marginEnd = t.dp(ctx, 10)
            }
        })

        // Name
        row.addView(TextView(this).apply {
            text = name; textSize = 15f
            setTextColor(t.textColor(ctx))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        // Ping chip (green filled)
        if (pingMs > 0) {
            row.addView(pingChip(pingMs))
        }

        // Radio button
        row.addView(radioCircle(selected).apply {
            (layoutParams as? LinearLayout.LayoutParams)?.marginStart = t.dp(ctx, 10)
        })

        return row
    }

    // ---- Radio circle (outline when off, filled when selected)
    private fun radioCircle(selected: Boolean): View {
        val size = t.dp(ctx, 22)
        val primary = t.primaryColor(ctx)
        val dark = t.isDark(ctx)
        return FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(size, size)
            if (selected) {
                // Outer circle
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0)
                    setStroke(t.dp(ctx, 2), primary)
                }
                // Inner dot
                val dot = View(this@FirefoxServersActivity).apply {
                    val dotSize = t.dp(ctx, 10)
                    layoutParams = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(primary)
                    }
                }
                addView(dot)
            } else {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0)
                    setStroke(t.dp(ctx, 2), if (dark) 0xFF555560.toInt() else 0xFFBBBBC4.toInt())
                }
            }
        }
    }

    // ---- Ping chip (green filled badge like Arman)
    private fun pingChip(ms: Int): View {
        val chipBg: Int
        val chipFg: Int
        val dark = t.isDark(ctx)
        when {
            ms < 200 -> {
                chipBg = if (dark) 0xFF1A3A28.toInt() else 0xFFE6F7EE.toInt()
                chipFg = if (dark) 0xFF5DD89A.toInt() else 0xFF2E8B57.toInt()
            }
            ms < 400 -> {
                chipBg = if (dark) 0xFF3A3018.toInt() else 0xFFFFF3E0.toInt()
                chipFg = if (dark) 0xFFFFB74D.toInt() else 0xFFE68A00.toInt()
            }
            else -> {
                chipBg = if (dark) 0xFF3A1A1A.toInt() else 0xFFFDE8E8.toInt()
                chipFg = if (dark) 0xFFEF5350.toInt() else 0xFFD32F2F.toInt()
            }
        }
        return TextView(this).apply {
            text = "$ms ms"
            textSize = 12f; setTextColor(chipFg)
            setPadding(t.dp(ctx, 10), t.dp(ctx, 4), t.dp(ctx, 10), t.dp(ctx, 4))
            background = GradientDrawable().apply {
                cornerRadius = t.dp(ctx, 12).toFloat()
                setColor(chipBg)
            }
        }
    }

    private fun selectLocation(code: String) {
        progressBar.visibility = View.VISIBLE

        Thread {
            val result = if (FirefoxApi.isAvailable()) FirefoxApi.setLocation(code) else null
            runOnUiThread {
                progressBar.visibility = View.GONE
                if (result != null && result.optInt("_status") in 200..299) {
                    store.firefoxRoutingCountry = code
                    Toast.makeText(this, "✓ Server changed", Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                    finish()
                } else if (result == null) {
                    // Core not running — save locally, will apply on next connect
                    store.firefoxRoutingCountry = code
                    Toast.makeText(this, "✓ Server saved (applied on next connection)", Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                    finish()
                } else {
                    Toast.makeText(this, "Error changing server", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun runPing() {
        progressBar.visibility = View.VISIBLE
        testBtn.isEnabled = false
        testBtn.alpha = 0.5f

        Thread {
            FirefoxApi.pingLocations()
            Thread.sleep(4000)
            runOnUiThread {
                testBtn.isEnabled = true
                testBtn.alpha = 1f
                loadLocations()
            }
        }.start()
    }

    private fun countryFlag(code: String): String {
        if (code.length != 2) return "🌐"
        val first = 0x1F1E6 + (code[0].uppercaseChar() - 'A')
        val second = 0x1F1E6 + (code[1].uppercaseChar() - 'A')
        return String(intArrayOf(first, second), 0, 2)
    }
}
