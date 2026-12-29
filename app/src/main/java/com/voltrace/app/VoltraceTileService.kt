package com.voltrace.app

import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.voltrace.app.vpn.FirewallVpnService

/** Quick Settings tile: shows whether protection is on and flips it with a tap. */
class VoltraceTileService : TileService() {

    override fun onStartListening() {
        show(FirewallVpnService.running.value)
    }

    override fun onClick() {
        val wasOn = FirewallVpnService.running.value
        if (Toggle.toggle(this)) {
            show(!wasOn)
        } else {
            val intent = Toggle.openApp(this)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 20, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                )
            } else {
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(intent)
            }
        }
    }

    private fun show(on: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Voltrace"
        tile.subtitle = if (on) "On" else "Off"
        tile.updateTile()
    }
}
