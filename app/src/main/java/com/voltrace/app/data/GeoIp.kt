package com.voltrace.app.data

import android.content.Context
import java.nio.ByteBuffer
import java.util.Locale

/**
 * Offline IPv4-to-country lookup from the bundled table (assets/geoip.bin), so no address is
 * ever sent to a lookup service. Data: DB-IP.com IP to Country Lite, CC BY 4.0.
 */
object GeoIp {
    private var starts = IntArray(0)
    private var ends = IntArray(0)
    private var codes = ByteArray(0)

    @Volatile
    private var loaded = false

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        try {
            val bytes = context.assets.open("geoip.bin").use { it.readBytes() }
            val buf = ByteBuffer.wrap(bytes)
            val n = buf.int
            val s = IntArray(n)
            val e = IntArray(n)
            buf.asIntBuffer().get(s).get(e)
            val c = ByteArray(n * 2)
            buf.position(4 + n * 8)
            buf.get(c)
            starts = s
            ends = e
            codes = c
        } catch (ex: Exception) {
            // Lookups simply return null without the table.
        }
        loaded = true
    }

    /** Two-letter country code for an address, or null if it is private or unknown. */
    fun country(ip: Int): String? {
        val s = starts
        var lo = 0
        var hi = s.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (Integer.compareUnsigned(s[mid], ip) <= 0) lo = mid + 1 else hi = mid - 1
        }
        if (hi < 0 || Integer.compareUnsigned(ip, ends[hi]) > 0) return null
        val code = String(codes, hi * 2, 2, Charsets.US_ASCII)
        return if (code == "ZZ") null else code
    }

    /** Flag emoji for a country code. */
    fun flag(code: String?): String {
        if (code == null || code.length != 2) return "\uD83C\uDF10" // globe
        val a = Character.toChars(0x1F1E6 + (code[0].uppercaseChar() - 'A'))
        val b = Character.toChars(0x1F1E6 + (code[1].uppercaseChar() - 'A'))
        return String(a) + String(b)
    }

    fun name(code: String?): String {
        if (code == null) return "Local or unknown"
        val name = Locale("", code).displayCountry
        return name.ifEmpty { code }
    }
}
