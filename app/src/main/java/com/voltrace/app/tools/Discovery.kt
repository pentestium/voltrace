package com.voltrace.app.tools

import android.net.Network
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL

/** What discovery protocols revealed about one address. */
class Found {
    var name: String? = null
    var maker: String? = null
    var model: String? = null
    var kind: String? = null
    val services = LinkedHashSet<String>()

    fun merge(other: Found?) {
        if (other == null) return
        if (name == null) name = other.name
        if (maker == null) maker = other.maker
        if (model == null) model = other.model
        if (kind == null) kind = other.kind
        services.addAll(other.services)
    }
}

/**
 * Asks the devices on the local network to describe themselves, using the same announcements
 * they make for each other: Bonjour/mDNS, UPnP/SSDP and NetBIOS. Nothing leaves the network.
 */
object Discovery {

    // ------------------------------------------------------------------ Bonjour / mDNS

    /** Service type to (device kind, maker if the type implies one). */
    private val serviceKinds: Map<String, Pair<String, String?>> = linkedMapOf(
        "_googlecast._tcp" to ("TV or Chromecast" to null),
        "_androidtvremote2._tcp" to ("Android TV" to null),
        "_amzn-wplay._tcp" to ("Fire TV" to "Amazon"),
        "_airplay._tcp" to ("AirPlay device" to null),
        "_raop._tcp" to ("AirPlay speaker" to null),
        "_companion-link._tcp" to ("Apple device" to "Apple"),
        "_apple-mobdev2._tcp" to ("iPhone or iPad" to "Apple"),
        "_ipp._tcp" to ("Printer" to null),
        "_ipps._tcp" to ("Printer" to null),
        "_printer._tcp" to ("Printer" to null),
        "_pdl-datastream._tcp" to ("Printer" to null),
        "_uscan._tcp" to ("Scanner" to null),
        "_sonos._tcp" to ("Speaker" to "Sonos"),
        "_spotify-connect._tcp" to ("Speaker or media player" to null),
        "_hap._tcp" to ("Smart home device" to null),
        "_matter._tcp" to ("Smart home device" to null),
        "_miio._udp" to ("Smart home device" to "Xiaomi"),
        "_hue._tcp" to ("Smart light bridge" to "Philips"),
        "_esphomelib._tcp" to ("Smart home device" to null),
        "_nvstream._tcp" to ("Game streaming PC" to "Nvidia"),
        "_smb._tcp" to ("Computer or NAS" to null),
        "_afpovertcp._tcp" to ("Mac or NAS" to null),
        "_workstation._tcp" to ("Computer" to null),
        "_ssh._tcp" to ("Computer" to null),
        "_device-info._tcp" to ("Device" to null),
        "_http._tcp" to ("Device with a web page" to null),
    )

