package com.voltrace.app.vpn

import android.net.ConnectivityManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import com.voltrace.app.data.ConnRecord
import com.voltrace.app.data.ConnStatus
import com.voltrace.app.data.ConnectionLog
import com.voltrace.app.data.DomainMatcher
import com.voltrace.app.data.GeoIp
import com.voltrace.app.data.History
import java.io.FileDescriptor
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.CancelledKeyException
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

private const val TAG = "PacketEngine"

private const val FIN = 0x01
private const val SYN = 0x02
private const val RST = 0x04
private const val PSH = 0x08
private const val ACK = 0x10

private const val RCV_WINDOW = 65535
private const val MAX_MSS = 1460
private const val MAX_UDP_FLOWS = 512
private const val MAX_TCP_CONNECTIONS = 2048

private const val TCP_IDLE_MS = 2 * 60 * 60 * 1000L
private const val TCP_CLOSING_IDLE_MS = 2 * 60 * 1000L
private const val UDP_IDLE_MS = 120 * 1000L
private const val DNS_IDLE_MS = 15 * 1000L

/** A flow as seen from the app: source is the app, destination is the remote server. */
data class FlowKey(val srcIp: Int, val srcPort: Int, val dstIp: Int, val dstPort: Int)

private enum class TcpState { CONNECTING, SYN_RCVD, ESTABLISHED }

private class TcpConn(val key: FlowKey, val record: ConnRecord) {
    lateinit var channel: SocketChannel
    lateinit var selKey: SelectionKey
    var state = TcpState.CONNECTING
    var closed = false

    /** Initial sequence numbers of the app and of our side, for relative numbering. */
    var appIsn = 0
    var iss = 0

    /** Next sequence number expected from the app. */
    var rcvNxt = 0

    /** Next sequence number we send to the app, and the oldest one it has not acknowledged. */
    var sndNxt = 0
    var sndUna = 0
    var peerWindow = 65535
    var mss = 536

    /** Data from the app waiting to be written to the remote socket. */
    val outQueue = ArrayDeque<ByteBuffer>()
    var queued = 0
    var lastAdvWindow = RCV_WINDOW

    var appFin = false        // app closed its side
    var finForwarded = false  // ...and we passed that on to the server
    var remoteEof = false     // server closed its side
    var finSent = false       // ...and we passed that on to the app
    var sniffed = false
    var lastActive = SystemClock.elapsedRealtime()
}

private class UdpFlow(val key: FlowKey, val record: ConnRecord, val channel: DatagramChannel) {
    lateinit var selKey: SelectionKey
    var lastActive = SystemClock.elapsedRealtime()
}

/** IP address to host name, learned from DNS answers. Survives tunnel restarts. */
private val dnsNames = object : LinkedHashMap<Int, String>(256, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>?): Boolean = size > 4000
}

/**
 * Userspace forwarder for the packets Android hands to the VPN interface.
 *
 * Each TCP connection and UDP flow an app opens is re-created as a normal socket that bypasses
 * the VPN, and the two sides are relayed. Along the way every flow is attributed to an app,
 * logged, optionally blocked, and optionally written to a pcap file. IPv4 only: the tunnel has
 * no IPv6 address, so Android makes the selected apps fall back to IPv4.
 */
