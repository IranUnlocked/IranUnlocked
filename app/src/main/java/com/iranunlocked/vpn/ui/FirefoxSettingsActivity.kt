package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.*
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.service.FirefoxApi

/**
 * Settings screen for the Firefox VPN engine.
 * Uses FirefoxTheme for consistent light/dark theme support.
 */
class FirefoxSettingsActivity : Activity() {

    private lateinit var store: Store
    private val ctx get() = this as android.content.Context
    private val t get() = FirefoxTheme

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirefoxTheme.applySystemBars(this)
        store = Store.get(ctx)

        val root = t.rootLayout(ctx)
        root.addView(t.topBar(this, LocaleHelper.loc("Firefox Settings", "تنظیمات Firefox")))

        val (scroll, container) = t.scrollContainer(ctx)
        root.addView(scroll)

        // ======== ACCOUNTS SECTION ========
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Accounts", "اکانت‌ها")))
        val accountsCard = t.card(ctx)
        val accountsList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        accountsCard.addView(accountsList)
        accountsCard.addView(t.thinDivider(ctx))
        accountsCard.addView(t.actionRow(ctx, "👥", LocaleHelper.loc("Manage Accounts", "مدیریت اکانت‌ها"), LocaleHelper.loc("Accounts, auto-switch, usage", "اکانت‌ها، سویچ خودکار، مصرف")) {
            startActivityForResult(Intent(ctx, FirefoxAccountsActivity::class.java), 1001)
        })
        accountsCard.addView(t.thinDivider(ctx))
        accountsCard.addView(t.actionRow(ctx, "➕", LocaleHelper.loc("Add Firefox Account", "افزودن اکانت Firefox"), LocaleHelper.loc("Sign in with Mozilla", "ورود با Mozilla")) {
            startActivityForResult(Intent(ctx, FirefoxLoginActivity::class.java), 1001)
        })
        container.addView(accountsCard)
        refreshAccountsFromApi(accountsList)

        // ======== USAGE SECTION ========
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Usage", "مصرف")))
        val usageCard = t.card(ctx)
        usageCard.addView(t.actionRow(ctx, "📊", LocaleHelper.loc("Data Usage", "مصرف داده"), LocaleHelper.loc("Upload & Download Volume", "حجم ارسال و دریافت")) {
            startActivity(Intent(ctx, FirefoxUsageActivity::class.java))
        })
        container.addView(usageCard)

        // ======== SERVER SECTION ========
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Server", "سرور")))
        val serverCard = t.card(ctx)
        val currentServer = store.firefoxRoutingCountry.ifEmpty { LocaleHelper.loc("Recommended", "پیشنهادی") }
        serverCard.addView(t.actionRow(ctx, "🌐", LocaleHelper.loc("Select Server", "انتخاب سرور"), currentServer) {
            startActivityForResult(Intent(ctx, FirefoxServersActivity::class.java), 1002)
        })
        container.addView(serverCard)

        // ======== CONNECTION SECTION ========
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Connection", "اتصال")))
        val connCard = t.card(ctx)
        connCard.addView(t.settingRowSpinner(ctx, LocaleHelper.loc("Protocol", "پروتکل"),
            listOf("HTTP/2" to "http2", "HTTP/1.1" to "http1", "HTTP/3 (QUIC)" to "http3"),
            listOf("http2", "http1", "http3").indexOf(store.firefoxProtocol).coerceAtLeast(0)
        ) { store.firefoxProtocol = listOf("http2", "http1", "http3")[it] })
        connCard.addView(t.thinDivider(ctx))
        connCard.addView(t.settingRowSpinner(ctx, LocaleHelper.loc("IP Version", "نسخه IP"),
            listOf(LocaleHelper.loc("Auto", "خودکار") to "auto", "IPv4" to "ipv4", "IPv6" to "ipv6"),
            listOf("auto", "ipv4", "ipv6").indexOf(store.firefoxIpVersion).coerceAtLeast(0)
        ) { store.firefoxIpVersion = listOf("auto", "ipv4", "ipv6")[it] })
        connCard.addView(t.thinDivider(ctx))
        val mtuInput = t.settingRowInput(ctx, "MTU", store.firefoxMtu.toString(), "1500")
        connCard.addView(mtuInput.first)
        container.addView(connCard)

