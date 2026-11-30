package com.aprax.teledrive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.aprax.teledrive.ui.theme.DriveColors
import com.aprax.teledrive.ui.theme.extended

/**
 * Destination picker for "Move to...".
 *
 * Destinations are offered from the folder list the caller already holds in the
 * index, arranged as a tree so the nesting is visible. The drive root is always
 * the first row. Folders that cannot legally receive [item] — the item itself and
 * anything inside it — are shown but not selectable, because hiding them would
 * make the list silently disagree with what exists.
 *
 * Nothing here guesses: the list is exactly the folder rows that exist, and an
 * empty list simply means "only the root is available".
 */
@Composable
fun MoveDialog(
    item: DriveFileEntity,
    folders: List<DriveFileEntity>,
    onMove: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    // Null means the drive root, so a nullable String is the whole destination.
    var destination by remember { mutableStateOf(item.parentFolderId) }

    val byId = remember(folders) { folders.associateBy { it.id } }
    val ordered = remember(folders) { treeOrder(folders) }
    val forbidden = remember(item, folders) { forbiddenDestinations(item, byId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move \u201C${item.name}\u201D") },
        text = {
            LazyColumn(Modifier.heightIn(max = 340.dp)) {
                item {
                    DestinationRow(
                        label = "My Drive",
                        depth = 0,
                        selected = destination == null,
                        enabled = item.parentFolderId != null,
                        onClick = { destination = null }
                    )
                }
                items(ordered, key = { it.id }) { folder ->
                    val blocked = folder.id in forbidden
                    DestinationRow(
                        label = folder.name,
                        depth = depthOf(folder, byId) + 1,
                        selected = destination == folder.id,
                        enabled = !blocked,
                        onClick = { destination = folder.id }
                    )
                }
                if (ordered.isEmpty()) {
                    item {
                        Text(
                            "There are no other folders yet. Create one on the My Drive tab first.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onMove(destination) },
                enabled = destination != item.parentFolderId &&
                    (destination == null || destination !in forbidden)
            ) { Text("Move") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** One selectable destination, indented by its depth in the tree. */
@Composable
private fun DestinationRow(
    label: String,
    depth: Int,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer else
                    MaterialTheme.colorScheme.surface
            )
            .padding(
                start = (10 + depth * 16).dp,
                end = 10.dp,
                top = 10.dp,
                bottom = 10.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Default.Folder,
            contentDescription = null,
            tint = if (enabled) DriveColors.Folder else MaterialTheme.extended.cardBorder
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (!enabled) {
            Spacer(Modifier.width(6.dp))
            Text(
                "can't move here",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Flattens the folder rows into depth-first tree order.
 *
 * A plain alphabetical list would scatter a folder's children away from it, which
 * makes picking a destination guesswork. Rows whose parent is missing from the
 * list are treated as roots so nothing can disappear from the picker.
 */
private fun treeOrder(folders: List<DriveFileEntity>): List<DriveFileEntity> {
    val byId = folders.associateBy { it.id }
    val children = HashMap<String?, MutableList<DriveFileEntity>>()
    folders.forEach { folder ->
        val parent = folder.parentFolderId?.takeIf { byId.containsKey(it) }
        children.getOrPut(parent) { ArrayList() }.add(folder)
    }
    children.values.forEach { list -> list.sortBy { it.name.lowercase() } }

    val out = ArrayList<DriveFileEntity>(folders.size)
    val seen = HashSet<String>()
    fun walk(parent: String?) {
        val list = children[parent] ?: return
        list.forEach { folder ->
            // A corrupt parent chain could form a cycle; visit each row once.
            if (seen.add(folder.id)) {
                out.add(folder)
                walk(folder.id)
            }
        }
    }
    walk(null)
    // Safety net: anything unreachable (a cycle) still gets listed.
    folders.forEach { if (seen.add(it.id)) out.add(it) }
    return out
}

/** Number of ancestors of [folder] that are themselves in the list. */
private fun depthOf(folder: DriveFileEntity, byId: Map<String, DriveFileEntity>): Int {
    var depth = 0
    var current = folder.parentFolderId?.let { byId[it] }
    var guard = 0
    while (current != null && guard < MAX_TREE_DEPTH) {
        depth++
        current = current.parentFolderId?.let { byId[it] }
        guard++
    }
    return depth
}

/**
 * Ids that cannot be a destination for [item]: the item itself and, for a folder,
 * everything beneath it (moving a folder inside itself would detach the subtree).
 */
private fun forbiddenDestinations(
    item: DriveFileEntity,
    byId: Map<String, DriveFileEntity>
): Set<String> {
    val blocked = HashSet<String>()
    blocked.add(item.id)
    if (!item.isFolder) return blocked
    // Walk down from the item, following parentFolderId, one level at a time.
    var frontier = listOf(item.id)
    var guard = 0
    while (frontier.isNotEmpty() && guard < MAX_TREE_DEPTH) {
        val next = ArrayList<String>()
        byId.values.forEach { candidate ->
            if (candidate.parentFolderId != null && candidate.parentFolderId in frontier) {
                if (blocked.add(candidate.id)) next.add(candidate.id)
            }
        }
        frontier = next
        guard++
    }
    return blocked
}

/** Matches the breadcrumb guard in the repository. */
private const val MAX_TREE_DEPTH = 64
