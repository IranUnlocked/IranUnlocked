package com.iranunlocked.vpn.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.service.FirefoxApi
import org.json.JSONObject

/**
 * Server/location selection for the Firefox engine.
 * Fetches available locations from the Go core's /api/locations endpoint
 * and lets the user pick one. Shows ping latency when available.
 */
class FirefoxServersActivity : Activity() {

    private lateinit var store: Store
    private lateinit var listContainer: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store.get(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF1A1A2E.toInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // ---- Title bar
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(0xFF16213E.toInt())
            layoutDirection = View.LAYOUT_DIRECTION_RTL

            addView(ImageButton(this@FirefoxServersActivity).apply {
                setImageResource(R.drawable.ic_back)
                setColorFilter(Color.WHITE)
                setBackgroundColor(0)
                setOnClickListener { finish() }
            })
            addView(TextView(this@FirefoxServersActivity).apply {
                text = "انتخاب سرور"
                textSize = 16f
                setTextColor(Color.WHITE)
                setPadding(dp(8), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            // Ping button
            addView(Button(this@FirefoxServersActivity).apply {
                text = "تست سرعت"
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(0xFF0F3460.toInt())
                setPadding(dp(12), dp(4), dp(12), dp(4))
                setOnClickListener { runPing() }
            })
        })

        // ---- Progress
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
        }
        root.addView(progressBar)

        // ---- Status
        statusText = TextView(this).apply {
            text = "در حال دریافت لیست سرورها..."
            textSize = 12f
            setTextColor(0xFFFF6633.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        root.addView(statusText)

        // ---- Scrollable list
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(48))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        setContentView(root)

        // Load locations
        loadLocations()
    }

    private fun loadLocations() {
        progressBar.visibility = View.VISIBLE
        statusText.text = "در حال دریافت لیست سرورها..."

        Thread {
            val result = FirefoxApi.locations()
            runOnUiThread {
                progressBar.visibility = View.GONE
                if (result == null) {
                    statusText.text = "خطا: هسته Firefox در حال اجرا نیست"
                    statusText.setTextColor(Color.RED)
                    addNoAccountHint()
                    return@runOnUiThread
                }

                val locations = result.optJSONArray("locations")
                if (locations == null || locations.length() == 0) {
                    statusText.text = "سرور یافت نشد — ابتدا یک اکانت اضافه کنید"
                    addNoAccountHint()
                    return@runOnUiThread
                }

                statusText.text = "${locations.length()} سرور موجود"
                statusText.setTextColor(0xFF4CAF50.toInt())
                renderLocations(locations)
            }
        }.start()
    }

    private fun addNoAccountHint() {
        listContainer.removeAllViews()
        listContainer.addView(TextView(this).apply {
            text = "برای دریافت لیست سرورها، ابتدا از تنظیمات Firefox یک اکانت اضافه کنید."
            textSize = 14f
            setTextColor(0xFFCCCCCC.toInt())
            setPadding(dp(16), dp(24), dp(16), dp(24))
            gravity = Gravity.CENTER
        })
    }

    private fun renderLocations(locations: org.json.JSONArray) {
        listContainer.removeAllViews()
        val current = store.firefoxRoutingCountry

        // "Recommended" option
        addLocationRow("", "پیشنهادی (خودکار)", "🌐", 0, current.isEmpty())
        // "Fastest" option
        addLocationRow("fastest", "سریع‌ترین", "⚡", 0, current == "fastest")

        // Divider
        listContainer.addView(View(this).apply {
            setBackgroundColor(0x33FFFFFF)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = dp(8); bottomMargin = dp(8)
            }
        })

        for (i in 0 until locations.length()) {
            val loc = locations.getJSONObject(i)
            val code = loc.optString("code", "")
            val name = loc.optString("name", code)
            val city = loc.optString("city", "")
            val ping = loc.optInt("ping_ms", 0)
            val flag = countryFlag(code)
            val label = if (city.isNotEmpty()) "$name ($city)" else name
            addLocationRow(code, label, flag, ping, code.equals(current, ignoreCase = true))
        }
    }

    private fun addLocationRow(code: String, name: String, flag: String, pingMs: Int, selected: Boolean) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(if (selected) 0x33FF6633 else 0x11FFFFFF)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(2) }

            setOnClickListener { selectLocation(code) }
        }

        // Flag
        row.addView(TextView(this).apply {
            text = flag; textSize = 20f
            setPadding(0, 0, dp(8), 0)
        })

        // Name
        row.addView(TextView(this).apply {
            text = name; textSize = 14f
            setTextColor(if (selected) 0xFFFF6633.toInt() else Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        // Ping
        if (pingMs > 0) {
            row.addView(TextView(this).apply {
                text = "${pingMs}ms"
                textSize = 12f
                setTextColor(when {
                    pingMs < 100 -> 0xFF4CAF50.toInt()
                    pingMs < 300 -> 0xFFFF9800.toInt()
                    else -> 0xFFF44336.toInt()
                })
            })
        }

        // Selected indicator
        if (selected) {
            row.addView(TextView(this).apply {
                text = " ✓"; textSize = 16f
                setTextColor(0xFFFF6633.toInt())
            })
        }

        listContainer.addView(row)
    }

    private fun selectLocation(code: String) {
        statusText.text = "در حال تغییر سرور..."
        statusText.setTextColor(0xFFFF6633.toInt())
        progressBar.visibility = View.VISIBLE

        Thread {
            val result = FirefoxApi.setLocation(code)
            runOnUiThread {
                progressBar.visibility = View.GONE
                if (result != null && result.optInt("_status") in 200..299) {
                    store.firefoxRoutingCountry = code
                    Toast.makeText(this, "✓ سرور تغییر کرد", Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                    finish()
                } else {
                    statusText.text = "خطا در تغییر سرور"
                    statusText.setTextColor(Color.RED)
                }
            }
        }.start()
    }

    private fun runPing() {
        statusText.text = "در حال تست سرعت سرورها..."
        statusText.setTextColor(0xFFFF6633.toInt())
        progressBar.visibility = View.VISIBLE

        Thread {
            FirefoxApi.pingLocations()
            // Wait a moment for pings to complete, then reload
            Thread.sleep(3000)
            runOnUiThread { loadLocations() }
        }.start()
    }

    /** Convert country code to emoji flag. */
    private fun countryFlag(code: String): String {
        if (code.length != 2) return "🌐"
        val first = 0x1F1E6 + (code[0].uppercaseChar() - 'A')
        val second = 0x1F1E6 + (code[1].uppercaseChar() - 'A')
        return String(intArrayOf(first, second), 0, 2)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
