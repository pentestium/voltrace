package com.voltrace.app.tools

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** The Wi-Fi network this phone is on. */
data class WifiNet(val address: String, val prefix: Int, val gateway: String?, val network: Network? = null) {
    /** First three octets, e.g. "192.168.1." */
    val base: String get() = address.substringBeforeLast('.') + "."
}

data class Device(
    val ip: String,
    val name: String?,
    val isRouter: Boolean,
    val isThisPhone: Boolean,
    val pingMs: Double?,
    /** What it is, e.g. "Printer" or "TV or Chromecast", when it could be worked out. */
    val kind: String? = null,
    val maker: String? = null,
    val model: String? = null,
    /** How it was recognised: announcement protocols and open ports. */
    val clues: String? = null,
)

data class PingResult(val ok: Boolean, val ms: Double?, val from: String?, val output: String)

/** 2 = likely a camera, 1 = possibly one. */
data class CameraHit(val device: Device, val level: Int, val evidence: String)

data class CheckStep(val label: String, val ok: Boolean, val detail: String)

/** Network utilities behind the Tools tab. Everything runs from this phone; nothing is uploaded. */
object NetTools {

    fun wifi(context: Context): WifiNet? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val props = cm.getLinkProperties(network) ?: continue
            val link = props.linkAddresses.firstOrNull { it.address is Inet4Address } ?: continue
            val gateway = props.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
            return WifiNet(link.address.hostAddress ?: continue, link.prefixLength, gateway?.hostAddress, network)
        }
        return null
    }

    fun networkSummary(context: Context): String {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "Not connected"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }
    }

    // ------------------------------------------------------------------ ping

    /** One echo request using the system ping tool. [ttl] limits the hop count, for traceroute. */
    fun ping(host: String, timeoutSec: Int = 1, ttl: Int? = null): PingResult {
        return try {
            val args = arrayListOf("/system/bin/ping", "-c", "1", "-W", timeoutSec.toString())
            if (ttl != null) {
                args.add("-t")
                args.add(ttl.toString())
            }
            args.add(host)
            val process = ProcessBuilder(args).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor()
            val ms = Regex("time[=<]([0-9.]+) ?ms").find(output)?.groupValues?.get(1)?.toDoubleOrNull()
            val reply = Regex("bytes from ([^ :]+)").find(output)?.groupValues?.get(1)
            val hop = Regex("From ([^ :]+)").find(output)?.groupValues?.get(1)
            PingResult(reply != null, ms, reply ?: hop, output)
        } catch (e: Exception) {
            PingResult(false, null, null, e.message ?: "ping is not available")
        }
    }

    // ------------------------------------------------------------------ device scan

    /**
     * Finds the devices on the phone's Wi-Fi and works out what they are.
     *
     * Every address of the /24 range is pinged, and at the same time devices are asked to
     * describe themselves over Bonjour and UPnP. Each device found is then asked for its
     * NetBIOS name and checked for a few telltale open ports. Android no longer lets apps read
     * hardware (MAC) addresses, so a device that announces nothing can only be guessed at.
     */
    suspend fun scan(net: WifiNet, onProgress: (done: Int, found: Int) -> Unit): List<Device> = coroutineScope {
        val bonjour = async(Dispatchers.IO) { Discovery.mdns(net.network, 4500) }
        val upnp = async(Dispatchers.IO) { Discovery.ssdp(net.network, 4000) }

        val gate = Semaphore(48)
        val done = AtomicInteger(0)
        val found = AtomicInteger(0)
        val pings = (1..254).map { n ->
            async(Dispatchers.IO) {
                val ip = net.base + n
                val result = gate.withPermit {
                    if (ip == net.address) PingResult(true, 0.0, ip, "") else ping(ip, 1)
                }
                if (result.ok) found.incrementAndGet()
                onProgress(done.incrementAndGet(), found.get())
                if (result.ok) ip to result.ms else null
            }
        }.awaitAll().filterNotNull().toMap()

        val announced = HashMap<String, Found>()
        for ((ip, f) in bonjour.await()) announced.getOrPut(ip) { Found() }.merge(f)
        for ((ip, f) in upnp.await()) announced.getOrPut(ip) { Found() }.merge(f)

        // Devices that ignore ping but announced themselves still count.
        val ips = (pings.keys + announced.keys.filter { it.startsWith(net.base) }).distinct()
        val probeGate = Semaphore(16)
        ips.map { ip ->
            async(Dispatchers.IO) {
                probeGate.withPermit { identify(net, ip, pings[ip], announced[ip]) }
            }
        }.awaitAll().sortedBy { it.ip.substringAfterLast('.').toIntOrNull() ?: 0 }
    }

    private suspend fun identify(net: WifiNet, ip: String, pingMs: Double?, announced: Found?): Device = coroutineScope {
        val self = ip == net.address
        val router = ip == net.gateway
        val f = Found().apply { merge(announced) }
        if (self) {
            return@coroutineScope Device(
                ip, android.os.Build.MODEL, router, true, pingMs,
                kind = "This phone", maker = android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
            )
        }
        val open = Discovery.fingerprintPorts.map { port ->
            async(Dispatchers.IO) { if (portOpen(ip, port, 350, net.network)) port else null }
        }.awaitAll().filterNotNull().toSet()

        if (f.name == null) f.name = Discovery.netbiosName(net.network, ip)
        if (f.name == null) f.name = reverseName(ip)
        if (f.name == null) {
            val webPort = listOf(80, 8080).firstOrNull { it in open }
            if (webPort != null) f.name = Discovery.webTitle(net.network, ip, webPort)
        }
        if (f.kind == null || f.kind == "Device" || f.kind == "Device with a web page") {
            Discovery.kindFromPorts(open)?.let { (kind, maker) ->
                f.kind = kind
                if (f.maker == null) f.maker = maker
            }
        }
        if (router) f.kind = "Router"
        val clues = (f.services.toList() + open.sorted().map { "port $it" }).joinToString(", ").ifEmpty { null }
        Device(ip, f.name, router, false, pingMs, f.kind, f.maker, f.model, clues)
    }

    private fun reverseName(ip: String): String? = try {
        val name = InetAddress.getByName(ip).canonicalHostName
        if (name == ip) null else name
    } catch (e: Exception) {
        null
    }

    // ------------------------------------------------------------------ ports

    fun portOpen(host: String, port: Int, timeoutMs: Int = 500, network: Network? = null): Boolean = try {
        // Bound to the Wi-Fi network when given, so local devices are reached even if mobile data is the default.
        (network?.socketFactory?.createSocket() ?: Socket()).use { it.connect(InetSocketAddress(host, port), timeoutMs) }
        true
    } catch (e: Exception) {
        false
    }

    val commonPorts: List<Pair<Int, String>> = listOf(
        21 to "FTP", 22 to "SSH", 23 to "Telnet", 25 to "SMTP", 53 to "DNS", 80 to "HTTP",
        110 to "POP3", 135 to "RPC", 139 to "NetBIOS", 143 to "IMAP", 443 to "HTTPS", 445 to "SMB",
        465 to "SMTPS", 554 to "RTSP video", 587 to "Mail submission", 631 to "Printing", 993 to "IMAPS",
        995 to "POP3S", 1433 to "SQL Server", 1723 to "PPTP", 1883 to "MQTT", 3306 to "MySQL",
        3389 to "Remote Desktop", 5000 to "UPnP", 5060 to "SIP", 5432 to "PostgreSQL", 5900 to "VNC",
        6379 to "Redis", 8000 to "HTTP alt", 8008 to "HTTP alt", 8080 to "HTTP proxy", 8443 to "HTTPS alt",
        8554 to "RTSP video", 8883 to "MQTT TLS", 9000 to "HTTP alt", 9100 to "Printer", 27017 to "MongoDB",
        32400 to "Plex", 37777 to "DVR", 49152 to "UPnP",
    )

    suspend fun scanPorts(host: String, onProgress: (Int) -> Unit): List<Pair<Int, String>> = coroutineScope {
        val gate = Semaphore(24)
        val done = AtomicInteger(0)
        commonPorts.map { (port, name) ->
            async(Dispatchers.IO) {
                val open = gate.withPermit { portOpen(host, port, 700) }
                onProgress(done.incrementAndGet())
                if (open) port to name else null
            }
        }.awaitAll().filterNotNull()
    }

    // ------------------------------------------------------------------ cameras

    private val cameraPorts = listOf(
        554 to "video stream (RTSP)", 8554 to "video stream (RTSP)", 37777 to "DVR service",
        34567 to "DVR service", 8899 to "camera control (ONVIF)",
    )
    private val maybePorts = listOf(8000 to "camera SDK port", 81 to "web port 81", 88 to "web port 88", 1935 to "video stream (RTMP)")
    private val cameraWords = listOf(
        "hikvision", "dahua", "ipcam", "ip camera", "ipcamera", "webcam", "netcam", "onvif", "axis",
        "foscam", "reolink", "amcrest", "dvr", "nvr", "surveillance", "camera",
    )

    /** Looks for the services network cameras usually expose. A heuristic, not proof either way. */
    suspend fun checkCamera(device: Device): CameraHit? = withContext(Dispatchers.IO) {
        if (device.isThisPhone) return@withContext null
        for ((port, what) in cameraPorts) {
            if (portOpen(device.ip, port, 400)) return@withContext CameraHit(device, 2, "Open $what on port $port")
        }
        val page = webBanner(device.ip)
        val word = cameraWords.firstOrNull { page.contains(it) || device.name?.lowercase()?.contains(it) == true }
        if (word != null && !device.isRouter) return@withContext CameraHit(device, 2, "Identifies itself with \"$word\"")
        for ((port, what) in maybePorts) {
            if (portOpen(device.ip, port, 400)) return@withContext CameraHit(device, 1, "Open $what")
        }
        null
    }

    /** Lower-cased headers and start of the home page of a device's web interface, if it has one. */
    private fun webBanner(ip: String): String {
        for (port in intArrayOf(80, 8080)) {
            val reply = Discovery.httpGet(null, ip, port, "/", 4000, 900)
            if (reply != null) return reply.lowercase()
        }
        return ""
    }

    // ------------------------------------------------------------------ internet check

    private fun canReach(host: String, port: Int = 443, timeoutMs: Int = 2500): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(InetAddress.getByName(host), port), timeoutMs) }
        true
    } catch (e: Exception) {
        false
    }

    /**
     * Works outward from the phone: network, router, name lookups, the internet, popular services.
     * This is a check from this phone only, not a crowd-sourced outage map.
     */
    suspend fun checkInternet(context: Context, onStep: (CheckStep) -> Unit): String = withContext(Dispatchers.IO) {
        val summary = networkSummary(context)
        val connected = summary != "Not connected"
        onStep(CheckStep("Network connection", connected, summary))
        if (!connected) return@withContext "This phone is not connected to any network."

        val net = wifi(context)
        var routerOk = true
        if (net?.gateway != null) {
            val r = ping(net.gateway, 2)
            routerOk = r.ok
            onStep(CheckStep("Router", r.ok, if (r.ok) "${net.gateway} answers in ${r.ms ?: "?"} ms" else "${net.gateway} does not answer ping"))
        }

        val direct = canReach("1.1.1.1") || canReach("8.8.8.8")
        onStep(CheckStep("Internet", direct, if (direct) "Reached a public server by address" else "No public server reachable"))

        val dns = try {
            InetAddress.getByName("www.wikipedia.org"); true
        } catch (e: Exception) {
            false
        }
        onStep(CheckStep("Name lookup (DNS)", dns, if (dns) "Names resolve" else "Names do not resolve"))

        val sites = listOf("www.google.com", "www.cloudflare.com", "www.wikipedia.org", "www.microsoft.com")
        val up = sites.map { site -> async { site to canReach(site) } }.awaitAll()
        val downSites = up.filter { !it.second }.map { it.first }
        onStep(
            CheckStep(
                "Popular services", downSites.isEmpty(),
                if (downSites.isEmpty()) "All ${sites.size} reachable" else "Not reachable: ${downSites.joinToString()}"
            )
        )

        when {
            !direct && !routerOk -> "The router is not answering. The problem is most likely your Wi-Fi or router."
            !direct -> "The router answers but the internet does not. The problem is most likely your internet provider."
            !dns -> "The internet works but names do not resolve. The problem is the DNS server; try another one."
            downSites.isNotEmpty() -> "Your connection works. Some services are down or blocked: ${downSites.joinToString()}."
            else -> "Everything works from this phone."
        }
    }

    /** Is one particular site reachable from here? */
    suspend fun checkSite(input: String): CheckStep = withContext(Dispatchers.IO) {
        val host = input.trim().substringAfter("://").substringBefore('/').substringBefore(':')
        val address = try {
            InetAddress.getByName(host)
        } catch (e: Exception) {
            return@withContext CheckStep(host, false, "The name does not resolve. It may be misspelled, or the site may be gone.")
        }
        val started = System.nanoTime()
        val ok = canReach(host, 443, 4000) || canReach(host, 80, 4000)
        val ms = (System.nanoTime() - started) / 1_000_000
        CheckStep(
            host, ok,
            if (ok) "Reachable at ${address.hostAddress} in $ms ms" else "Resolves to ${address.hostAddress} but does not accept connections. It looks down from here."
        )
    }

    // ------------------------------------------------------------------ speed test

    private const val SPEED_HOST = "https://speed.cloudflare.com"

    /** Best of several small requests, in milliseconds. */
    suspend fun latency(): Double? = withContext(Dispatchers.IO) {
        var best: Double? = null
        repeat(6) {
            try {
                val conn = URL("$SPEED_HOST/__down?bytes=0").openConnection() as HttpURLConnection
                conn.connectTimeout = 4000
                conn.readTimeout = 4000
                val t = System.nanoTime()
                conn.inputStream.use { it.readBytes() }
                val ms = (System.nanoTime() - t) / 1_000_000.0
                // The first request also pays for the TLS handshake, so it is not counted.
                if (it > 0 && (best == null || ms < best!!)) best = ms
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
        best
    }

    /** Megabits per second downloaded over [seconds], reported as it goes. */
    suspend fun download(seconds: Int, onProgress: (Double) -> Unit): Double =
        measure(seconds, 4, onProgress) { counter, deadline ->
            val conn = URL("$SPEED_HOST/__down?bytes=50000000").openConnection() as HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            try {
                conn.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (System.nanoTime() < deadline) {
                        val n = input.read(buf)
                        if (n < 0) break
                        counter.addAndGet(n.toLong())
                    }
                }
            } finally {
                conn.disconnect()
            }
        }

    /** Megabits per second uploaded over [seconds]. Approximate: counts bytes handed to the system. */
    suspend fun upload(seconds: Int, onProgress: (Double) -> Unit): Double =
        measure(seconds, 3, onProgress) { counter, deadline ->
            val conn = URL("$SPEED_HOST/__up").openConnection() as HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 8000
            conn.doOutput = true
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/octet-stream")
            conn.setChunkedStreamingMode(32 * 1024)
            try {
                val buf = Random.nextBytes(32 * 1024)
                conn.outputStream.use { out ->
                    var sent = 0L
                    while (System.nanoTime() < deadline && sent < 40_000_000L) {
                        out.write(buf)
                        sent += buf.size
                        counter.addAndGet(buf.size.toLong())
                    }
                }
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }

    private suspend fun measure(
        seconds: Int, streams: Int, onProgress: (Double) -> Unit,
        transfer: (counter: AtomicLong, deadlineNanos: Long) -> Unit,
    ): Double = coroutineScope {
        val counter = AtomicLong(0)
        val start = System.nanoTime()
        val deadline = start + seconds * 1_000_000_000L
        fun mbps(): Double {
            val elapsed = (System.nanoTime() - start) / 1e9
            return if (elapsed <= 0) 0.0 else counter.get() * 8 / elapsed / 1e6
        }
        val ticker = launch {
            while (isActive) {
                delay(250)
                onProgress(mbps())
            }
        }
        (1..streams).map {
            async(Dispatchers.IO) {
                while (System.nanoTime() < deadline) {
                    try {
                        transfer(counter, deadline)
                    } catch (e: Exception) {
                        if (counter.get() == 0L) break
                    }
                }
            }
        }.awaitAll()
        ticker.cancel()
        mbps()
    }
}
