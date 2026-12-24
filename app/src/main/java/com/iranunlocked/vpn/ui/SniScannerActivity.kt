package com.iranunlocked.vpn.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.iranunlocked.vpn.R
import java.net.InetSocketAddress
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/**
 * SNI Scanner — tests TLS handshakes with different SNI hostnames
 * against CDN edge IPs to find working combinations for Psiphon CDN Fronting.
 *
 * Similar to shirokhorshid's CDN scan, but standalone — works without Psiphon
 * by directly probing TLS on port 443 with each SNI hostname.
 */
class SniScannerActivity : BaseActivity() {

    private lateinit var edgeIpsInput: EditText
    private lateinit var sniListInput: EditText
    private lateinit var resultsText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var scanButton: Button
    private lateinit var saveButton: Button

    @Volatile private var scanning = false
    private val workingSni = mutableListOf<String>()
    private val workingEdges = mutableListOf<String>()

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

        // CDN Edge IPs
        val edgeLabel = TextView(this).apply {
            setText(R.string.sni_scanner_edges_label)
            textSize = 12f
            typeface = Ui.bold(this@SniScannerActivity)
            setTextColor(getColor(R.color.text))
        }
        box.addView(edgeLabel)
        edgeIpsInput = EditText(this).apply {
            hint = "104.16.0.1\n172.67.1.1\n141.101.64.0/24"
            textDirection = View.TEXT_DIRECTION_LTR
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            typeface = Ui.regular(this@SniScannerActivity)
            textSize = 12f
            minLines = 3
            maxLines = 5
            // pre-fill from settings or use defaults
            val saved = store.psiphonCdnEdgeIps
            if (saved.isNotBlank()) setText(saved)
            else setText(DEFAULT_EDGE_IPS)
        }
        box.addView(edgeIpsInput)

        // SNI Hostnames
        val sniLabel = TextView(this).apply {
            setText(R.string.sni_scanner_sni_label)
            textSize = 12f
            typeface = Ui.bold(this@SniScannerActivity)
            setTextColor(getColor(R.color.text))
            setPadding(0, dp(12f), 0, 0)
        }
        box.addView(sniLabel)
        sniListInput = EditText(this).apply {
            hint = "google.com\nbing.com\ncloudflare.com\namazon.com"
            textDirection = View.TEXT_DIRECTION_LTR
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            typeface = Ui.regular(this@SniScannerActivity)
            textSize = 12f
            minLines = 3
            maxLines = 5
            // pre-fill from settings
            val saved = store.psiphonCdnSniHostnames
            if (saved.isNotBlank()) setText(saved)
            else setText(DEFAULT_SNI_LIST)
        }
        box.addView(sniListInput)

        // Buttons row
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

        val scroll = ScrollView(this)
        scroll.addView(box)
        setContentView(screen(R.string.sni_scanner_title, scroll))
    }

    private fun startScan() {
        val edges = parseList(edgeIpsInput.text.toString())
        val sniList = parseList(sniListInput.text.toString())

        if (edges.isEmpty()) {
            Toast.makeText(this, R.string.sni_scanner_no_edges, Toast.LENGTH_SHORT).show()
            return
        }
        if (sniList.isEmpty()) {
            Toast.makeText(this, R.string.sni_scanner_no_sni, Toast.LENGTH_SHORT).show()
            return
        }

        scanning = true
        workingSni.clear()
        workingEdges.clear()
        scanButton.setText(R.string.sni_scanner_stop_btn)
        saveButton.isEnabled = false
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        resultsText.text = getString(R.string.sni_scanner_scanning)

        val total = edges.size * (sniList.size + 1) // +1 for no-SNI variant
        var done = 0

        Thread {
            val sb = StringBuilder()
            for (ip in edges) {
                if (!scanning) break
                // Test each SNI hostname
                for (sni in sniList) {
                    if (!scanning) break
                    val result = testTls(ip, 443, sni, TIMEOUT_MS)
                    done++
                    val pct = (done * 100) / total
                    if (result.success) {
                        synchronized(workingSni) { if (sni !in workingSni) workingSni.add(sni) }
                        synchronized(workingEdges) { if (ip !in workingEdges) workingEdges.add(ip) }
                        sb.appendLine("✅ $ip + SNI=$sni (${result.ms}ms)")
                    } else {
                        sb.appendLine("❌ $ip + SNI=$sni")
                    }
                    runOnUiThread {
                        progressBar.progress = pct
                        resultsText.text = sb.toString()
                    }
                }
                // Test without SNI
                if (scanning) {
                    val result = testTls(ip, 443, "", TIMEOUT_MS)
                    done++
                    val pct = (done * 100) / total
                    if (result.success) {
                        synchronized(workingEdges) { if (ip !in workingEdges) workingEdges.add(ip) }
                        sb.appendLine("✅ $ip + no-SNI (${result.ms}ms)")
                    } else {
                        sb.appendLine("❌ $ip + no-SNI")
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
                if (workingSni.isNotEmpty() || workingEdges.isNotEmpty()) {
                    saveButton.isEnabled = true
                    sb.appendLine()
                    sb.appendLine(getString(R.string.sni_scanner_summary,
                        workingSni.size, workingEdges.size))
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

    /** Trust-all X509 manager for probing (we only care if the handshake completes). */
    private class TrustAllManager : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>?, type: String?) {}
        override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>?, type: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
    }

    private fun parseList(text: String): List<String> =
        text.split(',', '\n', ' ', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    companion object {
        private const val TIMEOUT_MS = 5000
        private const val DEFAULT_SNI_LIST =
            "google.com\nbing.com\ncloudflare.com\namazon.com\nmicrosoft.com\napple.com\nyahoo.com\nwikipedia.org"

        /** Popular CDN edge IPs — Cloudflare, Fastly, Akamai, Gcore */
        private const val DEFAULT_EDGE_IPS =
            "104.16.0.1\n104.17.0.1\n104.18.0.1\n104.19.0.1\n104.20.0.1\n" +
            "104.21.0.1\n104.22.0.1\n104.24.0.1\n104.25.0.1\n104.26.0.1\n" +
            "172.67.0.1\n172.67.1.1\n172.67.2.1\n172.67.128.1\n172.67.129.1\n" +
            "141.101.64.1\n141.101.65.1\n141.101.66.1\n141.101.67.1\n" +
            "162.159.128.1\n162.159.129.1\n162.159.130.1\n" +
            "198.41.128.1\n198.41.129.1\n" +
            "151.101.1.1\n151.101.65.1\n151.101.129.1\n151.101.193.1\n" +  // Fastly
            "23.32.0.1\n23.33.0.1\n23.35.0.1\n23.40.0.1\n" +              // Akamai
            "92.223.64.1\n92.223.65.1"                                      // Gcore
    }
}
