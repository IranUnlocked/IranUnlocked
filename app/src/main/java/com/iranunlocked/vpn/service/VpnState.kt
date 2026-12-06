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
        private set

    val running: Boolean get() = status == Status.CONNECTED

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun set(s: Status, name: String = profileName, error: String? = null) {
        status = s
        profileName = name
        lastError = error
        if (s == Status.CONNECTED) connectedAt = System.currentTimeMillis()
        main.post { listeners.forEach { it() } }
    }
}
