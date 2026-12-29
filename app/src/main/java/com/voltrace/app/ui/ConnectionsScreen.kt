package com.voltrace.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltrace.app.MainViewModel
import com.voltrace.app.R
import com.voltrace.app.data.ConnInfo
import com.voltrace.app.data.ConnStatus
import com.voltrace.app.data.GeoIp

@Composable
fun ConnectionsScreen(vm: MainViewModel, labels: Map<String, String>, guard: (() -> Unit) -> Unit, onOpen: (Long) -> Unit) {
    val exportPcap = rememberPcapExporter()
    val scheme = MaterialTheme.colorScheme
    val all by vm.connections.collectAsStateWithLifecycle()
    val filterPkg by vm.filterPkg.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var country by rememberSaveable { mutableStateOf<String?>(null) }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var appMenu by remember { mutableStateOf(false) }

    // Apps that appear in the log, busiest first, for the app filter.
    val appsInLog = remember(all) {
        all.filter { it.pkg != null }
            .groupingBy { it.pkg!! }
            .eachCount()
            .entries.sortedByDescending { it.value }
            .map { it.key to it.value }
    }

    val forApp = remember(all, filterPkg) {
        if (filterPkg == null) all else all.filter { it.pkg == filterPkg }
    }
    // Destination countries, most connections first.
    val countries = remember(forApp) {
        forApp.filter { it.country != null }
            .groupingBy { it.country!! }
            .eachCount()
            .entries.sortedByDescending { it.value }
            .map { it.key to it.value }
    }
    val statusCounts = remember(forApp) { forApp.groupingBy { it.status.name }.eachCount() }
    val shown = remember(forApp, query, country, status) {
        forApp.filter { c ->
            (status == null || c.status.name == status) &&
                (country == null || c.country == country) &&
                (query.isBlank() ||
                    c.host?.contains(query, true) == true ||
                    c.ip.contains(query) ||
                    c.port.toString() == query.trim() ||
                    c.service?.contains(query, true) == true ||
                    c.proto.contains(query, true))
        }
    }
    val totalBytes = remember(forApp) { forApp.sumOf { it.bytesIn + it.bytesOut } }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp)) {
        item(key = "title") {
            ScreenTitle("Connections") {
                TextButton(onClick = { guard { vm.clearLog() } }, enabled = all.isNotEmpty()) { Text("Clear log") }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Connections", forApp.size.toString(), Modifier.weight(1f))
                StatTile("Countries", countries.size.toString(), Modifier.weight(1f))
                StatTile("Data", formatBytes(totalBytes), Modifier.weight(1.3f))
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Filter by host, IP, port or protocol") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            )
            val pkg = filterPkg
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    FilterChip(
                        selected = pkg != null,
                        onClick = { appMenu = true },
                        label = { Text(pkg?.let { labels[it] ?: it } ?: "All apps", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = if (pkg != null) {
                            { AppIcon(pkg, 18.dp) }
                        } else null,
                        trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = "Choose app") },
                    )
                    DropdownMenu(expanded = appMenu, onDismissRequest = { appMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("All apps") },
                            onClick = {
                                vm.filterPkg.value = null
                                appMenu = false
                            },
                        )
                        for ((p, count) in appsInLog) {
                            DropdownMenuItem(
                                text = { Text("${labels[p] ?: p}  ·  $count") },
                                leadingIcon = { AppIcon(p, 24.dp) },
                                onClick = {
                                    vm.filterPkg.value = p
                                    appMenu = false
                                },
                            )
                        }
                    }
                }
                for ((value, label) in listOf(
                    ConnStatus.ACTIVE.name to "Open",
                    ConnStatus.CLOSED.name to "Closed",
                    ConnStatus.BLOCKED.name to "Blocked",
                    ConnStatus.FAILED.name to "Failed",
                )) {
                    val count = statusCounts[value] ?: 0
                    if (count > 0 || status == value) {
                        FilterChip(
                            selected = status == value,
                            onClick = { status = if (status == value) null else value },
                            label = { Text("$label  $count") },
                        )
                    }
                }
            }
            if (pkg != null && forApp.isNotEmpty()) {
                FilledTonalButton(
                    onClick = { exportPcap("${(labels[pkg] ?: pkg).replace(' ', '_')}.pcap", forApp) },
                    shape = MaterialTheme.shapes.small,
                ) { Text("Export this app's capture (.pcap)") }
            }
            if (countries.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for ((code, count) in countries) {
                        FilterChip(
                            selected = country == code,
                            onClick = { country = if (country == code) null else code },
                            label = { Text("${GeoIp.flag(code)} $code  $count") },
                        )
                    }
                }
            }
        }

        if (shown.isEmpty()) {
            item(key = "empty") {
                if (all.isEmpty()) {
                    EmptyState(
                        R.drawable.ic_swap, "No connections yet",
                        "Mark an app as Watch on the Apps tab, switch protection on, then use that app.",
                    )
                } else {
                    EmptyState(R.drawable.ic_swap, "Nothing matches", "Clear a filter to see more connections.")
                }
            }
        } else {
            item(key = "label") { SectionLabel("Newest first") }
        }

        items(shown, key = { it.id }) { c ->
            ConnectionRow(c, labels, onClick = { onOpen(c.id) })
            HorizontalDivider()
        }
    }
}

@Composable
private fun ConnectionRow(c: ConnInfo, labels: Map<String, String>, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Show packets", onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlagTile(c.country)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                c.host ?: c.ip,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
                color = scheme.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(c.pkg, 14.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    listOfNotNull(
                        c.pkg?.let { labels[it] ?: it } ?: "System",
                        c.service ?: c.proto,
                        "port ${c.port}",
                        c.tag,
                    ).joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            Text(
                if (c.status == ConnStatus.BLOCKED) "Nothing sent"
                else "↑ ${formatBytes(c.bytesOut)}   ↓ ${formatBytes(c.bytesIn)}",
                maxLines = 1,
                style = MonoSmall,
                color = scheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            when (c.status) {
                ConnStatus.ACTIVE -> StatusPill("Open", scheme.secondaryContainer, scheme.onSecondaryContainer)
                ConnStatus.BLOCKED -> StatusPill(
                    if (c.attempts > 1) "Blocked ×${c.attempts}" else "Blocked",
                    scheme.errorContainer, scheme.onErrorContainer,
                )
                ConnStatus.FAILED -> StatusPill("Failed", scheme.errorContainer, scheme.onErrorContainer)
                ConnStatus.CLOSED -> StatusPill("Closed", scheme.surfaceVariant, scheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                formatClock(if (c.status == ConnStatus.BLOCKED) c.lastMs else c.startMs),
                style = MonoSmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}
