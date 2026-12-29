package com.iranunlocked.vpn.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store

/**
 * Settings screen for the Firefox VPN engine.
 * Covers: protocol, IP version, MTU, local proxy, DNS,
 *         WARP fallback, relay, TLS fragmentation,
 *         upstream proxy, routing, accounts.
 */
class FirefoxSettingsActivity : AppCompatActivity() {

    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store.get(this)

        val root = ScrollView(this).apply {
            setBackgroundColor(0xFF1A1A2E.toInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(48))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        root.addView(container)

        // ---- Title bar
        container.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageButton(this@FirefoxSettingsActivity).apply {
                setImageResource(R.drawable.ic_back)
                setColorFilter(0xFFFFFFFF.toInt())
                setBackgroundColor(0)
                setOnClickListener { finish() }
            })
            addView(TextView(this@FirefoxSettingsActivity).apply {
                text = "تنظیمات Firefox"
                textSize = 18f
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(dp(8), 0, 0, 0)
            })
        })

        container.addView(divider())

        // ---- Protocol
        section(container, "پروتکل اتصال")
        val protoSpinner = spinner(listOf("HTTP/2" to "http2", "HTTP/1.1" to "http1", "HTTP/3 (QUIC)" to "http3"))
        protoSpinner.setSelection(listOf("http2", "http1", "http3").indexOf(store.firefoxProtocol).coerceAtLeast(0))
        protoSpinner.onItemSelectedListener = sel { store.firefoxProtocol = listOf("http2", "http1", "http3")[it] }
        container.addView(protoSpinner)

        // ---- IP version
        section(container, "نسخه IP")
        val ipSpinner = spinner(listOf("خودکار" to "auto", "IPv4" to "ipv4", "IPv6" to "ipv6"))
        ipSpinner.setSelection(listOf("auto", "ipv4", "ipv6").indexOf(store.firefoxIpVersion).coerceAtLeast(0))
        ipSpinner.onItemSelectedListener = sel { store.firefoxIpVersion = listOf("auto", "ipv4", "ipv6")[it] }
        container.addView(ipSpinner)

        // ---- MTU
        section(container, "MTU")
        val mtuInput = editText(store.firefoxMtu.toString(), "1500")
        container.addView(mtuInput)

        // ---- Local proxy
        section(container, "پروکسی محلی")
        val localProxySwitch = switch("فعال", store.firefoxLocalProxy) { store.firefoxLocalProxy = it }
        container.addView(localProxySwitch)
        val listenInput = editText(store.firefoxLocalProxyListen, "127.0.0.1")
        container.addView(labeled("آدرس شنود", listenInput))
        val portInput = editText(store.firefoxLocalProxyPort.toString(), "10810")
        container.addView(labeled("پورت", portInput))

        // ---- DNS
        section(container, "DNS")
        val dnsSpinner = spinner(listOf("خودکار" to "auto", "Cloudflare" to "cloudflare",
            "Google" to "google", "Quad9" to "quad9", "سفارشی" to "custom"))
        dnsSpinner.setSelection(listOf("auto", "cloudflare", "google", "quad9", "custom")
            .indexOf(store.firefoxDnsMode).coerceAtLeast(0))
        dnsSpinner.onItemSelectedListener = sel {
            store.firefoxDnsMode = listOf("auto", "cloudflare", "google", "quad9", "custom")[it]
        }
        container.addView(dnsSpinner)
        val dnsCustomInput = editText(store.firefoxDnsCustom, "1.1.1.1")
        container.addView(labeled("DNS سفارشی", dnsCustomInput))
        container.addView(switch("DNS جایگزین", store.firefoxDnsFallback) { store.firefoxDnsFallback = it })

        // ---- WARP
        section(container, "WARP (پشتیبان)")
        val warpSpinner = spinner(listOf("خودکار" to "auto", "روشن" to "on", "خاموش" to "off"))
        warpSpinner.setSelection(listOf("auto", "on", "off").indexOf(store.firefoxWarpMode).coerceAtLeast(0))
        warpSpinner.onItemSelectedListener = sel { store.firefoxWarpMode = listOf("auto", "on", "off")[it] }
        container.addView(warpSpinner)

        // ---- Relay
        section(container, "سرور رله")
        container.addView(switch("رله اشتراکی", store.firefoxSharedRelay) { store.firefoxSharedRelay = it })
        val relayInput = editText(store.firefoxPersonalRelay, "https://your-worker.workers.dev")
        container.addView(labeled("رله شخصی (Worker URL)", relayInput))

        // ---- TLS Fragmentation
        section(container, "TLS Fragmentation")
        val fragSpinner = spinner(listOf("خاموش" to "off", "SNI" to "sni",
            "FirstByte" to "firstbyte", "Record" to "record"))
        fragSpinner.setSelection(listOf("off", "sni", "firstbyte", "record")
            .indexOf(store.firefoxTlsFragMode).coerceAtLeast(0))
        fragSpinner.onItemSelectedListener = sel {
            store.firefoxTlsFragMode = listOf("off", "sni", "firstbyte", "record")[it]
        }
        container.addView(fragSpinner)
        val fragSizeInput = editText(store.firefoxTlsFragSize, "50-100")
        container.addView(labeled("اندازه فرگمنت", fragSizeInput))

        // ---- Upstream proxy
        section(container, "پروکسی بالادست")
        container.addView(switch("فعال", store.firefoxUpstreamProxy) { store.firefoxUpstreamProxy = it })
        val upAddr = editText(store.firefoxUpstreamAddress, "127.0.0.1")
        container.addView(labeled("آدرس", upAddr))
        val upPort = editText(store.firefoxUpstreamPort.toString(), "1080")
        container.addView(labeled("پورت", upPort))
        val upUser = editText(store.firefoxUpstreamUser, "")
        container.addView(labeled("نام کاربری", upUser))
        val upPass = editText(store.firefoxUpstreamPass, "")
        container.addView(labeled("رمز عبور", upPass))

        // ---- Routing
        section(container, "مسیریابی")
        container.addView(switch("اتصال مستقیم سایت‌های داخلی", store.firefoxDirectLocal) { store.firefoxDirectLocal = it })
        container.addView(switch("مسدود کردن تبلیغات", store.firefoxBlockAds) { store.firefoxBlockAds = it })

        // ---- Accounts
        section(container, "اکانت‌های فایرفاکس")
        val accountsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(accountsList)
        refreshAccounts(accountsList)

        container.addView(button("افزودن اکانت") {
            // TODO: open Firefox account login flow
            Toast.makeText(this, "به‌زودی...", Toast.LENGTH_SHORT).show()
        })

        // ---- Save button
        container.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(24))
        })
        container.addView(button("ذخیره") {
            try { store.firefoxMtu = mtuInput.text.toString().toIntOrNull() ?: 1500 } catch (_: Exception) {}
            store.firefoxLocalProxyListen = listenInput.text.toString()
            try { store.firefoxLocalProxyPort = portInput.text.toString().toIntOrNull() ?: 10810 } catch (_: Exception) {}
            store.firefoxDnsCustom = dnsCustomInput.text.toString()
            store.firefoxPersonalRelay = relayInput.text.toString()
            store.firefoxTlsFragSize = fragSizeInput.text.toString()
            store.firefoxUpstreamAddress = upAddr.text.toString()
            try { store.firefoxUpstreamPort = upPort.text.toString().toIntOrNull() ?: 1080 } catch (_: Exception) {}
            store.firefoxUpstreamUser = upUser.text.toString()
            store.firefoxUpstreamPass = upPass.text.toString()
            Toast.makeText(this, "ذخیره شد ✓", Toast.LENGTH_SHORT).show()
            finish()
        })

        setContentView(root)
    }

    // ---- helpers

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun section(parent: LinearLayout, title: String) {
        parent.addView(divider())
        parent.addView(TextView(this).apply {
            text = title; textSize = 15f; setTextColor(0xFFFF6633.toInt())
            setPadding(0, dp(12), 0, dp(4))
        })
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(0x33FFFFFF)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
            topMargin = dp(8); bottomMargin = dp(8)
        }
    }

    private fun switch(label: String, checked: Boolean, onChange: (Boolean) -> Unit): Switch {
        return Switch(this).apply {
            text = label; isChecked = checked; textSize = 14f
            setTextColor(0xFFCCCCCC.toInt())
            setPadding(0, dp(4), 0, dp(4))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
    }

    private fun editText(value: String, hint: String): EditText {
        return EditText(this).apply {
            setText(value); setHint(hint); textSize = 14f
            setTextColor(0xFFFFFFFF.toInt()); setHintTextColor(0x66FFFFFF)
            setBackgroundColor(0x22FFFFFF)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
    }

    private fun labeled(label: String, field: View): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@FirefoxSettingsActivity).apply {
                text = label; textSize = 12f; setTextColor(0x99FFFFFF.toInt())
            })
            addView(field)
            (layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(4)
        }
    }

    private fun spinner(items: List<Pair<String, String>>): Spinner {
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items.map { it.first })
        sp.setPadding(dp(4), dp(4), dp(4), dp(4))
        return sp
    }

    private fun sel(block: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = block(pos)
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    private fun button(text: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text; textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFFFF6633.toInt())
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
    }

    private fun refreshAccounts(container: LinearLayout) {
        container.removeAllViews()
        val accounts = store.firefoxAccounts()
        if (accounts.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "هنوز اکانتی اضافه نشده"
                textSize = 13f; setTextColor(0x99FFFFFF.toInt())
                setPadding(0, dp(4), 0, dp(4))
            })
            return
        }
        accounts.forEachIndexed { i, acc ->
            container.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
                addView(TextView(this@FirefoxSettingsActivity).apply {
                    text = "${i + 1}. ${acc.email}"
                    textSize = 13f; setTextColor(if (acc.enabled) 0xFFFFFFFF.toInt() else 0x66FFFFFF)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(Switch(this@FirefoxSettingsActivity).apply {
                    isChecked = acc.enabled
                    setOnCheckedChangeListener { _, v ->
                        val list = store.firefoxAccounts().toMutableList()
                        if (i < list.size) {
                            list[i] = list[i].copy(enabled = v)
                            store.saveFirefoxAccounts(list)
                        }
                    }
                })
            })
        }
    }
}
