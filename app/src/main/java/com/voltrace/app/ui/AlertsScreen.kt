package com.voltrace.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltrace.app.MainViewModel
import com.voltrace.app.R
import com.voltrace.app.data.AlertItem
import com.voltrace.app.data.GeoIp
import com.voltrace.app.data.History
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings for new-destination alerts and the list of alerts raised so far. */
@Composable
fun AlertsScreen(vm: MainViewModel, labels: Map<String, String>, guard: (() -> Unit) -> Unit, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val newCountry by vm.alertNewCountry.collectAsStateWithLifecycle()
    val newHost by vm.alertNewHost.collectAsStateWithLifecycle()
    var items by remember { mutableStateOf<List<AlertItem>?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        items = withContext(Dispatchers.IO) { History.alerts() }
    }

    ToolPage("Real-time alerts", onBack) {
        BorderCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                SwitchRow("New country", "When a watched app contacts a country for the first time", newCountry) { on -> guard { vm.setAlertNewCountry(on) } }
                HorizontalDivider()
                SwitchRow("New host", "When a watched app contacts a server name for the first time. Busy at first.", newHost) { on -> guard { vm.setAlertNewHost(on) } }
            }
        }
        val list = items
        if (list == null) {
            Text("Loading…", Modifier.padding(16.dp), color = scheme.onSurfaceVariant)
        } else if (list.isEmpty()) {
            EmptyState(R.drawable.ic_bell, "No alerts yet", "Alerts appear here and as notifications while protection is on.")
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Recent alerts", Modifier.weight(1f))
                TextButton(onClick = {
                    History.clearAlerts()
                    reload++
                }) { Text("Clear") }
            }
            for (a in list) {
                Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a.pkg, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            (labels[a.pkg] ?: a.pkg) + if (a.kind == "country") " · new country" else " · new host",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            if (a.kind == "country") "${GeoIp.flag(a.value)}  ${GeoIp.name(a.value)}" + (a.detail?.let { " · $it" } ?: "")
                            else a.value + (a.detail?.let { " · ${GeoIp.name(it)}" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(formatDateTime(a.timeMs), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
