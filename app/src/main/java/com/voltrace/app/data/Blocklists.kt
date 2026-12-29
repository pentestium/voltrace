package com.voltrace.app.data

import android.content.Context
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

/** A public list of advertising, tracking or malicious domains that can be subscribed to. */
class ListInfo(
    val id: String,
    val name: String,
    val about: String,
    /** Short label shown next to matching connections. */
    val category: String,
    val url: String,
)

/** What is known about a list on this phone. */
data class ListState(
    val domains: Int = 0,
    val updatedMs: Long = 0,
    val blocking: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
) {
    val downloaded: Boolean get() = domains > 0
}

/**
 * Looks hosts up in the downloaded lists. Domains are stored as sorted 64-bit hashes, so a few
 * hundred thousand of them fit in a couple of megabytes and a lookup is a binary search.
 */
class DomainMatcher(
    private val lists: List<Triple<ListInfo, LongArray, Boolean>>,
    allowed: Set<String>,
) {
    private val allowed: Set<String> = allowed.map { it.lowercase().trim('.') }.toSet()

    class Hit(val list: ListInfo, val blocking: Boolean)

    /** The first list containing this host or one of its parent domains; blocking lists win. */
    fun find(host: String): Hit? {
        var h = host.lowercase().trim('.')
        var labelOnly: Hit? = null
        while (true) {
            if (h in allowed) return null
            val hash = Blocklists.hash(h)
            for ((info, hashes, blocking) in lists) {
                if (java.util.Arrays.binarySearch(hashes, hash) >= 0) {
                    if (blocking) return if (allowedAbove(h)) null else Hit(info, true)
                    if (labelOnly == null) labelOnly = Hit(info, false)
                }
            }
            val dot = h.indexOf('.')
            if (dot < 0) return labelOnly
            h = h.substring(dot + 1)
        }
    }

    private fun allowedAbove(host: String): Boolean {
        var h = host
        while (true) {
            if (h in allowed) return true
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
        }
    }
}

/** Stops reading after [limit] bytes, so a misbehaving server cannot fill the phone's memory. */
private class Limited(private val source: java.io.InputStream, private var limit: Long) : java.io.InputStream() {
    override fun read(): Int {
        if (limit <= 0) return -1
        val b = source.read()
        if (b >= 0) limit--
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (limit <= 0) return -1
        val n = source.read(b, off, minOf(len.toLong(), limit).toInt())
        if (n > 0) limit -= n
        return n
    }

    override fun close() = source.close()
}

private const val MAX_LIST_BYTES = 40L * 1024 * 1024

object Blocklists {
    val catalog = listOf(
        ListInfo(
            "yoyo", "Peter Lowe's list",
            "A small, careful list of ad and tracking servers. Rarely breaks apps.",
            "Ads & trackers",
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
        ),
        ListInfo(
            "stevenblack", "StevenBlack unified hosts",
            "A widely used merge of several lists covering ads and malware.",
            "Ads & malware",
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
        ),
        ListInfo(
            "adguard", "AdGuard DNS filter",
            "A large list of ads, trackers and analytics. Strongest, and the most likely to break something.",
            "Ads & analytics",
            "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
        ),
    )

    fun byId(id: String): ListInfo? = catalog.firstOrNull { it.id == id }

    private fun dir(context: Context): File = File(context.filesDir, "blocklists").apply { mkdirs() }
    private fun file(context: Context, id: String) = File(dir(context), "$id.bin")
    private fun sp(context: Context) = context.getSharedPreferences("blocklists", Context.MODE_PRIVATE)

    fun state(context: Context, id: String): ListState {
        val p = sp(context)
        val has = file(context, id).exists()
        return ListState(
            domains = if (has) p.getInt("count_$id", 0) else 0,
            updatedMs = p.getLong("time_$id", 0),
            blocking = has && p.getBoolean("block_$id", false),
        )
    }

