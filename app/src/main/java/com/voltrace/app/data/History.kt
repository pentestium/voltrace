package com.voltrace.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Calendar
import java.util.concurrent.Executors

/** One line of a ranking: an app, country or destination with its totals. */
data class Rank(val key: String, val bytes: Long, val count: Int)

data class Insights(
    val totalBytes: Long,
    val connections: Int,
    val blocked: Int,
    /** Start of each local day and the bytes moved that day, oldest first. */
    val daily: List<Pair<Long, Long>>,
    val topApps: List<Rank>,
    val topCountries: List<Rank>,
    val topHosts: List<Rank>,
)

data class AlertItem(
    val id: Long,
    val timeMs: Long,
    val pkg: String,
    /** "country" or "host". */
    val kind: String,
    val value: String,
    val detail: String?,
)

private class Db(context: Context) : SQLiteOpenHelper(context, "history.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE conn (id INTEGER PRIMARY KEY AUTOINCREMENT, pkg TEXT, host TEXT, ip TEXT, port INTEGER, " +
                "proto TEXT, service TEXT, country TEXT, start INTEGER, last INTEGER, bytes_out INTEGER, " +
                "bytes_in INTEGER, status TEXT, reason TEXT)"
        )
        db.execSQL("CREATE INDEX conn_start ON conn(start)")
        db.execSQL(
            "CREATE TABLE alert (id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER, pkg TEXT, kind TEXT, " +
                "value TEXT, detail TEXT)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
}

/** Connections and alerts kept on the phone across restarts. Nothing leaves the device. */
object History {
    private const val KEEP_DAYS = 30L
    private var db: Db? = null
    private val io = Executors.newSingleThreadExecutor()

    @Synchronized
    fun init(context: Context) {
        if (db != null) return
        db = Db(context.applicationContext)
        io.execute {
            val cutoff = System.currentTimeMillis() - KEEP_DAYS * 24 * 60 * 60 * 1000
            try {
                db?.writableDatabase?.delete("conn", "start < ?", arrayOf(cutoff.toString()))
            } catch (_: Exception) {
            }
        }
    }

    /** Stores a finished or blocked connection. Called from the engine thread; writes off-thread. */
    fun save(c: ConnInfo) {
        val helper = db ?: return
        io.execute {
            try {
                val v = ContentValues()
                v.put("pkg", c.pkg)
                v.put("host", c.host)
                v.put("ip", c.ip)
                v.put("port", c.port)
                v.put("proto", c.proto)
                v.put("service", c.service)
                v.put("country", c.country)
                v.put("start", c.startMs)
                v.put("last", c.lastMs)
                v.put("bytes_out", c.bytesOut)
                v.put("bytes_in", c.bytesIn)
                v.put("status", c.status.name)
                v.put("reason", c.reason)
                helper.writableDatabase.insert("conn", null, v)
            } catch (_: Exception) {
            }
        }
    }

    /** Every "package|country" and "package|host" pair seen so far, for new-destination alerts. */
    fun seenPairs(): Pair<HashSet<String>, HashSet<String>> {
        val countries = HashSet<String>()
        val hosts = HashSet<String>()
        val helper = db ?: return Pair(countries, hosts)
        try {
            helper.readableDatabase.rawQuery(
                "SELECT DISTINCT pkg, country FROM conn WHERE pkg IS NOT NULL AND country IS NOT NULL", null
            ).use { c -> while (c.moveToNext()) countries.add(c.getString(0) + "|" + c.getString(1)) }
            helper.readableDatabase.rawQuery(
                "SELECT DISTINCT pkg, host FROM conn WHERE pkg IS NOT NULL AND host IS NOT NULL", null
            ).use { c -> while (c.moveToNext()) hosts.add(c.getString(0) + "|" + c.getString(1)) }
        } catch (_: Exception) {
        }
        return Pair(countries, hosts)
    }

    fun addAlert(pkg: String, kind: String, value: String, detail: String?) {
        val helper = db ?: return
        io.execute {
            try {
                val v = ContentValues()
                v.put("time", System.currentTimeMillis())
                v.put("pkg", pkg)
                v.put("kind", kind)
                v.put("value", value)
                v.put("detail", detail)
                helper.writableDatabase.insert("alert", null, v)
            } catch (_: Exception) {
            }
        }
    }

    fun alerts(): List<AlertItem> {
        val helper = db ?: return emptyList()
        val out = ArrayList<AlertItem>()
        try {
            helper.readableDatabase.rawQuery(
                "SELECT id, time, pkg, kind, value, detail FROM alert ORDER BY id DESC LIMIT 300", null
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(AlertItem(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5)))
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun clearAlerts() {
        try {
            db?.writableDatabase?.delete("alert", null, null)
        } catch (_: Exception) {
        }
    }

    /** How many saved connections a given rule blocked. */
    fun countReason(reason: String): Int {
        val helper = db ?: return 0
        return try {
            helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM conn WHERE reason = ?", arrayOf(reason)).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        } catch (e: Exception) {
            0
        }
    }

    fun clearHistory() {
        try {
            db?.writableDatabase?.delete("conn", null, null)
        } catch (_: Exception) {
        }
    }

    /** Totals, per-day data and rankings for the last [days] local days, today included. */
    fun insights(days: Int): Insights {
        val firstDay = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -(days - 1))
        }
        val since = firstDay.timeInMillis
        val dayStarts = LongArray(days) {
            (firstDay.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, it) }.timeInMillis
        }
        val perDay = LongArray(days)
        var total = 0L
        var count = 0
        var blocked = 0
        val helper = db ?: return Insights(0, 0, 0, dayStarts.map { it to 0L }, emptyList(), emptyList(), emptyList())
        val arg = arrayOf(since.toString())
        try {
            val r = helper.readableDatabase
            r.rawQuery("SELECT start, bytes_in + bytes_out, status FROM conn WHERE start >= ?", arg).use { c ->
                while (c.moveToNext()) {
                    val start = c.getLong(0)
                    val bytes = c.getLong(1)
                    var day = days - 1
                    while (day > 0 && dayStarts[day] > start) day--
                    perDay[day] += bytes
                    total += bytes
                    count++
                    if (c.getString(2) == ConnStatus.BLOCKED.name) blocked++
                }
            }
            fun rank(column: String): List<Rank> {
                val out = ArrayList<Rank>()
                r.rawQuery(
                    "SELECT $column AS k, SUM(bytes_in + bytes_out) AS b, COUNT(*) AS n FROM conn " +
                        "WHERE start >= ? AND $column IS NOT NULL GROUP BY $column ORDER BY b DESC, n DESC LIMIT 6", arg
                ).use { c -> while (c.moveToNext()) out.add(Rank(c.getString(0), c.getLong(1), c.getInt(2))) }
                return out
            }
            return Insights(
                total, count, blocked,
                dayStarts.mapIndexed { i, start -> start to perDay[i] },
                rank("pkg"), rank("country"), rank("COALESCE(host, ip)"),
            )
        } catch (e: Exception) {
            return Insights(0, 0, 0, dayStarts.map { it to 0L }, emptyList(), emptyList(), emptyList())
        }
    }
}
