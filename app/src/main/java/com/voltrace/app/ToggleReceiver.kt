package com.voltrace.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Flips protection when the home-screen widget is tapped. It is not exported, so only a
 * PendingIntent created by this app can reach it; other apps cannot switch protection off.
 */
class ToggleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Toggle.toggle(context)) {
            try {
                context.startActivity(Toggle.openApp(context))
            } catch (_: Exception) {
            }
        }
        Toggle.refreshControls(context)
    }
}
