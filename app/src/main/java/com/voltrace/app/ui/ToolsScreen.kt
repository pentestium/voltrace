package com.voltrace.app.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voltrace.app.R
import com.voltrace.app.tools.CameraHit
import com.voltrace.app.tools.CheckStep
import com.voltrace.app.tools.Device
import com.voltrace.app.tools.NetTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private class Tool(val id: String, val title: String, val text: String, @DrawableRes val icon: Int)

private val tools = listOf(
    Tool("recap", "Network recap", "See every device connected to your Wi-Fi.", R.drawable.ic_wifi),
    Tool("cameras", "Find hidden cameras", "Check this Wi-Fi for camera-like devices.", R.drawable.ic_videocam),
    Tool("outage", "Check internet", "Find out where a connection problem is.", R.drawable.ic_globe),
    Tool("speed", "Test internet speed", "Measure download, upload and latency.", R.drawable.ic_speed),
    Tool("alerts", "Real-time alerts", "Hear when an app contacts somewhere new.", R.drawable.ic_bell),
    Tool("trouble", "Troubleshoot", "Ping, traceroute and open-port scan.", R.drawable.ic_search),
    Tool("smb", "File shares (SMB)", "Browse, download and upload on PCs and NAS boxes.", R.drawable.ic_storage),
    Tool("captures", "Packet captures", "Record traffic to .pcap files and export them.", R.drawable.ic_folder),
)

@Composable
fun ToolsScreen(onOpen: (String) -> Unit) {
    // Android 17 asks the user before an app built for it may talk to devices on the local network.
    val context = LocalContext.current
    val askLocalNetwork = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val permission = "android.permission.ACCESS_LOCAL_NETWORK"
        if (Build.VERSION.SDK_INT >= 37 && context.applicationInfo.targetSdkVersion >= 37 &&
            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
        ) {
            askLocalNetwork.launch(permission)
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Tools")
        for (pair in tools.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (tool in pair) {
                    BorderCard(
                        Modifier
                            .weight(1f)
                            .clickable(onClickLabel = "Open ${tool.title}") { onOpen(tool.id) }
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            IconCircle(tool.icon)
                            Spacer(Modifier.height(14.dp))
                            Text(tool.title, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                tool.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                minLines = 2,
                            )
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Shared frame for a tool: title bar with Back, scrolling body. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            content = content,
        )
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 16.dp),
    )
}

@Composable
private fun DeviceRow(d: Device, trailing: @Composable () -> Unit = {}) {
    val scheme = MaterialTheme.colorScheme
    val kind = d.kind?.lowercase().orEmpty()
    val icon = when {
        d.isRouter -> R.drawable.ic_globe
        "camera" in kind || "tv" in kind || "chromecast" in kind || "player" in kind -> R.drawable.ic_videocam
        "printer" in kind || "scanner" in kind -> R.drawable.ic_folder
        "phone" in kind || "ipad" in kind || "android" in kind -> R.drawable.ic_apps
        else -> R.drawable.ic_wifi
    }
    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconCircle(icon, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                d.name ?: d.kind ?: "Unidentified device",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // What it is and who made it, when the device said so or its open ports gave it away.
            val what = listOfNotNull(
                d.kind.takeIf { d.name != null },
                listOfNotNull(d.maker, d.model).joinToString(" ").ifEmpty { null },
            ).joinToString(" · ")
            if (what.isNotEmpty()) {
                Text(
                    what,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(d.ip, style = MonoSmall, color = scheme.onSurfaceVariant)
        }
        when {
            d.isThisPhone -> StatusPill("This phone", scheme.secondaryContainer, scheme.onSecondaryContainer)
            d.isRouter -> StatusPill("Router", scheme.primaryContainer, scheme.onPrimaryContainer)
        }
        trailing()
    }
}

// ---------------------------------------------------------------------- network recap

@Composable
fun RecapScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val net = remember { NetTools.wifi(context) }
    var scanning by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(0) }
    var found by remember { mutableStateOf(0) }
    var devices by remember { mutableStateOf<List<Device>?>(null) }

    ToolPage("Network recap", onBack) {
        if (net == null) {
            EmptyState(R.drawable.ic_wifi, "Not on Wi-Fi", "Connect to a Wi-Fi network, then open this tool again.")
            return@ToolPage
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Devices found", devices?.size?.toString() ?: if (scanning) found.toString() else "—", Modifier.weight(1f))
            StatTile("Network", net.base + "0/24", Modifier.weight(1.4f))
        }
        Spacer(Modifier.height(12.dp))
        if (scanning) {
            LinearProgressIndicator(progress = { checked / 254f }, modifier = Modifier.fillMaxWidth())
            Text(
                "Checked $checked of 254 addresses",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        } else {
            Button(
                onClick = {
                    scanning = true
                    checked = 0
                    found = 0
                    scope.launch {
                        devices = NetTools.scan(net) { done, hits ->
                            checked = done
                            found = hits
                        }
                        scanning = false
                    }
                },
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (devices == null) "Scan network" else "Scan again") }
        }
        devices?.let { list ->
            SectionLabel("Devices")
            for (d in list) {
                DeviceRow(d)
                HorizontalDivider()
            }
        }
        Note("Devices are recognised from what they announce on the network (Bonjour, UPnP, NetBIOS) and from their open ports. Phones and other devices that announce nothing and keep every port closed stay unidentified, because Android no longer lets apps read hardware addresses.")
    }
}

