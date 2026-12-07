package com.iranunlocked.vpn.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.iranunlocked.vpn.App
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.SubscriptionUpdater
import com.iranunlocked.vpn.data.TgProxy
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/** Loads Telegram MTProto proxies from the remote list, pings them and sorts by latency. */
class TelegramProxyActivity : BaseActivity() {

    private val proxies = ArrayList<TgProxy>()
    private val ui = Handler(Looper.getMainLooper())
    private var pool = Executors.newFixedThreadPool(16)
    private lateinit var adapter: BaseAdapter
    private lateinit var status: TextView
    @Volatile private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = TextView(this).apply {
            textSize = 12f; typeface = Ui.regular(this@TelegramProxyActivity)
            setTextColor(getColor(R.color.text_secondary))
            setPadding(Ui.dp(this@TelegramProxyActivity, 18f), Ui.dp(this@TelegramProxyActivity, 6f),
                Ui.dp(this@TelegramProxyActivity, 18f), Ui.dp(this@TelegramProxyActivity, 6f))
        }

        val list = ListView(this).apply {
            divider = null; clipToPadding = false
            setPadding(Ui.dp(this@TelegramProxyActivity, 12f), 0, Ui.dp(this@TelegramProxyActivity, 12f), Ui.dp(this@TelegramProxyActivity, 16f))
        }
        adapter = object : BaseAdapter() {
            override fun getCount() = proxies.size
            override fun getItem(i: Int) = proxies[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, convertView: View?, parent: ViewGroup): View = row(proxies[i], convertView)
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> if (pos < proxies.size) openProxy(proxies[pos]) }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(status)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(screen(R.string.telegram_proxy, root, R.drawable.ic_refresh to { load() }))
        load()
    }

    private fun load() {
        if (loading) return
        loading = true
        proxies.clear(); adapter.notifyDataSetChanged()
        status.text = getString(R.string.loading)
        Thread {
            val got = try { loadProxies() } catch (_: Exception) { emptyList() }
            val capped = got.take(120)
            ui.post {
                proxies.addAll(capped)
                adapter.notifyDataSetChanged()
                status.text = if (capped.isEmpty()) getString(R.string.nothing_found)
                else getString(R.string.testing_n, capped.size)
            }
            if (capped.isEmpty()) { loading = false; return@Thread }
            val remaining = java.util.concurrent.atomic.AtomicInteger(capped.size)
            for (p in capped) pool.execute {
                p.delay = pingTcp(p)
                ui.post {
                    resort()
                    if (remaining.decrementAndGet() == 0) {
                        loading = false
                        val alive = proxies.count { it.delay >= 0 }
                        status.text = getString(R.string.proxies_alive, alive, proxies.size)
                    }
                }
            }
        }.start()
    }

    /** Reads the remote file: direct proxy links are used as-is; http(s) lines are fetched and parsed. */
    private fun loadProxies(): List<TgProxy> {
        val body = SubscriptionUpdater.fetch(App.TG_PROXY_URL)
        val out = LinkedHashMap<String, TgProxy>()
        for (raw in body.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val direct = TgProxy.parseLine(line)
            if (direct != null) { out[direct.id] = direct; continue }
            if (line.startsWith("http")) {
                try { TgProxy.parseMany(SubscriptionUpdater.fetch(line)).forEach { out[it.id] = it } } catch (_: Exception) { }
            }
        }
        return out.values.toList()
    }

    private fun pingTcp(p: TgProxy): Int {
        val s = Socket()
        val t0 = System.currentTimeMillis()
        return try {
            s.connect(InetSocketAddress(p.server, p.pingPort), 4000)
            (System.currentTimeMillis() - t0).toInt()
        } catch (_: Exception) { TgProxy.FAIL } finally { try { s.close() } catch (_: Exception) { } }
    }

    private fun resort() {
        proxies.sortWith(compareBy { if (it.delay < 0) Int.MAX_VALUE else it.delay })
        adapter.notifyDataSetChanged()
    }

    private fun openProxy(p: TgProxy) {
        // tg:// opens Telegram directly; fall back to the https link only if no app handles tg://
        if (!tryOpen(p.tgLink) && !tryOpen(p.raw)) toast(getString(R.string.failed))
    }

    private fun tryOpen(uri: String): Boolean = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
        true
    } catch (_: Exception) { false }

    private fun row(p: TgProxy, convertView: View?): View {
        val d = resources.displayMetrics.density
        fun dp(v: Float) = (v * d + 0.5f).toInt()
        val rowView = (convertView as? LinearLayout) ?: LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            val lp = LinearLayout.LayoutParams(-1, -2); lp.setMargins(dp(12f), dp(4f), dp(12f), dp(8f))
            layoutParams = lp
        }
        rowView.removeAllViews()

        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = p.server + (if (p.web) "  ·  web" else "  ·  " + p.port)
            textSize = 13f; typeface = Ui.bold(this@TelegramProxyActivity)
            setTextColor(getColor(R.color.text)); textDirection = View.TEXT_DIRECTION_LTR
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        })
        texts.addView(TextView(this).apply {
            text = getString(R.string.tap_to_open_telegram)
            textSize = 11f; typeface = Ui.regular(this@TelegramProxyActivity)
            setTextColor(getColor(R.color.text_secondary))
        })
        rowView.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))

        val ping = TextView(this).apply {
            textSize = 13f; typeface = Ui.bold(this@TelegramProxyActivity)
            textDirection = View.TEXT_DIRECTION_LTR
            val ms = p.delay
            when {
                ms == TgProxy.UNTESTED -> { text = "…"; setTextColor(getColor(R.color.text_secondary)) }
                ms == TgProxy.FAIL -> { text = getString(R.string.failed); setTextColor(0xFFE24B4A.toInt()) }
                else -> {
                    text = "$ms ms"
                    setTextColor(if (ms < 400) 0xFF43C49E.toInt() else if (ms < 1000) 0xFFEF9F27.toInt() else 0xFFE24B4A.toInt())
                }
            }
        }
        rowView.addView(ping)
        return rowView
    }

    override fun onDestroy() {
        try { pool.shutdownNow() } catch (_: Exception) { }
        super.onDestroy()
    }
}
