package com.voltrace.app.data

import android.content.Context
import java.io.File

/** Persistent rules and settings. */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("rules", Context.MODE_PRIVATE)

    fun blocked(c: Context): Set<String> =
        sp(c).getStringSet("blocked", emptySet())?.toSet() ?: emptySet()

    fun monitored(c: Context): Set<String> =
        sp(c).getStringSet("monitored", emptySet())?.toSet() ?: emptySet()

    fun setRules(c: Context, blocked: Set<String>, monitored: Set<String>) {
        sp(c).edit()
            .putStringSet("blocked", blocked.toSet())
            .putStringSet("monitored", monitored.toSet())
            .apply()
    }

    /** True when the user left protection switched on (used to restart after boot). */
    fun enabled(c: Context): Boolean = sp(c).getBoolean("enabled", false)

    fun setEnabled(c: Context, value: Boolean) {
        sp(c).edit().putBoolean("enabled", value).apply()
    }

    fun pcapEnabled(c: Context): Boolean = sp(c).getBoolean("pcap", true)

    fun setPcapEnabled(c: Context, value: Boolean) {
        sp(c).edit().putBoolean("pcap", value).apply()
    }

    /** Two-letter codes of countries no watched app may connect to. */
    fun blockedCountries(c: Context): Set<String> =
        sp(c).getStringSet("blockedCountries", emptySet())?.toSet() ?: emptySet()

    fun setBlockedCountries(c: Context, value: Set<String>) {
        sp(c).edit().putStringSet("blockedCountries", value.toSet()).apply()
    }

    /** Domains (and their subdomains) no watched app may connect to. */
    fun blockedDomains(c: Context): Set<String> =
        sp(c).getStringSet("blockedDomains", emptySet())?.toSet() ?: emptySet()

    fun setBlockedDomains(c: Context, value: Set<String>) {
        sp(c).edit().putStringSet("blockedDomains", value.toSet()).apply()
    }

    /** Domains the blocklists must never block. */
    fun allowedDomains(c: Context): Set<String> =
        sp(c).getStringSet("allowedDomains", emptySet())?.toSet() ?: emptySet()

    fun setAllowedDomains(c: Context, value: Set<String>) {
        sp(c).edit().putStringSet("allowedDomains", value.toSet()).apply()
    }

    /** Ask for fingerprint or screen-lock PIN before rules can be changed. */
    fun appLock(c: Context): Boolean = sp(c).getBoolean("appLock", false)

    fun setAppLock(c: Context, value: Boolean) {
        sp(c).edit().putBoolean("appLock", value).apply()
    }

    fun alertNewCountry(c: Context): Boolean = sp(c).getBoolean("alertCountry", true)

    fun setAlertNewCountry(c: Context, value: Boolean) {
        sp(c).edit().putBoolean("alertCountry", value).apply()
    }

    fun alertNewHost(c: Context): Boolean = sp(c).getBoolean("alertHost", false)

    fun setAlertNewHost(c: Context, value: Boolean) {
        sp(c).edit().putBoolean("alertHost", value).apply()
    }

    /**
     * Captures hold real traffic, so they live in the app's private storage, where no other app
     * can read them on any Android version. Captures from older builds are moved in.
     */
    fun pcapDir(c: Context): File {
        val dir = File(c.filesDir, "pcap")
        dir.mkdirs()
        try {
            val old = c.getExternalFilesDir(null)?.let { File(it, "pcap") }
            old?.listFiles()?.forEach { f ->
                val target = File(dir, f.name)
                if (!f.renameTo(target)) {
                    f.copyTo(target, overwrite = true)
                    f.delete()
                }
            }
        } catch (_: Exception) {
        }
        return dir
    }
}
