package com.aprax.teledrive.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aprax.teledrive.data.local.DriveFileEntity
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Helper text for anything that can appear in a Drive list: a file or a folder.
 *
 * Folders report what they are rather than a size, because a folder's size is the
 * sum of rows that may not be loaded yet — printing "0 B" would be a lie.
 */
fun itemSubtitle(item: DriveFileEntity, childCount: Int? = null): String = buildString {
    if (item.isFolder) {
        append(if (childCount != null) "$childCount item" + (if (childCount == 1) "" else "s") else "Folder")
    } else {
        append(formatBytes(item.sizeBytes))
        if (item.isEncrypted) append(" · encrypted")
        if (item.chunkCount > 1) append(" · ${item.chunkCount} parts")
    }
    append(" · ")
    append(formatRelative(item.updatedAt))
}

/** The visual kind of a row: folders get the folder glyph, not their MIME's. */
fun kindOf(item: DriveFileEntity): FileKind =
    if (item.isFolder) FileKind.Folder else fileKindOf(item.name, item.mimeType)

/** Formats a byte count as a fraction of [total], for the storage breakdown bar. */
fun fractionOf(part: Long, total: Long): Float {
    if (total <= 0L || part <= 0L) return 0f
    return (part.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
}

/** "Sep 12" style day label, or "Today" / "Yesterday" for the two nearest days. */
fun dayLabel(timestamp: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = timestamp }
    val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
    val dayDiff = run {
        val a = now.clone() as Calendar
        val b = then.clone() as Calendar
        a.set(Calendar.HOUR_OF_DAY, 0); a.set(Calendar.MINUTE, 0)
        a.set(Calendar.SECOND, 0); a.set(Calendar.MILLISECOND, 0)
        b.set(Calendar.HOUR_OF_DAY, 0); b.set(Calendar.MINUTE, 0)
        b.set(Calendar.SECOND, 0); b.set(Calendar.MILLISECOND, 0)
        TimeUnit.MILLISECONDS.toDays(a.timeInMillis - b.timeInMillis).toInt()
    }
    return when {
        dayDiff == 0 -> "Today"
        dayDiff == 1 -> "Yesterday"
        dayDiff in 2..6 -> "${dayDiff} days ago"
        sameYear -> java.text.SimpleDateFormat("d MMM", Locale.getDefault()).format(then.time)
        else -> java.text.SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(then.time)
    }
}

/** Groups items by calendar day, newest first, keeping the within-day order. */
fun groupByDay(items: List<DriveFileEntity>): List<Pair<String, List<DriveFileEntity>>> {
    val ordered = ArrayList<Pair<String, List<DriveFileEntity>>>()
    items.forEach { item ->
        val label = dayLabel(item.updatedAt)
        val last = ordered.lastOrNull()
        if (last != null && last.first == label) {
            @Suppress("UNCHECKED_CAST")
            ordered[ordered.size - 1] = label to (last.second + item)
        } else {
            ordered.add(label to listOf(item))
        }
    }
    return ordered
}

/** Sort orders offered on the Files, Gallery and Search screens. */
enum class SortOrder(val label: String) {
    NameAsc("Name (A–Z)"),
    NameDesc("Name (Z–A)"),
    NewestFirst("Newest first"),
    OldestFirst("Oldest first"),
    LargestFirst("Largest first");

    fun apply(items: List<DriveFileEntity>): List<DriveFileEntity> = when (this) {
        // Folders always lead: they are containers, not results, and mixing them
        // into a size sort would bury the way into a folder.
        NameAsc -> items.sortedWith(compareByDescending<DriveFileEntity> { it.isFolder }.thenBy { it.name.lowercase() })
        NameDesc -> items.sortedWith(compareByDescending<DriveFileEntity> { it.isFolder }.thenByDescending { it.name.lowercase() })
        NewestFirst -> items.sortedWith(compareByDescending<DriveFileEntity> { it.isFolder }.thenByDescending { it.updatedAt })
        OldestFirst -> items.sortedWith(compareByDescending<DriveFileEntity> { it.isFolder }.thenBy { it.updatedAt })
        LargestFirst -> items.sortedWith(compareByDescending<DriveFileEntity> { it.isFolder }.thenByDescending { it.sizeBytes })
    }
}

