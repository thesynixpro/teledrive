package com.aprax.teledrive.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.aprax.teledrive.data.telegram.TelegramSession
import com.aprax.teledrive.security.TelegramCredentials
import com.aprax.teledrive.ui.theme.extended
import com.aprax.teledrive.update.UpdateState

@Composable
fun TransfersRoute(
    transfers: List<TransferEntity>,
    onCancel: (TransferEntity) -> Unit,
    onRetry: (TransferEntity) -> Unit,
    onClear: () -> Unit
) {
    val active = transfers.filter { it.state == TransferState.RUNNING || it.state == TransferState.QUEUED }
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            ScreenHeader("Transfers", "${active.size} active · ${transfers.size} total")
            Spacer(Modifier.height(16.dp))
        }
        if (transfers.isEmpty()) {
            item { EmptyState("No transfers", "Uploads and downloads will appear here.", Icons.Default.SwapVert) }
        } else {
            items(transfers) { transfer -> TransferRow(transfer, onCancel, onRetry) }
            item {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) { Text("Clear finished") }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun TransferRow(
    transfer: TransferEntity,
    onCancel: (TransferEntity) -> Unit,
    onRetry: (TransferEntity) -> Unit
) {
    val isUpload = transfer.direction == TransferDirection.UPLOAD
    val running = transfer.state == TransferState.RUNNING || transfer.state == TransferState.QUEUED
    val fraction = if (transfer.totalBytes > 0)
        (transfer.bytesTransferred.toFloat() / transfer.totalBytes).coerceIn(0f, 1f) else 0f

    Column(Modifier.padding(vertical = 4.dp)) {
        DriveListRow(
            kind = fileKindOf(transfer.fileName, ""),
            title = transfer.fileName,
            subtitle = stateLabel(transfer),
            trailing = {
                when {
                    running -> TextButton(onClick = { onCancel(transfer) }) { Text("Cancel") }
                    transfer.state == TransferState.FAILED -> TextButton(onClick = { onRetry(transfer) }) { Text("Retry") }
                    transfer.state == TransferState.COMPLETED -> Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = "Completed",
                        tint = MaterialTheme.extended.success,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        )
        if (running && transfer.totalBytes > 0) {
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().padding(start = 56.dp),
                color = if (isUpload) MaterialTheme.colorScheme.primary else MaterialTheme.extended.success
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "${formatBytes(transfer.bytesTransferred)} / ${formatBytes(transfer.totalBytes)}" +
                    "  ·  ${(fraction * 100).toInt()}%",
                modifier = Modifier.padding(start = 56.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        transfer.errorMessage?.takeIf { transfer.state == TransferState.FAILED }?.let {
            Spacer(Modifier.height(4.dp))
            Text(
                it,
                modifier = Modifier.padding(start = 56.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

private fun stateLabel(transfer: TransferEntity): String = when (transfer.state) {
    TransferState.QUEUED -> "Queued"
    TransferState.RUNNING -> if (transfer.direction == TransferDirection.UPLOAD) "Uploading…" else "Downloading…"
    TransferState.COMPLETED -> "Completed ${formatRelative(transfer.updatedAt)}"
    TransferState.FAILED -> "Failed"
    TransferState.CANCELLED -> "Cancelled"
    else -> transfer.state
}

@Composable
fun RecentRoute(
    recent: List<DriveFileEntity>,
    onFileOpen: (DriveFileEntity) -> Unit,
    onOpen: () -> Unit
) {
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            ScreenHeader("Recent", "Files you touched most recently")
            Spacer(Modifier.height(16.dp))
        }
        if (recent.isEmpty()) {
            item { EmptyState("Nothing here yet", "Your recent files will appear here.", Icons.Default.History) }
        } else {
            items(recent, key = { it.id }) { file ->
                DriveListRow(
                    kind = fileKindOf(file.name, file.mimeType),
                    title = file.name,
                    subtitle = "${formatBytes(file.sizeBytes)} · ${formatRelative(file.updatedAt)}",
                    onClick = { onFileOpen(file) }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    color = MaterialTheme.extended.divider
                )
            }
            item {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onOpen, modifier = Modifier.fillMaxWidth()) { Text("Open Files") }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
fun SettingsRoute(
    auth: AuthState,
    storage: StorageState,
    connection: ConnectionState,
    profileName: String?,
    profilePhone: String?,
    totalSize: Long,
    fileCount: Int,
    encryptUploads: Boolean,
    onEncryptChange: (Boolean) -> Unit,
    busy: Boolean,
    onLogOut: () -> Unit,
    credentialsAvailable: Boolean,
    credentialSource: TelegramCredentials.Resolved.Source,
    apiIdInUse: Int,
    maskedApiHash: String,
    credentialsError: String?,
    onSaveCredentials: (String, String) -> Unit,
    onClearCredentials: () -> Unit,
    appVersionName: String,
    appVersionCode: Int,
    updateState: UpdateState,
    onCheckUpdate: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onInstallUpdate: (java.io.File) -> Unit,
    onCancelUpdate: () -> Unit,
    onOpenInstallSettings: () -> Unit,
    canInstallUpdates: Boolean,
    downloadFolder: String?,
    onPickDownloadFolder: () -> Unit,
    onClearDownloadFolder: () -> Unit
) {
    var confirmLogout by remember { mutableStateOf(false) }
    // Re-evaluated when credentials appear/disappear, so saving a pair swaps the
    // form out for the summary without a manual refresh.
    var editingCredentials by remember(credentialsAvailable) { mutableStateOf(!credentialsAvailable) }
    var confirmClearCredentials by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            ScreenHeader("Settings", "Account, storage and security")
            Spacer(Modifier.height(16.dp))
        }
        item {
            AppCard {
                SectionTitle("Account")
                Spacer(Modifier.height(6.dp))
                InfoRow("Status", if (auth is AuthState.Ready) "Connected" else "Not connected")
                InfoRow("Name", profileName ?: "—")
                InfoRow("Phone", profilePhone?.takeIf { it.isNotBlank() } ?: "—")
                InfoRow("Network", connection.label)
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            AppCard {
                SectionTitle("Downloads")
                Spacer(Modifier.height(6.dp))
                InfoRow("Save to", downloadFolder ?: "App storage")
                Text(
                    if (downloadFolder == null) {
                        "Finished files go to this app's private folder. Pick a folder to " +
                            "get copies somewhere easier to find."
                    } else {
                        "Finished files are copied here, inside your chosen folder."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onPickDownloadFolder) {
                        Text(if (downloadFolder == null) "Choose folder" else "Change folder")
                    }
                    if (downloadFolder != null) {
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = onClearDownloadFolder) { Text("Reset") }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            AppCard {
                SectionTitle("Storage")
                Spacer(Modifier.height(6.dp))
                InfoRow(
                    "Channel",
                    (storage as? StorageState.Ready)?.title ?: TelegramSession.STORAGE_TITLE
                )
                InfoRow("Files", fileCount.toString())
                InfoRow("Used", formatBytes(totalSize))
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            AppCard {
                SectionTitle("Security")
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Encrypt uploads", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "AES-256-GCM with a device-bound key. Files stay unreadable in Telegram.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = encryptUploads, onCheckedChange = onEncryptChange)
                }
                Spacer(Modifier.height(8.dp))
                InfoRow("Local session", "Encrypted by TDLib")
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            AppCard {
                SectionTitle("Telegram API credentials")
                Spacer(Modifier.height(6.dp))
                if (credentialsAvailable && !editingCredentials) {
                    InfoRow("API ID", if (apiIdInUse > 0) apiIdInUse.toString() else "—")
                    InfoRow("API hash", maskedApiHash)
                    InfoRow(
                        "Source",
                        if (credentialSource == TelegramCredentials.Resolved.Source.DEVICE) {
                            "Set on this device"
                        } else {
                            "Built into the app"
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Stored encrypted on this device with the Android Keystore. " +
                            "Never uploaded anywhere except to Telegram.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        CredentialsEditToggle(editing = false, onToggle = { editingCredentials = true })
                        Spacer(Modifier.width(4.dp))
                        if (credentialSource == TelegramCredentials.Resolved.Source.DEVICE) {
                            TextButton(onClick = { confirmClearCredentials = true }, enabled = !busy) {
                                Text("Remove", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                } else {
                    CredentialsForm(
                        busy = busy,
                        initialApiId = if (apiIdInUse > 0) apiIdInUse.toString() else "",
                        errorMessage = credentialsError,
                        onSave = { id, hash ->
                            onSaveCredentials(id, hash)
                            editingCredentials = false
                        }
                    )
                    if (credentialsAvailable) {
                        Spacer(Modifier.height(2.dp))
                        CredentialsEditToggle(editing = true, onToggle = { editingCredentials = false })
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            AppCard {
                SectionTitle("App update")
                Spacer(Modifier.height(6.dp))
                InfoRow("Installed version", "$appVersionName ($appVersionCode)")
                Spacer(Modifier.height(6.dp))
                when (updateState) {
                    is UpdateState.Checking -> Text(
                        "Checking for updates…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    is UpdateState.UpToDate -> Text(
                        "You are on the latest version.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    is UpdateState.Available -> {
                        Text(
                            "Version ${updateState.info.tagName} is available.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = onDownloadUpdate, modifier = Modifier.fillMaxWidth()) {
                            Text("Download ${updateState.info.tagName}")
                        }
                    }

                    is UpdateState.Downloading -> {
                        Text(
                            "Downloading the update… it keeps running in the background.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onCancelUpdate, modifier = Modifier.fillMaxWidth()) {
                            Text("Cancel download")
                        }
                    }

                    is UpdateState.ReadyToInstall -> {
                        Text(
                            "Downloaded. Installing replaces this app in place — your files, " +
                                "session and credentials are kept.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        if (!canInstallUpdates) {
                            // The install cannot succeed yet, so the permission step is
                            // shown *first* instead of letting the user tap Install and
                            // hit a silent failure at the system prompt.
                            Text(
                                "Android needs permission before TeleDrive can install the " +
                                    "update. Tap Allow, turn on \"Allow from this source\", " +
                                    "then come back and press Install update.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = onOpenInstallSettings,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Allow installs from this app") }
                            Spacer(Modifier.height(4.dp))
                        }
                        Button(
                            onClick = { onInstallUpdate(updateState.apk) },
                            enabled = canInstallUpdates,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Install update") }
                        if (canInstallUpdates) {
                            TextButton(
                                onClick = onOpenInstallSettings,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Install permission settings") }
                        }
                    }

                    is UpdateState.Failed -> {
                        Text(
                            updateState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onCancelUpdate, modifier = Modifier.fillMaxWidth()) {
                            Text("Start over")
                        }
                    }

                    else -> Text(
                        "Android installs a new build over this one, so nothing has to be " +
                            "uninstalled. Your session and files stay in place.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (updateState !is UpdateState.Downloading) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onCheckUpdate, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            when (updateState) {
                                is UpdateState.Checking -> "Checking…"
                                else -> "Check for updates"
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            AppCard {
                SectionTitle("Session")
                Spacer(Modifier.height(6.dp))
                Text(
                    "Logging out deletes this device's Telegram session. Your files remain in the storage channel.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { confirmLogout = true },
                    enabled = auth is AuthState.Ready && !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Log out") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Log out of Telegram?") },
            text = { Text("The app will forget this device's session. Uploaded files are not deleted.") },
            confirmButton = {
                TextButton(onClick = { confirmLogout = false; onLogOut() }) { Text("Log out") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmClearCredentials) {
        AlertDialog(
            onDismissRequest = { confirmClearCredentials = false },
            title = { Text("Remove the saved API credentials?") },
            text = {
                Text(
                    "They will be deleted from this device. If the app was built with its own " +
                        "credentials those become active again; otherwise you will be asked to " +
                        "enter a pair before signing in."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearCredentials = false
                    onClearCredentials()
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCredentials = false }) { Text("Cancel") }
            }
        )
    }
}
