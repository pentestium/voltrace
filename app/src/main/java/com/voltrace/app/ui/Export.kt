package com.voltrace.app.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.voltrace.app.data.ConnInfo
import com.voltrace.app.data.PcapFilter
import com.voltrace.app.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Returns a function that writes the recorded packets of the given connections to a .pcap file
 * the user picks a place for. Works only for traffic recorded while capture was switched on.
 */
@Composable
fun rememberPcapExporter(): (fileName: String, connections: List<ConnInfo>) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<File?>(null) }
    var ready by remember { mutableStateOf<Pair<File, String>?>(null) }
    var sending by remember { mutableStateOf<Pair<File, String>?>(null) }

    val saveAs = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.tcpdump.pcap")
    ) { uri: Uri? ->
        val source = pending
        pending = null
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

    ready?.let { (file, name) ->
        AlertDialog(
            onDismissRequest = { ready = null },
            title = { Text("Capture ready") },
            text = { Text("$name\nSave it on this phone, or send it to a saved SMB server.") },
            confirmButton = {
                TextButton(onClick = {
                    ready = null
                    pending = file
                    saveAs.launch(name)
                }) { Text("Save on phone") }
            },
            dismissButton = {
                TextButton(onClick = {
                    ready = null
                    sending = file to name
                }) { Text("Send to server") }
            },
        )
    }
    sending?.let { (file, name) ->
        SmbSendDialog(file = file, fileName = name, onClose = { sending = null })
    }

    return remember {
        { fileName: String, connections: List<ConnInfo> ->
            scope.launch {
                val out = File(context.cacheDir, "export.pcap")
                val packets = withContext(Dispatchers.IO) {
                    val captures = Prefs.pcapDir(context).listFiles { f -> f.isFile && f.name.endsWith(".pcap") }?.toList().orEmpty()
                    try {
                        PcapFilter.export(captures, connections, out)
                    } catch (e: Exception) {
                        0
                    }
                }
                if (packets == 0) {
                    Toast.makeText(
                        context,
                        "No recorded packets for this. Recording must be on (Tools, Packet captures) while the traffic happens.",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    ready = out to fileName
                }
            }
            Unit
        }
    }
}
