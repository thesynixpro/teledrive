package com.aprax.teledrive.ui

import android.graphics.Bitmap
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aprax.teledrive.data.local.DriveFileEntity
import com.aprax.teledrive.data.telegram.OnlinePreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Full-screen viewer for a photo or a video, the way a drive app shows media.
 *
 * The dialog is the wrong shape for media: a phone photo in a 240 dp box is a
 * thumbnail, not a preview. This covers the whole window, paints on black so the
 * picture is judged on its own, and zooms and pans under pinch.
 *
 * Everything shown is either the user's downloaded copy or Telegram's own preview,
 * and the bar says which one, so a low-resolution preview is never mistaken for the
 * original.
 */
@Composable
fun FullScreenViewer(
    file: DriveFileEntity,
    kind: FileKind,
    localCopy: File?,
    thumbnail: ByteArray?,
    loadingThumbnail: Boolean,
    onDownload: () -> Unit,
    onOpenExternally: () -> Unit,
    onDismiss: () -> Unit
) {
    val hasCopy = localCopy != null && localCopy.exists()

    // Back must leave the viewer, not the screen underneath it.
    BackHandler(enabled = true) { onDismiss() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            hasCopy && localCopy != null && kind == FileKind.Video ->
                VideoStage(localCopy)
            hasCopy && localCopy != null ->
                ZoomableImage(
                    file = localCopy,
                    contentDescription = file.name
                )
            thumbnail != null ->
                ZoomableImage(
                    bytes = thumbnail,
                    contentDescription = "Preview of ${file.name}"
                )
            loadingThumbnail -> CircularProgressIndicator(
                Modifier.align(Alignment.Center).size(36.dp),
                strokeWidth = 3.dp,
                color = Color.White
            )
            else -> Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    kind.glyph,
                    contentDescription = kind.label,
                    tint = Color.White.copy(alpha = 0.6f),
                    modifier = Modifier.size(72.dp)
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "Not downloaded yet",
                    color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        ViewerTopBar(
            title = file.name,
            subtitle = subtitleFor(kind, hasCopy, thumbnail != null),
            onDismiss = onDismiss,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        ViewerBottomBar(
            file = file,
            hasCopy = hasCopy,
            kind = kind,
            onDownload = onDownload,
            onOpenExternally = onOpenExternally,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

private fun subtitleFor(kind: FileKind, hasCopy: Boolean, hasThumbnail: Boolean): String {
    val label = kind.label
    val source = when {
        hasCopy -> "full quality"
        hasThumbnail -> "preview only"
        else -> "not downloaded"
    }
    return "$label · $source"
}

/** Name and close button, over a scrim so white text stays readable on any photo. */
@Composable
private fun ViewerTopBar(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.55f))
            .statusBarsPadding()
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.labelSmall
            )
        }
        IconButton(onClick = onDismiss) {
            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
        }
    }
}

/**
 * Actions row.
 *
 * Download is offered only while the file is not on the device; once it is, the
 * useful action is handing it to a gallery or video app, which is what "Open" does.
 */
@Composable
private fun ViewerBottomBar(
    file: DriveFileEntity,
    hasCopy: Boolean,
    kind: FileKind,
    onDownload: () -> Unit,
    onOpenExternally: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            formatBytes(file.sizeBytes),
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.weight(1f)
        )
        if (hasCopy) {
            TextButton(onClick = onOpenExternally) {
                Icon(
                    Icons.Default.OpenInNew,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (kind == FileKind.Video) "Open player" else "Open",
                    color = Color.White
                )
            }
        } else {
            Button(onClick = onDownload) {
                Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Download")
            }
        }
    }
}

/**
 * The picture, pinch-to-zoom and drag-to-pan.
 *
 * Two sources feed it: bytes from Telegram's preview and a real file on disk. Only
 * one of them is ever set, which keeps the decoding paths separate without a
 * nullable-union parameter in the public API.
 */
@Composable
private fun ZoomableImage(
    file: File? = null,
    bytes: ByteArray? = null,
    contentDescription: String
) {
    // A nullable bitmap cannot tell "still decoding" apart from "this file cannot be
    // decoded", so both states travel together in one value. Without that a corrupt
    // image would spin forever instead of saying it failed.
    val decoded by produceState<DecodedImage>(
        initialValue = DecodedImage.Loading,
        file?.absolutePath,
        bytes?.size
    ) {
        value = withContext(Dispatchers.IO) {
            val bitmap = when {
                file != null -> OnlinePreview.imageAt(file, maxPixels = 4096)
                bytes != null -> OnlinePreview.imageFromBytes(bytes)
                else -> null
            }
            if (bitmap == null) DecodedImage.Failed else DecodedImage.Ready(bitmap)
        }
    }

    when (val state = decoded) {
        is DecodedImage.Loading -> Centered { Spinner() }
        is DecodedImage.Failed -> Centered {
            Text(
                "This file could not be decoded",
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodyMedium
            )
        }
        is DecodedImage.Ready -> Zoomable(bitmap = state.bitmap, contentDescription = contentDescription)
    }
}

/** Centres [content] in the whole window, which a bare composable would not be. */
@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Spinner() {
    CircularProgressIndicator(
        Modifier.size(36.dp),
        strokeWidth = 3.dp,
        color = Color.White
    )
}

/** What the decoder produced, so "not yet" and "never" are never confused. */
private sealed interface DecodedImage {
    data object Loading : DecodedImage
    data object Failed : DecodedImage
    data class Ready(val bitmap: Bitmap) : DecodedImage
}

@Composable
private fun Zoomable(bitmap: Bitmap, contentDescription: String) {
    // The scale is clamped instead of free, so the picture cannot be lost off-screen
    // or shrunk into nothing by an accidental pinch.
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer(
                scaleX = scale,
                scaleY = scale,
                translationX = offset.x,
                translationY = offset.y
            )
            .pointerInput(bitmap) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            }
    )
}

/**
 * Plays the downloaded video in place.
 *
 * A [VideoView] with a [MediaController] is the smallest honest player: it is part
 * of the platform, it seeks, and it needs no extra dependency in the APK.
 */
@Composable
private fun VideoStage(file: File) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            VideoView(context).apply {
                val controller = MediaController(context)
                // The controller attaches to this view, so it must be set before
                // playback begins or the first tap shows nothing.
                setMediaController(controller)
                controller.setAnchorView(this)
                setVideoPath(file.absolutePath)
                setOnPreparedListener { player ->
                    player.isLooping = false
                    start()
                }
            }
        },
        onRelease = { view ->
            // Stop before the surface goes away, otherwise the decoder is left
            // running behind a screen the user has already left.
            runCatching {
                view.stopPlayback()
                view.setMediaController(null)
            }
        }
    )
}
