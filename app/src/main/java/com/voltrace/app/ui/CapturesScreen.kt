package com.voltrace.app.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import com.voltrace.app.R
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltrace.app.MainViewModel
import com.voltrace.app.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun listCaptures(context: Context): List<File> =
    Prefs.pcapDir(context).listFiles { f -> f.isFile && f.name.endsWith(".pcap") }
        ?.sortedByDescending { it.lastModified() }
        .orEmpty()

@Composable
fun CapturesScreen(vm: MainViewModel, running: Boolean, guard: (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pcapEnabled by vm.pcapEnabled.collectAsStateWithLifecycle()
    var files by remember { mutableStateOf(listCaptures(context)) }
    var pendingExport by remember { mutableStateOf<File?>(null) }
    var sending by remember { mutableStateOf<File?>(null) }

    // Keep sizes fresh while a capture is being written.
    LaunchedEffect(running, pcapEnabled) {
        while (true) {
            files = withContext(Dispatchers.IO) { listCaptures(context) }
            if (!running) break
            delay(2000)
        }
    }

    val saveAs = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.tcpdump.pcap")
    ) { uri: Uri? ->
        val source = pendingExport
        pendingExport = null
        if (uri != null && source != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            source.inputStream().use { it.copyTo(out) }
                        } != null
                    } catch (e: Exception) {
                        false
                    }
                }
                Toast.makeText(context, if (ok) "Capture saved" else "Could not save the capture", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
        item(key = "switch") {
            BorderCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconCircle(R.drawable.ic_folder)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Record to .pcap", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Saves every packet of the watched apps while protection is on. Open the file in Wireshark for full analysis.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = pcapEnabled, onCheckedChange = { on -> guard { vm.setPcapEnabled(on) } })
                }
            }
        }
        if (files.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    R.drawable.ic_folder, "No captures yet",
                    "A new file starts each time protection is switched on with recording enabled.",
                )
            }
        } else {
            item(key = "label") { SectionLabel("Saved captures", Modifier.padding(top = 8.dp)) }
        }
        items(files, key = { it.name }) { file ->
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(file.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${formatBytes(file.length())}  ·  ${formatDateTime(file.lastModified())}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = {
                    pendingExport = file
                    saveAs.launch(file.name)
                }) { Text("Save") }
                TextButton(onClick = { sending = file }) { Text("Send") }
                IconButton(onClick = {
                    guard {
                        file.delete()
                        files = listCaptures(context)
                    }
                }) { Icon(Icons.Filled.Delete, contentDescription = "Delete ${file.name}") }
            }
            HorizontalDivider()
        }
        item(key = "path") {
            Text(
                "Captures are kept in the app's private storage, where other apps cannot read them. Save copies one to the phone's files; Send copies it to a saved SMB server.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }

    sending?.let { file ->
        SmbSendDialog(file = file, fileName = file.name, onClose = { sending = null })
    }
}
