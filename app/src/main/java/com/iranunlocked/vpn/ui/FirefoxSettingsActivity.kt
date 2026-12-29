package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.Intent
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

/**
 * Settings screen for the Firefox VPN engine.
 * Design: Arman VPN style — dark background, rounded cards, Material look.
 */
class FirefoxSettingsActivity : Activity() {

    private lateinit var store: Store
    private val ctx get() = this as android.content.Context

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store.get(ctx)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF121212.toInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // ---- Top bar
        val topBar = RelativeLayout(ctx).apply {
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        val backBtn = ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(Color.WHITE)
            setBackgroundColor(0)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { finish() }
        }
        topBar.addView(backBtn, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT,
            RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.ALIGN_PARENT_START); addRule(RelativeLayout.CENTER_VERTICAL) })
        topBar.addView(TextView(ctx).apply {
            text = "تنظیمات Firefox"
            textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        }, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT,
            RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.CENTER_IN_PARENT) })
        root.addView(topBar)

        // ---- Scrollable content
        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(80))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(container)
        root.addView(scroll)

        // ======== ACCOUNTS SECTION ========
        container.addView(sectionHeader("اکانت‌ها"))
        val accountsCard = card()
        val accountsList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        accountsCard.addView(accountsList)
        accountsCard.addView(thinDivider())
        accountsCard.addView(actionRow("➕", "افزودن اکانت Firefox", "ورود با Mozilla") {
            startActivityForResult(Intent(ctx, FirefoxLoginActivity::class.java), 1001)
        })
        container.addView(accountsCard)
        refreshAccountsFromApi(accountsList)

        // ======== SERVER SECTION ========
        container.addView(sectionHeader("سرور"))
        val serverCard = card()
        val currentServer = store.firefoxRoutingCountry.ifEmpty { "پیشنهادی" }
        serverCard.addView(actionRow("🌐", "انتخاب سرور", currentServer) {
            startActivityForResult(Intent(ctx, FirefoxServersActivity::class.java), 1002)
        })
        container.addView(serverCard)

        // ======== CONNECTION SECTION ========
        container.addView(sectionHeader("اتصال"))
        val connCard = card()

        // Protocol
        connCard.addView(settingRowSpinner("پروتکل",
            listOf("HTTP/2" to "http2", "HTTP/1.1" to "http1", "HTTP/3 (QUIC)" to "http3"),
            listOf("http2", "http1", "http3").indexOf(store.firefoxProtocol).coerceAtLeast(0)
        ) { store.firefoxProtocol = listOf("http2", "http1", "http3")[it] })
        connCard.addView(thinDivider())

        // IP version
        connCard.addView(settingRowSpinner("نسخه IP",
            listOf("خودکار" to "auto", "IPv4" to "ipv4", "IPv6" to "ipv6"),
            listOf("auto", "ipv4", "ipv6").indexOf(store.firefoxIpVersion).coerceAtLeast(0)
        ) { store.firefoxIpVersion = listOf("auto", "ipv4", "ipv6")[it] })
        connCard.addView(thinDivider())

        // MTU
        val mtuInput = settingRowInput("MTU", store.firefoxMtu.toString(), "1500")
        connCard.addView(mtuInput.first)
        container.addView(connCard)

        // ======== DNS SECTION ========
        container.addView(sectionHeader("DNS"))
        val dnsCard = card()
        dnsCard.addView(settingRowSpinner("حالت DNS",
            listOf("خودکار" to "auto", "Cloudflare" to "cloudflare",
                "Google" to "google", "Quad9" to "quad9", "سفارشی" to "custom"),
            listOf("auto", "cloudflare", "google", "quad9", "custom")
                .indexOf(store.firefoxDnsMode).coerceAtLeast(0)
        ) { store.firefoxDnsMode = listOf("auto", "cloudflare", "google", "quad9", "custom")[it] })
        dnsCard.addView(thinDivider())
        val dnsCustom = settingRowInput("DNS سفارشی", store.firefoxDnsCustom, "1.1.1.1")
        dnsCard.addView(dnsCustom.first)
        dnsCard.addView(thinDivider())
        dnsCard.addView(switchRow("DNS جایگزین", store.firefoxDnsFallback) { store.firefoxDnsFallback = it })
        container.addView(dnsCard)

        // ======== WARP SECTION ========
        container.addView(sectionHeader("WARP"))
        val warpCard = card()
        warpCard.addView(settingRowSpinner("حالت WARP",
            listOf("خودکار" to "auto", "روشن" to "on", "خاموش" to "off"),
            listOf("auto", "on", "off").indexOf(store.firefoxWarpMode).coerceAtLeast(0)
        ) { store.firefoxWarpMode = listOf("auto", "on", "off")[it] })
        container.addView(warpCard)

        // ======== RELAY SECTION ========
        container.addView(sectionHeader("رله"))
        val relayCard = card()
        relayCard.addView(switchRow("رله اشتراکی", store.firefoxSharedRelay) { store.firefoxSharedRelay = it })
        relayCard.addView(thinDivider())
        val relayInput = settingRowInput("رله شخصی", store.firefoxPersonalRelay, "https://...")
        relayCard.addView(relayInput.first)
        container.addView(relayCard)

        // ======== TLS FRAG SECTION ========
        container.addView(sectionHeader("TLS Fragmentation"))
        val fragCard = card()
        fragCard.addView(settingRowSpinner("حالت",
            listOf("خاموش" to "off", "SNI" to "sni", "FirstByte" to "firstbyte", "Record" to "record"),
            listOf("off", "sni", "firstbyte", "record")
                .indexOf(store.firefoxTlsFragMode).coerceAtLeast(0)
        ) { store.firefoxTlsFragMode = listOf("off", "sni", "firstbyte", "record")[it] })
        fragCard.addView(thinDivider())
        val fragSize = settingRowInput("اندازه", store.firefoxTlsFragSize, "50-100")
        fragCard.addView(fragSize.first)
        container.addView(fragCard)

        // ======== PROXY SECTION ========
        container.addView(sectionHeader("پروکسی محلی"))
        val localCard = card()
        localCard.addView(switchRow("فعال", store.firefoxLocalProxy) { store.firefoxLocalProxy = it })
        localCard.addView(thinDivider())
        val listenInput = settingRowInput("آدرس شنود", store.firefoxLocalProxyListen, "127.0.0.1")
        localCard.addView(listenInput.first)
        localCard.addView(thinDivider())
        val portInput = settingRowInput("پورت", store.firefoxLocalProxyPort.toString(), "10810")
        localCard.addView(portInput.first)
        container.addView(localCard)

        // ======== UPSTREAM PROXY ========
        container.addView(sectionHeader("پروکسی بالادست"))
        val upCard = card()
        upCard.addView(switchRow("فعال", store.firefoxUpstreamProxy) { store.firefoxUpstreamProxy = it })
        upCard.addView(thinDivider())
        val upAddr = settingRowInput("آدرس", store.firefoxUpstreamAddress, "127.0.0.1")
        upCard.addView(upAddr.first)
        upCard.addView(thinDivider())
        val upPort = settingRowInput("پورت", store.firefoxUpstreamPort.toString(), "1080")
        upCard.addView(upPort.first)
        upCard.addView(thinDivider())
        val upUser = settingRowInput("کاربری", store.firefoxUpstreamUser, "")
        upCard.addView(upUser.first)
        upCard.addView(thinDivider())
        val upPass = settingRowInput("رمز", store.firefoxUpstreamPass, "")
        upCard.addView(upPass.first)
        container.addView(upCard)

        // ======== ROUTING ========
        container.addView(sectionHeader("مسیریابی"))
        val routeCard = card()
        routeCard.addView(switchRow("اتصال مستقیم سایت‌های داخلی", store.firefoxDirectLocal) { store.firefoxDirectLocal = it })
        routeCard.addView(thinDivider())
        routeCard.addView(switchRow("مسدود کردن تبلیغات", store.firefoxBlockAds) { store.firefoxBlockAds = it })
        container.addView(routeCard)

        // ======== SAVE BUTTON ========
        container.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(16))
        })
        val saveBtn = TextView(ctx).apply {
            text = "ذخیره تنظیمات"
            textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(14))
            background = GradientDrawable().apply {
                setColor(0xFF7C4DFF.toInt())
                cornerRadius = dp(12).toFloat()
            }
            setOnClickListener {
                try { store.firefoxMtu = mtuInput.second.text.toString().toIntOrNull() ?: 1500 } catch (_: Exception) {}
                store.firefoxLocalProxyListen = listenInput.second.text.toString()
                try { store.firefoxLocalProxyPort = portInput.second.text.toString().toIntOrNull() ?: 10810 } catch (_: Exception) {}
                store.firefoxDnsCustom = dnsCustom.second.text.toString()
                store.firefoxPersonalRelay = relayInput.second.text.toString()
                store.firefoxTlsFragSize = fragSize.second.text.toString()
                store.firefoxUpstreamAddress = upAddr.second.text.toString()
                try { store.firefoxUpstreamPort = upPort.second.text.toString().toIntOrNull() ?: 1080 } catch (_: Exception) {}
                store.firefoxUpstreamUser = upUser.second.text.toString()
                store.firefoxUpstreamPass = upPass.second.text.toString()
                Toast.makeText(ctx, "✓ ذخیره شد", Toast.LENGTH_SHORT).show()
                finish()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(saveBtn)

        setContentView(root)
    }

    // ---- UI builder helpers

    private fun card(): LinearLayout {
        return LinearLayout(ctx).apply {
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
        return View(ctx).apply {
            setBackgroundColor(0x1AFFFFFF)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1
            ).apply { marginStart = dp(16); marginEnd = dp(16) }
        }
    }

    private fun sectionHeader(text: String): TextView {
        return TextView(ctx).apply {
            this.text = text; textSize = 13f
            setTextColor(0xFF888888.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(4))
        }
    }

    private fun actionRow(icon: String, title: String, subtitle: String, onClick: () -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setOnClickListener { onClick() }
        }
        row.addView(TextView(ctx).apply {
            text = icon; textSize = 20f
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(12) }
            gravity = Gravity.CENTER
        })
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(ctx).apply { text = title; textSize = 14f; setTextColor(Color.WHITE) })
        col.addView(TextView(ctx).apply { text = subtitle; textSize = 12f; setTextColor(0xFF888888.toInt()) })
        row.addView(col)
        row.addView(TextView(ctx).apply {
            text = "›"; textSize = 20f; setTextColor(0xFF666666.toInt())
        })
        return row
    }

    private fun switchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        row.addView(TextView(ctx).apply {
            text = label; textSize = 14f; setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(Switch(ctx).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, v -> onChange(v) }
        })
        return row
    }

    private fun settingRowSpinner(label: String, items: List<Pair<String, String>>,
                                  selected: Int, onChange: (Int) -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        row.addView(TextView(ctx).apply {
            text = label; textSize = 14f; setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val sp = Spinner(ctx)
        sp.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, items.map { it.first })
        sp.setSelection(selected)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = onChange(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        row.addView(sp, LinearLayout.LayoutParams(dp(140), LinearLayout.LayoutParams.WRAP_CONTENT))
        return row
    }

    /** Returns Pair(rowView, editText) so caller can read the value later. */
    private fun settingRowInput(label: String, value: String, hint: String): Pair<View, EditText> {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        row.addView(TextView(ctx).apply {
            text = label; textSize = 14f; setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.4f)
        })
        val et = EditText(ctx).apply {
            setText(value); setHint(hint); textSize = 13f
            setTextColor(Color.WHITE); setHintTextColor(0x44FFFFFF)
            setBackgroundColor(0x11FFFFFF)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.6f)
        }
        row.addView(et)
        return row to et
    }

    // ---- Accounts

    private fun refreshAccountsFromApi(container: LinearLayout) {
        container.removeAllViews()
        container.addView(TextView(ctx).apply {
            text = "در حال دریافت..."
            textSize = 13f; setTextColor(0xFF888888.toInt())
            setPadding(dp(14), dp(10), dp(14), dp(10))
        })

        Thread {
            val result = FirefoxApi.accounts()
            runOnUiThread {
                container.removeAllViews()
                if (result == null) {
                    refreshAccountsLocal(container)
                    return@runOnUiThread
                }

                val arr = result.optJSONArray("accounts")
                if (arr == null || arr.length() == 0) {
                    container.addView(noAccountRow())
                    return@runOnUiThread
                }

                for (i in 0 until arr.length()) {
                    if (i > 0) container.addView(thinDivider())
                    val acc = arr.getJSONObject(i)
                    val id = acc.optString("id", "")
                    val email = acc.optString("email", id)
                    val enabled = acc.optBoolean("enabled", true)
                    container.addView(accountRow(id, email, enabled, container))
                }
            }
        }.start()
    }

    private fun refreshAccountsLocal(container: LinearLayout) {
        val accounts = store.firefoxAccounts()
        if (accounts.isEmpty()) {
            container.addView(noAccountRow())
            return
        }
        accounts.forEachIndexed { i, acc ->
            if (i > 0) container.addView(thinDivider())
            container.addView(accountRow("", acc.email, acc.enabled, container))
        }
    }

    private fun noAccountRow(): View {
        return TextView(ctx).apply {
            text = "اکانتی اضافه نشده"
            textSize = 13f; setTextColor(0xFF888888.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            gravity = Gravity.CENTER
        }
    }

    private fun accountRow(id: String, email: String, enabled: Boolean, parent: LinearLayout): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        row.addView(TextView(ctx).apply { text = "👤"; textSize = 18f; setPadding(0, 0, dp(10), 0) })
        row.addView(TextView(ctx).apply {
            text = email; textSize = 13f
            setTextColor(if (enabled) Color.WHITE else 0xFF666666.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(Switch(ctx).apply {
            isChecked = enabled
            setOnCheckedChangeListener { _, v ->
                Thread { FirefoxApi.enableAccount(id, v) }.start()
            }
        })
        row.addView(ImageButton(ctx).apply {
            setImageResource(android.R.drawable.ic_delete)
            setColorFilter(0xFFF44336.toInt())
            setBackgroundColor(0)
            setOnClickListener {
                Thread {
                    FirefoxApi.removeAccount(id)
                    runOnUiThread { refreshAccountsFromApi(parent) }
                }.start()
            }
        })
        return row
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK) recreate()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
