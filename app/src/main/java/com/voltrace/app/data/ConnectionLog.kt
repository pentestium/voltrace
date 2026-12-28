package com.voltrace.app.data

import kotlinx.coroutines.flow.MutableStateFlow

enum class ConnStatus { ACTIVE, CLOSED, BLOCKED, FAILED }

/** One captured packet of a connection, for the packet view. */
class PacketInfo(
    val number: Int,
    val timeMs: Long,
    /** True when the app sent it, false when the server did. */
    val outbound: Boolean,
    /** Protocol summary, e.g. "[SYN, ACK] Seq=0 Ack=1 Win=65535 Len=0". */
    val info: String,
    /** Payload length in bytes (without IP and TCP/UDP headers). */
    val length: Int,
    /** First bytes of the payload. */
    val preview: ByteArray,
)

/** Immutable view of one connection, for the UI. */
data class ConnInfo(
    val id: Long,
    val uid: Int,
    val pkg: String?,
    val proto: String,
    val ip: String,
    val port: Int,
    val host: String?,
    val country: String?,
    val service: String?,
    val startMs: Long,
    val lastMs: Long,
    val bytesOut: Long,
    val bytesIn: Long,
    val packets: Int,
    val status: ConnStatus,
    val attempts: Int,
    /** Which rule blocked it, when blocked. */
    val reason: String? = null,
    /** Blocklist category of the host, e.g. "Ads & trackers". */
    val tag: String? = null,
    /** The app's own port for this connection; identifies its packets in a capture. */
    val localPort: Int = 0,
)

/** Mutable record owned by the packet engine thread. */
class ConnRecord(
    val id: Long,
    val uid: Int,
    val pkg: String?,
    val proto: String,
    val ip: String,
    val port: Int,
    var status: ConnStatus,
) {
    var host: String? = null
    var country: String? = null

    /** Application protocol guessed from the traffic: TLS, HTTP, DNS, QUIC. */
    var service: String? = null
    val startMs: Long = System.currentTimeMillis()
    var lastMs: Long = startMs
    var bytesOut: Long = 0
    var bytesIn: Long = 0
    var attempts: Int = 1
    var reason: String? = null
    var tag: String? = null
    var localPort: Int = 0
    var packetCount: Int = 0
    private val packets = ArrayList<PacketInfo>()

    /** Keeps the first [MAX_PACKETS] packets in full detail; later ones are only counted. */
    @Synchronized
    fun addPacket(outbound: Boolean, info: String, data: ByteArray?, offset: Int, length: Int) {
        packetCount++
        if (packets.size >= MAX_PACKETS) return
        val n = if (data == null) 0 else minOf(length, PREVIEW_BYTES)
        val preview = if (n > 0 && data != null) data.copyOfRange(offset, offset + n) else EMPTY
        packets.add(PacketInfo(packetCount, System.currentTimeMillis(), outbound, info, length, preview))
    }

    @Synchronized
    fun packetList(): List<PacketInfo> = ArrayList(packets)

    fun snapshot() = ConnInfo(
        id, uid, pkg, proto, ip, port, host, country, service, startMs, lastMs,
        bytesOut, bytesIn, packetCount, status, attempts, reason, tag, localPort
    )

    companion object {
        const val MAX_PACKETS = 80
        const val PREVIEW_BYTES = 256
        private val EMPTY = ByteArray(0)
    }
}

/** In-memory log of the most recent connections. Not persisted. */
object ConnectionLog {
    private const val MAX = 1000
    private val records = ArrayDeque<ConnRecord>()
    private var nextId = 1L

    @Volatile
    var dirty = false

    /** Newest first. */
    val connections = MutableStateFlow<List<ConnInfo>>(emptyList())

    @Synchronized
    fun add(uid: Int, pkg: String?, proto: String, ip: String, port: Int, status: ConnStatus): ConnRecord {
        val r = ConnRecord(nextId++, uid, pkg, proto, ip, port, status)
        records.addLast(r)
        while (records.size > MAX) records.removeFirst()
        dirty = true
        return r
    }

    @Synchronized
    fun find(id: Long): ConnRecord? = records.firstOrNull { it.id == id }

    @Synchronized
    fun publish() {
        if (!dirty) return
        dirty = false
        connections.value = records.map { it.snapshot() }.asReversed()
    }

    @Synchronized
    fun closeActive() {
        for (r in records) if (r.status == ConnStatus.ACTIVE) r.status = ConnStatus.CLOSED
        dirty = true
        publish()
    }

    @Synchronized
    fun clear() {
        records.clear()
        dirty = false
        connections.value = emptyList()
    }
}