// ---------------------------------------------------------------------- hidden cameras

@Composable
fun CamerasScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val net = remember { NetTools.wifi(context) }
    var phase by remember { mutableStateOf("") }
    var progress by remember { mutableFloatStateOf(0f) }
    var running by remember { mutableStateOf(false) }
    var hits by remember { mutableStateOf<List<CameraHit>?>(null) }
    var deviceCount by remember { mutableStateOf(0) }

    ToolPage("Find hidden cameras", onBack) {
        if (net == null) {
            EmptyState(R.drawable.ic_videocam, "Not on Wi-Fi", "Join the Wi-Fi of the place you want to check, then open this tool again.")
            return@ToolPage
        }
        Text(
            "Looks at every device on this Wi-Fi for the services network cameras usually run.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        if (running) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text(phase, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        } else {
            Button(
                onClick = {
                    running = true
                    hits = null
                    scope.launch {
                        phase = "Finding devices…"
                        val devices = NetTools.scan(net) { done, _ -> progress = done / 254f * 0.5f }
                        deviceCount = devices.size
                        val found = ArrayList<CameraHit>()
                        devices.forEachIndexed { i, d ->
                            phase = "Checking ${d.ip} (${i + 1} of ${devices.size})"
                            NetTools.checkCamera(d)?.let { found.add(it) }
                            progress = 0.5f + (i + 1f) / devices.size * 0.5f
                        }
                        hits = found.sortedByDescending { it.level }
                        running = false
                    }
                },
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (hits == null) "Scan for cameras" else "Scan again") }
        }
        hits?.let { list ->
            Spacer(Modifier.height(12.dp))
            if (list.isEmpty()) {
                BorderCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconCircle(R.drawable.ic_videocam, container = scheme.secondaryContainer, tint = scheme.onSecondaryContainer)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("No camera-like devices found", style = MaterialTheme.typography.titleMedium)
                            Text("Checked $deviceCount devices on this Wi-Fi.", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                SectionLabel("${list.size} to look at")
                for (hit in list) {
                    DeviceRow(hit.device) {
                        if (hit.level == 2) StatusPill("Likely camera", scheme.errorContainer, scheme.onErrorContainer)
                        else StatusPill("Possible", scheme.tertiaryContainer, scheme.onTertiaryContainer)
                    }
                    Text(hit.evidence, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 52.dp, bottom = 10.dp))
                    HorizontalDivider()
                }
            }
        }
        Note("This is a best-effort check, not proof. It only sees devices on the Wi-Fi this phone is connected to, so a camera on another network, one that records to a memory card, or one that is switched off will not be found. A clean result does not replace looking around the room.")
    }
}