    private fun encodeName(name: String, out: java.io.ByteArrayOutputStream) {
        for (label in name.split('.')) {
            if (label.isEmpty()) continue
            val bytes = label.toByteArray(Charsets.UTF_8)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
    }

    private fun mdnsQuery(types: List<String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0, 0, 0, types.size.toByte(), 0, 0, 0, 0, 0, 0))
        for (type in types) {
            encodeName("$type.local", out)
            out.write(byteArrayOf(0, 12, 0x80.toByte(), 1)) // PTR, class IN, unicast reply wanted
        }
        return out.toByteArray()
    }

    /** Reads a possibly compressed DNS name; returns it and the offset after it. */
    private fun readName(d: ByteArray, start: Int, len: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = start
        var end = -1
        var jumps = 0
        while (i < len) {
            val l = d[i].toInt() and 0xFF
            if (l == 0) {
                if (end < 0) end = i + 1
                break
            }
            if ((l and 0xC0) == 0xC0) {
                if (i + 1 >= len || ++jumps > 20) break
                if (end < 0) end = i + 2
                i = ((l and 0x3F) shl 8) or (d[i + 1].toInt() and 0xFF)
                continue
            }
            if (i + 1 + l > len) break
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(d, i + 1, l, Charsets.UTF_8))
            i += 1 + l
        }
        return Pair(sb.toString(), if (end < 0) len else end)
    }

    private fun u16(d: ByteArray, o: Int) = ((d[o].toInt() and 0xFF) shl 8) or (d[o + 1].toInt() and 0xFF)

    private fun parseMdns(d: ByteArray, len: Int, found: Found) {
        if (len < 12) return
        var i = 12
        repeat(u16(d, 4)) {
            i = readName(d, i, len).second + 4
        }
        val records = u16(d, 6) + u16(d, 8) + u16(d, 10)
        var hostName: String? = null
        repeat(records) {
            if (i >= len) return@repeat
            val (owner, after) = readName(d, i, len)
            i = after
            if (i + 10 > len) return
            val type = u16(d, i)
            val rdLen = u16(d, i + 8)
            i += 10
            if (i + rdLen > len) return
            when (type) {
                12 -> { // PTR: "<instance>.<service type>.local"
                    val target = readName(d, i, len).first
                    val service = serviceKinds.keys.firstOrNull { owner.startsWith(it) }
                    if (service != null) {
                        found.services.add(service.removePrefix("_").substringBefore("._"))
                        val (kind, maker) = serviceKinds.getValue(service)
                        if (found.kind == null || found.kind == "Device" || found.kind == "Device with a web page") found.kind = kind
                        if (found.maker == null) found.maker = maker
                        val instance = target.removeSuffix(".$service.local").removeSuffix(".local")
                        // Cast and AirPlay instance names are ids; their readable name is in the TXT record.
                        if (found.name == null && instance.isNotBlank() && service != "_googlecast._tcp" && service != "_raop._tcp") {
                            found.name = instance.replace("\\032", " ").replace("\\", "")
                        }
                    }
                }
                16 -> { // TXT: length-prefixed key=value strings
                    var p = i
                    while (p < i + rdLen) {
                        val l = d[p].toInt() and 0xFF
                        if (l == 0 || p + 1 + l > i + rdLen) break
                        val entry = String(d, p + 1, l, Charsets.UTF_8)
                        val key = entry.substringBefore('=').lowercase()
                        val value = entry.substringAfter('=', "").trim()
                        if (value.isNotEmpty()) when (key) {
                            "fn" -> found.name = value                      // Cast friendly name
                            "md", "model", "am", "ty", "usb_mdl" -> if (found.model == null) found.model = value
                            "manufacturer", "usb_mfg", "mf" -> if (found.maker == null) found.maker = value
                        }
                        p += 1 + l
                    }
                }
                33 -> if (rdLen > 6) hostName = readName(d, i + 6, len).first.removeSuffix(".local") // SRV target
            }
            i += rdLen
        }
        if (found.name == null && !hostName.isNullOrBlank()) found.name = hostName
        refineApple(found)
    }

    /** Apple model identifiers such as "MacBookPro18,3" or "AppleTV6,2" say what the device is. */
    private fun refineApple(f: Found) {
        val m = f.model ?: return
        val kind = when {
            m.startsWith("AppleTV") -> "Apple TV"
            m.startsWith("iPhone") -> "iPhone"
            m.startsWith("iPad") -> "iPad"
            m.startsWith("Mac") || m.startsWith("iMac") -> "Mac"
            m.startsWith("AudioAccessory") -> "HomePod"
            else -> return
        }
        f.kind = kind
        f.maker = "Apple"
    }

    /** Sends Bonjour queries and collects the answers for [millis]. Keyed by IP address. */
    fun mdns(network: Network?, millis: Int): Map<String, Found> {
        val result = HashMap<String, Found>()
        try {
            DatagramSocket().use { socket ->
                network?.bindSocket(socket)
                socket.soTimeout = 400
                val group = InetAddress.getByName("224.0.0.251")
                val types = serviceKinds.keys.toList()
                val queries = types.chunked(9).map { mdnsQuery(it) }
                val buf = ByteArray(9000)
                val end = System.currentTimeMillis() + millis
                var nextSend = 0L
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() >= nextSend) {
                        for (q in queries) socket.send(DatagramPacket(q, q.size, group, 5353))
                        nextSend = System.currentTimeMillis() + 1500
                    }
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val ip = packet.address.hostAddress ?: continue
                        try {
                            parseMdns(buf, packet.length, result.getOrPut(ip) { Found() })
                        } catch (_: Exception) {
                        }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    // ------------------------------------------------------------------ UPnP / SSDP

    private fun tag(xml: String, name: String): String? =
        Regex("<$name>\\s*([^<]{1,120}?)\\s*</$name>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()?.ifEmpty { null }

    private fun upnpKind(deviceType: String?, maker: String?, model: String?, name: String?): String? {
        val all = listOfNotNull(deviceType, maker, model, name).joinToString(" ").lowercase()
        return when {
            "internetgateway" in all || "wfadevice" in all || "router" in all -> "Router"
            "printer" in all -> "Printer"
            "xbox" in all || "playstation" in all || "nintendo" in all -> "Game console"
            "sonos" in all || "speaker" in all || "soundbar" in all -> "Speaker"
            "roku" in all || "chromecast" in all || "fire tv" in all -> "Streaming player"
            "tv" in all || "bravia" in all || "webos" in all || "tizen" in all -> "TV"
            "mediarenderer" in all -> "TV or media player"
            "nas" in all || "synology" in all || "qnap" in all || "mediaserver" in all -> "NAS or media server"
            "camera" in all -> "Camera"
            else -> null
        }
    }

    /** Sends a UPnP search and reads each responder's own description. Keyed by IP address. */
    fun ssdp(network: Network?, millis: Int): Map<String, Found> {
        val result = HashMap<String, Found>()
        val locations = LinkedHashMap<String, String>() // ip -> description URL
        try {
            DatagramSocket().use { socket ->
                network?.bindSocket(socket)
                socket.soTimeout = 400
                val search = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\nST: ssdp:all\r\n\r\n").toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                val buf = ByteArray(4096)
                val end = System.currentTimeMillis() + millis
                var nextSend = 0L
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() >= nextSend) {
                        socket.send(DatagramPacket(search, search.size, group, 1900))
                        nextSend = System.currentTimeMillis() + 1500
                    }
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val ip = packet.address.hostAddress ?: continue
                        val text = String(buf, 0, packet.length, Charsets.ISO_8859_1)
                        val found = result.getOrPut(ip) { Found() }
                        found.services.add("upnp")
                        for (line in text.split("\r\n")) {
                            val key = line.substringBefore(':').trim().lowercase()
                            val value = line.substringAfter(':', "").trim()
                            if (key == "location" && ip !in locations) locations[ip] = value
                            if (key == "server" && found.model == null && value.isNotEmpty()) found.model = value.take(60)
                        }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            }
        } catch (_: Exception) {
        }
        for ((ip, location) in locations) {
            try {
                val url = URL(location)
                // Only read a description that the device itself serves, over plain HTTP.
                if (url.protocol != "http" || url.host != ip) continue
                val xml = httpGet(network, ip, if (url.port > 0) url.port else 80, url.file.ifEmpty { "/" }, 16000, 1500) ?: continue
                val found = result.getValue(ip)
                val name = tag(xml, "friendlyName")
                val maker = tag(xml, "manufacturer")
                val model = tag(xml, "modelName") ?: tag(xml, "modelDescription")
                if (name != null) found.name = name
                if (maker != null) found.maker = maker
                if (model != null) found.model = model
                upnpKind(tag(xml, "deviceType"), maker, model, name)?.let { found.kind = it }
            } catch (_: Exception) {
            }
        }
        return result
    }

    // ------------------------------------------------------------------ NetBIOS

    /** Asks a Windows-style machine for its computer name. */
    fun netbiosName(network: Network?, ip: String): String? {
        return try {
            DatagramSocket().use { socket ->
                network?.bindSocket(socket)
                socket.soTimeout = 450
                val query = ByteArray(50)
                query[0] = 0x13; query[1] = 0x37       // transaction id
                query[5] = 1                            // one question
                query[12] = 0x20                        // encoded name length
                query[13] = 'C'.code.toByte(); query[14] = 'K'.code.toByte() // "*" wildcard
                for (i in 15..44) query[i] = 'A'.code.toByte()
                query[47] = 0x21                        // NBSTAT
                query[49] = 1                           // class IN
                socket.send(DatagramPacket(query, query.size, InetSocketAddress(ip, 137)))
                val buf = ByteArray(1024)
                val packet = DatagramPacket(buf, buf.size)
                socket.receive(packet)
                val count = if (packet.length > 56) buf[56].toInt() and 0xFF else 0
                for (n in 0 until count) {
                    val at = 57 + n * 18
                    if (at + 18 > packet.length) break
                    val suffix = buf[at + 15].toInt() and 0xFF
                    val group = (buf[at + 16].toInt() and 0x80) != 0
                    if (suffix == 0 && !group) {
                        return String(buf, at, 15, Charsets.US_ASCII).trim().ifEmpty { null }
                    }
                }
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------ open-port fingerprint

    /** A guess at what a device is from the services it listens on. */
    fun kindFromPorts(open: Set<Int>): Pair<String, String?>? = when {
        62078 in open -> "iPhone or iPad" to "Apple"
        9100 in open || 631 in open || 515 in open -> "Printer" to null
        554 in open || 8554 in open -> "Camera or video recorder" to null
        8009 in open || 8008 in open -> "TV or Chromecast" to null
        7000 in open -> "AirPlay device" to null
        3389 in open -> "Windows PC" to null
        5555 in open -> "Android device" to null
        445 in open || 139 in open -> "Computer or NAS" to null
        22 in open -> "Computer or Linux device" to null
        80 in open || 443 in open || 8080 in open -> "Device with a web page" to null
        else -> null
    }

    val fingerprintPorts = intArrayOf(62078, 9100, 631, 515, 554, 8554, 8009, 8008, 7000, 3389, 5555, 445, 139, 22, 80, 443, 8080)

    /**
     * A minimal HTTP GET to a device on the local network, returning the start of the reply
     * (headers and body). Local devices such as routers, TVs and printers only speak plain HTTP;
     * the app as a whole keeps cleartext traffic switched off, so this is done with a bare
     * socket and is used for nothing but these local look-ups.
     */
    fun httpGet(network: Network?, ip: String, port: Int, path: String, maxBytes: Int, timeoutMs: Int = 1200): String? = try {
        (network?.socketFactory?.createSocket() ?: java.net.Socket()).use { socket ->
            socket.connect(InetSocketAddress(ip, port), timeoutMs)
            socket.soTimeout = timeoutMs
            val safePath = if (path.startsWith("/") && path.none { it == '\r' || it == '\n' || it == ' ' }) path else "/"
            socket.getOutputStream().write(
                "GET $safePath HTTP/1.0\r\nHost: $ip\r\nUser-Agent: Voltrace\r\nAccept: */*\r\nConnection: close\r\n\r\n"
                    .toByteArray(Charsets.ISO_8859_1)
            )
            val data = ByteArray(maxBytes)
            var n = 0
            val input = socket.getInputStream()
            try {
                while (n < data.size) {
                    val r = input.read(data, n, data.size - n)
                    if (r < 0) break
                    n += r
                }
            } catch (_: java.net.SocketTimeoutException) {
                // Keep whatever arrived before the device went quiet.
            }
            if (n <= 0) null else String(data, 0, n, Charsets.UTF_8)
        }
    } catch (e: Exception) {
        null
    }

    /** The title of a device's web page, which often names the product. */
    fun webTitle(network: Network?, ip: String, port: Int): String? =
        httpGet(network, ip, port, "/", 6000)?.let { page ->
            Regex("<title>\\s*([^<]{2,60}?)\\s*</title>", RegexOption.IGNORE_CASE).find(page)?.groupValues?.get(1)?.trim()
        }
}
