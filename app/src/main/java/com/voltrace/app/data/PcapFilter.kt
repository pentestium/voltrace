package com.voltrace.app.data

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Copies, from the recorded session captures, only the packets that belong to the given
 * connections, into one new .pcap file. A packet belongs to a connection when its addresses and
 * ports match in either direction and its time falls inside the connection's lifetime.
 */
object PcapFilter {
    private data class Flow(val proto: Int, val localPort: Int, val ip: Int, val port: Int)

    private fun ipToInt(ip: String): Int? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        var v = 0
        for (p in parts) v = (v shl 8) or ((p.toIntOrNull() ?: return null) and 0xFF)
        return v
    }

    /** Returns the number of packets written to [out]. */
    fun export(captures: List<File>, connections: List<ConnInfo>, out: File): Int {
        val windows = HashMap<Flow, ArrayList<LongArray>>()
        for (c in connections) {
            if (c.localPort <= 0) continue
            val proto = if (c.proto == "TCP") 6 else 17
            val flow = Flow(proto, c.localPort, ipToInt(c.ip) ?: continue, c.port)
            windows.getOrPut(flow) { ArrayList() }.add(longArrayOf(c.startMs - 2000, c.lastMs + 2000))
        }
        var written = 0
        BufferedOutputStream(out.outputStream(), 64 * 1024).use { output ->
            val global = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            global.putInt(0xa1b2c3d4.toInt()).putShort(2.toShort()).putShort(4.toShort())
                .putInt(0).putInt(0).putInt(65535).putInt(101)
            output.write(global.array())
            if (windows.isEmpty()) return 0
            val header = ByteArray(16)
            val data = ByteArray(65535)
            for (capture in captures.sortedBy { it.lastModified() }) {
                try {
                    DataInputStream(BufferedInputStream(capture.inputStream(), 64 * 1024)).use { input ->
                        input.readFully(header, 0, 16)
                        input.skipBytes(8)
                        while (true) {
                            try {
                                input.readFully(header)
                            } catch (e: Exception) {
                                break
                            }
                            val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                            val sec = h.int.toLong() and 0xFFFFFFFFL
                            val usec = h.int.toLong() and 0xFFFFFFFFL
                            val len = h.int
                            if (len < 0 || len > data.size) break
                            input.readFully(data, 0, len)
                            if (len < 28 || (data[0].toInt() shr 4) and 0x0F != 4) continue
                            val ihl = (data[0].toInt() and 0x0F) * 4
                            val proto = data[9].toInt() and 0xFF
                            if ((proto != 6 && proto != 17) || len < ihl + 4) continue
                            val src = i32(data, 12)
                            val dst = i32(data, 16)
                            val sport = u16(data, ihl)
                            val dport = u16(data, ihl + 2)
                            val spans = windows[Flow(proto, sport, dst, dport)] ?: windows[Flow(proto, dport, src, sport)] ?: continue
                            val time = sec * 1000 + usec / 1000
                            if (spans.none { time >= it[0] && time <= it[1] }) continue
                            output.write(header)
                            output.write(data, 0, len)
                            written++
                        }
                    }
                } catch (e: Exception) {
                    // Unreadable capture: skip it.
                }
            }
        }
        return written
    }

    private fun u16(b: ByteArray, o: Int): Int = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun i32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
}
