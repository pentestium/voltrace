package com.voltrace.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.content.ContextCompat
import com.voltrace.app.MainActivity
import com.voltrace.app.R
import com.voltrace.app.Toggle
import com.voltrace.app.data.Blocklists
import com.voltrace.app.data.GeoIp
import com.voltrace.app.data.History
import com.voltrace.app.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only VPN. Only the apps marked Watch or Block are routed into it; everything else
 * keeps using the network directly. Nothing is sent to a remote VPN server.
 */
class FirewallVpnService : VpnService() {

    private var tun: ParcelFileDescriptor? = null
    private var engine: PacketEngine? = null
    private var pcap: PcapWriter? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.setEnabled(this, false)
            stopEverything()
            return START_NOT_STICKY
        }
        val blocked = Prefs.blocked(this)
        val monitored = Prefs.monitored(this)
        val notification = buildNotification(monitored.size, blocked.size)
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14+ wants the service type stated; VPN apps use the system-exempted type.
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        if (!startTunnel(blocked, monitored)) {
            stopEverything()
            return START_NOT_STICKY
        }
        Prefs.setEnabled(this, true)
        return START_STICKY
    }

    private fun startTunnel(blocked: Set<String>, monitored: Set<String>): Boolean {
        val builder = Builder()
            .setSession("Voltrace")
            .setMtu(1500)
            .addAddress(TUN_ADDRESS, 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(VIRTUAL_DNS)
            .setBlocking(false)
            .setMetered(false)
        var apps = 0
        for (pkg in blocked + monitored) {
            if (pkg == packageName) continue
            try {
                builder.addAllowedApplication(pkg)
                apps++
            } catch (e: PackageManager.NameNotFoundException) {
                // App was uninstalled; ignore the stale rule.
            }
        }
        if (apps == 0) return false

        val pfd = try {
            builder.establish()
        } catch (e: Exception) {
            Log.e(TAG, "could not establish VPN", e)
            null
        } ?: return false

        // The new tunnel is up before the old one is taken down, so reloading rules never leaves
        // a moment in which blocked apps could reach the network.
        closeTunnel()

        val writer = if (Prefs.pcapEnabled(this)) {
            try {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                PcapWriter(File(Prefs.pcapDir(this), "capture_$stamp.pcap"))
            } catch (e: Exception) {
                Log.w(TAG, "could not open pcap file", e)
                null
            }
        } else null

        GeoIp.load(this)
        tun = pfd
        pcap = writer
        History.init(this)
        val alertCountry = Prefs.alertNewCountry(this)
        val alertHost = Prefs.alertNewHost(this)
        engine = PacketEngine(
            this, pfd, blocked, writer, ipv4ToInt(VIRTUAL_DNS),
            blockedCountries = Prefs.blockedCountries(this),
            blockedDomainList = Prefs.blockedDomains(this),
            alerts = if (alertCountry || alertHost) AlertCenter(this, alertCountry, alertHost) else null,
            matcher = Blocklists.matcher(this),
            blockUnknownOwner = monitored.isEmpty(),
        ).also { it.start() }
        running.value = true
        Toggle.refreshControls(this)
        return true
    }

    private fun closeTunnel() {
        engine?.stop()
        engine = null
        pcap?.close()
        pcap = null
        try {
            tun?.close()
        } catch (_: Exception) {
        }
        tun = null
    }

    private fun shutdownTunnel() {
        closeTunnel()
        running.value = false
        Toggle.refreshControls(this)
    }

    private fun stopEverything() {
        shutdownTunnel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Called when the user or another VPN app takes the VPN slot away. */
    override fun onRevoke() {
        Prefs.setEnabled(this, false)
        stopEverything()
    }

    override fun onDestroy() {
        shutdownTunnel()
        super.onDestroy()
    }

    private fun buildNotification(watching: Int, blocking: Int): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Protection status", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, FirewallVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("Voltrace is on")
            .setContentText("Watching $watching, blocking $blocking")
            .setContentIntent(open)
            .setOngoing(true)
        // With the app lock on, switching off has to go through the app so it can ask to unlock.
        if (!Prefs.appLock(this)) {
            builder.addAction(Notification.Action.Builder(null, "Turn off", stop).build())
        }
        return builder.build()
    }

    companion object {
        private const val TAG = "FirewallVpnService"
        private const val CHANNEL_ID = "status"
        private const val NOTIFICATION_ID = 1
        private const val TUN_ADDRESS = "10.215.173.1"
        private const val VIRTUAL_DNS = "10.215.173.2"

        const val ACTION_START = "com.voltrace.app.START"
        const val ACTION_STOP = "com.voltrace.app.STOP"

        /** True while a tunnel is up. */
        val running = MutableStateFlow(false)

        /** Starts the service, or reloads the rules if it is already running. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, FirewallVpnService::class.java).setAction(ACTION_START)
            )
        }

        fun stop(context: Context) {
            Prefs.setEnabled(context, false)
            if (running.value) {
                context.startService(Intent(context, FirewallVpnService::class.java).setAction(ACTION_STOP))
            }
        }

        private fun ipv4ToInt(address: String): Int =
            address.split('.').fold(0) { acc, part -> (acc shl 8) or part.toInt() }
    }
}
