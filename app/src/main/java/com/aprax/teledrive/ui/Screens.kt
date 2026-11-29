package com.aprax.teledrive.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aprax.teledrive.data.local.DriveFileEntity
import com.aprax.teledrive.data.local.TransferDirection
import com.aprax.teledrive.data.local.TransferEntity
import com.aprax.teledrive.data.local.TransferState
import com.aprax.teledrive.data.telegram.AuthState
import com.aprax.teledrive.data.telegram.ConnectionState
import com.aprax.teledrive.data.telegram.StorageState
import com.aprax.teledrive.ui.theme.extended

@Composable
fun HomeRoute(
    auth: AuthState,
    storage: StorageState,
    connection: ConnectionState,
    files: List<DriveFileEntity>,
    transfers: List<TransferEntity>,
    totalSize: Long,
    fileCount: Int,
    profileName: String?,
    busy: Boolean,
    encryptUploads: Boolean,
    onEncryptChange: (Boolean) -> Unit,
    onPickFile: () -> Unit,
    onBrowseFiles: () -> Unit,
    onPhone: (String) -> Unit,
    onCode: (String) -> Unit,
    onPassword: (String) -> Unit,
    onRegister: (String, String) -> Unit,
    onRetry: () -> Unit,
    onSaveCredentials: (String, String) -> Unit,
    credentialsError: String?,
    onCreateChannel: () -> Unit,
    onUseChannel: (Long) -> Unit,
    onDownload: (DriveFileEntity) -> Unit,
    onDelete: (DriveFileEntity) -> Unit,
    onRename: (DriveFileEntity, String) -> Unit
) {
    val ready = auth is AuthState.Ready
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            ScreenHeader(
                title = "TeleDrive",
                subtitle = if (ready) "Private storage on your own Telegram account"
                else "Sign in to turn Telegram into your cloud drive"
            )
            Spacer(Modifier.height(16.dp))
        }
        item {
            ConnectionCard(auth, connection, profileName, storage)
            Spacer(Modifier.height(14.dp))
        }
        if (!ready) {
            item {
                AppCard { AuthPanel(auth, busy, onPhone, onCode, onPassword, onRegister, onRetry, onSaveCredentials, credentialsError) }
                Spacer(Modifier.height(14.dp))
            }
        } else {
            item {
                AppCard { StorageSetupPanel(storage, busy, onCreateChannel, onUseChannel) }
                Spacer(Modifier.height(14.dp))
            }
            if (storage is StorageState.Ready) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatCard("Files stored", fileCount.toString(), Icons.Default.Description, Modifier.weight(1f))
                        StatCard("Total size", formatBytes(totalSize), Icons.Default.FolderOpen, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                }
                item {
                    AppCard {
                        SectionTitle("Upload")
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Encrypt before upload", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Files are AES-256-GCM encrypted on the device.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = encryptUploads, onCheckedChange = onEncryptChange)
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onPickFile, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.CloudUpload, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Choose a file to upload")
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
                item {
                    SectionTitle("Recent files")
                    Spacer(Modifier.height(8.dp))
                }
                if (files.isEmpty()) {
                    item { EmptyState("No files yet", "Upload your first file to see it here.", Icons.Default.CloudUpload) }
                } else {
                    items(files.take(5)) { file ->
                        FileRow(file, onDownload = onDownload, onDelete = onDelete, onRename = onRename)
                    }
                }
                item {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onBrowseFiles, modifier = Modifier.fillMaxWidth()) { Text("Open Files") }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    auth: AuthState,
    connection: ConnectionState,
    profileName: String?,
    storage: StorageState
) {
    AppCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (auth is AuthState.Ready) (profileName ?: "Telegram account") else "Telegram",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    statusLine(auth, connection, storage),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(10.dp))
            StatusPill(
                text = if (auth is AuthState.Ready) "Connected" else "Not connected",
                positive = auth is AuthState.Ready
            )
        }
    }
}

