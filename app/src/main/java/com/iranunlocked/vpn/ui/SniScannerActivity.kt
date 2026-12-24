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
            text = "تعداد IP برای اسکن:"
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
            text = "رنج‌های CDN: Cloudflare (104.16-27, 172.67, 141.101, 162.159, 198.41) · Fastly (151.101) · Akamai (23.32-50) · Gcore (92.223)"
            textSize = 10f
            typeface = Ui.regular(this@SniScannerActivity)
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, 0, 0, dp(12f))
        }
        box.addView(rangeInfo)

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
            else setText(DEFAULT_SNI_LIST)
        }
        box.addView(sniListInput)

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
            text = "📋 کپی IP ها"
            textSize = 12f
            typeface = Ui.bold(this@SniScannerActivity)
            setOnClickListener { copyToClipboard("IP ها", workingEdges.joinToString("\n")) }
        }
        resultButtonsRow.addView(copyIpButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(4f)
        })
        copySniButton = Button(this).apply {
            text = "📋 کپی SNI ها"
            textSize = 12f
            typeface = Ui.bold(this@SniScannerActivity)
            setOnClickListener { copyToClipboard("SNI ها", workingSni.joinToString("\n")) }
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
        resultsText.text = "در حال تولید $ipCount آی‌پی تصادفی از رنج‌های CDN..."

        val edges = generateEdgeIps(ipCount)
        val total = edges.size * sniList.size
        var done = 0

        Thread {
            val sb = StringBuilder()
            sb.appendLine("🔍 اسکن ${edges.size} IP × ${sniList.size} SNI = $total ترکیب\n")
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
                    sb.appendLine("هیچ ترکیب فعالی پیدا نشد. تعداد رو بیشتر کنید یا SNI جدید امتحان کنید.")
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
        Toast.makeText(this, R.string.sni_scanner_saved, Toast.LENGTH_SHORT).show()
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
        Toast.makeText(this, "$label کپی شد", Toast.LENGTH_SHORT).show()
    }

    private fun parseList(text: String): List<String> =
        text.split(',', '\n', ' ', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    companion object {
        private const val TIMEOUT_MS = 5000
        private const val DEFAULT_SNI_LIST =
            "google.com\nbing.com\ncloudflare.com\namazon.com\nmicrosoft.com\napple.com\nyahoo.com\nwikipedia.org\ntwitter.com\nfacebook.com"

        /** Known CDN CIDR ranges — IPs are generated randomly from these */
        private val CDN_RANGES = arrayOf(
            // Cloudflare
            "104.16.0.0/14",   "104.20.0.0/16",  "104.21.0.0/16",
            "104.22.0.0/16",   "104.24.0.0/14",
            "172.67.0.0/16",   "141.101.64.0/18", "162.159.128.0/17",
            "198.41.128.0/17", "190.93.240.0/20", "188.114.96.0/20",
            "197.234.240.0/22","108.162.192.0/18", "131.0.72.0/22",
            // Fastly
            "151.101.0.0/16",  "199.232.0.0/16",
            // Akamai
            "23.32.0.0/11",    "104.64.0.0/10",
            // Gcore
            "92.223.64.0/22",  "92.38.128.0/18",
            // Amazon CloudFront
            "13.32.0.0/15",    "13.224.0.0/14",   "52.84.0.0/15",
            "54.230.0.0/16",   "54.192.0.0/16",
        )
    }
}
