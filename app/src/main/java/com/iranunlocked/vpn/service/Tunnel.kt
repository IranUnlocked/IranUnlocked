package com.iranunlocked.vpn.service

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import com.iranunlocked.vpn.data.Store

/** Starts/stops the right VPN service for the selected engine/server. */
object Tunnel {

    private fun stopAll(ctx: Context) {
        stopService(ctx, XrayVpnService::class.java, XrayVpnService.ACTION_STOP)
        stopService(ctx, OpenVpnService::class.java, OpenVpnService.ACTION_STOP)
        stopService(ctx, PsiphonVpnService::class.java, PsiphonVpnService.ACTION_STOP)
        stopService(ctx, AetherVpnService::class.java, AetherVpnService.ACTION_STOP)
    }

    fun start(ctx: Context) {
        val store = Store.get(ctx)
        val p = store.profile(store.selectedId)
        stopAll(ctx)
        // Wait for previous service to actually stop (up to 2s)
        val wasRunning = AetherVpnService.running || PsiphonVpnService.running ||
            XrayVpnService.running || OpenVpnService.running
        if (wasRunning) {
            Thread {
                var waited = 0
                while (waited < 2000 && (AetherVpnService.running || PsiphonVpnService.running ||
                        XrayVpnService.running || OpenVpnService.running)) {
                    Thread.sleep(200)
                    waited += 200
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    launchEngine(ctx, store, p)
                }
            }.start()
        } else {
            launchEngine(ctx, store, p)
        }
    }

    private fun launchEngine(ctx: Context, store: Store, p: com.iranunlocked.vpn.data.ServerProfile?) {
        when {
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

    /** Per-app VPN rules shared by both engines. */
    fun applyPerApp(builder: VpnService.Builder, ctx: Context) {
        val store = Store.get(ctx)
        val self = ctx.packageName
        val apps = store.perAppList - self
        when {
            store.perAppMode == "proxy" && apps.isNotEmpty() -> apps.forEach {
                try { builder.addAllowedApplication(it) } catch (_: PackageManager.NameNotFoundException) { }
            }
            store.perAppMode == "bypass" -> {
                builder.addDisallowedApplication(self)
                apps.forEach { try { builder.addDisallowedApplication(it) } catch (_: PackageManager.NameNotFoundException) { } }
            }
            // our own traffic (the cores themselves, sub updates) never goes back into the tunnel
            else -> builder.addDisallowedApplication(self)
        }
    }
}
