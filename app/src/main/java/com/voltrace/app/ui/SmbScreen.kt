package com.voltrace.app.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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

/** SMB/CIFS client: saved server profiles, then a file browser once connected. */
@Composable
fun SmbScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var profiles by remember { mutableStateOf(SmbProfiles.load(context)) }
    var editing by remember { mutableStateOf<SmbProfile?>(null) }
    var askPassword by remember { mutableStateOf<SmbProfile?>(null) }
    var session by remember { mutableStateOf<SmbSession?>(null) }
    var connecting by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // Leaving the tool always drops the connection.
    DisposableEffect(Unit) {
        onDispose {
            val open = session
            if (open != null) Thread { open.close() }.start()
        }
    }

    fun connect(profile: SmbProfile, password: String) {
        connecting = profile.id
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                var created: SmbSession? = null
                try {
                    created = SmbSession(profile, password)
                    created.list(created.root) // proves the address and the sign-in work
                    Result.success(created)
                } catch (e: Throwable) {
                    created?.close()
                    Result.failure(e)
                }
            }
            connecting = null
            result.onSuccess { session = it }.onFailure { error = SmbSession.explain(it) }
        }
    }

    val open = session
    if (open != null) {
        SmbBrowser(open, onDisconnect = {
            session = null
            Thread { open.close() }.start()
        })
        return
    }

    ToolPage("File shares (SMB)", onBack) {
        Text(
            "Connect to shared folders on Windows PCs, NAS boxes and Samba servers on your network.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (error != null) {
            Text(error!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }
        if (profiles.isEmpty()) {
            EmptyState(R.drawable.ic_storage, "No servers saved", "Add a server with its address and the account to sign in as.")
        } else {
            SectionLabel("Saved servers")
        }
        for (p in profiles) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = connecting == null, onClickLabel = "Connect") {
                        val saved = p.savedPassword?.let { Secrets.decrypt(it) }
                        if (p.user.isBlank()) connect(p, "") else if (saved != null) connect(p, saved) else askPassword = p
                    }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconCircle(R.drawable.ic_storage, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (connecting == p.id) "Connecting…" else p.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { editing = p }) { Icon(Icons.Filled.Edit, contentDescription = "Edit ${p.title}") }
            }
            HorizontalDivider()
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { editing = SmbProfile(name = "", host = "") },
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Add server") }
        Text(
            "Saved passwords are encrypted with a key kept in this phone's secure storage. The phone must be on the same network as the server.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
    }

    editing?.let { profile ->
        ProfileEditor(
            initial = profile,
            isNew = profiles.none { it.id == profile.id },
            onSave = {
                profiles = SmbProfiles.save(context, it)
                editing = null
            },
            onDelete = {
                profiles = SmbProfiles.delete(context, profile.id)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }

    askPassword?.let { profile ->
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { askPassword = null },
            title = { Text("Password for ${profile.user}") },
            text = {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askPassword = null
                    connect(profile, password)
                }) { Text("Connect") }
            },
            dismissButton = { TextButton(onClick = { askPassword = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProfileEditor(
    initial: SmbProfile, isNew: Boolean,
    onSave: (SmbProfile) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var host by remember { mutableStateOf(initial.host) }
    var share by remember { mutableStateOf(initial.share) }
    var user by remember { mutableStateOf(initial.user) }
    var domain by remember { mutableStateOf(initial.domain) }
    var password by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(initial.savedPassword != null) }
    var smb1 by remember { mutableStateOf(initial.allowSmb1) }
    var hostError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Add server" else "Edit server") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val field = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = field)
                OutlinedTextField(
                    host,
                    {
                        host = it
                        hostError = false
                    },
                    label = { Text("Server address") },
                    placeholder = { Text("192.168.1.10 or nas.local") },
                    singleLine = true,
                    isError = hostError,
                    supportingText = if (hostError) {
                        { Text("Enter a host name or IP address, without smb:// or slashes") }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = MaterialTheme.shapes.small,
                    modifier = field,
                )
                OutlinedTextField(share, { share = it }, label = { Text("Share (optional)") }, placeholder = { Text("Leave empty to list all shares") }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = field)
                OutlinedTextField(user, { user = it }, label = { Text("User name") }, placeholder = { Text("Leave empty for guest") }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = field)
                OutlinedTextField(domain, { domain = it }, label = { Text("Domain (optional)") }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = field)
                OutlinedTextField(
                    password, { password = it },
                    label = { Text(if (initial.savedPassword != null) "New password (blank keeps the saved one)" else "Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = MaterialTheme.shapes.small,
                    modifier = field,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = remember, onCheckedChange = { remember = it })
                    Text("Remember the password on this phone", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = smb1, onCheckedChange = { smb1 = it })
                    Text("Allow old SMB1 servers (less secure)", style = MaterialTheme.typography.bodyMedium)
                }
                if (!isNew) {
                    TextButton(onClick = onDelete) { Text("Delete this server", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cleanHost = host.trim().removePrefix("smb://").trim('/')
                if (cleanHost.isEmpty() || cleanHost.any { !(it.isLetterOrDigit() || it == '.' || it == '-' || it == ':' || it == '_') }) {
                    hostError = true
                } else {
                    val stored = when {
                        !remember || user.isBlank() -> null
                        password.isNotEmpty() -> Secrets.encrypt(password)
                        else -> initial.savedPassword
                    }
                    onSave(
                        initial.copy(
                            name = name.trim(), host = cleanHost, share = share.trim().trim('/'),
                            user = user.trim(), domain = domain.trim(), savedPassword = stored, allowSmb1 = smb1,
                        )
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmbBrowser(session: SmbSession, onDisconnect: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    var path by remember { mutableStateOf(listOf(session.root)) }
    var entries by remember { mutableStateOf<List<SmbEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var pendingDownload by remember { mutableStateOf<SmbEntry?>(null) }
    var confirmDelete by remember { mutableStateOf<SmbEntry?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    val here = path.last()
    val atServer = path.size == 1 && session.profile.share.isBlank()

    fun reload() {
        val folder = path.last()
        entries = null
        error = null
        scope.launch {
            try {
                entries = withContext(Dispatchers.IO) { session.list(folder) }
            } catch (e: Throwable) {
                error = SmbSession.explain(e)
                entries = emptyList()
            }
        }
    }

    fun task(label: String, work: suspend () -> Unit) {
        busy = label
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { work() }
            } catch (e: Throwable) {
                error = SmbSession.explain(e)
            }
            busy = null
            reload()
        }
    }

    androidx.compose.runtime.LaunchedEffect(path) { reload() }

    BackHandler {
        if (path.size > 1) path = path.dropLast(1) else onDisconnect()
    }

    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
        val entry = pendingDownload
        pendingDownload = null
        if (uri != null && entry != null) {
            task("Downloading ${entry.name}…") {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    session.read(entry.file).use { it.copyTo(out, 64 * 1024) }
                }
            }
        }
    }
    val pickUpload = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }?.replace(Regex("[\\\\/:*?\"<>|]"), "_")?.trim()?.ifEmpty { null } ?: "upload"
            task("Uploading $name…") {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    session.write(here, name).use { input.copyTo(it, 64 * 1024) }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (path.size == 1) session.profile.title else here.name.trimEnd('/'),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { if (path.size > 1) path = path.dropLast(1) else onDisconnect() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (path.size > 1) "Up one folder" else "Disconnect")
                    }
                },
                actions = {
                    if (!atServer) {
                        IconButton(onClick = { newFolder = true }, enabled = busy == null) {
                            Icon(Icons.Filled.Add, contentDescription = "New folder")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            if (busy != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(busy!!, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            if (error != null) {
                Text(error!!, style = MaterialTheme.typography.bodyMedium, color = scheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            val list = entries
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
                if (!atServer) {
                    item(key = "\u0000upload") {
                        FilledTonalButton(
                            onClick = { pickUpload.launch(arrayOf("*/*")) },
                            enabled = busy == null,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.padding(vertical = 8.dp),
                        ) { Text("Upload a file here") }
                    }
                }
                if (list == null) {
                    item(key = "\u0000loading") { Text("Loading…", Modifier.padding(16.dp), color = scheme.onSurfaceVariant) }
                } else if (list.isEmpty() && error == null) {
                    item(key = "\u0000empty") {
                        EmptyState(R.drawable.ic_folder, if (atServer) "No shares visible" else "This folder is empty", if (atServer) "This account may not be allowed to list shares. Edit the profile and enter the share name." else "Upload a file or go back.")
                    }
                }
                items(list.orEmpty(), key = { it.name }) { e ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = busy == null, onClickLabel = if (e.isFolder) "Open" else "Download") {
                                if (e.isFolder) {
                                    path = path + e.file
                                } else {
                                    pendingDownload = e
                                    saveAs.launch(e.name)
                                }
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconCircle(
                            if (e.isShare) R.drawable.ic_storage else if (e.isFolder) R.drawable.ic_folder else R.drawable.ic_swap,
                            size = 38.dp,
                            container = if (e.isFolder) scheme.primaryContainer else scheme.surfaceVariant,
                            tint = if (e.isFolder) scheme.primary else scheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                when {
                                    e.isShare -> "Share"
                                    e.isFolder -> "Folder" + if (e.modifiedMs > 0) " · ${formatDateTime(e.modifiedMs)}" else ""
                                    else -> "${formatBytes(e.size)} · ${formatDateTime(e.modifiedMs)}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        if (!e.isShare) {
                            IconButton(onClick = { confirmDelete = e }, enabled = busy == null) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete ${e.name}")
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    confirmDelete?.let { e ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete ${e.name}?") },
            text = {
                Text(
                    if (e.isFolder) "This deletes the folder and everything inside it from the server. It cannot be undone."
                    else "This deletes the file from the server. It cannot be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    task("Deleting ${e.name}…") { session.delete(e.file) }
                }) { Text("Delete", color = scheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }

    if (newFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newFolder = false },
            title = { Text("New folder") },
            text = {
                OutlinedTextField(name, { name = it }, label = { Text("Folder name") }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && name.none { it in "\\/:*?\"<>|" },
                    onClick = {
                        newFolder = false
                        val folderName = name.trim()
                        task("Creating $folderName…") { session.makeFolder(here, folderName) }
                    },
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { newFolder = false }) { Text("Cancel") } },
        )
    }
}
