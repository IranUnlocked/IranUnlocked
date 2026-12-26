package com.iranunlocked.vpn.service

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/** Process-wide connection state with main-thread listeners. */
object VpnState {
    enum class Status { STOPPED, CONNECTING, CONNECTED }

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

    /** Local SOCKS proxy port used by the active engine (for IP checking through tunnel). */
    @Volatile var socksPort: Int = 0

    val running: Boolean get() = status == Status.CONNECTED

    private var rxBase = 0L
    private var txBase = 0L

    /** Bytes received/sent through the tunnel since connecting (the core runs in our uid). */
    fun traffic(): Pair<Long, Long> {
        if (status != Status.CONNECTED) return 0L to 0L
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

    fun set(s: Status, name: String = profileName, error: String? = null) {
        status = s
        profileName = name
        lastError = error
        if (s != Status.CONNECTING) statusDetail = null
        if (s == Status.STOPPED) socksPort = 0
        if (s == Status.CONNECTED) {
            connectedAt = System.currentTimeMillis()
            val uid = android.os.Process.myUid()
            rxBase = android.net.TrafficStats.getUidRxBytes(uid)
            txBase = android.net.TrafficStats.getUidTxBytes(uid)
        }
        main.post { listeners.forEach { it() } }
    }
}
