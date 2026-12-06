package com.iranunlocked.vpn.service

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.iranunlocked.vpn.ui.MainActivity

class QuickTileService : TileService() {

    private val listener: () -> Unit = { refresh() }

    override fun onStartListening() {
        super.onStartListening()
        VpnState.addListener(listener)
        refresh()
    }

    override fun onStopListening() {
        VpnState.removeListener(listener)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (VpnState.status != VpnState.Status.STOPPED) {
            XrayVpnService.stop(this)
            return
        }
        if (!com.iranunlocked.vpn.core.License.isActive(this) || VpnService.prepare(this) != null) {
            val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    android.app.PendingIntent.getActivity(this, 0, i, android.app.PendingIntent.FLAG_IMMUTABLE)
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(i)
            }
            return
        }
        XrayVpnService.start(this)
    }

    private fun refresh() {
        val tile = qsTile ?: return
        tile.state = when (VpnState.status) {
            VpnState.Status.CONNECTED -> Tile.STATE_ACTIVE
            VpnState.Status.CONNECTING -> Tile.STATE_ACTIVE
            VpnState.Status.STOPPED -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = VpnState.profileName
        tile.updateTile()
    }
}