/** One honest sentence describing what is really happening right now. */
private fun statusLine(auth: AuthState, connection: ConnectionState, storage: StorageState): String = when (auth) {
    is AuthState.Ready -> when (storage) {
        is StorageState.Ready -> "${connection.label} · storage channel active"
        is StorageState.NeedsDecision -> "${connection.label} · storage setup pending"
        else -> connection.label
    }
    is AuthState.WaitCode -> "Waiting for your login code"
    is AuthState.WaitPassword -> "Waiting for your two-step password"
    is AuthState.WaitRegistration -> "Completing Telegram sign-up"
    is AuthState.WaitPhoneNumber -> "Enter your phone number to continue"
    is AuthState.NotConfigured -> "Waiting for your Telegram API credentials"
    is AuthState.Error -> "Error — see details below"
    is AuthState.Initializing -> "Starting…"
    is AuthState.LoggingOut -> "Signing out…"
    is AuthState.Closed -> "Session closed"
}

@Composable
fun FilesRoute(
    auth: AuthState,
    files: List<DriveFileEntity>,
    busy: Boolean,
    onPickFile: () -> Unit,
    onDownload: (DriveFileEntity) -> Unit,
    onDelete: (DriveFileEntity) -> Unit,
    onRename: (DriveFileEntity, String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(FilesFilter.All) }

    // Filtering happens in the composition: the list is already in memory, and a
    // search that round-trips through the database would lag behind each keystroke.
    val visible = remember(files, query, selectedFilter) {
        files.filter { file ->
            val kind = fileKindOf(file.name, file.mimeType)
            val matchesQuery = query.isBlank() ||
                file.name.contains(query, ignoreCase = true)
            val matchesFilter = when (selectedFilter) {
                FilesFilter.All -> true
                FilesFilter.Files -> kind != FileKind.Image && kind != FileKind.Video
                FilesFilter.Images -> kind == FileKind.Image
                FilesFilter.Videos -> kind == FileKind.Video
            }
            matchesQuery && matchesFilter
        }
    }

    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            ScreenHeader("My Drive", "${files.size} file(s) in your Telegram storage")
            Spacer(Modifier.height(16.dp))
        }
        if (auth is AuthState.Ready && files.isNotEmpty()) {
            item {
                DriveSearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "Search in My Drive"
                )
                Spacer(Modifier.height(12.dp))
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilesFilter.entries.forEach { option ->
                        DriveFilterChip(
                            label = option.label,
                            selected = selectedFilter == option,
                            onClick = { selectedFilter = option }
                        )
                    }
                }
            }
        }
        if (auth !is AuthState.Ready) {
            item { EmptyState("Not connected", "Sign in on the Home tab to see your files.", Icons.Default.FolderOpen) }
        } else if (files.isEmpty()) {
            item {
                EmptyState("No files yet", "Tap the upload button to add your first file.", Icons.Default.FolderOpen)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onPickFile, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.CloudUpload, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Upload a file")
                }
            }
        } else if (visible.isEmpty()) {
            item { EmptyState("No matches", "Nothing here matches your search or filter.", Icons.Default.FolderOpen) }
        } else {
            items(visible) { file ->
                FileRow(file, onDownload = onDownload, onDelete = onDelete, onRename = onRename)
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

/** Quick filters for the file list, mirroring Google Drive's category chips. */
private enum class FilesFilter(val label: String) {
    All("All"),
    Files("Files"),
    Images("Images"),
    Videos("Videos")
}

@Composable
private fun FileRow(
    file: DriveFileEntity,
    onDownload: (DriveFileEntity) -> Unit,
    onDelete: (DriveFileEntity) -> Unit,
    onRename: (DriveFileEntity, String) -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf(file.name) }
    val kind = fileKindOf(file.name, file.mimeType)

    DriveListRow(
        kind = kind,
        title = file.name,
        subtitle = buildString {
            append(formatBytes(file.sizeBytes))
            append(" · ")
            append(formatRelative(file.updatedAt))
            if (file.isEncrypted) append(" · encrypted")
        },
        trailing = {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Default.MoreVert, "More actions")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Download") },
                        leadingIcon = { Icon(Icons.Default.Download, null) },
                        onClick = { menu = false; onDownload(file) }
                    )
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Default.Edit, null) },
                        onClick = { menu = false; renaming = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        leadingIcon = { Icon(Icons.Default.Delete, null) },
                        onClick = { menu = false; onDelete(file) }
                    )
                }
            }
        }
    )
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp),
        color = MaterialTheme.extended.divider
    )

    if (renaming) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename file") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("New name") },
                    singleLine = true
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { renaming = false; onRename(file, newName) },
                    enabled = newName.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { renaming = false }) { Text("Cancel") }
            }
        )
    }
}
