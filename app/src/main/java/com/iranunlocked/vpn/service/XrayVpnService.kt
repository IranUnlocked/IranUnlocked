package com.iranunlocked.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.core.ConfigBuilder
import com.iranunlocked.vpn.core.XrayCore
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.ui.MainActivity

class XrayVpnService : VpnService() {

    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var stopping = false
    @Volatile private var lastConfig: String? = null
    @Volatile private var watchdog: Thread? = null
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.iranunlocked.vpn.ui.LocaleHelper.wrap(newBase))
    }

    override fun onCreate() { super.onCreate(); running = true }

    @Volatile private var latestStartId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn(startId)
                return START_NOT_STICKY
            }
            else -> startVpn()
        }
        return START_STICKY
    }

    private fun startVpn() {
        running = true  // ensure running=true even if onCreate didn't re-run
        val store = Store.get(this)
        val profile = store.profile(store.selectedId)
        // must call startForeground() quickly after startForegroundService(), even on failure
        goForeground(profile?.name ?: "", connected = false)
        if (profile == null) {
            VpnState.set(VpnState.Status.STOPPED, "", getString(R.string.no_server_selected))
            stopForegroundCompat()
            stopSelf()
            return
        }
        VpnState.set(VpnState.Status.CONNECTING, profile.name)
        stopping = false

        // all core work runs on one background thread, in order; the main thread never waits
        worker.execute {
            try {
                if (XrayCore.isRunning) XrayCore.stop()
                val opts = store.coreOptions()
                val fd = tun ?: establish(store, profile.name).also { tun = it }
                val config = ConfigBuilder.build(profile, opts, withTun = true)
                XrayCore.start(this, config, fd.fd)
                lastConfig = config
                VpnState.socksPort = opts.socksPort
                VpnState.set(VpnState.Status.CONNECTED, profile.name)
                goForeground(profile.name, connected = true)
                startWatchdog(profile.name)
                com.iranunlocked.vpn.ui.LogActivity.appendTo(com.iranunlocked.vpn.ui.LogActivity.XRAY, "Connected: ${profile.name} (${profile.displayProtocol})")
            } catch (e: Throwable) {
                Log.e(TAG, "start failed", e)
                com.iranunlocked.vpn.ui.LogActivity.appendErrorTo(com.iranunlocked.vpn.ui.LogActivity.XRAY, "Start failed: ${e.message}")
                XrayCore.stop()
                closeTun()
                VpnState.set(VpnState.Status.STOPPED, profile.name, e.message ?: e.javaClass.simpleName)
                stopForegroundCompat()
                stopSelf()
            }
        }
    }

    private fun establish(store: Store, name: String): ParcelFileDescriptor {
        val opts = store.coreOptions()
        val builder = Builder()
            .setSession(name.ifEmpty { getString(R.string.app_name) })
            .setMtu(opts.mtu)
            .addAddress("10.10.14.1", 30)
            .addRoute("0.0.0.0", 0)
        if (opts.ipv6) {
            builder.addAddress("fd66:6969:6969::1", 126)
            builder.addRoute("::", 0)
        }
        val dns = opts.dnsServers.firstOrNull { it.matches(Regex("^[0-9.]+$")) } ?: "1.1.1.1"
        builder.addDnsServer(dns)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        Tunnel.applyPerApp(builder, this)
        builder.setConfigureIntent(
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        )
        return builder.establish() ?: throw IllegalStateException(getString(R.string.vpn_permission_missing))
    }

    /**
     * Watches the core after a successful connect. On an unexpected drop:
     *  - neither option on  → stop (traffic flows normally again);
     *  - kill switch on      → keep the tun open with no core, so all traffic is blocked;
     *  - auto-reconnect on   → restart the core on the same tun, retrying every 6s.
     */
    private fun startWatchdog(name: String) {
        if (watchdog?.isAlive == true) return
        val t = Thread {
            while (!stopping) {
                try { Thread.sleep(6000) } catch (_: InterruptedException) { break }
                if (stopping || XrayCore.isRunning) continue
                val store = Store.get(this)
                if (!store.autoReconnect && !store.killSwitch) { main.post { stopVpn() }; break }
                VpnState.set(VpnState.Status.CONNECTING, name) // reconnecting / blocked
                if (store.autoReconnect) {
                    val cfg = lastConfig; val fd = tun
                    if (cfg != null && fd != null) {
                        try {
                            XrayCore.start(this, cfg, fd.fd)
                            VpnState.set(VpnState.Status.CONNECTED, name)
                            main.post { goForeground(name, connected = true) }
                        } catch (_: Exception) { /* retry next tick; tun stays blocking */ }
                    }
                }
            }
        }
        t.isDaemon = true
        watchdog = t
        t.start()
    }

    private fun stopVpn(stopStartId: Int = -1) {
        stopping = true
        watchdog?.interrupt()
        VpnState.set(VpnState.Status.STOPPED)
        VpnState.socksPort = 0
        running = false          // before stopSelf so Tunnel.start() sees it immediately
        stopForegroundCompat()
        val capturedId = if (stopStartId > 0) stopStartId else latestStartId
        worker.execute {
            XrayCore.stop()
            closeTun()
            main.post { stopForegroundCompat(); stopSelf(capturedId) }
        }
    }

    private fun closeTun() {
        try { tun?.close() } catch (_: Exception) { }
        tun = null
    }

    override fun onRevoke() {
        stopVpn()
    }

    override fun onDestroy() {
        stopping = true
        watchdog?.interrupt()
        // never block the main thread here; finish the cleanup in the background
        worker.execute {
            XrayCore.stop()
            closeTun()
        }
        worker.shutdown()
        running = false
        if (VpnState.status != VpnState.Status.STOPPED) VpnState.set(VpnState.Status.STOPPED)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- notification

    private fun goForeground(name: String, connected: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, XrayVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL)
        else Notification.Builder(this)
        val n = b.setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(getString(if (connected) R.string.connected else R.string.connecting))
            .setContentText(name)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.disconnect), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
    }

    companion object {
        private const val TAG = "XrayVpnService"
        private const val CHANNEL = "vpn"
        private const val NOTIF_ID = 1
        @Volatile var running = false
        const val ACTION_START = "com.iranunlocked.vpn.START"
        const val ACTION_STOP = "com.iranunlocked.vpn.STOP"

        /** Caller must have already obtained VPN permission via VpnService.prepare(). */
        fun start(ctx: Context) {
            val i = Intent(ctx, XrayVpnService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            try {
                ctx.startService(Intent(ctx, XrayVpnService::class.java).setAction(ACTION_STOP))
            } catch (e: Exception) {
                Log.w(TAG, "stop failed", e)
            }
        }
    }
}
