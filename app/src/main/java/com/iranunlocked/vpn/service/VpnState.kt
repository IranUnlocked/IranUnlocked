package com.iranunlocked.vpn.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Process-wide connection state with main-thread listeners.
 *
 * When the Firefox engine runs in its own process (`:firefox`), state changes
 * are broadcast via an explicit intent so the main process (MainActivity) can
 * update the UI. The main process registers [registerCrossProcess] to receive
 * those broadcasts.
 */
object VpnState {
    enum class Status { STOPPED, CONNECTING, CONNECTED }

    /** Action for cross-process VPN state broadcasts. */
    const val ACTION_STATE = "com.iranunlocked.vpn.VPN_STATE"

    @Volatile var status: Status = Status.STOPPED
        private set
    @Volatile var profileName: String = ""
        private set
    @Volatile var connectedAt: Long = 0
        private set
    @Volatile var lastError: String? = null
        internal set
    /** Detail line shown under "در حال اتصال" (e.g. which CDN/IP is being tried). */
    @Volatile var statusDetail: String? = null
        private set

    /** Local SOCKS proxy port (proxyAddress, no auth) for IP checking through tunnel. */
    @Volatile var socksPort: Int = 0

    val running: Boolean get() = status == Status.CONNECTED

    private var rxBase = 0L
    private var txBase = 0L

    /** Name of the TUN interface (e.g. "tun0") — set by Firefox engine for accurate traffic. */
    @Volatile var tunInterface: String? = null

    /** Bytes received/sent through the tunnel since connecting.
     *  For Firefox engine, reads TUN interface stats to avoid counting Go core's encrypted traffic.
     *  For other engines, uses uid-based TrafficStats as before. */
    fun traffic(): Pair<Long, Long> {
        if (status != Status.CONNECTED) return 0L to 0L
        val tunIf = tunInterface
        if (tunIf != null) {
            // Firefox engine: read TUN interface stats (actual user traffic, not encrypted overhead)
            val rx = android.net.TrafficStats.getRxBytes(tunIf)
            val tx = android.net.TrafficStats.getTxBytes(tunIf)
            if (rx < 0 || tx < 0) return 0L to 0L
            return (rx - rxBase).coerceAtLeast(0) to (tx - txBase).coerceAtLeast(0)
        }
        // Other engines: uid-based stats
        val uid = android.os.Process.myUid()
        val rx = android.net.TrafficStats.getUidRxBytes(uid)
        val tx = android.net.TrafficStats.getUidTxBytes(uid)
        if (rx < 0 || tx < 0) return 0L to 0L
        return (rx - rxBase).coerceAtLeast(0) to (tx - txBase).coerceAtLeast(0)
    }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun setDetail(detail: String?) {
        statusDetail = detail
        main.post { listeners.forEach { it() } }
    }

    private var appContext: Context? = null

    fun set(s: Status, name: String = profileName, error: String? = null) {
        status = s
        profileName = name
        lastError = error
        if (s != Status.CONNECTING) statusDetail = null
        if (s == Status.STOPPED) {
            socksPort = 0
            tunInterface = null
        }
        if (s == Status.CONNECTED) {
            connectedAt = System.currentTimeMillis()
            val tunIf = tunInterface
            if (tunIf != null) {
                rxBase = android.net.TrafficStats.getRxBytes(tunIf)
                txBase = android.net.TrafficStats.getTxBytes(tunIf)
                android.util.Log.d("VpnState", "Traffic base ($tunIf): rx=$rxBase tx=$txBase")
            } else {
                val uid = android.os.Process.myUid()
                rxBase = android.net.TrafficStats.getUidRxBytes(uid)
                txBase = android.net.TrafficStats.getUidTxBytes(uid)
            }
        }
        main.post { listeners.forEach { it() } }
        // Broadcast state change to other processes
        broadcastState(s, name, error)
    }

    /** Send state change as a broadcast so the main process can update UI. */
    private fun broadcastState(s: Status, name: String, error: String?) {
        val ctx = appContext ?: return
        try {
            val intent = Intent(ACTION_STATE).apply {
                setPackage(ctx.packageName)
                putExtra("status", s.name)
                putExtra("name", name)
                putExtra("error", error ?: "")
                putExtra("detail", statusDetail ?: "")
                putExtra("connectedAt", connectedAt)
                putExtra("socksPort", socksPort)
                putExtra("tunInterface", tunInterface ?: "")
            }
            ctx.sendBroadcast(intent)
        } catch (_: Exception) {}
    }

    /**
     * Register a cross-process BroadcastReceiver that updates VpnState from
     * broadcasts sent by the Firefox `:firefox` process. Call from the main
     * process (e.g. in MainActivity.onCreate or Application.onCreate).
     */
    private var crossProcessReceiver: BroadcastReceiver? = null

    fun registerCrossProcess(ctx: Context) {
        appContext = ctx.applicationContext
        if (crossProcessReceiver != null) return
        crossProcessReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val sName = intent.getStringExtra("status") ?: return
                val s = try { Status.valueOf(sName) } catch (_: Exception) { return }
                val name = intent.getStringExtra("name") ?: ""
                val error = intent.getStringExtra("error")?.ifEmpty { null }
                val detail = intent.getStringExtra("detail")?.ifEmpty { null }
                val at = intent.getLongExtra("connectedAt", 0)

                status = s
                profileName = name
                lastError = error
                statusDetail = detail
                val port = intent.getIntExtra("socksPort", 0)
                val tunIf = intent.getStringExtra("tunInterface")?.ifEmpty { null }
                socksPort = if (s == Status.STOPPED) 0 else port
                tunInterface = if (s == Status.STOPPED) null else tunIf
                if (at > 0) connectedAt = at
                // Reset traffic base in main process when we receive tunInterface from firefox process
                if (s == Status.CONNECTED) {
                    val tif = tunInterface
                    if (tif != null) {
                        rxBase = android.net.TrafficStats.getRxBytes(tif)
                        txBase = android.net.TrafficStats.getTxBytes(tif)
                    } else {
                        val uid = android.os.Process.myUid()
                        rxBase = android.net.TrafficStats.getUidRxBytes(uid)
                        txBase = android.net.TrafficStats.getUidTxBytes(uid)
                    }
                }
                // Sync firefoxRunning flag in main process from cross-process broadcast
                if (name.contains("Firefox", ignoreCase = true)) {
                    Tunnel.firefoxRunning = s != Status.STOPPED
                }
                main.post { listeners.forEach { it() } }
            }
        }
        val filter = IntentFilter(ACTION_STATE)
        if (Build.VERSION.SDK_INT >= 34) {
            ctx.applicationContext.registerReceiver(crossProcessReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            ctx.applicationContext.registerReceiver(crossProcessReceiver, filter)
        }
    }

    /** Call to supply context for broadcasting (call from service/activity onCreate). */
    fun initContext(ctx: Context) {
        appContext = ctx.applicationContext
    }
}
