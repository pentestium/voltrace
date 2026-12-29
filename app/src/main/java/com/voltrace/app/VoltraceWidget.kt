package com.voltrace.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.voltrace.app.vpn.FirewallVpnService

/** Home-screen widget: shows whether protection is on; a tap flips it or opens the app. */
class VoltraceWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = views(context)
        for (id in ids) manager.updateAppWidget(id, views)
    }

    companion object {
        private const val MINT = 0xFF4DFABA.toInt()
        private const val DIM = 0xFFB3C0E0.toInt()

        private fun views(context: Context): RemoteViews {
            val on = FirewallVpnService.running.value
            val views = RemoteViews(context.packageName, R.layout.widget)
            views.setTextViewText(R.id.widget_status, if (on) "Protection on" else "Protection off")
            views.setTextColor(R.id.widget_status, if (on) MINT else DIM)
            views.setInt(R.id.widget_icon, "setColorFilter", if (on) MINT else DIM)
            // When a tap cannot flip the switch by itself, it opens the app instead.
            val tap = if (Toggle.needsApp(context)) {
                PendingIntent.getActivity(
                    context, 10, Toggle.openApp(context),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            } else {
                PendingIntent.getBroadcast(
                    context, 11, Intent(context, ToggleReceiver::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }
            views.setOnClickPendingIntent(R.id.widget_root, tap)
            return views
        }

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, VoltraceWidget::class.java))
            if (ids.isEmpty()) return
            val views = views(context)
            for (id in ids) manager.updateAppWidget(id, views)
        }
    }
}
