package com.aprax.teledrive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aprax.teledrive.data.local.DriveFileEntity

/**
 * Full-screen-ish preview for an indexed file.
 *
 * The bytes live in a private Telegram channel, so nothing can be rendered until a
 * copy exists on the device. Rather than showing a fake image or a spinner that
 * never ends, the dialog says so plainly and offers the two actions that actually
 * work: download (which opens the Transfers tab) and, once a copy exists, handing
 * the file to a viewer installed on the device.
 */
@Composable
fun PreviewDialog(
    file: DriveFileEntity,
    localCopy: java.io.File?,
    onDownload: () -> Unit,
    onOpenExternally: () -> Unit,
    onDismiss: () -> Unit
) {
    val kind = fileKindOf(file.name, file.mimeType)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    file.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close preview")
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .background(kind.tint.copy(alpha = 0.10f), RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        kind.glyph,
                        contentDescription = kind.label,
                        tint = kind.tint,
                        modifier = Modifier.size(56.dp)
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "${kind.label} · ${formatBytes(file.sizeBytes)}" +
                        if (file.chunkCount > 1) " · ${file.chunkCount} parts" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    when {
                        localCopy != null && localCopy.exists() ->
                            "A copy is on this device. Open it with a viewer app, or download it again."
                        kind == FileKind.Image || kind == FileKind.Video ->
                            "This ${kind.label.lowercase()} is stored in your private Telegram " +
                                "channel, so it has to be downloaded before it can be shown. " +
                                "Tap Download and watch the Transfers tab."
                        else ->
                            "Download the file to open it in an app that handles " +
                                "${kind.label.lowercase()} files."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Start
                )
            }
        },
        confirmButton = {
            if (localCopy != null && localCopy.exists()) {
                Button(onClick = onOpenExternally) {
                    Icon(Icons.Default.OpenInNew, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open")
                }
            } else {
                Button(onClick = onDownload) {
                    Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Download")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

/** Inline reminder that a preview needs a local copy first. */
@Composable
fun PreviewHint(text: String) {
    Text(
        text,
        modifier = Modifier.padding(vertical = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
