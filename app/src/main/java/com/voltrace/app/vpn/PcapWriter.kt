package com.voltrace.app.vpn

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes raw IP packets to a classic .pcap file (LINKTYPE_RAW), readable by Wireshark and tcpdump.
 */
class PcapWriter(val file: File) {
    private val out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
    private val header = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
    private var written = 24L
    private var closed = false

    init {
        val global = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        global.putInt(0xa1b2c3d4.toInt()) // magic, microsecond timestamps
        global.putShort(2.toShort())      // version major
        global.putShort(4.toShort())      // version minor
        global.putInt(0)                  // thiszone
        global.putInt(0)                  // sigfigs
        global.putInt(65535)              // snaplen
        global.putInt(101)                // LINKTYPE_RAW: packets start at the IP header
        out.write(global.array())
    }

    @Synchronized
    fun write(packet: ByteArray, length: Int) {
        if (closed || written >= MAX_BYTES) return
        val now = System.currentTimeMillis()
        header.clear()
        header.putInt((now / 1000).toInt())
        header.putInt(((now % 1000) * 1000).toInt())
        header.putInt(length)
        header.putInt(length)
        try {
            out.write(header.array())
            out.write(packet, 0, length)
            written += 16 + length
        } catch (e: IOException) {
            closed = true
        }
    }

    @Synchronized
    fun flush() {
        if (closed) return
        try {
            out.flush()
        } catch (e: IOException) {
            closed = true
        }
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        try {
            out.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        /** Stop recording once a single capture reaches this size. */
        const val MAX_BYTES = 200L * 1024 * 1024
    }
}