// ---------------------------------------------------------------------- internet check

@Composable
fun OutageScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val steps = remember { mutableStateListOf<CheckStep>() }
    var running by remember { mutableStateOf(false) }
    var verdict by remember { mutableStateOf<String?>(null) }
    var site by rememberSaveable { mutableStateOf("") }
    var siteResult by remember { mutableStateOf<CheckStep?>(null) }
    var siteBusy by remember { mutableStateOf(false) }

    ToolPage("Check internet", onBack) {
        Button(
            onClick = {
                running = true
                verdict = null
                steps.clear()
                scope.launch {
                    verdict = NetTools.checkInternet(context) { step -> scope.launch { steps.add(step) } }
                    running = false
                }
            },
            enabled = !running,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (running) "Checking…" else if (verdict == null) "Run check" else "Run again") }

        verdict?.let {
            Spacer(Modifier.height(12.dp))
            BorderCard(Modifier.fillMaxWidth()) {
                Text(it, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
            }
        }
        if (steps.isNotEmpty()) SectionLabel("Steps")
        for (step in steps) {
            StepRow(step)
            HorizontalDivider()
        }

        SectionLabel("Is one site down?", Modifier.padding(top = 12.dp))
        OutlinedTextField(
            value = site,
            onValueChange = { site = it },
            label = { Text("Site address") },
            placeholder = { Text("example.com") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(
            onClick = {
                siteBusy = true
                scope.launch {
                    siteResult = NetTools.checkSite(site)
                    siteBusy = false
                }
            },
            enabled = !siteBusy && site.isNotBlank(),
            shape = MaterialTheme.shapes.small,
        ) { Text(if (siteBusy) "Checking…" else "Check site") }
        siteResult?.let { StepRow(it) }
        Note("These checks run from this phone only. They show whether a problem is on your side or the site's, but they are not a crowd-sourced outage map.")
    }
}

@Composable
private fun StepRow(step: CheckStep) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (step.ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = if (step.ok) "OK" else "Problem",
            tint = if (step.ok) scheme.primary else scheme.error,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(step.label, style = MaterialTheme.typography.titleSmall)
            Text(step.detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------------- speed test

@Composable
fun SpeedScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    var phase by remember { mutableStateOf("Ready") }
    var live by remember { mutableStateOf<Double?>(null) }
    var ping by remember { mutableStateOf<Double?>(null) }
    var down by remember { mutableStateOf<Double?>(null) }
    var up by remember { mutableStateOf<Double?>(null) }
    var running by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val network = remember { NetTools.networkSummary(context) }

    fun mbps(v: Double?): String = if (v == null) "—" else String.format(Locale.US, if (v < 10) "%.2f" else "%.1f", v)

    ToolPage("Test internet speed", onBack) {
        BorderCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(phase.uppercase(), style = MaterialTheme.typography.labelMedium, color = scheme.primary)
                Text(
                    mbps(live),
                    style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                    color = scheme.onSurface,
                )
                Text("Mbps", style = MaterialTheme.typography.titleSmall, color = scheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Latency ms", ping?.let { String.format(Locale.US, "%.0f", it) } ?: "—", Modifier.weight(1f))
            StatTile("Download", mbps(down), Modifier.weight(1f))
            StatTile("Upload", mbps(up), Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                running = true
                failed = false
                ping = null
                down = null
                up = null
                live = null
                scope.launch {
                    phase = "Latency"
                    ping = NetTools.latency()
                    if (ping == null) {
                        failed = true
                    } else {
                        phase = "Download"
                        down = NetTools.download(8) { live = it }
                        live = down
                        phase = "Upload"
                        up = NetTools.upload(8) { live = it }
                        live = down
                    }
                    phase = if (failed) "Ready" else "Done"
                    running = false
                }
            },
            enabled = !running,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (running) "Testing…" else if (down == null) "Start test" else "Test again") }
        if (failed) {
            Text(
                "Could not reach the test server. Check the connection and try again.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.error,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Note("Connected over $network. A test moves real data: up to about 150 MB on a fast connection, which counts against a mobile data plan. The test server is Cloudflare's public speed service; upload is an estimate.")
    }
}

// ---------------------------------------------------------------------- troubleshoot

@Composable
fun TroubleScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    var host by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val lines = remember { mutableStateListOf<String>() }
    var job by remember { mutableStateOf<Job?>(null) }
    val busy = job?.isActive == true

    // The address is passed to the system ping tool, so only plain host characters are accepted.
    fun target(): String? {
        val h = host.trim().substringAfter("://").substringBefore('/')
        if (h.isEmpty()) {
            error = "Enter a host name or IP address first"
            return null
        }
        if (h.startsWith("-") || h.any { !(it.isLetterOrDigit() || it == '.' || it == '-' || it == ':') }) {
            error = "Use only a host name or IP address, like example.com or 192.168.1.1"
            return null
        }
        error = null
        return h
    }

    fun run(block: suspend (String) -> Unit) {
        val h = target() ?: return
        lines.clear()
        job = scope.launch {
            block(h)
            job = null
        }
    }

    ToolPage("Troubleshoot", onBack) {
        OutlinedTextField(
            value = host,
            onValueChange = {
                host = it
                error = null
            },
            label = { Text("Host name or IP address") },
            placeholder = { Text("example.com") },
            singleLine = true,
            isError = error != null,
            supportingText = error?.let { msg -> { Text(msg) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                enabled = !busy, shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f),
                onClick = {
                    run { h ->
                        lines.add("Ping $h")
                        var ok = 0
                        val times = ArrayList<Double>()
                        repeat(5) { i ->
                            val r = withContext(Dispatchers.IO) { NetTools.ping(h, 2) }
                            if (r.ok) {
                                ok++
                                r.ms?.let { times.add(it) }
                                lines.add("${i + 1}  reply from ${r.from}  ${r.ms ?: "?"} ms")
                            } else {
                                lines.add("${i + 1}  no reply")
                            }
                        }
                        lines.add("")
                        lines.add("$ok of 5 answered" + if (times.isEmpty()) "" else String.format(Locale.US, ", average %.1f ms", times.average()))
                    }
                },
            ) { Text("Ping") }
            FilledTonalButton(
                enabled = !busy, shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f),
                onClick = {
                    run { h ->
                        lines.add("Route to $h")
                        var reached = false
                        var silent = 0
                        for (ttl in 1..30) {
                            val started = System.nanoTime()
                            val r = withContext(Dispatchers.IO) { NetTools.ping(h, 2, ttl) }
                            val ms = (System.nanoTime() - started) / 1_000_000
                            if (r.from == null) {
                                lines.add(String.format(Locale.US, "%2d  *", ttl))
                                silent++
                            } else {
                                lines.add(String.format(Locale.US, "%2d  %s  ~%d ms", ttl, r.from, ms))
                                silent = 0
                            }
                            if (r.ok) {
                                reached = true
                                break
                            }
                            if (silent >= 8) break
                        }
                        lines.add("")
                        lines.add(if (reached) "Destination reached" else "Stopped: no more replies along the route")
                    }
                },
            ) { Text("Trace") }
            FilledTonalButton(
                enabled = !busy, shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f),
                onClick = {
                    run { h ->
                        lines.add("Open ports on $h")
                        lines.add("Checking ${NetTools.commonPorts.size} common ports…")
                        val open = NetTools.scanPorts(h) { }
                        lines.removeAt(lines.lastIndex)
                        for ((port, name) in open) lines.add(String.format(Locale.US, "%5d  open  %s", port, name))
                        lines.add("")
                        lines.add(if (open.isEmpty()) "No common port is open" else "${open.size} open of ${NetTools.commonPorts.size} checked")
                    }
                },
            ) { Text("Ports") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
        if (lines.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            BorderCard(Modifier.fillMaxWidth()) {
                Text(lines.joinToString("\n"), style = MonoSmall, color = scheme.onSurface, modifier = Modifier.padding(14.dp))
            }
        }
        Note("Only scan ports on devices and servers you own or are allowed to test.")
    }
}
