package com.voltrace.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voltrace.app.R
import com.voltrace.app.data.GeoIp
import com.voltrace.app.data.History
import com.voltrace.app.data.Insights
import com.voltrace.app.data.Rank
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saved history: totals, data per day and the top apps, countries and destinations. */
@Composable
fun InsightsScreen(labels: Map<String, String>, guard: (() -> Unit) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var days by rememberSaveable { mutableIntStateOf(7) }
    var reload by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<Insights?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(days, reload) {
        data = withContext(Dispatchers.IO) { History.insights(days) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp)
    ) {
        ScreenTitle("Insights") {
            TextButton(onClick = { confirmClear = true }, enabled = (data?.connections ?: 0) > 0) { Text("Clear history") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((value, label) in listOf(1 to "Today", 7 to "7 days", 30 to "30 days")) {
                FilterChip(selected = days == value, onClick = { days = value }, label = { Text(label) })
            }
        }
        val d = data
        if (d == null) {
            Text("Loading…", Modifier.padding(16.dp), color = scheme.onSurfaceVariant)
            return@Column
        }
        if (d.connections == 0) {
            EmptyState(
                R.drawable.ic_chart, "No history for this period",
                "Connections of watched apps are saved here when they finish, and kept for 30 days.",
            )
            return@Column
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Data", formatBytes(d.totalBytes), Modifier.weight(1.3f))
            StatTile("Connections", d.connections.toString(), Modifier.weight(1f))
            StatTile("Blocked", d.blocked.toString(), Modifier.weight(1f))
        }
        if (days > 1) {
            SectionLabel("Data per day")
            DayChart(d.daily)
        }
        RankSection("Top apps", d.topApps) { labels[it] ?: it }
        RankSection("Top countries", d.topCountries) { "${GeoIp.flag(it)}  ${GeoIp.name(it)}" }
        RankSection("Top destinations", d.topHosts) { it }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear saved history?") },
            text = { Text("This deletes every saved connection from this phone. It cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    guard {
                        History.clearHistory()
                        reload++
                    }
                }) { Text("Clear history") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DayChart(daily: List<Pair<Long, Long>>) {
    val scheme = MaterialTheme.colorScheme
    val peak = daily.maxOf { it.second }.coerceAtLeast(1)
    val format = remember { SimpleDateFormat("d MMM", Locale.getDefault()) }
    BorderCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Peak ${formatBytes(peak)}", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(120.dp),
                horizontalArrangement = Arrangement.spacedBy(if (daily.size > 10) 2.dp else 6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                for ((_, bytes) in daily) {
                    val fraction = bytes.toFloat() / peak
                    Box(
                        Modifier
                            .weight(1f)
                            .height((120 * fraction).coerceAtLeast(2f).dp)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(if (bytes > 0) scheme.primary else scheme.outlineVariant)
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row {
                Text(format.format(Date(daily.first().first)), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                Text("Today", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun RankSection(title: String, items: List<Rank>, label: (String) -> String) {
    if (items.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val peak = items.maxOf { it.bytes }.coerceAtLeast(1)
    SectionLabel(title)
    BorderCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            for (item in items) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            label(item.key),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${formatBytes(item.bytes)} · ${item.count}×",
                            style = MonoSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(scheme.surfaceVariant)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth((item.bytes.toFloat() / peak).coerceIn(0.02f, 1f))
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(scheme.primary)
                        )
                    }
                }
            }
        }
    }
}
