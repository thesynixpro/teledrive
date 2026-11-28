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
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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

    AppCard(Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (isUpload) Icons.Default.Upload else Icons.Default.Download,
                null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(transfer.fileName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stateLabel(transfer),
                    style = MaterialTheme.typography.bodySmall,
                    color = when (transfer.state) {
                        TransferState.FAILED -> MaterialTheme.colorScheme.error
                        TransferState.COMPLETED -> MaterialTheme.extended.success
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            if (running) {
                TextButton(onClick = { onCancel(transfer) }) { Text("Cancel") }
            } else if (transfer.state == TransferState.FAILED && isUpload) {
                TextButton(onClick = { onRetry(transfer) }) { Text("Retry") }
            }
        }
        if (running && transfer.totalBytes > 0) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "${formatBytes(transfer.bytesTransferred)} / ${formatBytes(transfer.totalBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        transfer.errorMessage?.takeIf { transfer.state == TransferState.FAILED }?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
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
fun RecentRoute(recent: List<DriveFileEntity>, onOpen: () -> Unit) {
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            ScreenHeader("Recent", "Files you touched most recently")
            Spacer(Modifier.height(16.dp))
        }
        if (recent.isEmpty()) {
            item { EmptyState("Nothing here yet", "Your recent files will appear here.", Icons.Default.History) }
        } else {
            items(recent) { file ->
                AppCard(Modifier.padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Description, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(file.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${formatBytes(file.sizeBytes)} · ${formatRelative(file.updatedAt)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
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
    onClearCredentials: () -> Unit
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
