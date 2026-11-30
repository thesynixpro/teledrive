package com.aprax.teledrive.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.aprax.teledrive.data.local.TransferEntity
import com.aprax.teledrive.ui.theme.extended

/** Which list the My Drive tab is currently showing. */
enum class DriveSection(val label: String) {
    MyDrive("My Drive"),
    Favorites("Favourites"),
    Trash("Trash")
}

/**
 * The Drive browser: hierarchical folders, favourites and the trash.
 *
 * It is one screen with an internal section switch rather than three tabs, because
 * a trash and a favourites view are places you *visit* from the drive, not peers of
 * it — that is how Drive itself behaves and it keeps the bottom bar to five items.
 */
@Composable
fun DriveBrowserRoute(
    section: DriveSection,
    onSectionChange: (DriveSection) -> Unit,
    // My Drive
    rootItems: List<DriveFileEntity>,
    folderItems: List<DriveFileEntity>,
    breadcrumb: List<DriveFileEntity>,
    currentFolderId: String?,
    onOpenFolder: (DriveFileEntity) -> Unit,
    onNavigateTo: (String?) -> Unit,
    // Favourites
    favorites: List<DriveFileEntity>,
    // Trash
    trashed: List<DriveFileEntity>,
    onRestore: (DriveFileEntity) -> Unit,
    onDeleteForever: (DriveFileEntity) -> Unit,
    onEmptyTrash: () -> Unit,
    // Shared actions
    transfers: List<TransferEntity>,
    ready: Boolean,
    /** Every folder row in the index, for the "Move to..." picker. */
    allFolders: List<DriveFileEntity>,
    onOpen: (DriveFileEntity) -> Unit,
    onDownload: (DriveFileEntity) -> Unit,
    onToggleFavorite: (DriveFileEntity) -> Unit,
    onTrash: (DriveFileEntity) -> Unit,
    onTrashMany: (List<DriveFileEntity>) -> Unit,
    onDownloadMany: (List<DriveFileEntity>) -> Unit,
    onRename: (DriveFileEntity, String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onMove: (DriveFileEntity, String?) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ContentFilter.All) }
    var sort by remember { mutableStateOf(SortOrder.NameAsc) }
    // Multi-select: an empty set means normal mode, so there is no parallel flag.
    var selectedIds by remember(section, currentFolderId) { mutableStateOf<Set<String>>(emptySet()) }
    var confirmTrash by remember { mutableStateOf(false) }
    var confirmEmptyTrash by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<DriveFileEntity?>(null) }
    var moving by remember { mutableStateOf<DriveFileEntity?>(null) }

    val source = when (section) {
        DriveSection.MyDrive -> if (currentFolderId == null) rootItems else folderItems
        DriveSection.Favorites -> favorites
        DriveSection.Trash -> trashed
    }
    val visible = remember(source, query, filter, sort, section) {
        val filtered = source.filter { item ->
            val matchesQuery = query.isBlank() || item.name.contains(query, ignoreCase = true)
            // The trash deliberately ignores the content filter: you go there to
            // find one thing you deleted, not to browse images.
            val matchesFilter = section == DriveSection.Trash || filter.matches(item)
            matchesQuery && matchesFilter
        }
        sort.apply(filtered)
    }
    val selectedItems = remember(visible, selectedIds) { visible.filter { it.id in selectedIds } }
    val selectionMode = selectedItems.isNotEmpty()

    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            SectionSwitcher(section, onSectionChange)
            Spacer(Modifier.height(14.dp))
        }
        // ------------------------------------------------------ breadcrumb
        if (section == DriveSection.MyDrive) {
            item {
                Breadcrumbs(
                    trail = breadcrumb,
                    onNavigateTo = onNavigateTo
                )
                Spacer(Modifier.height(10.dp))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                DriveSearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = when (section) {
                        DriveSection.MyDrive -> "Search in this folder"
                        DriveSection.Favorites -> "Search favourites"
                        DriveSection.Trash -> "Search trash"
                    },
                    modifier = Modifier.weight(1f)
                )
                SortMenuButton(sort) { sort = it }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (selectionMode) {
            item {
                SelectionBar(
                    count = selectedItems.size,
                    allSelected = selectedItems.size == visible.size,
                    onSelectAll = {
                        selectedIds = if (selectedItems.size == visible.size) emptySet()
                        else visible.map { it.id }.toSet()
                    },
                    onDownload = {
                        val files = selectedItems.filter { !it.isFolder }
                        selectedIds = emptySet()
                        if (files.isNotEmpty()) onDownloadMany(files)
                    },
                    onFavorite = {
                        selectedItems.forEach { onToggleFavorite(it) }
                        selectedIds = emptySet()
                    },
                    onTrash = { confirmTrash = true }
                )
                Spacer(Modifier.height(8.dp))
            }
        } else {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ContentFilter.entries.forEach { option ->
                        DriveFilterChip(
                            label = option.label,
                            selected = filter == option,
                            onClick = { filter = option }
                        )
                    }
                }
            }
            if (section == DriveSection.MyDrive || section == DriveSection.Trash) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (section == DriveSection.MyDrive) {
                            OutlinedButton(
                                onClick = { newFolder = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.CreateNewFolder,
                                    contentDescription = null,
                                    modifier = Modifier.height(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("New folder")
                            }
                        } else if (trashed.isNotEmpty()) {
                            // Only offered when there is something to empty, so the
                            // button never appears as a no-op.
                            TextButton(
                                onClick = { confirmEmptyTrash = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Empty trash", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
        // --------------------------------------------------------------- body
        when {
            !ready -> item {
                EmptyState("Not connected", "Sign in on the Home tab to see your files.", Icons.Default.Folder)
            }
            source.isEmpty() -> item {
                EmptyState(
                    when (section) {
                        DriveSection.MyDrive -> if (currentFolderId == null) "No files yet" else "This folder is empty"
                        DriveSection.Favorites -> "No favourites"
                        DriveSection.Trash -> "Trash is empty"
                    },
                    when (section) {
                        DriveSection.MyDrive -> "Use Upload or New folder to fill this drive."
                        DriveSection.Favorites -> "Tap the star on any file to keep it here."
                        DriveSection.Trash -> "Deleted items stay here so you can get them back."
                    },
                    Icons.Default.Folder
                )
            }
            visible.isEmpty() -> item {
                EmptyState("No matches", "Nothing here matches your search or filter.", Icons.Default.Folder)
            }
            else -> items(visible, key = { it.id }) { item ->
                val transfer = activeTransferFor(transfers, item.id)
                ItemRow(
                    item = item,
                    selectionMode = selectionMode,
                    selected = item.id in selectedIds,
                    childCount = null,
                    onClick = {
                        when {
                            selectionMode -> selectedIds = toggle(selectedIds, item.id)
                            section == DriveSection.Trash -> Unit
                            // A folder only has contents worth showing in My Drive, so
                            // opening one from Favourites switches there too. Leaving the
                            // section alone would navigate to a folder the list is not
                            // drawing, which looks like nothing happened.
                            item.isFolder && section == DriveSection.Favorites -> {
                                onSectionChange(DriveSection.MyDrive)
                                onOpenFolder(item)
                            }
                            item.isFolder && section == DriveSection.MyDrive -> onOpenFolder(item)
                            else -> onOpen(item)
                        }
                    },
                    onLongClick = {
                        if (section != DriveSection.Trash) {
                            selectedIds = toggle(selectedIds, item.id)
                        }
                    },
                    onToggleFavorite = { onToggleFavorite(item) },
                    menuContent = { dismiss ->
                        if (section == DriveSection.Trash) {
                            DropdownMenuItem(
                                text = { Text("Restore") },
                                leadingIcon = { Icon(Icons.Default.Restore, null) },
                                onClick = { dismiss(); onRestore(item) }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete forever") },
                                leadingIcon = { Icon(Icons.Default.Delete, null) },
                                onClick = { dismiss(); onDeleteForever(item) }
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text(if (item.isFolder) "Open" else "Preview") },
                                leadingIcon = { Icon(Icons.Default.OpenInNew, null) },
                                onClick = {
                                    dismiss()
                                    if (item.isFolder && section != DriveSection.Trash) {
                                        // Same reasoning as the row tap: a folder must be
                                        // browsed in My Drive, wherever it was opened from.
                                        if (section == DriveSection.Favorites) {
                                            onSectionChange(DriveSection.MyDrive)
                                        }
                                        onOpenFolder(item)
                                    } else {
                                        onOpen(item)
                                    }
                                }
                            )
                            if (!item.isFolder) {
                                DropdownMenuItem(
                                    text = { Text("Download") },
                                    leadingIcon = { Icon(Icons.Default.Download, null) },
                                    onClick = { dismiss(); onDownload(item) }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (item.isFavorite) "Remove favourite" else "Add favourite") },
                                leadingIcon = { Icon(Icons.Default.Star, null) },
                                onClick = { dismiss(); onToggleFavorite(item) }
                            )
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                leadingIcon = { Icon(Icons.Default.Edit, null) },
                                onClick = { dismiss(); renaming = item }
                            )
                            DropdownMenuItem(
                                text = { Text("Move to...") },
                                leadingIcon = { Icon(Icons.Default.DriveFileMove, null) },
                                onClick = { dismiss(); moving = item }
                            )
                            DropdownMenuItem(
                                text = { Text("Move to trash") },
                                leadingIcon = { Icon(Icons.Default.Delete, null) },
                                onClick = { dismiss(); onTrash(item) }
                            )
                        }
                    }
                )
                if (transfer != null) RowProgressBar(transfer)
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    color = MaterialTheme.extended.divider
                )
            }
        }
        item { Spacer(Modifier.height(96.dp)) }
    }

    // ------------------------------------------------------------- dialogs
    if (confirmTrash) {
        val count = selectedItems.size
        ConfirmDialog(
            title = if (count == 1) "Move \"${selectedItems[0].name}\" to trash?" else "Move $count items to trash?",
            body = "They stay in the trash until you empty it, so this is reversible.",
            confirmLabel = "Move to trash",
            onConfirm = {
                confirmTrash = false
                val doomed = selectedItems
                selectedIds = emptySet()
                onTrashMany(doomed)
            },
            onDismiss = { confirmTrash = false }
        )
    }
    if (confirmEmptyTrash) {
        ConfirmDialog(
            title = "Empty the trash?",
            body = "Every item in the trash is deleted from your Telegram channel. This cannot be undone.",
            confirmLabel = "Empty trash",
            onConfirm = { confirmEmptyTrash = false; onEmptyTrash() },
            onDismiss = { confirmEmptyTrash = false }
        )
    }
    if (newFolder) {
        NewFolderDialog(
            onCreate = { name -> newFolder = false; onCreateFolder(name) },
            onDismiss = { newFolder = false }
        )
    }
    renaming?.let { target ->
        RenameDialog(
            current = target.name,
            onRename = { name -> renaming = null; onRename(target, name) },
            onDismiss = { renaming = null }
        )
    }
    moving?.let { target ->
        MoveDialog(
            item = target,
            folders = allFolders,
            // The destination is passed straight through; the caller decides
            // whether to follow it, and the list re-reads itself from the index.
            onMove = { destination ->
                moving = null
                onMove(target, destination)
            },
            onDismiss = { moving = null }
        )
    }
}

/** Adds or removes [id] from a selection set. */
private fun toggle(set: Set<String>, id: String): Set<String> =
    if (id in set) set - id else set + id

/** My Drive / Favourites / Trash switch shown at the top of the browser. */
@Composable
private fun SectionSwitcher(current: DriveSection, onChange: (DriveSection) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DriveSection.entries.forEach { entry ->
            DriveFilterChip(
                label = entry.label,
                selected = current == entry,
                onClick = { onChange(entry) }
            )
        }
    }
}

/** A path chip row: My Drive › Photos › 2026. */
@Composable
private fun Breadcrumbs(trail: List<DriveFileEntity>, onNavigateTo: (String?) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onNavigateTo(null) }) {
            Text("My Drive", color = MaterialTheme.colorScheme.primary)
        }
        trail.forEach { folder ->
            Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { onNavigateTo(folder.id) }) {
                Text(
                    folder.name,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