/** The content families a user can filter by, shared by Files, Gallery and Search. */
enum class ContentFilter(val label: String) {
    All("All"),
    Folders("Folders"),
    Images("Images"),
    Videos("Videos"),
    Audio("Audio"),
    Documents("Documents");

    fun matches(item: DriveFileEntity): Boolean {
        val kind = kindOf(item)
        return when (this) {
            All -> true
            Folders -> item.isFolder
            Images -> kind == FileKind.Image
            Videos -> kind == FileKind.Video
            Audio -> kind == FileKind.Audio
            Documents -> !item.isFolder &&
                (kind == FileKind.Pdf || kind == FileKind.Document ||
                    kind == FileKind.Spreadsheet || kind == FileKind.Presentation ||
                    kind == FileKind.Text || kind == FileKind.Code)
        }
    }
}

/**
 * One row in a Drive list: avatar, name, real metadata, a favourite star and the
 * overflow menu. Folders tap to open, files tap to preview.
 */
@Composable
fun ItemRow(
    item: DriveFileEntity,
    selectionMode: Boolean,
    selected: Boolean,
    childCount: Int?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    menuContent: @Composable (dismiss: () -> Unit) -> Unit,
    trailingExtra: (@Composable () -> Unit)? = null
) {
    var menu by remember { mutableStateOf(false) }
    DriveListRow(
        kind = kindOf(item),
        title = item.name,
        subtitle = itemSubtitle(item, childCount),
        selected = selected,
        leading = if (selectionMode) {
            { SelectionMark(selected) }
        } else {
            null
        },
        onClick = onClick,
        onLongClick = onLongClick,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                trailingExtra?.invoke()
                IconButton(onClick = onToggleFavorite, modifier = Modifier.size(40.dp)) {
                    Icon(
                        if (item.isFavorite) Icons.Default.Star else Icons.Outlined.StarBorder,
                        contentDescription = if (item.isFavorite) "Remove from favourites" else "Add to favourites",
                        tint = if (item.isFavorite) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = { menu = true }) {
                    Icon(
                        androidx.compose.material.icons.Icons.Default.MoreVert,
                        contentDescription = "More actions"
                    )
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = menu,
                    onDismissRequest = { menu = false }
                ) {
                    menuContent { menu = false }
                }
            }
        }
    )
}

/** Confirm-before-destroy dialog shared by the delete and empty-trash actions. */
@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    destructive: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    confirmLabel,
                    color = if (destructive) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** New-folder dialog. Rejects a blank name but leaves uniqueness to the caller. */
@Composable
fun NewFolderDialog(onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New folder") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Folder name") },
                singleLine = true
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(name.trim()) },
                enabled = name.isNotBlank()
            ) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Rename dialog, prefilled with the current name. */
@Composable
fun RenameDialog(current: String, onRename: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember(current) { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("New name") },
                singleLine = true
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onRename(name.trim()) },
                enabled = name.isNotBlank() && name.trim() != current
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Multi-select action bar used by Files, Gallery and Search. */
@Composable
fun SelectionBar(
    count: Int,
    allSelected: Boolean,
    onSelectAll: () -> Unit,
    onDownload: () -> Unit,
    onFavorite: () -> Unit,
    onTrash: () -> Unit
) {
    AppCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$count selected",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp)
            )
            TextButton(onClick = onSelectAll) { Text(if (allSelected) "None" else "All") }
            IconButton(onClick = onFavorite) {
                Icon(Icons.Default.Star, contentDescription = "Add selected to favourites")
            }
            IconButton(onClick = onDownload) {
                Icon(Icons.Default.Download, contentDescription = "Download selected")
            }
            IconButton(onClick = onTrash) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "Move selected to trash",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
fun SortMenuButton(current: SortOrder, onSelect: (SortOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Default.Sort, contentDescription = "Sort order")
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SortOrder.entries.forEach { order ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(order.label) },
                    trailingIcon = {
                        if (order == current) {
                            Icon(Icons.Default.Check, contentDescription = "Selected", modifier = Modifier.size(18.dp))
                        }
                    },
                    onClick = { open = false; onSelect(order) }
                )
            }
        }
    }
}

/** A labelled checkbox row, used by the move-to-folder sheet. */
@Composable
fun CheckRow(label: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
