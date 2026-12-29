package com.voltrace.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voltrace.app.R
import com.voltrace.app.data.Secrets
import com.voltrace.app.data.SmbProfile
import com.voltrace.app.data.SmbProfiles
import com.voltrace.app.tools.SmbEntry
import com.voltrace.app.tools.SmbSession
import jcifs.smb.SmbFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Copies a file from the phone to a folder on a saved SMB server: pick the server, walk to the
 * folder, send. Used for capture files.
 */
@Composable
fun SmbSendDialog(file: File, fileName: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val profiles = remember { SmbProfiles.load(context) }
    val open = remember { arrayOfNulls<SmbSession>(1) }
    var session by remember { mutableStateOf<SmbSession?>(null) }
    var path by remember { mutableStateOf<List<SmbFile>>(emptyList()) }
    var folders by remember { mutableStateOf<List<SmbEntry>?>(null) }
    var askPassword by remember { mutableStateOf<SmbProfile?>(null) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var sentTo by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            val s = open[0]
            if (s != null) Thread { s.close() }.start()
        }
    }

    fun show(folder: SmbFile, newPath: List<SmbFile>) {
        busy = "Opening…"
        error = null
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { session!!.list(folder).filter { it.isFolder } }
                path = newPath
                folders = list
            } catch (e: Throwable) {
                error = SmbSession.explain(e)
            }
            busy = null
        }
    }

    fun connect(profile: SmbProfile, pass: String) {
        busy = "Connecting to ${profile.title}…"
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                var created: SmbSession? = null
                try {
                    created = SmbSession(profile, pass)
                    Result.success(created to created.list(created.root).filter { it.isFolder })
                } catch (e: Throwable) {
                    created?.close()
                    Result.failure(e)
                }
            }
            busy = null
            result.onSuccess { (s, list) ->
                open[0] = s
                session = s
                path = listOf(s.root)
                folders = list
            }.onFailure { error = SmbSession.explain(it) }
        }
    }

    val current = session
    // A file cannot be put on the server itself, only inside one of its shares.
    val atServer = current != null && path.size == 1 && current.profile.share.isBlank()

    AlertDialog(
        onDismissRequest = { if (busy == null) onClose() },
        title = { Text(if (sentTo != null) "Sent" else "Send to a server") },
        text = {
            Column {
                Text(fileName, style = MonoSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                val pending = askPassword
                when {
                    sentTo != null -> Text("Copied to $sentTo", style = MaterialTheme.typography.bodyMedium)

                    current == null && pending != null -> {
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Password for ${pending.user}") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(enabled = busy == null, onClick = {
                            val p = pending
                            askPassword = null
                            connect(p, password)
                        }) { Text("Connect") }
                    }

                    current == null && profiles.isEmpty() -> Text(
                        "No servers saved yet. Add one under Tools, File shares (SMB), then come back.",
                        style = MaterialTheme.typography.bodyMedium,
                    )

                    current == null -> {
                        Text("Choose a server", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                        LazyColumn(Modifier.height(240.dp)) {
                            items(profiles, key = { it.id }) { p ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = busy == null) {
                                            val saved = p.savedPassword?.let { Secrets.decrypt(it) }
                                            if (p.user.isBlank()) connect(p, "") else if (saved != null) connect(p, saved) else {
                                                password = ""
                                                askPassword = p
                                            }
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconCircle(R.drawable.ic_storage, size = 36.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(p.title, style = MaterialTheme.typography.titleSmall)
                                        Text(p.summary, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }

                    else -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                (listOf(current.profile.title) + path.drop(1).map { it.name.trimEnd('/') }).joinToString(" / "),
                                style = MaterialTheme.typography.labelLarge,
                                color = scheme.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (path.size > 1) {
                                TextButton(enabled = busy == null, onClick = { show(path[path.size - 2], path.dropLast(1)) }) { Text("Up") }
                            }
                        }
                        val list = folders.orEmpty()
                        if (list.isEmpty()) {
                            Text(
                                if (atServer) "No shares visible for this account." else "No folders inside. You can send the file here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                        LazyColumn(Modifier.height(220.dp)) {
                            items(list, key = { it.name }) { e ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = busy == null, onClickLabel = "Open folder") { show(e.file, path + e.file) }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconCircle(if (e.isShare) R.drawable.ic_storage else R.drawable.ic_folder, size = 32.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text(e.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
                if (busy != null) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(busy!!, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = scheme.error, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            if (sentTo != null) {
                TextButton(onClick = onClose) { Text("Done") }
            } else if (current != null) {
                TextButton(
                    enabled = busy == null && !atServer,
                    onClick = {
                        val folder = path.last()
                        val where = (listOf(current.profile.title) + path.drop(1).map { it.name.trimEnd('/') }).joinToString(" / ")
                        busy = "Sending…"
                        error = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    file.inputStream().use { input ->
                                        current.write(folder, fileName).use { input.copyTo(it, 64 * 1024) }
                                    }
                                }
                                sentTo = where
                            } catch (e: Throwable) {
                                error = SmbSession.explain(e)
                            }
                            busy = null
                        }
                    },
                ) { Text("Send here") }
            }
        },
        dismissButton = {
            if (sentTo == null) TextButton(enabled = busy == null, onClick = onClose) { Text("Cancel") }
        },
    )
}
