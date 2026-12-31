package com.iranunlocked.vpn.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.iranunlocked.vpn.R
import java.net.InetSocketAddress
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/**
 * SNI Scanner — generates random IPs from known CDN CIDR ranges,
 * tests TLS handshakes with different SNI hostnames to find working
 * combinations for Psiphon CDN Fronting.
 */
class SniScannerActivity : BaseActivity() {

    private lateinit var sniListInput: EditText
    private lateinit var countLabel: TextView
    private lateinit var countSeek: SeekBar
    private lateinit var resultsText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var scanButton: Button
    private lateinit var saveButton: Button
    private lateinit var copyIpButton: Button
    private lateinit var copySniButton: Button
    private lateinit var resultButtonsRow: LinearLayout

    @Volatile private var scanning = false
    private val workingSni = mutableListOf<String>()
    private val workingEdges = mutableListOf<String>()
    private var ipCount = 50

    private fun dp(v: Float) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16f), dp(8f), dp(16f), dp(24f))

        // Description
        val desc = TextView(this).apply {
            setText(R.string.sni_scanner_desc)
            textSize = 12f
            typeface = Ui.regular(this@SniScannerActivity)
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(8f), 0, dp(12f))
        }
        box.addView(desc)

        // ---- IP Count Picker ----
        val countRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4f), 0, dp(8f))
        }
        val countTitle = TextView(this).apply {
            text = LocaleHelper.loc("Number of IPs to scan:", "تعداد IP برای اسکن:")
            textSize = 13f
            typeface = Ui.bold(this@SniScannerActivity)
            setTextColor(getColor(R.color.text))
        }
        countRow.addView(countTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        countLabel = TextView(this).apply {
            text = "$ipCount"
            textSize = 14f
            typeface = Ui.bold(this@SniScannerActivity)
            setTextColor(getColor(R.color.primary))
            gravity = Gravity.END
        }
        countRow.addView(countLabel, LinearLayout.LayoutParams(dp(50f), ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(countRow)

        // SeekBar: 20 to 500
        countSeek = SeekBar(this).apply {
            max = 480  // 20..500
            progress = ipCount - 20
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    ipCount = p + 20
                    countLabel.text = "$ipCount"
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        box.addView(countSeek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12f)
        })

        // ---- CDN Ranges info ----
        val rangeInfo = TextView(this).apply {
            text = LocaleHelper.loc("CDN ranges: Cloudflare (104.16-27, 172.67, 141.101, 162.159, 198.41) · Fastly (151.101) · Akamai (23.32-50) · Gcore (92.223)", "رنج‌های CDN: Cloudflare (104.16-27, 172.67, 141.101, 162.159, 198.41) · Fastly (151.101) · Akamai (23.32-50) · Gcore (92.223)")
            textSize = 10f
            typeface = Ui.regular(this@SniScannerActivity)
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, 0, 0, dp(12f))
        }
        box.addView(rangeInfo)

        // ---- CDN IP preset buttons ----
        box.addView(TextView(this).apply {
            text = LocaleHelper.loc("Generate IPs from specific CDN range:", "تولید IP از رنج CDN خاص:")
            textSize = 11f
            setTextColor(0xFF888888.toInt())
            setPadding(0, 0, 0, dp(2f))
        })

        fun genAndAppendIps(ranges: Array<String>, label: String) {
            val count = ipCount.coerceAtMost(100)
            val rng = java.util.Random()
            val ips = mutableSetOf<String>()
            var tries = 0
            while (ips.size < count && tries < count * 10) {
                tries++
                val r = ranges[rng.nextInt(ranges.size)]
                val ip = randomIpFromCidr(r, rng)
                if (ip != null) ips.add(ip)
            }
            val current = store.psiphonCdnEdgeIps.trim()
            val existing = current.split(Regex("[,\\s]+")).filter { it.isNotBlank() }.toSet()
            val newIps = ips.filter { it !in existing }
            store.psiphonCdnEdgeIps = if (current.isBlank()) newIps.joinToString(", ")
                else current + ", " + newIps.joinToString(", ")
            Toast.makeText(this, LocaleHelper.loc("$label: ${newIps.size} IPs added", "$label: ${newIps.size} IP اضافه شد"), Toast.LENGTH_SHORT).show()
        }

        fun cdnIpBtn(label: String, ranges: Array<String>): Button = Button(this).apply {
            text = label; textSize = 10f
            typeface = Ui.bold(this@SniScannerActivity)
            setOnClickListener { genAndAppendIps(ranges, label) }
        }
        val ipLp = { LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3f) } }

        val ipRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(0, dp(2f), 0, 0)
        }
        ipRow1.addView(cdnIpBtn("Cloudflare", CDN_IP_CLOUDFLARE), ipLp())
        ipRow1.addView(cdnIpBtn("Akamai", CDN_IP_AKAMAI), ipLp())
        ipRow1.addView(cdnIpBtn("Fastly", CDN_IP_FASTLY), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(ipRow1)

        val ipRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(0, dp(2f), 0, dp(8f))
        }
        ipRow2.addView(cdnIpBtn("Amazon CF", CDN_IP_AMAZON), ipLp())
        ipRow2.addView(cdnIpBtn("Gcore", CDN_IP_GCORE), ipLp())
        ipRow2.addView(cdnIpBtn("Azure", CDN_IP_AZURE), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(ipRow2)

        // ---- SNI Hostnames ----
        val sniLabel = TextView(this).apply {
            setText(R.string.sni_scanner_sni_label)
            textSize = 12f
            typeface = Ui.bold(this@SniScannerActivity)
            setTextColor(getColor(R.color.text))
        }
        box.addView(sniLabel)
        sniListInput = EditText(this).apply {
            hint = "google.com\nbing.com\ncloudflare.com"
            textDirection = View.TEXT_DIRECTION_LTR
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            typeface = Ui.regular(this@SniScannerActivity)
            textSize = 12f
            minLines = 3
            maxLines = 5
            val saved = store.psiphonCdnSniHostnames
            if (saved.isNotBlank()) setText(saved)
            else setText(INTL_SNI_LIST)
        }
        box.addView(sniListInput)

        // ---- SNI preset buttons row ----
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6f), 0, dp(4f))
        }
        // Iran defaults button
        val iranBtn = Button(this).apply {
            setText(R.string.sni_iran_defaults)
            textSize = 11f
            typeface = Ui.bold(this@SniScannerActivity)
            setOnClickListener {
                val current = sniListInput.text.toString().trim()
                val existing = current.split("\n").map { it.trim() }.filter { it.isNotBlank() }.toSet()
                val iranDomains = IRAN_SNI_LIST.split("\n").map { it.trim() }.filter { it.isNotBlank() }
                val toAdd = iranDomains.filter { it !in existing }
                if (current.isBlank()) sniListInput.setText(IRAN_SNI_LIST)
                else if (toAdd.isNotEmpty()) sniListInput.setText(current + "\n" + toAdd.joinToString("\n"))
            }
        }
        presetRow.addView(iranBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(4f)
        })
        // Reset to international-only defaults
        val defaultBtn = Button(this).apply {
            setText(R.string.sni_intl_defaults)
            textSize = 11f
            typeface = Ui.bold(this@SniScannerActivity)
            setOnClickListener { sniListInput.setText(INTL_SNI_LIST) }
        }
        presetRow.addView(defaultBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(4f)
        })
        // Auto-test SNI button
        val autoTestBtn = Button(this).apply {
            setText(R.string.sni_auto_test)
            textSize = 11f
            typeface = Ui.bold(this@SniScannerActivity)
            setOnClickListener { autoTestSni() }
        }
        presetRow.addView(autoTestBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(presetRow)

        // ---- CDN provider preset buttons ----
        box.addView(TextView(this).apply {
            text = LocaleHelper.loc("CDN Lists", "لیست‌های CDN")
            textSize = 11f
            setTextColor(0xFF888888.toInt())
            setPadding(0, dp(8f), 0, dp(2f))
        })

        fun addCdnDomains(domains: String, label: String = "") {
            val current = sniListInput.text.toString().trim()
            val existing = current.split("\n").map { it.trim() }.filter { it.isNotBlank() }.toSet()
            val newDomains = domains.split("\n").map { it.trim() }.filter { it.isNotBlank() && it !in existing }
            if (current.isBlank()) {
                sniListInput.setText(domains.trim())
                val count = domains.trim().split("\n").filter { it.isNotBlank() }.size
                android.widget.Toast.makeText(this@SniScannerActivity, LocaleHelper.loc("✅ $count $label domains added", "✅ $count دامنه $label اضافه شد"), android.widget.Toast.LENGTH_SHORT).show()
            } else if (newDomains.isNotEmpty()) {
                sniListInput.setText(current + "\n" + newDomains.joinToString("\n"))
                android.widget.Toast.makeText(this@SniScannerActivity, LocaleHelper.loc("✅ ${newDomains.size} new $label domains added", "✅ ${newDomains.size} دامنه جدید $label اضافه شد"), android.widget.Toast.LENGTH_SHORT).show()
            } else {
                android.widget.Toast.makeText(this@SniScannerActivity, LocaleHelper.loc("$label domains already added", "دامنه‌های $label قبلاً اضافه شده‌اند"), android.widget.Toast.LENGTH_SHORT).show()
            }
            sniListInput.post { sniListInput.requestFocus(); sniListInput.setSelection(sniListInput.text.length) }
        }

        fun cdnBtn(label: String, domains: String): Button = Button(this).apply {
            text = label; textSize = 10f
            typeface = Ui.bold(this@SniScannerActivity)
            setOnClickListener { addCdnDomains(domains, label) }
        }
        val cdnLp = { LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3f) } }

        val cdnRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2f), 0, 0)
        }
        cdnRow1.addView(cdnBtn("Cloudflare", CDN_CLOUDFLARE), cdnLp())
        cdnRow1.addView(cdnBtn("Akamai", CDN_AKAMAI), cdnLp())
        cdnRow1.addView(cdnBtn("Fastly", CDN_FASTLY), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(cdnRow1)

        val cdnRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2f), 0, 0)
        }
        cdnRow2.addView(cdnBtn("Amazon CF", CDN_AMAZON_CF), cdnLp())
        cdnRow2.addView(cdnBtn("Azure", CDN_AZURE), cdnLp())
        cdnRow2.addView(cdnBtn("Google", CDN_GOOGLE), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(cdnRow2)

        // ---- Reset to defaults button ----
        box.addView(Button(this).apply {
            text = LocaleHelper.loc("🔄  Restore defaults", "🔄  بازگشت به پیش‌فرض")
            textSize = 11f
            typeface = Ui.bold(this@SniScannerActivity)
            isAllCaps = false
            setOnClickListener {
                store.psiphonRestrictionMode = false
                store.psiphonBeastMode = false
                store.psiphonProtocol = "cdn"
                store.psiphonCdnEdgeIps = ""
                store.psiphonCdnSniHostnames = ""
                store.psiphonRegion = ""
                store.psiphonNetworkShare = false
                sniListInput.setText("")
                android.widget.Toast.makeText(this@SniScannerActivity, LocaleHelper.loc("Psiphon settings restored to default", "تنظیمات سایفون به حالت پیش‌فرض برگشت"), android.widget.Toast.LENGTH_SHORT).show()
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(8f)
            layoutParams = lp
        })

        // ---- Cached results banner ----
        val cacheAge = System.currentTimeMillis() - store.scanCacheTime
        if (store.scanCacheTime > 0 && cacheAge < 24 * 3600_000L) {
            val hours = (cacheAge / 3600_000L).toInt().coerceAtLeast(0)
            val cachedIps = store.cachedEdgeIps.split(Regex("[,\\s]+")).filter { it.isNotBlank() }
            val cachedSnis = store.cachedSniList.split(Regex("[,\\s]+")).filter { it.isNotBlank() }
            if (cachedIps.isNotEmpty() || cachedSnis.isNotEmpty()) {
                val cacheCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(0x1A4CAF50.toInt())
                    setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
                }
                cacheCard.addView(TextView(this).apply {
                    text = "📦 " + getString(R.string.cached_results) + " (" + getString(R.string.hours_ago, hours) + ")"
                    textSize = 12f
                    typeface = Ui.bold(this@SniScannerActivity)
                    setTextColor(getColor(R.color.good))
                })
                cacheCard.addView(TextView(this).apply {
                    text = "IP: ${cachedIps.size} · SNI: ${cachedSnis.size}"
                    textSize = 11f
                    typeface = Ui.regular(this@SniScannerActivity)
                    setTextColor(getColor(R.color.text_secondary))
                })
                box.addView(cacheCard, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8f); bottomMargin = dp(4f)
                })
            }
        }

        // ---- Buttons row ----
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(16f), 0, dp(8f))
        }
        scanButton = Button(this).apply {
            setText(R.string.sni_scanner_start_btn)
            typeface = Ui.bold(this@SniScannerActivity)
            setOnClickListener { if (scanning) stopScan() else startScan() }
        }
        btnRow.addView(scanButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8f)
        })
        saveButton = Button(this).apply {
            setText(R.string.sni_scanner_save_btn)
            typeface = Ui.bold(this@SniScannerActivity)
            isEnabled = false
            setOnClickListener { saveResults() }
        }
        btnRow.addView(saveButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(btnRow)

        // Progress
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            visibility = View.GONE
        }
        box.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6f)).apply {
            topMargin = dp(4f)
        })

        // Results
        val resLabel = TextView(this).apply {
            setText(R.string.sni_scanner_results)
            textSize = 12f
            typeface = Ui.bold(this@SniScannerActivity)
            setTextColor(getColor(R.color.text))
            setPadding(0, dp(12f), 0, dp(4f))
        }
        box.addView(resLabel)
        resultsText = TextView(this).apply {
            textSize = 11f
            typeface = Ui.regular(this@SniScannerActivity)
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(getColor(R.color.text_secondary))
            text = getString(R.string.sni_scanner_no_results)
        }
        box.addView(resultsText)

        // ---- Copy/Apply buttons (shown after scan) ----
        resultButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8f), 0, dp(4f))
            visibility = View.GONE
        }
        copyIpButton = Button(this).apply {
            text = LocaleHelper.loc("📋 Copy IPs", "📋 کپی IP ها")
            textSize = 12f
            typeface = Ui.bold(this@SniScannerActivity)
            setOnClickListener { copyToClipboard(LocaleHelper.loc("IPs", "IP ها"), workingEdges.joinToString("\n")) }
        }
        resultButtonsRow.addView(copyIpButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(4f)
        })
        copySniButton = Button(this).apply {
            text = LocaleHelper.loc("📋 Copy SNIs", "📋 کپی SNI ها")
            textSize = 12f
            typeface = Ui.bold(this@SniScannerActivity)
            setOnClickListener { copyToClipboard(LocaleHelper.loc("SNIs", "SNI ها"), workingSni.joinToString("\n")) }
        }
        resultButtonsRow.addView(copySniButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(resultButtonsRow)

        val scroll = ScrollView(this)
        scroll.addView(box)
        setContentView(screen(R.string.sni_scanner_title, scroll))
    }

    /** Generate random IPs from known CDN CIDR ranges */
    private fun generateEdgeIps(count: Int): List<String> {
        val rng = java.util.Random()
        val ips = mutableSetOf<String>()
        while (ips.size < count) {
            val range = CDN_RANGES[rng.nextInt(CDN_RANGES.size)]
            val ip = randomIpFromCidr(range, rng)
            if (ip != null) ips.add(ip)
        }
        return ips.toList()
    }

    private fun randomIpFromCidr(cidr: String, rng: java.util.Random): String? {
        return try {
            val parts = cidr.split("/")
            val prefix = parts[0]
            val bits = parts[1].toInt()
            val octets = prefix.split(".").map { it.toInt() }
            val base = (octets[0] shl 24) or (octets[1] shl 16) or (octets[2] shl 8) or octets[3]
            val hostBits = 32 - bits
            if (hostBits <= 0) return prefix
            val hostCount = 1 shl hostBits
            val offset = rng.nextInt(hostCount - 2) + 1  // skip .0 and .255
            val ip = base or offset
            "${(ip shr 24) and 0xFF}.${(ip shr 16) and 0xFF}.${(ip shr 8) and 0xFF}.${ip and 0xFF}"
        } catch (_: Exception) { null }
    }

    private fun startScan() {
        val sniList = parseList(sniListInput.text.toString())
        if (sniList.isEmpty()) {
            Toast.makeText(this, R.string.sni_scanner_no_sni, Toast.LENGTH_SHORT).show()
            return
        }

        scanning = true
        workingSni.clear()
        workingEdges.clear()
        scanButton.setText(R.string.sni_scanner_stop_btn)
        saveButton.isEnabled = false
        resultButtonsRow.visibility = View.GONE
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        resultsText.text = LocaleHelper.loc("Generating $ipCount random IPs from CDN ranges...", "در حال تولید $ipCount آی‌پی تصادفی از رنج‌های CDN...")

        val edges = generateEdgeIps(ipCount)
        val total = edges.size * sniList.size
        var done = 0

        Thread {
            val sb = StringBuilder()
            sb.appendLine(LocaleHelper.loc("🔍 Scanning ${edges.size} IP × ${sniList.size} SNI = $total combinations\n", "🔍 اسکن ${edges.size} IP × ${sniList.size} SNI = $total ترکیب\n"))
            runOnUiThread { resultsText.text = sb.toString() }

            for (ip in edges) {
                if (!scanning) break
                for (sni in sniList) {
                    if (!scanning) break
                    val result = testTls(ip, 443, sni, TIMEOUT_MS)
                    done++
                    val pct = (done * 100) / total
                    if (result.success) {
                        synchronized(workingSni) { if (sni !in workingSni) workingSni.add(sni) }
                        synchronized(workingEdges) { if (ip !in workingEdges) workingEdges.add(ip) }
                        sb.appendLine("✅ $ip + $sni (${result.ms}ms)")
                    }
                    // Only show failures for small scans
                    else if (ipCount <= 50) {
                        sb.appendLine("❌ $ip + $sni")
                    }
                    runOnUiThread {
                        progressBar.progress = pct
                        resultsText.text = sb.toString()
                    }
                }
            }
            runOnUiThread {
                scanning = false
                scanButton.setText(R.string.sni_scanner_start_btn)
                progressBar.visibility = View.GONE
                sb.appendLine()
                if (workingSni.isNotEmpty() || workingEdges.isNotEmpty()) {
                    saveButton.isEnabled = true
                    resultButtonsRow.visibility = View.VISIBLE
                    sb.appendLine(getString(R.string.sni_scanner_summary,
                        workingSni.size, workingEdges.size))
                } else {
                    resultButtonsRow.visibility = View.GONE
                    sb.appendLine(LocaleHelper.loc("No active combinations found. Increase the count or try new SNIs.", "هیچ ترکیب فعالی پیدا نشد. تعداد رو بیشتر کنید یا SNI جدید امتحان کنید."))
                }
                resultsText.text = sb.toString()
            }
        }.start()
    }

    private fun stopScan() {
        scanning = false
        scanButton.setText(R.string.sni_scanner_start_btn)
    }

    private fun saveResults() {
        if (workingSni.isNotEmpty()) {
            store.psiphonCdnSniHostnames = workingSni.joinToString(", ")
        }
        if (workingEdges.isNotEmpty()) {
            store.psiphonCdnEdgeIps = workingEdges.joinToString(", ")
        }
        // Cache results with timestamp (24hr expiry)
        store.cachedEdgeIps = workingEdges.joinToString(", ")
        store.cachedSniList = workingSni.joinToString(", ")
        store.scanCacheTime = System.currentTimeMillis()
        Toast.makeText(this, R.string.sni_scanner_saved, Toast.LENGTH_SHORT).show()
    }

    /** Quick auto-test: test Iranian SNIs against 10 random CDN IPs */
    private fun autoTestSni() {
        if (scanning) return
        scanning = true
        scanButton.isEnabled = false
        resultsText.text = getString(R.string.sni_testing)
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0

        Thread {
            val snis = IRAN_SNI_LIST.split("\n").filter { it.isNotBlank() }
            val edges = generateEdgeIps(10)
            val total = edges.size * snis.size
            var done = 0
            val foundSni = mutableListOf<String>()
            val foundIps = mutableListOf<String>()

            for (ip in edges) {
                if (!scanning) break
                for (sni in snis) {
                    if (!scanning) break
                    val r = testTls(ip, 443, sni, TIMEOUT_MS)
                    done++
                    if (r.success) {
                        if (sni !in foundSni) foundSni.add(sni)
                        if (ip !in foundIps) foundIps.add(ip)
                    }
                    runOnUiThread { progressBar.progress = (done * 100) / total }
                }
            }
            runOnUiThread {
                scanning = false
                scanButton.isEnabled = true
                progressBar.visibility = View.GONE
                if (foundSni.isNotEmpty()) {
                    sniListInput.setText(foundSni.joinToString("\n"))
                    workingSni.clear(); workingSni.addAll(foundSni)
                    workingEdges.clear(); workingEdges.addAll(foundIps)
                    saveButton.isEnabled = true
                    resultButtonsRow.visibility = View.VISIBLE
                    resultsText.text = LocaleHelper.loc("✅ ${foundSni.size} active SNIs · ${foundIps.size} working IPs", "✅ ${foundSni.size} SNI فعال · ${foundIps.size} IP کارآمد")
                } else {
                    resultsText.text = LocaleHelper.loc("❌ No active SNIs found", "❌ هیچ SNI فعالی پیدا نشد")
                }
            }
        }.start()
    }

    private data class TlsResult(val success: Boolean, val ms: Long)

    private fun testTls(host: String, port: Int, sni: String, timeoutMs: Int): TlsResult {
        return try {
            val t0 = System.nanoTime()
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf(TrustAllManager()), null)
            val factory = ctx.socketFactory
            val sock = factory.createSocket() as SSLSocket
            sock.soTimeout = timeoutMs
            if (sni.isNotEmpty()) {
                val params = sock.sslParameters
                params.serverNames = listOf(javax.net.ssl.SNIHostName(sni))
                sock.sslParameters = params
            }
            sock.connect(InetSocketAddress(host, port), timeoutMs)
            sock.startHandshake()
            val ms = (System.nanoTime() - t0) / 1_000_000
            sock.close()
            TlsResult(true, ms)
        } catch (_: Exception) {
            TlsResult(false, -1)
        }
    }

    private class TrustAllManager : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>?, type: String?) {}
        override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>?, type: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, LocaleHelper.loc("$label copied", "$label کپی شد"), Toast.LENGTH_SHORT).show()
    }

    private fun parseList(text: String): List<String> =
        text.split(',', '\n', ' ', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    companion object {
        private const val TIMEOUT_MS = 5000

        /** Iranian domestic domains (CDN-fronted, work during national internet) */
        private const val IRAN_SNI_LIST =
            // فروشگاه و خرید
            "digikala.com\ntorob.com\nbasalam.com\nsnappmarket.com\nemalls.ir\n" +
            "snapp.ir\ntapsi.ir\ndivar.ir\nsheypoor.com\n" +
            // بانک‌ها و پرداخت
            "shaparak.ir\nbmi.ir\nbpi.ir\nmellat.ir\nsaman.ir\nparsian-bank.ir\n" +
            "saderat.ir\ntejarat-bank.ir\nrefah-bank.ir\npostbank.ir\n" +
            "keshavarzi.ir\nbnr.ir\nenibank.ir\n" +
            "sep.ir\nfanap.ir\njibit.ir\n" +
            // پیام‌رسان‌ها
            "eitaa.com\nrubika.ir\nbale.ai\nigap.net\ngap.im\nsoroush-plus.ir\n" +
            // هوش مصنوعی ایرانی
            "chat.part.ai\nhooshyar.ai\none.ai\n" +
            // موتور جستجو
            "parsijoo.ir\nyooz.ir\n" +
            // ویدیو و سرگرمی
            "aparat.com\nfilimo.ir\nnamava.ir\ntv.ir\ntelewebion.com\n" +
            // اخبار و رسانه
            "varzesh3.com\nisna.ir\nirna.ir\ntasnimnews.com\nmehrnews.com\n" +
            "khabaronline.ir\ntabnak.ir\nfarsnews.ir\nyjc.ir\n" +
            // فروشگاه اپ
            "myket.ir\ncafebazaar.ir\nanardoni.com\n" +
            // اپراتور و مخابرات
            "irancell.ir\nmci.ir\nrightel.ir\nshatel.ir\nasiatech.ir\n" +
            // سایت‌های دولتی و خدمات
            "dolat.ir\nepolice.ir\nthmporg.ir\nmyeservices.ir\n" +
            "enamad.ir\npost.ir\ntic.ir\nsci.org.ir\n" +
            // تکنولوژی و فناوری
            "zoomit.ir\nnamnak.com\ndigiato.com\ngadgetnews.net\n" +
            // دانشگاه
            "sharif.edu\nut.ac.ir\nmodares.ac.ir\niust.ac.ir\namu.ac.ir"

        /** International SNI list */
        private const val INTL_SNI_LIST =
            // Search & portals
            "google.com\nbing.com\nyahoo.com\nduckduckgo.com\nwikipedia.org\n" +
            // Cloud & CDN
            "cloudflare.com\nfastly.com\nakamai.com\naws.amazon.com\nazure.microsoft.com\n" +
            "cloud.google.com\ncloudfront.net\n" +
            // Big tech
            "microsoft.com\napple.com\namazon.com\n" +
            // Dev & code
            "github.com\ngitlab.com\nstackoverflow.com\nnpmjs.com\npypi.org\n" +
            "docker.com\nbitbucket.org\n" +
            // Email
            "gmail.com\noutlook.com\nprotonmail.com\nmail.yahoo.com\nicloud.com\n" +
            // AI
            "openai.com\nanthropic.com\nclaude.ai\nchat.openai.com\ngemini.google.com\n" +
            "huggingface.co\nperplexity.ai\n" +
            // Video & media
            "youtube.com\nspotify.com\ntwitch.tv\nsoundcloud.com\n" +
            // News & weather
            "bbc.com\ncnn.com\nreuters.com\nweather.com\naccuweather.com\n" +
            // Utility & tools
            "speedtest.net\nvirustotal.com\narchive.org\nmedium.com\nnotion.so\n" +
            "zoom.us\nslack.com\ndropbox.com\ndrive.google.com"

        /** Combined: Iranian first, then international */
        private const val DEFAULT_SNI_LIST = IRAN_SNI_LIST + "\n" + INTL_SNI_LIST

        // ---- CDN provider domain lists ----
        private const val CDN_CLOUDFLARE =
            "cloudflare.com\ncloudflare-dns.com\none.one.one.one\n" +
            "pages.dev\nworkers.dev\ncdnjs.cloudflare.com\n" +
            "dash.cloudflare.com\nspeed.cloudflare.com"

        private const val CDN_AKAMAI =
            "akamai.com\nakamaized.net\nakamaihd.net\n" +
            "akadns.net\nedgekey.net\nedgesuite.net\n" +
            "akamai-staging.net\nakamai.net"

        private const val CDN_FASTLY =
            "fastly.com\nfastly.net\nfastlylb.net\n" +
            "global.ssl.fastly.net\nfastly-edge.com\n" +
            "a.fastly.com"

        private const val CDN_AMAZON_CF =
            "cloudfront.net\naws.amazon.com\namazonaws.com\n" +
            "s3.amazonaws.com\nelasticbeanstalk.com\n" +
            "awsstatic.com\namazon.com"

        private const val CDN_AZURE =
            "azure.microsoft.com\nazureedge.net\nazurefd.net\n" +
            "azure.com\nwindows.net\nmsecnd.net\n" +
            "trafficmanager.net\nblob.core.windows.net"

        private const val CDN_GOOGLE =
            "cloud.google.com\ngoogleapis.com\ngstatic.com\n" +
            "googlevideo.com\ngoogle.com\nyoutube.com\n" +
            "ggpht.com\ngoogleusercontent.com"

        // ---- Per-CDN IP ranges ----
        private val CDN_IP_CLOUDFLARE = arrayOf(
            "104.16.0.0/14", "104.20.0.0/16", "104.21.0.0/16",
            "104.22.0.0/16", "104.24.0.0/14",
            "172.67.0.0/16", "141.101.64.0/18", "162.159.128.0/17",
            "198.41.128.0/17", "190.93.240.0/20", "188.114.96.0/20",
            "197.234.240.0/22", "108.162.192.0/18", "131.0.72.0/22"
        )
        private val CDN_IP_FASTLY = arrayOf(
            "151.101.0.0/16", "199.232.0.0/16", "151.101.64.0/18"
        )
        private val CDN_IP_AKAMAI = arrayOf(
            "23.32.0.0/11", "104.64.0.0/10", "95.100.0.0/15",
            "184.24.0.0/13", "2.16.0.0/13"
        )
        private val CDN_IP_GCORE = arrayOf(
            "92.223.64.0/22", "92.38.128.0/18"
        )
        private val CDN_IP_AMAZON = arrayOf(
            "13.32.0.0/15", "13.224.0.0/14", "52.84.0.0/15",
            "54.230.0.0/16", "54.192.0.0/16", "99.84.0.0/16"
        )
        private val CDN_IP_AZURE = arrayOf(
            "13.107.42.0/24", "13.107.213.0/24", "150.171.40.0/24",
            "204.79.197.0/24", "20.60.0.0/16"
        )

        /** All CDN CIDR ranges combined */
        private val CDN_RANGES = CDN_IP_CLOUDFLARE + CDN_IP_FASTLY + CDN_IP_AKAMAI + CDN_IP_GCORE + CDN_IP_AMAZON
    }
}
