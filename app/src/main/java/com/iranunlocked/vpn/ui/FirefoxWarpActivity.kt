package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import com.iranunlocked.vpn.service.FirefoxApi
import org.json.JSONObject

/**
 * WARP settings and status activity — matches Arman's WARP page.
 * Shows: WARP description + mode, full WARP settings form (SNI, endpoint,
 * transport, obfuscation, scan mode, TLS fingerprint, fragment, IP version,
 * MTU), test WARP button, WARP log.
 */
class FirefoxWarpActivity : Activity() {

    private val ctx get() = this as android.content.Context
    private val t get() = FirefoxTheme
    private val handler = Handler(Looper.getMainLooper())
    private var autoRefresh = true
    private lateinit var contentContainer: LinearLayout
    private lateinit var logContainer: LinearLayout
    private lateinit var logText: TextView

    // Current settings loaded from API
    private var currentSettings: JSONObject? = null
    private var warpData: JSONObject? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirefoxTheme.applySystemBars(this)

        val root = t.rootLayout(ctx)
        root.addView(t.topBar(this, "WARP"))

        val (scroll, container) = t.scrollContainer(ctx)
        root.addView(scroll)

        contentContainer = container
        setContentView(root)

        loadData()
    }

    override fun onDestroy() {
        super.onDestroy()
        autoRefresh = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun loadData() {
        Thread {
            val settings = FirefoxApi.getSettings()
            val warp = FirefoxApi.warpStatus()
            runOnUiThread {
                currentSettings = settings
                warpData = warp
                buildUI()
                startLogRefresh()
            }
        }.start()
    }

    private fun startLogRefresh() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!autoRefresh) return
                Thread {
                    val w = FirefoxApi.warpStatus()
                    runOnUiThread {
                        if (w != null) {
                            warpData = w
                            updateLog()
                        }
                    }
                }.start()
                handler.postDelayed(this, 5000)
            }
        }, 5000)
    }

    private fun buildUI() {
        contentContainer.removeAllViews()
        val network = currentSettings?.optJSONObject("network")
        val warp = warpData

        // ---- WARP description card ----
        val descCard = t.card(ctx).apply {
            setPadding(t.dp(ctx, 16), t.dp(ctx, 16), t.dp(ctx, 16), t.dp(ctx, 16))
        }
        descCard.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(ctx).apply {
                text = "☁️"; textSize = 20f
                setPadding(0, 0, t.dp(ctx, 10), 0)
            })
            addView(TextView(ctx).apply {
                text = "WARP"; textSize = 16f
                setTextColor(t.textColor(ctx))
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
        })
        descCard.addView(TextView(ctx).apply {
            text = LocaleHelper.loc("When your network blocks Mozilla, connection is made through Cloudflare WARP.", "وقتی شبکه شما موزیلا را مسدود می‌کند، اتصال از طریق WARP کلادفلر انجام می‌شود.")
            textSize = 13f; setTextColor(t.textSecondary(ctx))
            setLineSpacing(0f, 1.3f)
            setPadding(0, t.dp(ctx, 8), 0, t.dp(ctx, 12))
        })

        // WARP mode selector
        val warpEnabled = network?.optBoolean("warp_enabled", false) ?: false
        val modeOptions = listOf("auto" to LocaleHelper.loc("Auto", "خودکار"), "on" to LocaleHelper.loc("On", "روشن"), "off" to LocaleHelper.loc("Off", "خاموش"))
        val currentMode = when {
            network?.optBoolean("warp_only", false) == true -> "on"
            warpEnabled -> "auto"
            else -> "off"
        }
        descCard.addView(modeRow(LocaleHelper.loc("WARP Mode", "حالت WARP"), modeOptions, currentMode) { selected ->
            saveNetworkField("warp_enabled", selected != "off")
            saveNetworkField("warp_only", selected == "on")
        })
        contentContainer.addView(descCard)

        // ---- WARP Settings card ----
        contentContainer.addView(spacer(12))
        contentContainer.addView(t.sectionHeader(ctx, LocaleHelper.loc("⚙️  WARP Settings", "⚙️  تنظیمات WARP")))

        val settingsCard = t.card(ctx).apply {
            setPadding(t.dp(ctx, 16), t.dp(ctx, 16), t.dp(ctx, 16), t.dp(ctx, 16))
        }

        // SNI field with suggested names
        val sniNames = warp?.optJSONArray("sni_names")
        val currentSni = network?.optString("warp_sni", "") ?: ""
        val sniInput = outlinedInput("SNI", currentSni, "android.chat.openai.com")
        settingsCard.addView(sniInput)

        // Suggested SNI chips
        if (sniNames != null && sniNames.length() > 0) {
            settingsCard.addView(TextView(ctx).apply {
                text = LocaleHelper.loc("Suggested names", "نام‌های پیشنهادی")
                textSize = 12f; setTextColor(t.textSecondary(ctx))
                setPadding(0, t.dp(ctx, 4), 0, t.dp(ctx, 6))
            })
            val chipFlow = FlowLayout(ctx)
            for (i in 0 until sniNames.length()) {
                val name = sniNames.getString(i)
                chipFlow.addView(sniChip(name, name == currentSni) {
                    (sniInput.tag as? EditText)?.setText(name)
                })
            }
            settingsCard.addView(chipFlow)
        }

        settingsCard.addView(spacer(12))

        // Endpoint
        val currentEndpoint = network?.optString("warp_endpoint", "") ?: ""
        val endpointInput = outlinedInput("Endpoint", currentEndpoint, "162.159.198.2:443")
        settingsCard.addView(endpointInput)
        settingsCard.addView(spacer(12))

        // Transport dropdown
        val transportOptions = listOf("" to "HTTP/2", "h3" to "HTTP/3 (QUIC)")
        val currentTransport = network?.optString("warp_transport", "") ?: ""
        settingsCard.addView(outlinedDropdown("Transport", transportOptions, currentTransport))
        settingsCard.addView(spacer(12))

        // Obfuscation profile (Way) — only for HTTP/3
        val ways = warp?.optJSONArray("ways")
        val waysList = mutableListOf("" to LocaleHelper.loc("Auto", "خودکار"))
        if (ways != null) {
            for (i in 0 until ways.length()) {
                val w = ways.getString(i)
                waysList.add(w to w.replaceFirstChar { it.uppercase() })
            }
        } else {
            waysList.addAll(listOf("sni" to "SNI", "plain" to "Plain",
                "fragment" to "Fragment", "fragment-fine" to "Fragment Fine"))
        }
        val currentWay = network?.optString("warp_way", "") ?: ""
        val obfDropdown = outlinedDropdown("Obfuscation profile", waysList, currentWay)
        settingsCard.addView(obfDropdown)
        settingsCard.addView(TextView(ctx).apply {
            text = "HTTP/3 only"; textSize = 11f; setTextColor(t.textSecondary(ctx))
            setPadding(t.dp(ctx, 4), 0, 0, 0)
        })
        settingsCard.addView(spacer(12))

        // Scan mode
        val scanOptions = listOf(
            "" to "Turbo", "balanced" to "Balanced", "thorough" to "Thorough",
            "verified" to "Verified", "ironclad" to "Ironclad"
        )
        val currentScan = network?.optString("warp_scan", "") ?: ""
        settingsCard.addView(outlinedDropdown("Scan mode", scanOptions, currentScan))
        settingsCard.addView(spacer(12))

        // TLS fingerprint
        val fpOptions = listOf("" to "Default", "chrome" to "Chrome", "firefox" to "Firefox")
        val currentFp = network?.optString("warp_fingerprint", "") ?: ""
        settingsCard.addView(outlinedDropdown("TLS fingerprint", fpOptions, currentFp))
        settingsCard.addView(spacer(12))

        // Fragment
        val fragOptions = listOf("" to LocaleHelper.loc("Auto", "خودکار"), "sni" to "SNI", "firstbyte" to "FirstByte",
            "record" to "Record", "off" to LocaleHelper.loc("Off", "خاموش"))
        val currentFrag = network?.optString("warp_noize", "") ?: ""
        settingsCard.addView(outlinedDropdown("Fragment", fragOptions, currentFrag))
        settingsCard.addView(spacer(12))

        // IP version
        val ipOptions = listOf("" to "Automatic", "v4" to "IPv4", "v6" to "IPv6", "both" to "Both")
        val currentIp = network?.optString("warp_ip", "") ?: ""
        settingsCard.addView(outlinedDropdown("IP version", ipOptions, currentIp))
        settingsCard.addView(spacer(12))

        // MTU
        val currentMtu = network?.optInt("warp_mtu", 1280) ?: 1280
        val mtuInput = outlinedInput("MTU", if (currentMtu > 0) currentMtu.toString() else "1280", "1280",
            InputType.TYPE_CLASS_NUMBER)
        settingsCard.addView(mtuInput)

        // Save button
        settingsCard.addView(spacer(16))
        val saveRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        saveRow.addView(Button(ctx).apply {
            text = "Save"
            textSize = 14f
            isAllCaps = false
            setTextColor(t.textSecondary(ctx))
            background = GradientDrawable().apply {
                setColor(t.chipOff(ctx))
                cornerRadius = t.dp(ctx, 8).toFloat()
                if (!t.isDark(ctx)) setStroke(1, t.cardBorder(ctx))
            }
            setPadding(t.dp(ctx, 24), t.dp(ctx, 10), t.dp(ctx, 24), t.dp(ctx, 10))
            setOnClickListener { saveAllSettings(sniInput, endpointInput, mtuInput) }
        })
        settingsCard.addView(saveRow)

        contentContainer.addView(settingsCard)

        // ---- Test WARP button ----
        contentContainer.addView(spacer(12))
        contentContainer.addView(t.primaryButton(ctx, "🔍  Test WARP") { runWarpTest() })

        // ---- WARP log ----
        contentContainer.addView(spacer(12))

        val logHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, t.dp(ctx, 6))
        }
        logHeader.addView(TextView(ctx).apply {
            text = "📋  WARP log"; textSize = 14f
            setTextColor(t.textColor(ctx))
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        // Copy button
        logHeader.addView(ImageButton(ctx).apply {
            setImageResource(android.R.drawable.ic_menu_share)
            setBackgroundColor(Color.TRANSPARENT)
            setColorFilter(t.textSecondary(ctx))
            setPadding(t.dp(ctx, 8), t.dp(ctx, 8), t.dp(ctx, 8), t.dp(ctx, 8))
            setOnClickListener { copyLog() }
            contentDescription = LocaleHelper.loc("Copy", "کپی")
        })
        // Clear button
        logHeader.addView(ImageButton(ctx).apply {
            setImageResource(android.R.drawable.ic_menu_delete)
            setBackgroundColor(Color.TRANSPARENT)
            setColorFilter(t.textSecondary(ctx))
            setPadding(t.dp(ctx, 8), t.dp(ctx, 8), t.dp(ctx, 8), t.dp(ctx, 8))
            setOnClickListener { clearLog() }
            contentDescription = LocaleHelper.loc("Clear", "پاک کردن")
        })
        contentContainer.addView(logHeader)

        val logCard = t.card(ctx)
        logText = TextView(ctx).apply {
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(t.textColor(ctx))
            setPadding(t.dp(ctx, 10), t.dp(ctx, 10), t.dp(ctx, 10), t.dp(ctx, 10))
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        logCard.addView(logText)
        contentContainer.addView(logCard)

        updateLog()
    }

    // ---- UI helpers ----

    private fun spacer(dp: Int): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, dp))
    }

    private fun outlinedInput(label: String, value: String, hint: String,
                              type: Int = InputType.TYPE_CLASS_TEXT): View {
        val container = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val input = EditText(ctx).apply {
            setText(value)
            setHint(hint)
            textSize = 15f
            inputType = type
            setTextColor(t.textColor(ctx))
            setHintTextColor(t.textSecondary(ctx))
            setPadding(t.dp(ctx, 14), t.dp(ctx, 20), t.dp(ctx, 14), t.dp(ctx, 10))
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = t.dp(ctx, 6).toFloat()
                setStroke(1, t.cardBorder(ctx))
            }
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            tag = label  // used to find value later
        }
        container.addView(input)
        // Floating label
        container.addView(TextView(ctx).apply {
            text = "  $label  "
            textSize = 11f
            setTextColor(t.textSecondary(ctx))
            setBackgroundColor(t.bgColor(ctx))
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = t.dp(ctx, 10)
            lp.topMargin = -t.dp(ctx, 2)
            layoutParams = lp
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        })
        container.tag = input  // store EditText reference in container
        return container
    }

    private fun outlinedDropdown(label: String, options: List<Pair<String, String>>,
                                  current: String): View {
        val container = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val currentLabel = options.find { it.first == current }?.second ?: options[0].second
        val spinner = Spinner(ctx).apply {
            val adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_item,
                options.map { it.second })
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            this.adapter = adapter
            setSelection(options.indexOfFirst { it.first == current }.coerceAtLeast(0))
            setPadding(t.dp(ctx, 14), t.dp(ctx, 14), t.dp(ctx, 14), t.dp(ctx, 14))
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = t.dp(ctx, 6).toFloat()
                setStroke(1, t.cardBorder(ctx))
            }
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            tag = label to options  // store for saving
        }
        container.addView(spinner)
        // Floating label
        container.addView(TextView(ctx).apply {
            text = "  $label  "
            textSize = 11f
            setTextColor(t.textSecondary(ctx))
            setBackgroundColor(t.bgColor(ctx))
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = t.dp(ctx, 10)
            lp.topMargin = -t.dp(ctx, 2)
            layoutParams = lp
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        })
        return container
    }

    private fun sniChip(name: String, selected: Boolean, onClick: () -> Unit): View {
        return TextView(ctx).apply {
            text = name
            textSize = 13f
            setTextColor(if (selected) 0xFF2E7D32.toInt() else t.textColor(ctx))
            val bg = GradientDrawable().apply {
                cornerRadius = t.dp(ctx, 16).toFloat()
                if (selected) {
                    setColor(0x1A4CAF50)
                    setStroke(1, 0xFF4CAF50.toInt())
                } else {
                    setColor(Color.TRANSPARENT)
                    setStroke(1, t.cardBorder(ctx))
                }
            }
            background = bg
            setPadding(t.dp(ctx, 12), t.dp(ctx, 6), t.dp(ctx, 12), t.dp(ctx, 6))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, t.dp(ctx, 6), t.dp(ctx, 6))
            layoutParams = lp
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setOnClickListener { onClick() }
        }
    }

    private fun modeRow(label: String, options: List<Pair<String, String>>,
                        current: String, onChange: (String) -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, t.dp(ctx, 8), 0, 0)
        }
        row.addView(TextView(ctx).apply {
            text = "⚙️"; textSize = 18f
            setPadding(0, 0, t.dp(ctx, 10), 0)
        })
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(ctx).apply {
            text = label; textSize = 14f; setTextColor(t.textColor(ctx))
        })
        col.addView(TextView(ctx).apply {
            text = options.find { it.first == current }?.second ?: options[0].second
            textSize = 13f; setTextColor(t.textSecondary(ctx))
        })
        row.addView(col)
        row.setOnClickListener {
            val items = options.map { it.second }.toTypedArray()
            android.app.AlertDialog.Builder(ctx)
                .setTitle(label)
                .setItems(items) { _, which ->
                    onChange(options[which].first)
                    loadData()
                }
                .show()
        }
        return row
    }

    // ---- Settings save ----

    private fun saveNetworkField(key: String, value: Any) {
        Thread {
            val settings = currentSettings ?: return@Thread
            val network = settings.optJSONObject("network") ?: JSONObject()
            when (value) {
                is Boolean -> network.put(key, value)
                is String -> network.put(key, value)
                is Int -> network.put(key, value)
            }
            settings.put("network", network)
            FirefoxApi.putSettings(settings)
        }.start()
    }

    @Suppress("UNCHECKED_CAST")
    private fun saveAllSettings(sniInput: View, endpointInput: View, mtuInput: View) {
        Thread {
            val settings = currentSettings ?: return@Thread
            val network = settings.optJSONObject("network") ?: JSONObject()

            // Read text inputs
            val sni = (sniInput.tag as? EditText)?.text?.toString()?.trim() ?: ""
            val endpoint = (endpointInput.tag as? EditText)?.text?.toString()?.trim() ?: ""
            val mtu = try { (mtuInput.tag as? EditText)?.text?.toString()?.trim()?.toInt() ?: 1280 }
                      catch (_: Exception) { 1280 }

            network.put("warp_sni", sni)
            network.put("warp_endpoint", endpoint)
            network.put("warp_mtu", mtu.coerceIn(576, 1500))

            // Read dropdowns from contentContainer
            readDropdownValue("Transport")?.let { network.put("warp_transport", it) }
            readDropdownValue("Obfuscation profile")?.let { network.put("warp_way", it) }
            readDropdownValue("Scan mode")?.let { network.put("warp_scan", it) }
            readDropdownValue("TLS fingerprint")?.let { network.put("warp_fingerprint", it) }
            readDropdownValue("Fragment")?.let { network.put("warp_noize", it) }
            readDropdownValue("IP version")?.let { network.put("warp_ip", it) }

            settings.put("network", network)
            val result = FirefoxApi.putSettings(settings)
            runOnUiThread {
                if (result != null && result.optInt("_status", 0) in 200..299) {
                    Toast.makeText(ctx, LocaleHelper.loc("✓ Settings saved", "✓ تنظیمات ذخیره شد"), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(ctx, LocaleHelper.loc("Error saving settings", "خطا در ذخیره تنظیمات"), Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    @Suppress("UNCHECKED_CAST")
    private fun readDropdownValue(label: String): String? {
        fun findSpinner(view: View): Spinner? {
            if (view is Spinner) {
                val tag = view.tag
                if (tag is Pair<*, *> && tag.first == label) return view
            }
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) {
                    findSpinner(view.getChildAt(i))?.let { return it }
                }
            }
            return null
        }
        val spinner = findSpinner(contentContainer) ?: return null
        val tag = spinner.tag as? Pair<String, List<Pair<String, String>>> ?: return null
        val options = tag.second
        val idx = spinner.selectedItemPosition
        return if (idx in options.indices) options[idx].first else null
    }

    // ---- WARP test ----

    private fun runWarpTest() {
        Toast.makeText(ctx, LocaleHelper.loc("Testing...", "در حال تست..."), Toast.LENGTH_SHORT).show()
        Thread {
            val result = FirefoxApi.warpTest()
            runOnUiThread {
                if (result != null) {
                    val ok = result.optBoolean("ok", false)
                    if (ok) {
                        val country = result.optString("country", "")
                        val ms = result.optInt("ms", 0)
                        val ip = result.optString("ip", "")
                        Toast.makeText(ctx, "✓ WARP: $country  ${ms}ms  $ip", Toast.LENGTH_LONG).show()
                    } else {
                        val error = result.optString("error", LocaleHelper.loc("Unknown error", "خطای ناشناخته"))
                        Toast.makeText(ctx, "✗ $error", Toast.LENGTH_LONG).show()
                    }
                }
                // Refresh log
                Thread {
                    val w = FirefoxApi.warpStatus()
                    runOnUiThread {
                        if (w != null) { warpData = w; updateLog() }
                    }
                }.start()
            }
        }.start()
    }

    // ---- Log ----

    private fun updateLog() {
        val lines = warpData?.optJSONArray("lines")
        if (lines != null && lines.length() > 0) {
            val sb = StringBuilder()
            for (i in 0 until lines.length()) {
                if (sb.isNotEmpty()) sb.append("\n")
                sb.append(lines.getString(i))
            }
            logText.text = sb.toString()
        } else {
            logText.text = LocaleHelper.loc("No logs available", "هیچ لاگی موجود نیست")
        }
    }

    private fun copyLog() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("WARP log", logText.text))
        Toast.makeText(ctx, LocaleHelper.loc("✓ Copied", "✓ کپی شد"), Toast.LENGTH_SHORT).show()
    }

    private fun clearLog() {
        Thread {
            FirefoxApi.warpClear()
            val w = FirefoxApi.warpStatus()
            runOnUiThread {
                if (w != null) { warpData = w; updateLog() }
                Toast.makeText(ctx, LocaleHelper.loc("✓ Log cleared", "✓ لاگ پاک شد"), Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    /**
     * Simple FlowLayout — wraps children to the next line when they exceed width.
     */
    private class FlowLayout(context: android.content.Context) : android.view.ViewGroup(context) {
        init {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxWidth = MeasureSpec.getSize(widthMeasureSpec)
            var x = 0; var y = 0; var rowH = 0
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                measureChild(child, widthMeasureSpec, heightMeasureSpec)
                val w = child.measuredWidth
                val h = child.measuredHeight
                if (x + w > maxWidth) { x = 0; y += rowH; rowH = 0 }
                x += w
                rowH = maxOf(rowH, h)
            }
            setMeasuredDimension(maxWidth, y + rowH)
        }

        override fun onLayout(changed: Boolean, l: Int, top: Int, r: Int, b: Int) {
            val maxWidth = r - l
            var x = 0; var y = 0; var rowH = 0
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                val w = child.measuredWidth
                val h = child.measuredHeight
                if (x + w > maxWidth) { x = 0; y += rowH; rowH = 0 }
                child.layout(x, y, x + w, y + h)
                x += w
                rowH = maxOf(rowH, h)
            }
        }
    }
}
