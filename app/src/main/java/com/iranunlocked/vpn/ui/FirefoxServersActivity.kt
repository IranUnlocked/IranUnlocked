package com.iranunlocked.vpn.ui

import android.app.Activity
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

/**
 * Server/location selection for the Firefox engine.
 * Design matches Arman VPN style: card-based rows with flags,
 * ping chips, and a clean Material look.
 */
class FirefoxServersActivity : Activity() {

    private lateinit var store: Store
    private lateinit var listContainer: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var testBtn: TextView
    private var locations: JSONArray? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store.get(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF121212.toInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // ---- Top bar
        val topBar = RelativeLayout(this).apply {
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        // Back button
        val backBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(Color.WHITE)
            setBackgroundColor(0)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            id = android.R.id.button1
            setOnClickListener { finish() }
        }
        topBar.addView(backBtn, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT,
            RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.ALIGN_PARENT_START); addRule(RelativeLayout.CENTER_VERTICAL) })

        // Title
        topBar.addView(TextView(this).apply {
            text = "سرور"
            textSize = 18f; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT,
            RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.CENTER_IN_PARENT) })

        root.addView(topBar)

        // ---- Progress
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2))
            indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFF7C4DFF.toInt())
        }
        root.addView(progressBar)

        // ---- Status / test bar
        val statusBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        statusText = TextView(this).apply {
            textSize = 13f; setTextColor(0xFF9E9E9E.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusBar.addView(statusText)
        testBtn = TextView(this).apply {
            text = "تست تأخیر"
            textSize = 13f; setTextColor(0xFF7C4DFF.toInt())
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setStroke(1, 0xFF7C4DFF.toInt())
                cornerRadius = dp(16).toFloat()
                setColor(0)
            }
            setOnClickListener { runPing() }
        }
        statusBar.addView(testBtn)
        root.addView(statusBar)

        // ---- Scrollable list
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(80))
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        setContentView(root)
        loadLocations()
    }

    private fun loadLocations() {
        progressBar.visibility = View.VISIBLE
        statusText.text = "در حال دریافت..."

        Thread {
            val result = FirefoxApi.locations()
            runOnUiThread {
                progressBar.visibility = View.GONE
                if (result == null) {
                    statusText.text = "هسته Firefox فعال نیست"
                    addHint("برای مشاهده سرورها ابتدا یک اکانت Firefox اضافه کرده و متصل شوید.")
                    return@runOnUiThread
                }

                locations = result.optJSONArray("locations")
                if (locations == null || locations!!.length() == 0) {
                    statusText.text = "سرور یافت نشد"
                    addHint("ابتدا از تنظیمات Firefox یک اکانت اضافه کنید.")
                    return@runOnUiThread
                }

                statusText.text = "${locations!!.length()} سرور"
                renderLocations()
            }
        }.start()
    }

    private fun addHint(text: String) {
        listContainer.removeAllViews()
        listContainer.addView(card().apply {
            addView(TextView(this@FirefoxServersActivity).apply {
                this.text = text
                textSize = 14f; setTextColor(0xFFBBBBBB.toInt())
                setPadding(dp(16), dp(20), dp(16), dp(20))
                gravity = Gravity.CENTER
            })
        })
    }

    private fun renderLocations() {
        listContainer.removeAllViews()
        val current = store.firefoxRoutingCountry.lowercase()

        // ---- Top card: Recommended + Fastest
        val topCard = card()
        topCard.addView(choiceRow("🌐", "پیشنهادی", "انتخاب خودکار Mozilla", 0, current.isEmpty()) {
            selectLocation("")
        })
        topCard.addView(thinDivider())
        topCard.addView(choiceRow("⚡", "سریع‌ترین", "کمترین تأخیر", 0, current == "fastest") {
            selectLocation("fastest")
        })
        listContainer.addView(topCard)

        // ---- Section header
        listContainer.addView(sectionHeader("مکان‌ها"))

        // ---- Locations card
        val locs = locations ?: return
        val locsCard = card()
        for (i in 0 until locs.length()) {
            if (i > 0) locsCard.addView(thinDivider())
            val loc = locs.getJSONObject(i)
            val code = loc.optString("code", "")
            val name = loc.optString("name", code)
            val city = loc.optString("city", "")
            val ping = loc.optInt("ping_ms", 0)
            val flag = countryFlag(code)
            val subtitle = if (city.isNotEmpty() && city != name) city else null

            locsCard.addView(choiceRow(flag, name, subtitle, ping, code.equals(current, true)) {
                selectLocation(code)
            })
        }
        listContainer.addView(locsCard)
    }

    private fun choiceRow(icon: String, title: String, subtitle: String?, pingMs: Int,
                          selected: Boolean, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            if (selected) setBackgroundColor(0x157C4DFF)
            setOnClickListener { onClick() }
        }

        // Flag/icon
        row.addView(TextView(this).apply {
            text = icon; textSize = 22f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginEnd = dp(12)
            }
        })

        // Text column
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = title; textSize = 15f
            setTextColor(if (selected) 0xFF7C4DFF.toInt() else Color.WHITE)
        })
        if (subtitle != null) {
            col.addView(TextView(this).apply {
                text = subtitle; textSize = 12f
                setTextColor(0xFF888888.toInt())
            })
        }
        row.addView(col)

        // Ping chip
        if (pingMs > 0) {
            row.addView(pingChip(pingMs))
        }

        // Selected check
        if (selected) {
            row.addView(TextView(this).apply {
                text = "✓"; textSize = 18f
                setTextColor(0xFF7C4DFF.toInt())
                setPadding(dp(8), 0, 0, 0)
            })
        }

        return row
    }

    private fun pingChip(ms: Int): View {
        val color = when {
            ms < 100 -> 0xFF4CAF50.toInt()
            ms < 250 -> 0xFFFF9800.toInt()
            else -> 0xFFF44336.toInt()
        }
        return TextView(this).apply {
            text = "${ms}ms"
            textSize = 11f; setTextColor(color)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                setStroke(1, color)
                cornerRadius = dp(10).toFloat()
                setColor(0)
            }
        }
    }

    private fun selectLocation(code: String) {
        statusText.text = "در حال تغییر..."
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
                    statusText.setTextColor(0xFFF44336.toInt())
                }
            }
        }.start()
    }

    private fun runPing() {
        statusText.text = "تست تأخیر..."
        statusText.setTextColor(0xFF9E9E9E.toInt())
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

    // ---- UI helpers

    private fun card(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF1E1E1E.toInt())
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
    }

    private fun thinDivider(): View {
        return View(this).apply {
            setBackgroundColor(0x1AFFFFFF)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1
            ).apply { marginStart = dp(62) }
        }
    }

    private fun sectionHeader(text: String): TextView {
        return TextView(this).apply {
            this.text = text; textSize = 13f
            setTextColor(0xFF888888.toInt())
            setPadding(dp(16), dp(12), dp(16), dp(4))
        }
    }

    private fun countryFlag(code: String): String {
        if (code.length != 2) return "🌐"
        val first = 0x1F1E6 + (code[0].uppercaseChar() - 'A')
        val second = 0x1F1E6 + (code[1].uppercaseChar() - 'A')
        return String(intArrayOf(first, second), 0, 2)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