class PacketEngine(
    private val service: VpnService,
    tun: ParcelFileDescriptor,
    private val blockedPackages: Set<String>,
    private val pcap: PcapWriter?,
    private val virtualDnsIp: Int,
    private val blockedCountries: Set<String> = emptySet(),
    blockedDomainList: Set<String> = emptySet(),
    private val alerts: AlertCenter? = null,
    private val matcher: DomainMatcher? = null,
    /** When only blocked apps are routed here, traffic whose owner cannot be found is blocked too. */
    private val blockUnknownOwner: Boolean = false,
) {
    private val blockedDomains: Set<String> = blockedDomainList.map { it.lowercase().trim('.') }.toSet()

    private val fd: FileDescriptor = tun.fileDescriptor
    private val selector: Selector = Selector.open()
    private val inbound = ConcurrentLinkedQueue<ByteArray>()
    private val pending = AtomicInteger(0)

    @Volatile
    private var running = false
    private var readerThread: Thread? = null
    private var engineThread: Thread? = null

    private val tcp = HashMap<FlowKey, TcpConn>()
    private val udp = LinkedHashMap<FlowKey, UdpFlow>()
    private val uidPackage = HashMap<Int, String>()
    private val uidBlocked = HashMap<Int, Boolean>()
    private val blockedRecords = HashMap<String, ConnRecord>()

    private val cm = service.getSystemService(ConnectivityManager::class.java)
    private val pm = service.packageManager
    private val readBuf: ByteBuffer = ByteBuffer.allocate(65535)
    private var ipId = 1
    private var cachedDns: InetAddress? = null
    private var cachedDnsAt = 0L

    fun start() {
        running = true
        readerThread = thread(name = "nw-tun-reader") { readLoop() }
        engineThread = thread(name = "nw-engine") { engineLoop() }
    }

    fun stop() {
        running = false
        selector.wakeup()
        try {
            readerThread?.join(1500)
            engineThread?.join(1500)
        } catch (_: InterruptedException) {
        }
    }

    // ---------------------------------------------------------------- tun I/O

    private fun readLoop() {
        val buf = ByteArray(65535)
        val pollFd = StructPollfd()
        pollFd.fd = fd
        pollFd.events = OsConstants.POLLIN.toShort()
        val fds = arrayOf(pollFd)
        while (running) {
            try {
                if (pending.get() > 4000) {
                    Thread.sleep(2)
                    continue
                }
                if (Os.poll(fds, 500) <= 0) continue
                val n = Os.read(fd, buf, 0, buf.size)
                if (n > 0) {
                    inbound.add(buf.copyOf(n))
                    pending.incrementAndGet()
                    selector.wakeup()
                }
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) continue
                Log.w(TAG, "tun read failed", e)
                break
            } catch (e: Exception) {
                if (running) Log.w(TAG, "tun reader stopped", e)
                break
            }
        }
    }

    private fun writeTun(packet: ByteArray) {
        pcap?.write(packet, packet.size)
        var tries = 0
        while (running) {
            try {
                Os.write(fd, packet, 0, packet.size)
                return
            } catch (e: ErrnoException) {
                if (e.errno != OsConstants.EAGAIN || tries++ > 200) return
                try {
                    val p = StructPollfd()
                    p.fd = fd
                    p.events = OsConstants.POLLOUT.toShort()
                    Os.poll(arrayOf(p), 20)
                } catch (_: Exception) {
                }
            } catch (e: Exception) {
                return
            }
        }
    }

    // ---------------------------------------------------------------- main loop

    private fun engineLoop() {
        var lastTick = SystemClock.elapsedRealtime()
        try {
            while (running) {
                if (inbound.isEmpty()) selector.select(500) else selector.selectNow()

                var budget = 512
                while (budget-- > 0) {
                    val packet = inbound.poll() ?: break
                    pending.decrementAndGet()
                    try {
                        handlePacket(packet)
                    } catch (e: Exception) {
                        Log.w(TAG, "packet handling failed", e)
                    }
                }

                val it = selector.selectedKeys().iterator()
                while (it.hasNext()) {
                    val key = it.next()
                    it.remove()
                    try {
                        handleKey(key)
                    } catch (_: CancelledKeyException) {
                    } catch (e: Exception) {
                        Log.w(TAG, "socket handling failed", e)
                    }
                }

                val now = SystemClock.elapsedRealtime()
                if (now - lastTick >= 1000) {
                    lastTick = now
                    housekeeping(now)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "engine stopped", e)
        } finally {
            for (c in tcp.values.toList()) closeConn(c, ConnStatus.CLOSED)
            for (f in udp.values.toList()) closeUdp(f)
            try {
                selector.close()
            } catch (_: IOException) {
            }
            pcap?.flush()
            ConnectionLog.closeActive()
        }
    }

    private fun housekeeping(now: Long) {
        for (f in udp.values.toList()) {
            val limit = if (f.key.dstPort == 53) DNS_IDLE_MS else UDP_IDLE_MS
            if (now - f.lastActive > limit) closeUdp(f)
        }
        for (c in tcp.values.toList()) {
            val limit = if (c.appFin || c.finSent || c.state != TcpState.ESTABLISHED) TCP_CLOSING_IDLE_MS else TCP_IDLE_MS
            if (now - c.lastActive > limit) abort(c)
        }
        pcap?.flush()
        ConnectionLog.publish()
    }

    private fun handlePacket(p: ByteArray) {
        if (p.size < 20) return
        if (((p[0].toInt() shr 4) and 0x0F) != 4) return
        val ihl = (p[0].toInt() and 0x0F) * 4
        val total = u16(p, 2)
        if (ihl < 20 || total < ihl || total > p.size) return
        pcap?.write(p, total)
        if ((u16(p, 6) and 0x3FFF) != 0) return // fragments are not reassembled
        val src = i32(p, 12)
        val dst = i32(p, 16)
        when (p[9].toInt() and 0xFF) {
            6 -> handleTcp(p, ihl, total, src, dst)
            17 -> handleUdp(p, ihl, total, src, dst)
        }
    }

    private fun handleKey(key: SelectionKey) {
        when (val att = key.attachment()) {
            is TcpConn -> {
                if (att.closed) return
                if (key.isValid && key.isConnectable) {
                    try {
                        if (att.channel.finishConnect()) onConnected(att)
                    } catch (e: IOException) {
                        failConnect(att)
                        return
                    }
                }
                if (!att.closed && key.isValid && key.isWritable) flush(att)
                if (!att.closed && key.isValid && key.isReadable) readRemote(att)
                if (!att.closed) {
                    updateInterest(att)
                    maybeFinish(att)
                }
            }
            is UdpFlow -> if (key.isValid && key.isReadable) readUdp(att)
        }
    }

    // ---------------------------------------------------------------- TCP

    private fun handleTcp(p: ByteArray, ihl: Int, total: Int, src: Int, dst: Int) {
        if (total - ihl < 20) return
        val sport = u16(p, ihl)
        val dport = u16(p, ihl + 2)
        val seq = i32(p, ihl + 4)
        val ackNum = i32(p, ihl + 8)
        val dataOff = ((p[ihl + 12].toInt() shr 4) and 0x0F) * 4
        val flags = p[ihl + 13].toInt() and 0x3F
        val window = u16(p, ihl + 14)
        val payOff = ihl + dataOff
        if (dataOff < 20 || payOff > total) return
        val len = total - payOff
        val key = FlowKey(src, sport, dst, dport)

        val conn = tcp[key]
        if (conn != null) {
            val relAck = if ((flags and ACK) != 0) ackNum - conn.iss else 0
            conn.record.addPacket(true, tcpInfo(flags, seq - conn.appIsn, relAck, window, len), p, payOff, len)
            onSegment(conn, p, payOff, len, seq, ackNum, flags, window)
            return
        }
        if ((flags and RST) != 0) return
        if ((flags and SYN) != 0 && (flags and ACK) == 0) {
            openTcp(key, seq, parseMss(p, ihl + 20, payOff))
            return
        }
        // Segment for a connection we no longer know: reset it.
        if ((flags and ACK) != 0) {
            sendTcp(key, ackNum, 0, RST, 0)
        } else {
            sendTcp(key, 0, seq + len + (if ((flags and FIN) != 0) 1 else 0), RST or ACK, 0)
        }
    }

    private fun parseMss(p: ByteArray, start: Int, end: Int): Int {
        var i = start
        while (i < end) {
            when (val kind = p[i].toInt() and 0xFF) {
                0 -> return 0
                1 -> i++
                else -> {
                    if (i + 1 >= end) return 0
                    val l = p[i + 1].toInt() and 0xFF
                    if (l < 2) return 0
                    if (kind == 2 && l == 4 && i + 3 < end) return u16(p, i + 2)
                    i += l
                }
            }
        }
        return 0
    }

    private fun openTcp(key: FlowKey, seq: Int, mssOpt: Int) {
        val uid = ownerUid(OsConstants.IPPROTO_TCP, key)
        val reason = blockReason(uid, key.dstIp)
        if (reason != null) {
            sendTcp(key, 0, seq + 1, RST or ACK, 0)
            logBlocked(uid, "TCP", key, reason)
            return
        }
        if (tcp.size >= MAX_TCP_CONNECTIONS) {
            // An app opening connections without limit must not exhaust the forwarder.
            sendTcp(key, 0, seq + 1, RST or ACK, 0)
            return
        }
        val rec = ConnectionLog.add(uid, pkgOf(uid), "TCP", ipToString(key.dstIp), key.dstPort, ConnStatus.ACTIVE)
        rec.host = dnsNames[key.dstIp]
        rec.country = countryOf(key.dstIp)
        rec.tag = tagOf(rec.host)
        rec.localPort = key.srcPort
        val conn = TcpConn(key, rec)
        conn.appIsn = seq
        conn.rcvNxt = seq + 1
        conn.iss = Random.nextInt()
        conn.sndNxt = conn.iss
        conn.sndUna = conn.sndNxt
        rec.addPacket(true, tcpInfo(SYN, 0, 0, 65535, 0), null, 0, 0)
        alerts?.check(rec)
        conn.mss = if (mssOpt in 64..MAX_MSS) mssOpt else if (mssOpt > MAX_MSS) MAX_MSS else 536
        var channel: SocketChannel? = null
        try {
            channel = SocketChannel.open()
            channel.configureBlocking(false)
            service.protect(channel.socket())
            channel.socket().tcpNoDelay = true
            conn.channel = channel
            val done = channel.connect(InetSocketAddress(upstream(key.dstIp), key.dstPort))
            conn.selKey = channel.register(selector, if (done) 0 else SelectionKey.OP_CONNECT, conn)
            tcp[key] = conn
            if (done) onConnected(conn)
        } catch (e: Exception) {
            try {
                channel?.close()
            } catch (_: IOException) {
            }
            tcp.remove(key)
            rec.status = ConnStatus.FAILED
            ConnectionLog.dirty = true
            sendTcp(key, 0, seq + 1, RST or ACK, 0)
        }
    }

    private fun onConnected(c: TcpConn) {
        c.state = TcpState.SYN_RCVD
        c.lastActive = SystemClock.elapsedRealtime()
        sendTcp(c.key, c.sndNxt, c.rcvNxt, SYN or ACK, RCV_WINDOW, null, 0, MAX_MSS, c)
        c.sndNxt += 1
        if (c.selKey.isValid) c.selKey.interestOps(0)
    }

    private fun failConnect(c: TcpConn) {
        sendTcp(c.key, 0, c.rcvNxt, RST or ACK, 0)
        closeConn(c, ConnStatus.FAILED)
    }

    private fun onSegment(
        c: TcpConn, p: ByteArray, payOff: Int, len: Int,
        seq: Int, ackNum: Int, flags: Int, window: Int,
    ) {
        c.lastActive = SystemClock.elapsedRealtime()
        if ((flags and RST) != 0) {
            closeConn(c, ConnStatus.CLOSED)
            return
        }
        if ((flags and SYN) != 0) {
            // Retransmitted SYN: repeat our SYN-ACK if the handshake is still pending.
            if (c.state == TcpState.SYN_RCVD && seq == c.rcvNxt - 1) {
                sendTcp(c.key, c.sndNxt - 1, c.rcvNxt, SYN or ACK, RCV_WINDOW, null, 0, MAX_MSS, c)
            }
            return
        }
        if (c.state == TcpState.CONNECTING) return

        if ((flags and ACK) != 0) {
            if (ackNum - c.sndUna >= 0 && c.sndNxt - ackNum >= 0) {
                c.sndUna = ackNum
                c.peerWindow = window
            }
            if (c.state == TcpState.SYN_RCVD && ackNum == c.sndNxt) c.state = TcpState.ESTABLISHED
        }
        if (c.state != TcpState.ESTABLISHED) return

        var needAck = false
        if (len > 0) {
            val skip = c.rcvNxt - seq // bytes of this segment we already have
            if (skip in 0 until len && !c.appFin) {
                val n = len - skip
                if (c.queued + n <= RCV_WINDOW * 2) {
                    if (!c.sniffed) {
                        c.sniffed = true
                        val rule = sniffHost(c, p, payOff + skip, n)
                        if (rule != null) {
                            // The request names a blocked host: drop it before anything is sent on.
                            c.record.status = ConnStatus.BLOCKED
                            c.record.reason = rule
                            abort(c)
                            return
                        }
                    }
                    c.outQueue.add(ByteBuffer.wrap(p, payOff + skip, n))
                    c.queued += n
                    c.rcvNxt += n
                    c.record.bytesOut += n
                    c.record.lastMs = System.currentTimeMillis()
                    ConnectionLog.dirty = true
                }
            }
            needAck = true
        } else if ((flags and FIN) == 0 && seq == c.rcvNxt - 1) {
            needAck = true // keep-alive probe
        }
        if ((flags and FIN) != 0) {
            if (seq + len == c.rcvNxt && !c.appFin) {
                c.appFin = true
                c.rcvNxt += 1
            }
            needAck = true
        }

        flush(c)
        if (c.closed) return
        if (needAck) sendAck(c)
        updateInterest(c)
        maybeFinish(c)
    }

    private fun window(c: TcpConn): Int = (RCV_WINDOW - c.queued).coerceIn(0, RCV_WINDOW)

    private fun sendAck(c: TcpConn) {
        val w = window(c)
        c.lastAdvWindow = w
        sendTcp(c.key, c.sndNxt, c.rcvNxt, ACK, w, conn = c)
    }

    /** App -> server: push queued data into the real socket. */
    private fun flush(c: TcpConn) {
        try {
            while (true) {
                val b = c.outQueue.peekFirst() ?: break
                val n = c.channel.write(b)
                c.queued -= n
                if (b.hasRemaining()) break
                c.outQueue.pollFirst()
            }
            if (c.outQueue.isEmpty() && c.appFin && !c.finForwarded) {
                c.finForwarded = true
                c.channel.shutdownOutput()
            }
        } catch (e: IOException) {
            abort(c)
            return
        }
        // Reopen the window once the backlog has drained.
        if (c.lastAdvWindow < 16384 && window(c) >= 32768) sendAck(c)
    }

    /** Server -> app: read from the real socket as far as the app's receive window allows. */
    private fun readRemote(c: TcpConn) {
        var segments = 0
        try {
            while (segments < 32) {
                val avail = c.peerWindow - (c.sndNxt - c.sndUna)
                if (avail <= 0) break
                readBuf.clear()
                readBuf.limit(minOf(c.mss, avail))
                val n = c.channel.read(readBuf)
                if (n > 0) {
                    sendTcp(c.key, c.sndNxt, c.rcvNxt, ACK or PSH, window(c), readBuf.array(), n, conn = c)
                    c.sndNxt += n
                    c.record.bytesIn += n
                    c.record.lastMs = System.currentTimeMillis()
                    c.lastActive = SystemClock.elapsedRealtime()
                    ConnectionLog.dirty = true
                    segments++
                } else if (n == 0) {
                    break
                } else {
                    c.remoteEof = true
                    c.finSent = true
                    sendTcp(c.key, c.sndNxt, c.rcvNxt, FIN or ACK, window(c), conn = c)
                    c.sndNxt += 1
                    break
                }
            }
        } catch (e: IOException) {
            abort(c)
        }
    }

    private fun updateInterest(c: TcpConn) {
        if (c.closed || !c.selKey.isValid) return
        var ops = 0
        if (c.state == TcpState.CONNECTING) {
            ops = SelectionKey.OP_CONNECT
        } else {
            if (c.state == TcpState.ESTABLISHED && !c.remoteEof && c.peerWindow - (c.sndNxt - c.sndUna) > 0) {
                ops = ops or SelectionKey.OP_READ
            }
            if (!c.outQueue.isEmpty()) ops = ops or SelectionKey.OP_WRITE
        }
        if (c.selKey.interestOps() != ops) c.selKey.interestOps(ops)
    }

    private fun maybeFinish(c: TcpConn) {
        if (c.appFin && c.finForwarded && c.finSent && c.sndUna == c.sndNxt) closeConn(c, ConnStatus.CLOSED)
    }

    private fun abort(c: TcpConn) {
        if (c.closed) return
        sendTcp(c.key, c.sndNxt, c.rcvNxt, RST or ACK, 0, conn = c)
        closeConn(c, if (c.state == TcpState.ESTABLISHED) ConnStatus.CLOSED else ConnStatus.FAILED)
    }

    private fun closeConn(c: TcpConn, status: ConnStatus) {
        if (c.closed) return
        c.closed = true
        tcp.remove(c.key)
        try {
            c.selKey.cancel()
            c.channel.close()
        } catch (_: Exception) {
        }
        if (c.record.status == ConnStatus.ACTIVE) c.record.status = status
        c.record.lastMs = System.currentTimeMillis()
        History.save(c.record.snapshot())
        ConnectionLog.dirty = true
    }

    /** Builds a TCP segment travelling from the server side back to the app, and injects it. */
    private fun sendTcp(
        key: FlowKey, seq: Int, ack: Int, flags: Int, window: Int,
        payload: ByteArray? = null, payLen: Int = 0, mssOption: Int = 0, conn: TcpConn? = null,
    ) {
        if (conn != null) {
            val relSeq = seq - conn.iss
            val relAck = if ((flags and ACK) != 0) ack - conn.appIsn else 0
            conn.record.addPacket(false, tcpInfo(flags, relSeq, relAck, window, payLen), payload, 0, payLen)
        }
        val optLen = if (mssOption > 0) 4 else 0
        val tcpLen = 20 + optLen + payLen
        val total = 20 + tcpLen
        val b = ByteArray(total)
        writeIpHeader(b, total, 6, key.dstIp, key.srcIp)
        put16(b, 20, key.dstPort)
        put16(b, 22, key.srcPort)
        put32(b, 24, seq)
        put32(b, 28, ack)
        b[32] = (((20 + optLen) / 4) shl 4).toByte()
        b[33] = flags.toByte()
        put16(b, 34, window)
        if (mssOption > 0) {
            b[40] = 2
            b[41] = 4
            put16(b, 42, mssOption)
        }
        if (payLen > 0 && payload != null) System.arraycopy(payload, 0, b, 40 + optLen, payLen)
        put16(b, 36, fold(sum16(b, 12, 8) + 6 + tcpLen + sum16(b, 20, tcpLen)))
        writeTun(b)
    }

    private fun tcpInfo(flags: Int, relSeq: Int, relAck: Int, window: Int, len: Int): String {
        val names = ArrayList<String>(4)
        if ((flags and SYN) != 0) names.add("SYN")
        if ((flags and FIN) != 0) names.add("FIN")
        if ((flags and RST) != 0) names.add("RST")
        if ((flags and PSH) != 0) names.add("PSH")
        if ((flags and ACK) != 0) names.add("ACK")
        val seq = relSeq.toLong() and 0xFFFFFFFFL
        val ack = relAck.toLong() and 0xFFFFFFFFL
        return "[${names.joinToString(", ")}] Seq=$seq Ack=$ack Win=$window Len=$len"
    }

    private fun countryOf(ip: Int): String? = if (ip == virtualDnsIp) null else GeoIp.country(ip)

    // ---------------------------------------------------------------- UDP

    private fun handleUdp(p: ByteArray, ihl: Int, total: Int, src: Int, dst: Int) {
        if (total - ihl < 8) return
        val sport = u16(p, ihl)
        val dport = u16(p, ihl + 2)
        val payOff = ihl + 8
        val len = total - payOff
        val key = FlowKey(src, sport, dst, dport)

        var flow = udp[key]
        if (flow == null && dport == 53 && (blockedDomains.isNotEmpty() || matcher != null)) {
            // Answer lookups of blocked domains with "no such name" so the app gives up at once.
            val name = dnsQuestion(p, payOff, len)
            val rule = name?.let { hostRule(it) }
            if (name != null && rule != null) {
                val reply = p.copyOfRange(payOff, payOff + len)
                reply[2] = ((reply[2].toInt() and 0x79) or 0x80).toByte()
                reply[3] = 0x83.toByte()
                sendUdp(key, reply, len)
                logBlocked(ownerUid(OsConstants.IPPROTO_UDP, key), "UDP", key, rule, name)
                return
            }
        }
        if (flow == null) {
            val uid = ownerUid(OsConstants.IPPROTO_UDP, key)
            val reason = blockReason(uid, key.dstIp)
            if (reason != null) {
                logBlocked(uid, "UDP", key, reason)
                return
            }
            if (udp.size >= MAX_UDP_FLOWS) udp.values.firstOrNull()?.let { closeUdp(it) }
            var channel: DatagramChannel? = null
            try {
                channel = DatagramChannel.open()
                channel.configureBlocking(false)
                service.protect(channel.socket())
                channel.connect(InetSocketAddress(upstream(key.dstIp), key.dstPort))
                val rec = ConnectionLog.add(uid, pkgOf(uid), "UDP", ipToString(key.dstIp), key.dstPort, ConnStatus.ACTIVE)
                rec.host = dnsNames[key.dstIp]
                rec.country = countryOf(key.dstIp)
                rec.tag = tagOf(rec.host)
                rec.localPort = key.srcPort
                rec.service = when (key.dstPort) {
                    53 -> "DNS"
                    443 -> "QUIC"
                    123 -> "NTP"
                    else -> null
                }
                flow = UdpFlow(key, rec, channel)
                flow.selKey = channel.register(selector, SelectionKey.OP_READ, flow)
                udp[key] = flow
                alerts?.check(rec)
            } catch (e: Exception) {
                try {
                    channel?.close()
                } catch (_: IOException) {
                }
                return
            }
        }
        flow.lastActive = SystemClock.elapsedRealtime()
        flow.record.addPacket(true, "Len=$len", p, payOff, len)
        try {
            flow.channel.write(ByteBuffer.wrap(p, payOff, len))
        } catch (e: IOException) {
            closeUdp(flow)
            return
        }
        if (dport == 53 && flow.record.host == null) {
            dnsQuestion(p, payOff, len)?.let { flow.record.host = it }
        }
        flow.record.bytesOut += len
        flow.record.lastMs = System.currentTimeMillis()
        ConnectionLog.dirty = true
    }

    private fun readUdp(f: UdpFlow) {
        try {
            var count = 0
            while (count++ < 16) {
                readBuf.clear()
                val n = f.channel.read(readBuf)
                if (n <= 0) break
                if (f.key.dstPort == 53) learnDns(readBuf.array(), n)
                f.record.addPacket(false, "Len=$n", readBuf.array(), 0, n)
                sendUdp(f.key, readBuf.array(), n)
                f.record.bytesIn += n
                f.record.lastMs = System.currentTimeMillis()
                f.lastActive = SystemClock.elapsedRealtime()
                ConnectionLog.dirty = true
            }
        } catch (e: IOException) {
            closeUdp(f)
        }
    }

    private fun closeUdp(f: UdpFlow) {
        udp.remove(f.key)
        try {
            f.selKey.cancel()
            f.channel.close()
        } catch (_: Exception) {
        }
        if (f.record.status == ConnStatus.ACTIVE) f.record.status = ConnStatus.CLOSED
        if (f.record.service != "DNS") History.save(f.record.snapshot())
        ConnectionLog.dirty = true
    }

    private fun sendUdp(key: FlowKey, payload: ByteArray, payLen: Int) {
        val udpLen = 8 + payLen
        val total = 20 + udpLen
        if (total > 65535) return
        val b = ByteArray(total)
        writeIpHeader(b, total, 17, key.dstIp, key.srcIp)
        put16(b, 20, key.dstPort)
        put16(b, 22, key.srcPort)
        put16(b, 24, udpLen)
        System.arraycopy(payload, 0, b, 28, payLen)
        var sum = fold(sum16(b, 12, 8) + 17 + udpLen + sum16(b, 20, udpLen))
        if (sum == 0) sum = 0xFFFF
        put16(b, 26, sum)
        writeTun(b)
    }

    private fun writeIpHeader(b: ByteArray, total: Int, proto: Int, src: Int, dst: Int) {
        b[0] = 0x45
        put16(b, 2, total)
        put16(b, 4, ipId++ and 0xFFFF)
        put16(b, 6, 0x4000) // don't fragment
        b[8] = 64
        b[9] = proto.toByte()
        put32(b, 12, src)
        put32(b, 16, dst)
        put16(b, 10, fold(sum16(b, 0, 20)))
    }

    // ---------------------------------------------------------------- attribution and rules

    private fun ownerUid(protocol: Int, key: FlowKey): Int = try {
        cm.getConnectionOwnerUid(
            protocol,
            InetSocketAddress(InetAddress.getByAddress(ipBytes(key.srcIp)), key.srcPort),
            InetSocketAddress(InetAddress.getByAddress(ipBytes(key.dstIp)), key.dstPort),
        )
    } catch (e: Exception) {
        -1
    }

    private fun pkgOf(uid: Int): String? {
        if (uid < 0) return null
        uidPackage[uid]?.let { return it }
        val name = try {
            pm.getPackagesForUid(uid)?.firstOrNull()
        } catch (e: Exception) {
            null
        }
        if (name != null) uidPackage[uid] = name
        return name
    }

    private fun isBlocked(uid: Int): Boolean {
        if (uid < 0 || blockedPackages.isEmpty()) return false
        return uidBlocked.getOrPut(uid) {
            try {
                pm.getPackagesForUid(uid)?.any { it in blockedPackages } ?: false
            } catch (e: Exception) {
                false
            }
        }
    }

    /** Which rule, if any, forbids this app from reaching this address. */
    private fun blockReason(uid: Int, dstIp: Int): String? {
        if (isBlocked(uid)) return "App rule"
        if (uid < 0 && blockUnknownOwner) return "App rule"
        if (dstIp == virtualDnsIp) return null
        if (blockedCountries.isNotEmpty()) {
            val country = GeoIp.country(dstIp)
            if (country != null && country in blockedCountries) return "Country rule"
        }
        val host = dnsNames[dstIp]
        if (host != null) hostRule(host)?.let { return it }
        return null
    }

    /**
     * The rule that blocks this host name, if any: the user's own domains (and everything under
     * them) first, then the subscribed blocklists.
     */
    private fun hostRule(host: String): String? {
        if (blockedDomains.isNotEmpty()) {
            var h = host.lowercase().trim('.')
            while (true) {
                if (h in blockedDomains) return "Domain rule"
                val dot = h.indexOf('.')
                if (dot < 0) break
                h = h.substring(dot + 1)
            }
        }
        val hit = matcher?.find(host)
        return if (hit != null && hit.blocking) "Blocklist: ${hit.list.name}" else null
    }

    /** Blocklist category of a host, whether or not that list is set to block. */
    private fun tagOf(host: String?): String? = host?.let { matcher?.find(it)?.list?.category }

    private fun logBlocked(uid: Int, proto: String, key: FlowKey, reason: String, host: String? = null) {
        val id = "$uid/$proto/${key.dstIp}/${key.dstPort}/${host ?: ""}"
        val existing = blockedRecords[id]
        if (existing != null) {
            existing.attempts++
            existing.lastMs = System.currentTimeMillis()
        } else {
            if (blockedRecords.size > 500) blockedRecords.clear()
            val rec = ConnectionLog.add(uid, pkgOf(uid), proto, ipToString(key.dstIp), key.dstPort, ConnStatus.BLOCKED)
            rec.host = host ?: dnsNames[key.dstIp]
            rec.country = countryOf(key.dstIp)
            rec.tag = tagOf(rec.host)
            rec.localPort = key.srcPort
            rec.reason = reason
            if (host != null) rec.service = "DNS"
            blockedRecords[id] = rec
            History.save(rec.snapshot())
        }
        ConnectionLog.dirty = true
    }

    /** Real destination for a tunnel address: DNS sent to the virtual resolver goes to the network's own. */
    private fun upstream(dstIp: Int): InetAddress {
        if (dstIp != virtualDnsIp) return InetAddress.getByAddress(ipBytes(dstIp))
        val now = SystemClock.elapsedRealtime()
        val cached = cachedDns
        if (cached != null && now - cachedDnsAt < 5000) return cached
        val found = try {
            cm.getLinkProperties(cm.activeNetwork)?.dnsServers?.firstOrNull()
        } catch (e: Exception) {
            null
        } ?: InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1))
        cachedDns = found
        cachedDnsAt = now
        return found
    }

    // ---------------------------------------------------------------- host name discovery

    /** Learns the host name from the first payload. Returns the rule that blocks that host, if any. */
    private fun sniffHost(c: TcpConn, p: ByteArray, off: Int, len: Int): String? {
        var name: String? = null
        try {
            if (len > 5 && p[off].toInt() == 0x16 && p[off + 1].toInt() == 0x03) {
                c.record.service = "TLS"
                name = tlsSni(p, off, len)
            } else {
                name = httpHost(p, off, len)
                if (name != null) c.record.service = "HTTP"
            }
        } catch (e: Exception) {
            // Truncated or unusual payload: leave the host name unknown.
        }
        ConnectionLog.dirty = true
        if (name == null) return null
        c.record.host = name
        c.record.tag = tagOf(name)
        alerts?.check(c.record)
        return hostRule(name)
    }

    /** Server name from a TLS ClientHello, if this payload is one. */
    private fun tlsSni(p: ByteArray, off: Int, len: Int): String? {
        val end = off + len
        if (len < 43 || p[off].toInt() != 0x16 || p[off + 5].toInt() != 0x01) return null
        var i = off + 5 + 4 + 2 + 32
        if (i >= end) return null
        i += 1 + (p[i].toInt() and 0xFF)                 // session id
        if (i + 2 > end) return null
        i += 2 + u16(p, i)                                // cipher suites
        if (i + 1 > end) return null
        i += 1 + (p[i].toInt() and 0xFF)                 // compression methods
        if (i + 2 > end) return null
        val extEnd = minOf(end, i + 2 + u16(p, i))
        i += 2
        while (i + 4 <= extEnd) {
            val type = u16(p, i)
            val extLen = u16(p, i + 2)
            i += 4
            if (type == 0) {
                if (i + 5 > extEnd) return null
                val nameLen = u16(p, i + 3)
                if (i + 5 + nameLen > extEnd) return null
                return String(p, i + 5, nameLen, Charsets.US_ASCII)
            }
            i += extLen
        }
        return null
    }

    /** Host header from a plain HTTP request. */
    private fun httpHost(p: ByteArray, off: Int, len: Int): String? {
        if (len < 16) return null
        val first = p[off].toInt().toChar()
        if (first !in "GPHDOCT") return null
        val text = String(p, off, minOf(len, 2048), Charsets.ISO_8859_1)
        val idx = text.indexOf("\r\nHost:", ignoreCase = true)
        if (idx < 0) return null
        val lineEnd = text.indexOf("\r\n", idx + 2)
        if (lineEnd < 0) return null
        return text.substring(idx + 7, lineEnd).trim().substringBefore(':').ifEmpty { null }
    }

    private fun dnsQuestion(d: ByteArray, off: Int, len: Int): String? = try {
        if (len < 17 || u16(d, off + 4) < 1) null else readName(d, off + 12, off + len).first
    } catch (e: Exception) {
        null
    }

    /** Reads an uncompressed DNS name; returns it with the offset just past it. */
    private fun readName(d: ByteArray, start: Int, end: Int): Pair<String?, Int> {
        val sb = StringBuilder()
        var i = start
        while (i < end) {
            val l = d[i].toInt() and 0xFF
            if (l == 0) return Pair(sb.toString().ifEmpty { null }, i + 1)
            if ((l and 0xC0) != 0) return Pair(null, i + 2)
            if (i + 1 + l > end) break
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(d, i + 1, l, Charsets.US_ASCII))
            i += 1 + l
        }
        return Pair(null, end)
    }

    /** Remembers which host name each address in a DNS answer belongs to. */
    private fun learnDns(d: ByteArray, len: Int) {
        try {
            if (len < 12) return
            val questions = u16(d, 4)
            val answers = u16(d, 6)
            if (questions < 1 || answers < 1) return
            val (name, afterName) = readName(d, 12, len)
            if (name == null) return
            var i = afterName + 4
            for (q in 1 until questions) i = readName(d, i, len).second + 4
            for (a in 0 until answers) {
                i = readName(d, i, len).second
                if (i + 10 > len) return
                val type = u16(d, i)
                val rdLen = u16(d, i + 8)
                i += 10
                if (i + rdLen > len) return
                if (type == 1 && rdLen == 4) dnsNames[i32(d, i)] = name
                i += rdLen
            }
        } catch (_: Exception) {
        }
    }
}

