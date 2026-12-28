package com.voltrace.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.voltrace.app.MainActivity
import com.voltrace.app.R
import com.voltrace.app.data.ConnRecord
import com.voltrace.app.data.GeoIp
import com.voltrace.app.data.History

/**
 * Raises an alert the first time a watched app contacts a country, or a host, it has never
 * contacted before. Used from the packet engine thread only.
 */
class AlertCenter(
    private val context: Context,
    private val onNewCountry: Boolean,
    private val onNewHost: Boolean,
) {
    private val seenCountries: HashSet<String>
    private val seenHosts: HashSet<String>
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var nextId = 100

    init {
        val (countries, hosts) = History.seenPairs()
        seenCountries = countries
        seenHosts = hosts
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "New destination alerts", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }

    /** Call when a connection is first seen and again when its host name becomes known. */
    fun check(rec: ConnRecord) {
        val pkg = rec.pkg ?: return
        val country = rec.country
        if (country != null && seenCountries.add("$pkg|$country") && onNewCountry) {
            raise(pkg, "country", country, rec.host ?: rec.ip, "contacted a new country", "${GeoIp.name(country)} · ${rec.host ?: rec.ip}")
        }
        val host = rec.host
        if (host != null && rec.service != "DNS" && seenHosts.add("$pkg|$host") && onNewHost) {
            raise(pkg, "host", host, country, "contacted a new host", host + (country?.let { " · ${GeoIp.name(it)}" } ?: ""))
        }
    }

    private fun raise(pkg: String, kind: String, value: String, detail: String?, what: String, text: String) {
        History.addAlert(pkg, kind, value, detail)
        val label = try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("$label $what")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setGroup("alerts")
            .build()
        try {
            manager.notify(nextId++, notification)
            if (nextId > 140) nextId = 100 // reuse ids so a burst cannot flood the shade
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val CHANNEL_ID = "alerts"
    }
}
