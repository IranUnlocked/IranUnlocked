package com.iranunlocked.vpn.service

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import com.iranunlocked.vpn.data.Store

/** Starts/stops the right VPN service for the selected engine/server. */
object Tunnel {

    /**
     * Whether the Firefox VPN service is running.
     * Kept here (not in FirefoxVpnService) so we can check it without loading
     * FirefoxVpnService's companion object, which triggers System.loadLibrary("gocore").
     *
     * Also persisted to SharedPreferences for cross-process visibility since
     * Firefox runs in its own :firefox process.
     */
    @Volatile var firefoxRunning = false
        set(value) {
            field = value
            try {
                lastCtx?.getSharedPreferences("tunnel_state", Context.MODE_PRIVATE)
                    ?.edit()?.putBoolean("firefox_running", value)?.apply()
            } catch (_: Exception) {}
        }

    internal var lastCtx: Context? = null

    /** Refresh firefoxRunning from SharedPreferences (call from main process). */
    fun refreshFirefoxState(ctx: Context) {
        lastCtx = ctx
        try {
            firefoxRunning = ctx.getSharedPreferences("tunnel_state", Context.MODE_PRIVATE)
                .getBoolean("firefox_running", false)
        } catch (_: Exception) {}
    }

    private fun stopAll(ctx: Context) {
        stopService(ctx, XrayVpnService::class.java, XrayVpnService.ACTION_STOP)
        stopService(ctx, OpenVpnService::class.java, OpenVpnService.ACTION_STOP)
        stopService(ctx, PsiphonVpnService::class.java, PsiphonVpnService.ACTION_STOP)
        stopService(ctx, AetherVpnService::class.java, AetherVpnService.ACTION_STOP)
        // Only touch FirefoxVpnService if it's actually running — loading its class
        // triggers System.loadLibrary("gocore") which conflicts with V2Ray's Go runtime
        if (firefoxRunning) {
            try {
                ctx.startService(Intent(ctx, FirefoxVpnService::class.java)
                    .setAction(FirefoxVpnService.ACTION_STOP))
            } catch (_: Exception) {}
        }
    }

    fun start(ctx: Context) {
        val store = Store.get(ctx)
        stopAll(ctx)
        // Always wait a moment for cleanup — running flag is set false AFTER cleanup finishes,
        // so we must wait even if running appears false (cleanup may still be in progress).
        Thread {
            var waited = 0
            while (waited < 6000 && (AetherVpnService.running || PsiphonVpnService.running ||
                    XrayVpnService.running || OpenVpnService.running ||
                    firefoxRunning)) {
                Thread.sleep(200)
                waited += 200
            }
            // Extra grace period for cleanup to finish even after running becomes false
            if (waited > 0) Thread.sleep(500)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                launchEngine(ctx, store)
            }
        }.start()
    }

    private fun launchEngine(ctx: Context, store: Store) {
        val p = store.profile(store.selectedId)
        when {
            store.engine == "firefox" -> {
                launch(ctx, Intent(ctx, FirefoxVpnService::class.java).setAction(FirefoxVpnService.ACTION_START))
            }
            store.engine == "aether" -> {
                launch(ctx, Intent(ctx, AetherVpnService::class.java).setAction(AetherVpnService.ACTION_START))
            }
            store.engine == "psiphon" -> {
                launch(ctx, Intent(ctx, PsiphonVpnService::class.java).setAction(PsiphonVpnService.ACTION_START))
            }
            p?.isOpenVpn == true -> {
                launch(ctx, Intent(ctx, OpenVpnService::class.java).setAction(OpenVpnService.ACTION_START))
            }
            else -> {
                launch(ctx, Intent(ctx, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_START))
            }
        }
    }

    fun stop(ctx: Context) {
        stopAll(ctx)
    }

    private fun launch(ctx: Context, i: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i) else ctx.startService(i)
    }

    /** Only asks a service to stop if it is actually running (avoids spinning it up just to stop). */
    private fun stopService(ctx: Context, cls: Class<*>, action: String) {
        val running = when (cls) {
            XrayVpnService::class.java -> XrayVpnService.running
            OpenVpnService::class.java -> OpenVpnService.running
            PsiphonVpnService::class.java -> PsiphonVpnService.running
            AetherVpnService::class.java -> AetherVpnService.running
            else -> false
        }
        if (!running) return
        try { ctx.startService(Intent(ctx, cls).setAction(action)) } catch (_: Exception) { }
    }

    /**
     * Per-app VPN rules.
     * @param excludeSelf  true for engines that do NOT protect their own sockets
     *   (V2Ray, Aether, Psiphon — they rely on the app being excluded from VPN).
     *   false for OpenVPN, which protects sockets via PROTECTFD — so the app
     *   stays INSIDE the VPN and normal HTTP requests go through the tunnel.
     */
    fun applyPerApp(builder: VpnService.Builder, ctx: Context, excludeSelf: Boolean = true) {
        val store = Store.get(ctx)
        val self = ctx.packageName
        val apps = store.perAppList - self
        when {
            store.perAppMode == "proxy" && apps.isNotEmpty() -> apps.forEach {
                try { builder.addAllowedApplication(it) } catch (_: PackageManager.NameNotFoundException) { }
            }
            store.perAppMode == "bypass" -> {
                if (excludeSelf) builder.addDisallowedApplication(self)
                apps.forEach { try { builder.addDisallowedApplication(it) } catch (_: PackageManager.NameNotFoundException) { } }
            }
            else -> {
                if (excludeSelf) builder.addDisallowedApplication(self)
            }
        }
    }
}
