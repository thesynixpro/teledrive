package com.aprax.teledrive.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aprax.teledrive.data.local.DriveFileEntity
import com.aprax.teledrive.data.telegram.OnlinePreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Preview for an indexed file, with real image/video rendering when a copy exists.
 *
 * Everything the user sees is decoded from the downloaded file: images through
 * [BitmapFactory] and videos through a single frame from [MediaMetadataRetriever].
 * No image-loading library is pulled in and nothing is faked — before the bytes
 * exist locally the dialog says so and offers a download, instead of showing a
 * placeholder as if it were the picture.
 */
@Composable
fun PreviewDialog(
    file: DriveFileEntity,
    localCopy: File?,
    thumbnail: ByteArray?,
    loadingThumbnail: Boolean,
    onDownload: () -> Unit,
    onOpenExternally: () -> Unit,
    onDismiss: () -> Unit
) {
    val kind = fileKindOf(file.name, file.mimeType)
    val hasCopy = localCopy != null && localCopy.exists()
    val inline = kind == FileKind.Image || kind == FileKind.Video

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
                        .height(if (inline) 240.dp else 130.dp)
                        .background(kind.tint.copy(alpha = 0.10f), RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        hasCopy && inline -> MediaPreview(localCopy, kind)
                        // Telegram's own thumbnail paints instantly and needs no
                        // download, so it is preferred over an empty frame.
                        thumbnail != null -> OnlineThumbnail(thumbnail, kind)
                        loadingThumbnail && inline -> CircularProgressIndicator(
                            Modifier.size(28.dp),
                            strokeWidth = 3.dp,
                            color = kind.tint
                        )
                        else -> Icon(
                            kind.glyph,
                            contentDescription = kind.label,
                            tint = kind.tint,
                            modifier = Modifier.size(56.dp)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "${kind.label} · ${formatBytes(file.sizeBytes)}" +
                        if (file.chunkCount > 1) " · ${file.chunkCount} parts" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // Say where the picture came from, so a thumbnail is never mistaken
                // for the file itself: one is a few kilobytes on the server, the
                // other is the real download.
                val source = when {
                    hasCopy -> "On this device"
                    thumbnail != null -> "Online preview · not downloaded"
                    loadingThumbnail && inline -> "Loading preview from Telegram…"
                    else -> "Not downloaded"
                }
                Text(
                    source,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (thumbnail != null && !hasCopy) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    when {
                        hasCopy && kind == FileKind.Video ->
                            "Showing the first frame. Tap Play to watch it in your video player."
                        hasCopy && kind == FileKind.Image ->
                            "Showing a scaled-down copy of the downloaded image."
                        thumbnail != null ->
                            "Preview from Telegram, shown without downloading the file. " +
                                "Download to open it at full quality."
                        inline ->
                            "Telegram has no preview for this file, so it has to be " +
                                "downloaded before it can be shown."
                        else ->
                            "Download the file to open it in an app that handles " +
                                "${kind.label.lowercase()} files."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        },
        confirmButton = {
            when {
                hasCopy -> Button(onClick = onOpenExternally) {
                    Icon(
                        if (kind == FileKind.Video) Icons.Default.PlayArrow else Icons.Default.OpenInNew,
                        null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(if (kind == FileKind.Video) "Play" else "Open")
                }
                else -> Button(onClick = onDownload) {
                    Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Download")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

/**
 * Paints Telegram's thumbnail for a file that has not been downloaded.
 *
 * The bytes are decoded off the main thread through [OnlinePreview], and the
 * dialog states plainly that this is a preview, so nobody mistakes it for the
 * full-resolution original.
 */
@Composable
private fun OnlineThumbnail(bytes: ByteArray, kind: FileKind) {
    val bitmap by produceState<Bitmap?>(initialValue = null, bytes.size) {
        value = withContext(Dispatchers.IO) { OnlinePreview.imageFromBytes(bytes) }
    }
    val frame = bitmap
    if (frame == null) {
        Icon(
            kind.glyph,
            contentDescription = kind.label,
            tint = kind.tint,
            modifier = Modifier.size(56.dp)
        )
    } else {
        Image(
            bitmap = frame.asImageBitmap(),
            contentDescription = "Preview of ${kind.label.lowercase()}",
            modifier = Modifier.fillMaxWidth().height(240.dp),
            contentScale = ContentScale.Fit
        )
    }
}

/**
 * Decodes the downloaded file for display.
 *
 * Images are downsampled so a 40 MP photo does not allocate hundreds of megabytes;
 * videos contribute one frame at time 0, which is enough for a thumbnail.
 */
@Composable
private fun MediaPreview(file: File, kind: FileKind) {
    val bitmap by produceState<Bitmap?>(initialValue = null, file.absolutePath) {
        value = withContext(Dispatchers.IO) {
            if (kind == FileKind.Video) OnlinePreview.representativeVideoFrame(file)
            else OnlinePreview.imageAt(file)
        }
    }
    val frame = bitmap
    if (frame == null) {
        Icon(
            kind.glyph,
            contentDescription = kind.label,
            tint = kind.tint,
            modifier = Modifier.size(56.dp)
        )
    } else {
        Image(
            bitmap = frame.asImageBitmap(),
            contentDescription = file.name,
            modifier = Modifier.fillMaxWidth().height(if (kind == FileKind.Video) 200.dp else 240.dp),
            contentScale = ContentScale.Fit
        )
    }
}