        // ======== DNS SECTION ========
        container.addView(t.sectionHeader(ctx, "DNS"))
        val dnsCard = t.card(ctx)
        dnsCard.addView(t.settingRowSpinner(ctx, LocaleHelper.loc("DNS Mode", "حالت DNS"),
            listOf(LocaleHelper.loc("Auto", "خودکار") to "auto", "Cloudflare" to "cloudflare",
                "Google" to "google", "Quad9" to "quad9", LocaleHelper.loc("Custom", "سفارشی") to "custom"),
            listOf("auto", "cloudflare", "google", "quad9", "custom")
                .indexOf(store.firefoxDnsMode).coerceAtLeast(0)
        ) { store.firefoxDnsMode = listOf("auto", "cloudflare", "google", "quad9", "custom")[it] })
        dnsCard.addView(t.thinDivider(ctx))
        val dnsCustom = t.settingRowInput(ctx, LocaleHelper.loc("Custom DNS", "DNS سفارشی"), store.firefoxDnsCustom, "1.1.1.1")
        dnsCard.addView(dnsCustom.first)
        dnsCard.addView(t.thinDivider(ctx))
        dnsCard.addView(t.switchRow(ctx, LocaleHelper.loc("Fallback DNS", "DNS جایگزین"), store.firefoxDnsFallback) { store.firefoxDnsFallback = it })
        container.addView(dnsCard)

        // ======== WARP SECTION ========
        container.addView(t.sectionHeader(ctx, "WARP"))
        val warpCard = t.card(ctx)
        warpCard.addView(t.settingRowSpinner(ctx, LocaleHelper.loc("WARP Mode", "حالت WARP"),
            listOf(LocaleHelper.loc("Auto", "خودکار") to "auto", LocaleHelper.loc("On", "روشن") to "on", LocaleHelper.loc("Off", "خاموش") to "off"),
            listOf("auto", "on", "off").indexOf(store.firefoxWarpMode).coerceAtLeast(0)
        ) { store.firefoxWarpMode = listOf("auto", "on", "off")[it] })
        warpCard.addView(t.thinDivider(ctx))
        warpCard.addView(t.actionRow(ctx, "☁️", LocaleHelper.loc("WARP Details", "جزئیات WARP"), LocaleHelper.loc("Status, routing, test", "وضعیت، مسیر، تست")) {
            startActivity(Intent(ctx, FirefoxWarpActivity::class.java))
        })
        container.addView(warpCard)

        // ======== RELAY SECTION ========
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Relay", "رله")))
        val relayCard = t.card(ctx)
        relayCard.addView(t.switchRow(ctx, LocaleHelper.loc("Shared Relay", "رله اشتراکی"), store.firefoxSharedRelay) { store.firefoxSharedRelay = it })
        relayCard.addView(t.thinDivider(ctx))
        val relayInput = t.settingRowInput(ctx, LocaleHelper.loc("Private Relay", "رله شخصی"), store.firefoxPersonalRelay, "https://...")
        relayCard.addView(relayInput.first)
        container.addView(relayCard)

        // ======== TLS FRAG SECTION ========
        container.addView(t.sectionHeader(ctx, "TLS Fragmentation"))
        val fragCard = t.card(ctx)
        fragCard.addView(t.settingRowSpinner(ctx, LocaleHelper.loc("Mode", "حالت"),
            listOf(LocaleHelper.loc("Off", "خاموش") to "off", "SNI" to "sni", "FirstByte" to "firstbyte", "Record" to "record"),
            listOf("off", "sni", "firstbyte", "record")
                .indexOf(store.firefoxTlsFragMode).coerceAtLeast(0)
        ) { store.firefoxTlsFragMode = listOf("off", "sni", "firstbyte", "record")[it] })
        fragCard.addView(t.thinDivider(ctx))
        val fragSize = t.settingRowInput(ctx, LocaleHelper.loc("Size", "اندازه"), store.firefoxTlsFragSize, "50-100")
        fragCard.addView(fragSize.first)
        container.addView(fragCard)

        // ======== PROXY SECTION ========
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Local Proxy", "پروکسی محلی")))
        val localCard = t.card(ctx)
        localCard.addView(t.switchRow(ctx, LocaleHelper.loc("Active", "فعال"), store.firefoxLocalProxy) { store.firefoxLocalProxy = it })
        localCard.addView(t.thinDivider(ctx))
        val listenInput = t.settingRowInput(ctx, LocaleHelper.loc("Listen Address", "آدرس شنود"), store.firefoxLocalProxyListen, "127.0.0.1")
        localCard.addView(listenInput.first)
        localCard.addView(t.thinDivider(ctx))
        val portInput = t.settingRowInput(ctx, LocaleHelper.loc("Port", "پورت"), store.firefoxLocalProxyPort.toString(), "10810")
        localCard.addView(portInput.first)
        container.addView(localCard)

        // ======== UPSTREAM PROXY ========
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Upstream Proxy", "پروکسی بالادست")))
        val upCard = t.card(ctx)
        upCard.addView(t.switchRow(ctx, LocaleHelper.loc("Active", "فعال"), store.firefoxUpstreamProxy) { store.firefoxUpstreamProxy = it })
        upCard.addView(t.thinDivider(ctx))
        val upAddr = t.settingRowInput(ctx, LocaleHelper.loc("Address", "آدرس"), store.firefoxUpstreamAddress, "127.0.0.1")
        upCard.addView(upAddr.first)
        upCard.addView(t.thinDivider(ctx))
        val upPort = t.settingRowInput(ctx, LocaleHelper.loc("Port", "پورت"), store.firefoxUpstreamPort.toString(), "1080")
        upCard.addView(upPort.first)
        upCard.addView(t.thinDivider(ctx))
        val upUser = t.settingRowInput(ctx, LocaleHelper.loc("User", "کاربری"), store.firefoxUpstreamUser, "")
        upCard.addView(upUser.first)
        upCard.addView(t.thinDivider(ctx))
        val upPass = t.settingRowInput(ctx, LocaleHelper.loc("Password", "رمز"), store.firefoxUpstreamPass, "")
        upCard.addView(upPass.first)
        container.addView(upCard)

