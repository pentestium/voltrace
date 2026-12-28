package com.voltrace.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.platform.LocalContext
import com.voltrace.app.MainViewModel
import com.voltrace.app.data.ConnInfo
import com.voltrace.app.data.ConnRecord
import com.voltrace.app.data.ConnStatus
import com.voltrace.app.data.ConnectionLog
import com.voltrace.app.data.GeoIp
import com.voltrace.app.data.PacketInfo
import kotlinx.coroutines.delay
import java.util.Locale

/** One connection in detail: summary, then its packets with a hex view, like a packet analyzer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(id: Long, labels: Map<String, String>, vm: MainViewModel, guard: (() -> Unit) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val exportPcap = rememberPcapExporter()
    var info by remember { mutableStateOf<ConnInfo?>(null) }
    var packets by remember { mutableStateOf<List<PacketInfo>>(emptyList()) }
    var missing by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<Int?>(null) }

    // Refresh once a second while the connection is still open.
    LaunchedEffect(id) {
        while (true) {
            val record = ConnectionLog.find(id)
            if (record == null) {
                missing = true
                break
            }
            info = record.snapshot()
            packets = record.packetList()
            if (record.status != ConnStatus.ACTIVE) break
            delay(1000)
        }
    }

    val c = info
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(c?.let { it.host ?: it.ip } ?: "Connection", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        if (c == null) {
            Text(
                if (missing) "This connection is no longer in the log." else "Loading…",
                Modifier
                    .padding(padding)
                    .padding(24.dp),
            )
            return@Scaffold
        }
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
        ) {
            item(key = "summary") { Summary(c, labels) }
            item(key = "actions") {
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (c.status != ConnStatus.BLOCKED) {
                        FilledTonalButton(
                            onClick = { exportPcap("connection_${(c.host ?: c.ip).replace('.', '_')}.pcap", listOf(c)) },
                            shape = MaterialTheme.shapes.small,
                        ) { Text("Export .pcap") }
                    }
                    val host = c.host
                    if (c.status == ConnStatus.BLOCKED && host != null && c.reason?.startsWith("Blocklist") == true) {
                        FilledTonalButton(
                            onClick = {
                                guard {
                                    vm.allowDomain(host)
                                    Toast.makeText(context, "$host is now always allowed", Toast.LENGTH_SHORT).show()
                                }
                            },
                            shape = MaterialTheme.shapes.small,
                        ) { Text("Always allow") }
                    }
                }
            }
            item(key = "header") {
                SectionLabel("Packets", Modifier.padding(top = 12.dp))
                Text(
                    if (c.packets > packets.size)
                        "Showing the first ${packets.size} of ${c.packets}. The full capture is in the Captures tab. Tap a packet for its bytes."
                    else "Tap a packet for its bytes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            if (packets.isEmpty()) {
                item(key = "none") {
                    Text(
                        if (c.status == ConnStatus.BLOCKED) "Blocked before any data was exchanged." else "No packets recorded.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(packets, key = { it.number }) { p ->
                PacketRow(
                    p = p,
                    startMs = c.startMs,
                    open = expanded == p.number,
                    onClick = { expanded = if (expanded == p.number) null else p.number },
                )
                HorizontalDivider()
            }
            item(key = "credit") {
                Text(
                    "Country lookup: IP Geolocation by DB-IP (db-ip.com), CC BY 4.0. It shows where the address is registered, which for large networks can differ from where the server physically is.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun Summary(c: ConnInfo, labels: Map<String, String>) {
    val scheme = MaterialTheme.colorScheme
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlagTile(c.country, 56.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(GeoIp.name(c.country), style = MaterialTheme.typography.titleLarge)
                Text("${c.ip}:${c.port}", style = MonoSmall, color = scheme.onSurfaceVariant)
            }
            when (c.status) {
                ConnStatus.ACTIVE -> StatusPill("Open", scheme.secondaryContainer, scheme.onSecondaryContainer)
                ConnStatus.CLOSED -> StatusPill("Closed", scheme.surfaceVariant, scheme.onSurfaceVariant)
                ConnStatus.FAILED -> StatusPill("Failed", scheme.errorContainer, scheme.onErrorContainer)
                ConnStatus.BLOCKED -> StatusPill(
                    if (c.attempts > 1) "Blocked ×${c.attempts}" else "Blocked",
                    scheme.errorContainer, scheme.onErrorContainer,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Sent", formatBytes(c.bytesOut), Modifier.weight(1f))
            StatTile("Received", formatBytes(c.bytesIn), Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Packets", c.packets.toString(), Modifier.weight(1f))
            StatTile("Duration", formatDuration(c.lastMs - c.startMs), Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        BorderCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "App",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.width(88.dp),
                    )
                    AppIcon(c.pkg, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        c.pkg?.let { labels[it] ?: it } ?: "System (uid ${c.uid})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
                if (c.host != null) Field("Host", c.host)
                Field("Protocol", if (c.service != null) "${c.proto} · ${c.service}" else c.proto)
                if (c.reason != null) Field("Blocked by", c.reason)
                if (c.tag != null) Field("Category", c.tag)
                Field("Started", formatDateTime(c.startMs) + ":" + formatClock(c.startMs).takeLast(2))
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Row(Modifier.padding(vertical = 4.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(88.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PacketRow(p: PacketInfo, startMs: Long, open: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tint = if (p.outbound) scheme.primary else scheme.tertiary
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable(onClickLabel = if (open) "Hide bytes" else "Show bytes", onClick = onClick)
    ) {
        // Direction stripe: blue for sent by the app, violet for received.
        Box(
            Modifier
                .padding(vertical = 8.dp)
                .width(3.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(tint)
        )
        Spacer(Modifier.width(10.dp))
        Column(
            Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(
                    if (p.outbound) "OUT" else "IN",
                    container = if (p.outbound) scheme.primaryContainer else scheme.tertiaryContainer,
                    content = if (p.outbound) scheme.onPrimaryContainer else scheme.onTertiaryContainer,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    String.format(Locale.US, "#%d  %+.3fs", p.number, (p.timeMs - startMs) / 1000.0),
                    style = MonoSmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text("${p.length} B", style = MonoSmall, color = scheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(3.dp))
            Text(p.info, style = MonoSmall, color = scheme.onSurface)
            if (open) {
                if (p.preview.isEmpty()) {
                    Text(
                        "No payload (control packet).",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                } else {
                    Text(
                        hexDump(p.preview),
                        style = MonoSmall,
                        softWrap = false,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(scheme.surfaceVariant)
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp),
                    )
                    if (p.length > p.preview.size) {
                        Text(
                            "First ${p.preview.size} of ${p.length} bytes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Offset, hex bytes and printable characters, eight bytes per line. */
private fun hexDump(data: ByteArray): String {
    val sb = StringBuilder()
    var i = 0
    while (i < data.size) {
        sb.append(String.format(Locale.US, "%04x  ", i))
        for (j in 0 until 8) {
            if (i + j < data.size) sb.append(String.format(Locale.US, "%02x ", data[i + j].toInt() and 0xFF))
            else sb.append("   ")
        }
        sb.append(' ')
        for (j in 0 until 8) {
            if (i + j >= data.size) break
            val ch = data[i + j].toInt() and 0xFF
            sb.append(if (ch in 32..126) ch.toChar() else '.')
        }
        i += 8
        if (i < data.size) sb.append('\n')
    }
    return sb.toString()
}
