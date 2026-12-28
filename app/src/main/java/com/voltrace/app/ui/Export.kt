package com.voltrace.app.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
                    pending = out
                    saveAs.launch(fileName)
                }
            }
            Unit
        }
    }
}