        // ======== ROUTING ========
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Routing", "مسیریابی")))
        val routeCard = t.card(ctx)
        routeCard.addView(t.switchRow(ctx, LocaleHelper.loc("Direct connection for local sites", "اتصال مستقیم سایت‌های داخلی"), store.firefoxDirectLocal) { store.firefoxDirectLocal = it })
        routeCard.addView(t.thinDivider(ctx))
        routeCard.addView(t.switchRow(ctx, LocaleHelper.loc("Block ads", "مسدود کردن تبلیغات"), store.firefoxBlockAds) { store.firefoxBlockAds = it })
        container.addView(routeCard)

        // ======== TOOLS ========
        container.addView(t.sectionHeader(ctx, LocaleHelper.loc("Tools", "ابزارها")))
        val toolsCard = t.card(ctx)
        toolsCard.addView(t.actionRow(ctx, "📊", LocaleHelper.loc("Connections", "اتصالات"), LocaleHelper.loc("View Active Connections", "مشاهده اتصالات فعال")) {
            startActivity(Intent(ctx, FirefoxConnectionsActivity::class.java))
        })
        toolsCard.addView(t.thinDivider(ctx))
        toolsCard.addView(t.actionRow(ctx, "📋", LocaleHelper.loc("Logs", "لاگ‌ها"), LocaleHelper.loc("View Core Log", "مشاهده لاگ هسته")) {
            startActivity(Intent(ctx, FirefoxLogsActivity::class.java))
        })
        toolsCard.addView(t.thinDivider(ctx))
        toolsCard.addView(t.actionRow(ctx, "💾", LocaleHelper.loc("Backup", "پشتیبان‌گیری"), LocaleHelper.loc("Export/Import Settings", "خروجی/ورودی تنظیمات")) {
            startActivityForResult(Intent(ctx, FirefoxBackupActivity::class.java), 1003)
        })
        container.addView(toolsCard)

        // ======== SAVE BUTTON ========
        container.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, t.dp(ctx, 16))
        })
        container.addView(t.primaryButton(ctx, LocaleHelper.loc("Save Settings", "ذخیره تنظیمات")) {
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
            Toast.makeText(ctx, LocaleHelper.loc("✓ Saved", "✓ ذخیره شد"), Toast.LENGTH_SHORT).show()
            finish()
        })

        setContentView(root)
    }

    private fun refreshAccountsFromApi(container: LinearLayout) {
        container.removeAllViews()
        container.addView(t.emptyText(ctx, LocaleHelper.loc("Fetching...", "در حال دریافت...")))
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
                    // API returned empty — fallback to local file
                    refreshAccountsLocal(container)
                    return@runOnUiThread
                }
                for (i in 0 until arr.length()) {
                    if (i > 0) container.addView(t.thinDivider(ctx))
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
            container.addView(t.emptyText(ctx, LocaleHelper.loc("No accounts added", "اکانتی اضافه نشده")))
            return
        }
        accounts.forEachIndexed { i, acc ->
            if (i > 0) container.addView(t.thinDivider(ctx))
            container.addView(accountRow("", acc.email, acc.enabled, container))
        }
    }

    private fun accountRow(id: String, email: String, enabled: Boolean, parent: LinearLayout): android.view.View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(t.dp(ctx, 14), t.dp(ctx, 10), t.dp(ctx, 14), t.dp(ctx, 10))
        }
        row.addView(TextView(ctx).apply { text = "👤"; textSize = 18f; setPadding(0, 0, t.dp(ctx, 10), 0) })
        row.addView(TextView(ctx).apply {
            text = email; textSize = 13f
            setTextColor(if (enabled) t.textColor(ctx) else t.textSecondary(ctx))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val sw = Switch(ctx).apply { isChecked = enabled }
        sw.setOnCheckedChangeListener { _, v ->
            Thread {
                val result = FirefoxApi.enableAccount(id, v)
                if (result == null) {
                    (ctx as? android.app.Activity)?.runOnUiThread {
                        sw.isChecked = !v
                        android.widget.Toast.makeText(ctx,
                            LocaleHelper.loc("Firefox core not running", "هسته Firefox در حال اجرا نیست"),
                            android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        }
        row.addView(sw)
        return row
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK) recreate()
    }
}
