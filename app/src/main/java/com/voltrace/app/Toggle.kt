package com.voltrace.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.service.quicksettings.TileService
import com.voltrace.app.data.Prefs
import com.voltrace.app.vpn.FirewallVpnService

/** Shared on/off logic for the Quick Settings tile and the home-screen widget. */
object Toggle {
    /**
     * True when a tap cannot simply flip protection and has to open the app instead: turning
     * off while the app lock is on, or turning on with no rules or without VPN permission.
     */
    fun needsApp(context: Context): Boolean {
        if (FirewallVpnService.running.value) return Prefs.appLock(context)
        if (Prefs.blocked(context).isEmpty() && Prefs.monitored(context).isEmpty()) return true
        return try {
            VpnService.prepare(context) != null
        } catch (e: Exception) {
            true
        }
    }

    /** Flips protection. Returns false, doing nothing, when the app has to be opened instead. */
    fun toggle(context: Context): Boolean {
        if (needsApp(context)) return false
        if (FirewallVpnService.running.value) FirewallVpnService.stop(context) else FirewallVpnService.start(context)
        return true
    }

    fun openApp(context: Context): Intent =
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Makes the tile and widgets show the current state. */
    fun refreshControls(context: Context) {
        try {
            TileService.requestListeningState(context, ComponentName(context, VoltraceTileService::class.java))
        } catch (_: Exception) {
        }
        try {
            VoltraceWidget.refresh(context)
        } catch (_: Exception) {
        }
    }
}