// -------------------------------------------------------------------- byte helpers

private fun u16(b: ByteArray, o: Int): Int = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

private fun i32(b: ByteArray, o: Int): Int =
    ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
        ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

private fun put16(b: ByteArray, o: Int, v: Int) {
    b[o] = (v shr 8).toByte()
    b[o + 1] = v.toByte()
}

private fun put32(b: ByteArray, o: Int, v: Int) {
    b[o] = (v shr 24).toByte()
    b[o + 1] = (v shr 16).toByte()
    b[o + 2] = (v shr 8).toByte()
    b[o + 3] = v.toByte()
}

/** Sum of big-endian 16-bit words, for Internet checksums. */
private fun sum16(b: ByteArray, off: Int, len: Int): Long {
    var sum = 0L
    var i = off
    var n = len
    while (n > 1) {
        sum += (((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)).toLong()
        i += 2
        n -= 2
    }
    if (n > 0) sum += ((b[i].toInt() and 0xFF) shl 8).toLong()
    return sum
}

private fun fold(sumIn: Long): Int {
    var sum = sumIn
    while ((sum shr 16) != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
    return (sum.inv() and 0xFFFF).toInt()
}

fun ipBytes(ip: Int): ByteArray =
    byteArrayOf((ip shr 24).toByte(), (ip shr 16).toByte(), (ip shr 8).toByte(), ip.toByte())

fun ipToString(ip: Int): String =
    "${(ip ushr 24) and 0xFF}.${(ip ushr 16) and 0xFF}.${(ip ushr 8) and 0xFF}.${ip and 0xFF}"
