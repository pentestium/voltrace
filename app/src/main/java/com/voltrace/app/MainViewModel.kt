package com.voltrace.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voltrace.app.data.AppInfo
import com.voltrace.app.data.Apps
import android.os.SystemClock
import com.voltrace.app.data.Blocklists
import com.voltrace.app.data.ConnectionLog
import com.voltrace.app.data.ListState
import com.voltrace.app.data.History
import com.voltrace.app.data.Prefs
import com.voltrace.app.data.Usage
import com.voltrace.app.vpn.FirewallVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val context get() = getApplication<Application>()

    val apps = MutableStateFlow<List<AppInfo>?>(null)
    val blocked = MutableStateFlow(Prefs.blocked(app))
    val monitored = MutableStateFlow(Prefs.monitored(app))
    val usage = MutableStateFlow<Map<Int, Long>>(emptyMap())
    val usageGranted = MutableStateFlow(Usage.hasAccess(app))
    val pcapEnabled = MutableStateFlow(Prefs.pcapEnabled(app))
    val blockedCountries = MutableStateFlow(Prefs.blockedCountries(app))
    val blockedDomains = MutableStateFlow(Prefs.blockedDomains(app))
    val alertNewCountry = MutableStateFlow(Prefs.alertNewCountry(app))
    val alertNewHost = MutableStateFlow(Prefs.alertNewHost(app))
    val appLock = MutableStateFlow(Prefs.appLock(app))
    val allowedDomains = MutableStateFlow(Prefs.allowedDomains(app))
    val lists = MutableStateFlow(Blocklists.catalog.associate { it.id to Blocklists.state(app, it.id) })

    /** After a successful unlock, rule changes are allowed for two minutes without asking again. */
    private var unlockedUntil = 0L

    fun isUnlocked(): Boolean = SystemClock.elapsedRealtime() < unlockedUntil

    fun markUnlocked() {
        unlockedUntil = SystemClock.elapsedRealtime() + 2 * 60 * 1000
    }

    fun setAppLock(value: Boolean) {
        appLock.value = value
        Prefs.setAppLock(context, value)
        Toggle.refreshControls(context)
        reloadIfRunning() // refreshes the notification, which hides its Turn off button while locked
    }

    private fun listState(id: String, change: (ListState) -> ListState) {
        lists.value = lists.value + (id to change(lists.value[id] ?: ListState()))
    }

    /** Downloads or updates a list. A list starts blocking as soon as it is first downloaded. */
    fun downloadList(id: String) {
        val info = Blocklists.byId(id) ?: return
        val first = lists.value[id]?.downloaded != true
        listState(id) { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    Blocklists.download(context, info)
                    if (first) Blocklists.setBlocking(context, id, true)
                    null
                } catch (e: Exception) {
                    "Download failed: ${e.message ?: "no connection"}"
                }
            }
            lists.value = lists.value + (id to Blocklists.state(context, id).copy(error = error))
            if (error == null) reloadIfRunning()
        }
    }

    fun setListBlocking(id: String, value: Boolean) {
        Blocklists.setBlocking(context, id, value)
        lists.value = lists.value + (id to Blocklists.state(context, id))
        reloadIfRunning()
    }

    fun removeList(id: String) {
        Blocklists.remove(context, id)
        lists.value = lists.value + (id to Blocklists.state(context, id))
        reloadIfRunning()
    }

    fun allowDomain(host: String) {
        allowedDomains.value = allowedDomains.value + host.lowercase().trim('.')
        Prefs.setAllowedDomains(context, allowedDomains.value)
        reloadIfRunning()
    }

    fun removeAllowedDomain(domain: String) {
        allowedDomains.value = allowedDomains.value - domain
        Prefs.setAllowedDomains(context, allowedDomains.value)
        reloadIfRunning()
    }
    val running = FirewallVpnService.running
    val connections = ConnectionLog.connections

    /** Package the Connections tab is filtered to, or null for all. */
    val filterPkg = MutableStateFlow<String?>(null)

    init {
        History.init(app)
        viewModelScope.launch {
            apps.value = withContext(Dispatchers.IO) { Apps.load(context) }
        }
        refreshUsage()
    }

    fun refreshUsage() {
        viewModelScope.launch {
            val granted = Usage.hasAccess(context)
            usageGranted.value = granted
            if (granted) usage.value = withContext(Dispatchers.IO) { Usage.thisMonth(context) }
        }
    }

    fun hasRules(): Boolean = blocked.value.isNotEmpty() || monitored.value.isNotEmpty()

    /** Watch and Block are exclusive: a blocked app has no traffic to watch. */
    fun toggleMonitored(pkg: String) {
        val on = pkg !in monitored.value
        monitored.value = if (on) monitored.value + pkg else monitored.value - pkg
        if (on) blocked.value = blocked.value - pkg
        applyRules()
    }

    fun toggleBlocked(pkg: String) {
        val on = pkg !in blocked.value
        blocked.value = if (on) blocked.value + pkg else blocked.value - pkg
        if (on) monitored.value = monitored.value - pkg
        applyRules()
    }

    private fun applyRules() {
        Prefs.setRules(context, blocked.value, monitored.value)
        Toggle.refreshControls(context)
        if (!running.value) return
        if (hasRules()) FirewallVpnService.start(context) else FirewallVpnService.stop(context)
    }

    private fun reloadIfRunning() {
        if (running.value) FirewallVpnService.start(context)
    }

    fun setCountryBlocked(code: String, blocked: Boolean) {
        blockedCountries.value = if (blocked) blockedCountries.value + code else blockedCountries.value - code
        Prefs.setBlockedCountries(context, blockedCountries.value)
        reloadIfRunning()
    }

    /** Accepts "example.com", "*.example.com" or a pasted URL; returns false if nothing usable is left. */
    fun addBlockedDomain(input: String): Boolean {
        val domain = input.trim().lowercase()
            .substringAfter("://").substringBefore('/').substringBefore(':')
            .removePrefix("*.").trim('.')
        if (domain.isEmpty() || '.' !in domain || domain.any { !(it.isLetterOrDigit() || it == '.' || it == '-') }) return false
        blockedDomains.value = blockedDomains.value + domain
        Prefs.setBlockedDomains(context, blockedDomains.value)
        reloadIfRunning()
        return true
    }

    fun removeBlockedDomain(domain: String) {
        blockedDomains.value = blockedDomains.value - domain
        Prefs.setBlockedDomains(context, blockedDomains.value)
        reloadIfRunning()
    }

    fun setAlertNewCountry(value: Boolean) {
        alertNewCountry.value = value
        Prefs.setAlertNewCountry(context, value)
        reloadIfRunning()
    }

    fun setAlertNewHost(value: Boolean) {
        alertNewHost.value = value
        Prefs.setAlertNewHost(context, value)
        reloadIfRunning()
    }

    fun setPcapEnabled(value: Boolean) {
        pcapEnabled.value = value
        Prefs.setPcapEnabled(context, value)
        if (running.value) FirewallVpnService.start(context)
    }

    /** Call only after VPN permission has been granted. */
    fun startVpn() {
        FirewallVpnService.start(context)
    }

    fun stopVpn() {
        FirewallVpnService.stop(context)
    }

    fun clearLog() {
        ConnectionLog.clear()
    }
}
