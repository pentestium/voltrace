package com.voltrace.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltrace.app.MainViewModel
import com.voltrace.app.data.Blocklists
import com.voltrace.app.data.History
import com.voltrace.app.data.ListInfo
import com.voltrace.app.data.ListState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat

/** Subscribe to public lists of ad, tracker and malware domains, and manage the allow-list. */
@Composable
fun BlocklistsScreen(vm: MainViewModel, guard: (() -> Unit) -> Unit, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val states by vm.lists.collectAsStateWithLifecycle()
    val allowed by vm.allowedDomains.collectAsStateWithLifecycle()
    var stopped by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }

    LaunchedEffect(Unit) {
        stopped = withContext(Dispatchers.IO) {
            Blocklists.catalog.associate { it.id to History.countReason("Blocklist: ${it.name}") }
        }
    }

    ToolPage("Blocklists", onBack) {
        Text(
            "Download a list to label matching connections in Traffic. Switch on Block to stop them for every app you marked Watch.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        for (info in Blocklists.catalog) {
            Spacer(Modifier.height(12.dp))
            ListCard(
                info = info,
                state = states[info.id] ?: ListState(),
                stopped = stopped[info.id] ?: 0,
                onDownload = { vm.downloadList(info.id) },
                onBlock = { on -> guard { vm.setListBlocking(info.id, on) } },
                onRemove = { guard { vm.removeList(info.id) } },
            )
        }

        SectionLabel("Always allowed", Modifier.padding(top = 12.dp))
        if (allowed.isEmpty()) {
            Text(
                "Nothing yet. If a blocklist breaks an app, open the blocked connection in Traffic and tap Always allow.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
        }
        for (d in allowed.sorted()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d, style = MonoSmall.copy(fontSize = 14.sp), modifier = Modifier.weight(1f))
                IconButton(onClick = { guard { vm.removeAllowedDomain(d) } }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Stop allowing $d")
                }
            }
            HorizontalDivider()
        }
        Text(
            "Lists are fetched from their publishers when you tap Download or Update; they do not refresh by themselves. Lists only see connections whose site name is visible, so an app that hides names with its own encrypted DNS can slip past.",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}

@Composable
private fun ListCard(
    info: ListInfo, state: ListState, stopped: Int,
    onDownload: () -> Unit, onBlock: (Boolean) -> Unit, onRemove: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    BorderCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(info.name, style = MaterialTheme.typography.titleMedium)
                    Text(info.about, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Switch(checked = state.blocking, onCheckedChange = onBlock, enabled = state.downloaded && !state.busy)
                    Text("Block", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                when {
                    state.busy -> "Downloading…"
                    !state.downloaded -> "Not downloaded"
                    else -> "${NumberFormat.getIntegerInstance().format(state.domains)} domains · updated ${formatDateTime(state.updatedMs)}" +
                        if (stopped > 0) " · stopped $stopped in 30 days" else ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
            if (state.error != null) {
                Text(state.error, style = MaterialTheme.typography.bodySmall, color = scheme.error)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = onDownload, enabled = !state.busy, shape = MaterialTheme.shapes.small) {
                    Text(if (state.downloaded) "Update" else "Download")
                }
                if (state.downloaded) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onRemove, enabled = !state.busy) { Text("Remove") }
                }
            }
        }
    }
}
