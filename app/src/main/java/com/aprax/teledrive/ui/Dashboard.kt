package com.aprax.teledrive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aprax.teledrive.data.local.DriveFileEntity
import com.aprax.teledrive.data.local.TransferState
import com.aprax.teledrive.data.telegram.AuthState
import com.aprax.teledrive.data.telegram.ConnectionState
import com.aprax.teledrive.data.telegram.StorageState
import com.aprax.teledrive.ui.theme.DriveColors
import com.aprax.teledrive.ui.theme.extended

/**
 * The Home dashboard: a real overview of the drive, not a second file list.
 *
 * Every number comes from the index and is recalculated as it changes, so the
 * screen never shows a stale or invented total.
 */
@Composable
fun DashboardRoute(
    auth: AuthState,
    storage: StorageState,
    connection: ConnectionState,
    recent: List<DriveFileEntity>,
    totalSize: Long,
    fileCount: Int,
    folderCount: Int,
    favoriteCount: Int,
    trashCount: Int,
    imageSize: Long,
    videoSize: Long,
    audioSize: Long,
    documentSize: Long,
    encryptUploads: Boolean,
    onEncryptChange: (Boolean) -> Unit,
    onPickFile: () -> Unit,
    onNewFolder: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenTrash: () -> Unit,
    onFileOpen: (DriveFileEntity) -> Unit
) {
    val ready = auth is AuthState.Ready && storage is StorageState.Ready

    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            ScreenHeader(
                "TeleDrive",
                if (ready) "Private storage on your own Telegram account"
                else "Sign in to turn Telegram into your cloud drive"
            )
            Spacer(Modifier.height(16.dp))
        }
        item {
            ConnectionCard(auth, connection, storage)
            Spacer(Modifier.height(14.dp))
        }
        if (!ready) {
            item {
                EmptyState(
                    "Nothing to show yet",
                    when (auth) {
                        is AuthState.Ready -> "Finish setting up your storage channel on the My Drive tab."
                        else -> "Open My Drive to sign in. This dashboard fills in once your account is connected."
                    },
                    Icons.Default.Folder
                )
                Spacer(Modifier.height(16.dp))
            }
            return@LazyColumn
        }

        // ------------------------------------------------------------ quick actions
        item {
            QuickActions(
                onUpload = onPickFile,
                onNewFolder = onNewFolder,
                onGallery = onOpenGallery
            )
            Spacer(Modifier.height(14.dp))
        }
        // ---------------------------------------------------------------- overview
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("Files", fileCount.toString(), Icons.Default.Description, Modifier.weight(1f))
                StatCard("Folders", folderCount.toString(), Icons.Default.Folder, Modifier.weight(1f))
                StatCard("Used", formatBytes(totalSize), Icons.Default.Upload, Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
        }
        item {
            StorageBreakdown(
                totalSize = totalSize,
                imageSize = imageSize,
                videoSize = videoSize,
                audioSize = audioSize,
                documentSize = documentSize
            )
            Spacer(Modifier.height(14.dp))
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                ShortcutCard(
                    title = "Favourites",
                    value = favoriteCount.toString(),
                    icon = Icons.Default.Star,
                    tint = DriveColors.Slides,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenFavorites
                )
                ShortcutCard(
                    title = "Trash",
                    value = trashCount.toString(),
                    icon = Icons.Default.Delete,
                    tint = DriveColors.Pdf,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenTrash
                )
            }
            Spacer(Modifier.height(14.dp))
        }
        item {
            AppCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Encrypt before upload", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "New files are AES-256-GCM encrypted on this device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = encryptUploads,
                        onCheckedChange = onEncryptChange
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        // ------------------------------------------------------------- recent files
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Recent", Modifier.weight(1f))
                androidx.compose.material3.TextButton(onClick = onOpenFiles) { Text("See all") }
            }
            Spacer(Modifier.height(4.dp))
        }
        if (recent.isEmpty()) {
            item { EmptyState("No files yet", "Upload your first file to fill this drive.", Icons.Default.CloudUpload) }
        } else {
            items(recent.take(6), key = { it.id }) { file ->
                DriveListRow(
                    kind = kindOf(file),
                    title = file.name,
                    subtitle = itemSubtitle(file),
                    onClick = { onFileOpen(file) }
                )
                androidx.compose.material3.HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    color = MaterialTheme.extended.divider
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun QuickActions(onUpload: () -> Unit, onNewFolder: () -> Unit, onGallery: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        QuickAction("Upload", Icons.Default.CloudUpload, MaterialTheme.colorScheme.primaryContainer, onUpload, Modifier.weight(1f))
        QuickAction("New folder", Icons.Default.CreateNewFolder, MaterialTheme.extended.successContainer, onNewFolder, Modifier.weight(1f))
        QuickAction("Gallery", Icons.Default.Image, MaterialTheme.colorScheme.secondaryContainer, onGallery, Modifier.weight(1f))
    }
}

@Composable
private fun QuickAction(
    label: String,
    icon: ImageVector,
    container: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .clickable(onClick = onClick)
            .background(container, RoundedCornerShape(18.dp))
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ShortcutCard(
    title: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    AppCard(modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).background(tint.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * A stacked bar of the four content families plus a legend.
 *
 * Segments are real sums from the index. When nothing is stored the bar is omitted
 * rather than drawn as an empty rectangle pretending to be data.
 */
@Composable
private fun StorageBreakdown(
    totalSize: Long,
    imageSize: Long,
    videoSize: Long,
    audioSize: Long,
    documentSize: Long
) {
    AppCard {
        SectionTitle("Storage")
        Spacer(Modifier.height(4.dp))
        Text(
            if (totalSize > 0) "${formatBytes(totalSize)} in your channel" else "Nothing stored yet",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (totalSize > 0) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(50))
            ) {
                Segment(fractionOf(imageSize, totalSize), DriveColors.Image)
                Segment(fractionOf(videoSize, totalSize), DriveColors.Video)
                Segment(fractionOf(audioSize, totalSize), DriveColors.Audio)
                Segment(fractionOf(documentSize, totalSize), DriveColors.Docs)
            }
            Spacer(Modifier.height(12.dp))
            Legend(Icons.Default.Image, "Images", imageSize, DriveColors.Image)
            Legend(Icons.Default.Movie, "Videos", videoSize, DriveColors.Video)
            Legend(Icons.Default.MusicNote, "Audio", audioSize, DriveColors.Audio)
            Legend(Icons.Default.Description, "Documents & other", documentSize, DriveColors.Docs)
        }
    }
}

@Composable
private fun Segment(fraction: Float, color: Color) {
    if (fraction <= 0f) return
    Box(
        Modifier
            .fillMaxWidth(fraction)
            .height(10.dp)
            .background(color)
    )
}

@Composable
private fun Legend(icon: ImageVector, label: String, bytes: Long, tint: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(tint, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(formatBytes(bytes), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}

/** The honest status card shared by Home and Settings-like surfaces. */
@Composable
fun ConnectionCard(
    auth: AuthState,
    connection: ConnectionState,
    storage: StorageState,
    profileName: String? = null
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
fun statusLine(auth: AuthState, connection: ConnectionState, storage: StorageState): String = when (auth) {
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
    is AuthState.Initializing -> "Starting..."
    is AuthState.LoggingOut -> "Signing out..."
    is AuthState.Closed -> "Session closed"
}

/** True while a transfer for [fileId] is moving, so a row can show a progress bar. */
fun activeTransferFor(transfers: List<com.aprax.teledrive.data.local.TransferEntity>, fileId: String) =
    transfers.firstOrNull {
        it.driveFileId == fileId &&
            (it.state == TransferState.RUNNING || it.state == TransferState.QUEUED)
    }

/** Thin progress bar drawn under a list row while its file is transferring. */
@Composable
fun RowProgressBar(transfer: com.aprax.teledrive.data.local.TransferEntity) {
    val fraction = if (transfer.totalBytes > 0) {
        (transfer.bytesTransferred.toFloat() / transfer.totalBytes).coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(Modifier.fillMaxWidth().padding(start = 56.dp, end = 8.dp, top = 2.dp)) {
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.extended.success
        )
        Spacer(Modifier.height(3.dp))
        Text(
            "${(fraction * 100).toInt()}% · ${formatBytes(transfer.bytesTransferred)} / ${formatBytes(transfer.totalBytes)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