    fun setBlocking(context: Context, id: String, value: Boolean) {
        sp(context).edit().putBoolean("block_$id", value).apply()
    }

    fun remove(context: Context, id: String) {
        file(context, id).delete()
        sp(context).edit().remove("count_$id").remove("time_$id").remove("block_$id").apply()
    }

    /** FNV-1a, 64 bit. */
    fun hash(domain: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (ch in domain) {
            h = h xor (ch.code.toLong() and 0xFF)
            h *= 0x100000001b3L
        }
        return h
    }

    /** One domain from a line in hosts, plain-domain or "||domain^" format, or null. */
    private fun parseLine(raw: String): String? {
        var line = raw.trim()
        if (line.isEmpty() || line[0] == '#' || line[0] == '!' || line.startsWith("@@")) return null
        val hashAt = line.indexOf('#')
        if (hashAt > 0) line = line.substring(0, hashAt).trim()
        val domain = when {
            line.startsWith("||") -> {
                if (!line.endsWith("^")) return null // rules with options or paths are not plain domains
                line.substring(2, line.length - 1)
            }
            line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ") || line.startsWith("0.0.0.0\t") || line.startsWith("127.0.0.1\t") ->
                line.substringAfter(' ', line.substringAfter('\t')).trim().substringBefore(' ')
            ' ' in line || '\t' in line -> return null
            else -> line
        }.lowercase().trim('.')
        if (domain.isEmpty() || '.' !in domain || domain == "localhost.localdomain" || domain == "0.0.0.0") return null
        for (ch in domain) if (!(ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_')) return null
        return domain
    }

    /** Downloads and compiles a list. Returns the number of domains. Call off the main thread. */
    fun download(context: Context, info: ListInfo): Int {
        val conn = URL(info.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 20000
        try {
            if (conn.responseCode != 200) throw java.io.IOException("Server answered ${conn.responseCode}")
            var size = 0
            var hashes = LongArray(1 shl 16)
            // A list is plain text of a few megabytes; anything far beyond that is refused.
            Limited(conn.inputStream, MAX_LIST_BYTES).bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.length > 300) continue
                    val domain = parseLine(line) ?: continue
                    if (size == hashes.size) hashes = hashes.copyOf(size * 2)
                    hashes[size++] = hash(domain)
                    if (size > 2_000_000) break
                }
            }
            if (size == 0) throw java.io.IOException("The list was empty or in an unknown format")
            hashes = hashes.copyOf(size)
            hashes.sort()
            var unique = 0
            for (i in hashes.indices) if (i == 0 || hashes[i] != hashes[i - 1]) hashes[unique++] = hashes[i]
            val tmp = File(dir(context), "${info.id}.tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeInt(unique)
                for (i in 0 until unique) out.writeLong(hashes[i])
            }
            val target = file(context, info.id)
            target.delete()
            if (!tmp.renameTo(target)) throw java.io.IOException("Could not save the list")
            sp(context).edit().putInt("count_${info.id}", unique).putLong("time_${info.id}", System.currentTimeMillis()).apply()
            return unique
        } finally {
            conn.disconnect()
        }
    }

    /** Every downloaded list, ready for matching, or null when none is downloaded. */
    fun matcher(context: Context): DomainMatcher? {
        val loaded = ArrayList<Triple<ListInfo, LongArray, Boolean>>()
        for (info in catalog) {
            val f = file(context, info.id)
            if (!f.exists()) continue
            try {
                val bytes = f.readBytes()
                val buf = ByteBuffer.wrap(bytes)
                val n = buf.int
                val hashes = LongArray(n)
                buf.asLongBuffer().get(hashes)
                loaded.add(Triple(info, hashes, state(context, info.id).blocking))
            } catch (e: Exception) {
                // A damaged file is ignored until the list is downloaded again.
            }
        }
        if (loaded.isEmpty()) return null
        return DomainMatcher(loaded, Prefs.allowedDomains(context))
    }
}
