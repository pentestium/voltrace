package com.voltrace.app.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltrace.app.MainViewModel
import com.voltrace.app.R
import com.voltrace.app.data.AppInfo
import com.voltrace.app.data.ConnStatus

@Composable
fun AppsScreen(
    vm: MainViewModel,
    running: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpenConnections: (String) -> Unit,
    guard: (() -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val apps by vm.apps.collectAsStateWithLifecycle()
    val blocked by vm.blocked.collectAsStateWithLifecycle()
    val monitored by vm.monitored.collectAsStateWithLifecycle()
    val usage by vm.usage.collectAsStateWithLifecycle()
    val usageGranted by vm.usageGranted.collectAsStateWithLifecycle()
    val connections by vm.connections.collectAsStateWithLifecycle()
    val openNow = remember(connections) { connections.count { it.status == ConnStatus.ACTIVE } }

    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var selectedOnly by rememberSaveable { mutableStateOf(false) }

    // Order by data used, then name. Rows keep their place when a rule is toggled.
    val visible = remember(apps, query, showSystem, selectedOnly, usage, if (selectedOnly) blocked + monitored else null) {
        apps.orEmpty()
            .filter { showSystem || !it.system || it.pkg in blocked || it.pkg in monitored }
            .filter { !selectedOnly || it.pkg in blocked || it.pkg in monitored }
            .filter { query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true) }
            .sortedWith(compareByDescending<AppInfo> { usage[it.uid] ?: 0L }.thenBy { it.label.lowercase() })
    }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp)) {
        item(key = "title") {
            ScreenTitle("Voltrace") {
                StatusPill(
                    if (running) "ON" else "OFF",
                    container = if (running) scheme.secondaryContainer else scheme.surfaceVariant,
                    content = if (running) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        item(key = "status") {
            BorderCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconCircle(
                        R.drawable.ic_shield_fill,
                        container = if (running) scheme.primaryContainer else scheme.surfaceVariant,
                        tint = if (running) scheme.primary else scheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (running) "Protection is on" else "Protection is off",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            if (running) "Watching and blocking the apps you marked"
                            else "Mark apps below, then switch on",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = running, onCheckedChange = onToggle)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Watching", monitored.size.toString(), Modifier.weight(1f))
                StatTile("Blocking", blocked.size.toString(), Modifier.weight(1f))
                StatTile("Open now", openNow.toString(), Modifier.weight(1f))
            }
        }

        if (!usageGranted) {
            item(key = "usage") {
                Spacer(Modifier.height(10.dp))
                BorderCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Allow usage access to see how much data each app used this month.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }) { Text("Allow") }
                    }
                }
            }
        }

        item(key = "filters") {
            SectionLabel("Your apps", Modifier.padding(top = 8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search apps") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = selectedOnly,
                    onClick = { selectedOnly = !selectedOnly },
                    label = { Text("With rules") },
                )
                FilterChip(
                    selected = showSystem,
                    onClick = { showSystem = !showSystem },
                    label = { Text("System apps") },
                )
            }
        }

        if (apps == null) {
            item(key = "loading") {
                Text("Loading apps…", Modifier.padding(16.dp), color = scheme.onSurfaceVariant)
            }
        } else if (visible.isEmpty()) {
            item(key = "empty") {
                if (selectedOnly) {
                    EmptyState(R.drawable.ic_eye, "No rules yet", "Tap Watch or Block on an app to add one.")
                } else {
                    EmptyState(R.drawable.ic_apps, "No apps match", "Try another name, or include system apps.")
                }
            }
        }

        items(visible, key = { it.pkg }) { app ->
            AppRow(
                app = app,
                usedBytes = if (usageGranted) usage[app.uid] ?: 0L else null,
                watched = app.pkg in monitored,
                blocked = app.pkg in blocked,
                onWatch = { guard { vm.toggleMonitored(app.pkg) } },
                onBlock = { guard { vm.toggleBlocked(app.pkg) } },
                onClick = { onOpenConnections(app.pkg) },
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun AppRow(
    app: AppInfo,
    usedBytes: Long?,
    watched: Boolean,
    blocked: Boolean,
    onWatch: () -> Unit,
    onBlock: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Show connections", onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.pkg, 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                app.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                when {
                    usedBytes == null -> app.pkg
                    usedBytes == 0L -> "No data this month"
                    else -> "${formatBytes(usedBytes)} this month"
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        RuleToggle(watched, blocked, onWatch, onBlock)
    }
}
