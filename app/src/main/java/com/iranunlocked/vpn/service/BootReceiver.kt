package com.iranunlocked.vpn.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.iranunlocked.vpn.data.Store

/** Reconnects the last server after the device boots, if the user enabled it. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val a = intent.action
        if (a != Intent.ACTION_BOOT_COMPLETED && a != "android.intent.action.LOCKED_BOOT_COMPLETED") return

        // Always schedule notice checking after boot
        NoticeCheckJob.schedule(ctx)

        val store = Store.get(ctx)
        if (!store.connectOnBoot) return
        if (store.selectedId == null) return
        // Only works if the user already granted VPN permission (prepare returns null).
        if (VpnService.prepare(ctx) != null) return
        try { Tunnel.start(ctx) } catch (_: Exception) { }
    }
}
