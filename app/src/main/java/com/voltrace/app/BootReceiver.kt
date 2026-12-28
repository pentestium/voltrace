package com.voltrace.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.voltrace.app.data.Prefs
import com.voltrace.app.vpn.FirewallVpnService

/** Turns protection back on after a reboot if it was on before. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs.enabled(context)) return
        // prepare() returns null only when the user has already granted VPN permission.
        if (VpnService.prepare(context) == null) FirewallVpnService.start(context)
    }
}
