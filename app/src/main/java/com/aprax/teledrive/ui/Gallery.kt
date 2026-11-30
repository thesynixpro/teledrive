package com.aprax.teledrive.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aprax.teledrive.data.local.DriveFileEntity

/**
 * The Gallery: photos and videos as a date-grouped grid.
 *
 * Tiles render Telegram's own thumbnail when one has been fetched, and fall back
 * to the file-type glyph when it has not. Nothing is invented: a tile with no
 * thumbnail shows an icon rather than a placeholder photo.
 */
@Composable
fun GalleryRoute(
    files: List<DriveFileEntity>,
    thumbnails: Map<String, ByteArray>,
    onEnsureThumbnail: (DriveFileEntity) -> Unit,
    onOpen: (DriveFileEntity) -> Unit,
    onDownloadMany: (List<DriveFileEntity>) -> Unit,
    onTrashMany: (List<DriveFileEntity>) -> Unit,
    onFavoriteMany: (List<DriveFileEntity>) -> Unit,
    ready: Boolean
) {
    var filter by remember { mutableStateOf(ContentFilter.Images) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val source = remember(files) {
        files.filter { !it.isFolder && (fileKindOf(it.name, it.mimeType).let { kind ->
            kind == FileKind.Image || kind == FileKind.Video
        }) }
    }
    val visible = remember(source, filter) {
        source.filter { filter.matches(it) }.sortedByDescending { it.updatedAt }
    }
    val selected = remember(visible, selectedIds) { visible.filter { it.id in selectedIds } }
    val selectionMode = selected.isNotEmpty()

    Column(Modifier.fillMaxWidth()) {
        ScreenHeader(
            "Gallery",
            if (source.isEmpty()) "Photos and videos in your drive"
            else "${source.size} photo(s) and video(s)"
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Only the two families a gallery can meaningfully show.
            listOf(ContentFilter.Images, ContentFilter.Videos).forEach { option ->
                DriveFilterChip(
                    label = option.label,
                    selected = filter == option,
                    onClick = { filter = option }
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (selectionMode) {
            SelectionBar(
                count = selected.size,
                allSelected = selected.size == visible.size,
                onSelectAll = {
                    selectedIds = if (selected.size == visible.size) emptySet()
                    else visible.map { it.id }.toSet()
                },
                onDownload = {
                    val files = selected
                    selectedIds = emptySet()
                    if (files.isNotEmpty()) onDownloadMany(files)
                },
                onFavorite = {
                    val picked = selected
                    selectedIds = emptySet()
                    if (picked.isNotEmpty()) onFavoriteMany(picked)
                },
                onTrash = {
                    val doomed = selected
                    selectedIds = emptySet()
                    if (doomed.isNotEmpty()) onTrashMany(doomed)
                }
            )
            Spacer(Modifier.height(8.dp))
        }
        when {
            !ready -> EmptyState("Not connected", "Sign in on Home to see your photos.", Icons.Default.Image)
            source.isEmpty() -> EmptyState(
                "No photos or videos",
                "Upload an image or a video and it will appear here.",
                Icons.Default.Image
            )
            visible.isEmpty() -> EmptyState(
                "Nothing here",
                "There are no ${filter.label.lowercase()} in this drive yet.",
                Icons.Default.Image
            )
            else -> {
                // groupByDay keeps the newest-first order and only starts a new
                // section when the calendar day actually changes.
                val sections = groupByDay(visible)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    // weight, not fillMaxSize: the header and chips above must keep
                    // their height instead of being pushed off-screen by the grid.
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    sections.forEach { (label, itemsOfDay) ->
                        item(span = { GridItemSpan(maxLineSpan) }, key = "h-$label") {
                            Text(
                                label,
                                modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        items(itemsOfDay, key = { it.id }) { file ->
                            GalleryTile(
                                file = file,
                                bytes = thumbnails[file.id],
                                selected = file.id in selectedIds,
                                selectionMode = selectionMode,
                                onClick = {
                                    if (selectionMode) {
                                        selectedIds = if (file.id in selectedIds) {
                                            selectedIds - file.id
                                        } else {
                                            selectedIds + file.id
                                        }
                                    } else {
                                        onOpen(file)
                                    }
                                },
                                onLongClick = {
                                    selectedIds = if (file.id in selectedIds) {
                                        selectedIds - file.id
                                    } else {
                                        selectedIds + file.id
                                    }
                                }
                            )
                            // Ask for the thumbnail once the tile is actually composed,
                            // so scrolling a large library does not fetch everything.
                            LaunchedEffect(file.id) {
                                if (thumbnails[file.id] == null) onEnsureThumbnail(file)
                            }
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Spacer(Modifier.height(96.dp))
                    }
                }
            }
        }
    }
}

/**
 * One square tile. A decoded thumbnail fills it; otherwise the file-type glyph is
 * shown on the tinted background, which is honest about the missing preview.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GalleryTile(
    file: DriveFileEntity,
    bytes: ByteArray?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val kind = kindOf(file)
    // Decoding is remembered per byte array so a recomposition does not re-decode.
    val bitmap = remember(bytes) {
        bytes?.let { data ->
            runCatching {
                BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(
        Modifier
            .aspectRatio(1f)
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                RoundedCornerShape(12.dp)
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = file.name,
                modifier = Modifier.fillMaxSize().padding(if (selected) 4.dp else 0.dp),
                contentScale = ContentScale.Crop
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FileAvatar(kind, size = 40.dp)
                Spacer(Modifier.height(6.dp))
                Text(
                    file.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
        if (kind == FileKind.Video) {
            // Videos are not decoded here (no video pipeline), so the tile says what
            // it is instead of pretending to show a frame.
            Box(
                Modifier
                    .size(28.dp)
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f), RoundedCornerShape(50)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = "Video",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (selectionMode) {
            Box(Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.TopStart) {
                SelectionMark(selected)
            }
        }
    }
}

/**
 * A horizontally scrolling strip of recent photos for the dashboard.
 *
 * Kept as its own composable so Home can show real thumbnails without owning the
 * grid logic. Tiles reuse [GalleryTile]'s honest fallback.
 */
@Composable
fun RecentPhotosStrip(
    files: List<DriveFileEntity>,
    thumbnails: Map<String, ByteArray>,
    onEnsureThumbnail: (DriveFileEntity) -> Unit,
    onOpen: (DriveFileEntity) -> Unit,
    onSeeAll: () -> Unit
) {
    val photos = remember(files) {
        files.filter { fileKindOf(it.name, it.mimeType) == FileKind.Image }
            .sortedByDescending { it.updatedAt }
            .take(12)
    }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Photos", Modifier.weight(1f))
            TextButton(onClick = onSeeAll) { Text("See all") }
        }
        if (photos.isEmpty()) {
            Text(
                "No photos yet. Images you upload show up here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp)
            )
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(photos, key = { it.id }) { file ->
                    Box(Modifier.size(96.dp)) {
                        GalleryTile(
                            file = file,
                            bytes = thumbnails[file.id],
                            selected = false,
                            selectionMode = false,
                            onClick = { onOpen(file) },
                            onLongClick = { onOpen(file) }
                        )
                    }
                    LaunchedEffect(file.id) {
                        if (thumbnails[file.id] == null) onEnsureThumbnail(file)
                    }
                }
            }
        }
    }
}
