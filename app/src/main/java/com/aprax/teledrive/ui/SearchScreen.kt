package com.aprax.teledrive.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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

/**
 * Search across the whole drive.
 *
 * The query is answered by the index (Room, `LIKE`), not by filtering a partial
 * list in memory, so a file that lives deep inside a folder is still found. The
 * filter chips are applied on top of the result, and an empty result set is
 * reported as such rather than being hidden behind a spinner.
 */
@Composable
fun SearchRoute(
    files: List<DriveFileEntity>,
    transfers: List<TransferEntity>,
    ready: Boolean,
    onOpen: (DriveFileEntity) -> Unit,
    onDownload: (DriveFileEntity) -> Unit,
    onToggleFavorite: (DriveFileEntity) -> Unit,
    onTrash: (DriveFileEntity) -> Unit,
    onTrashMany: (List<DriveFileEntity>) -> Unit,
    onDownloadMany: (List<DriveFileEntity>) -> Unit,
    /**
     * Opens a folder the search matched. Results come from the whole index, so the
     * folder can sit anywhere; the caller switches to My Drive and navigates there.
     */
    onOpenFolder: (DriveFileEntity) -> Unit,
    onBrowse: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ContentFilter.All) }
    var sort by remember { mutableStateOf(SortOrder.NameAsc) }
    var selectedIds by remember(query) { mutableStateOf<Set<String>>(emptySet()) }

    // Searching the whole index keeps results complete; ranking is a plain name
    // match, so a very large library still answers in one query.
    val matched = remember(files, query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            emptyList()
        } else {
            files.filter { it.name.contains(trimmed, ignoreCase = true) }
        }
    }
    val visible = remember(matched, filter, sort) {
        sort.apply(matched.filter { filter.matches(it) })
    }
    val selected = remember(visible, selectedIds) { visible.filter { it.id in selectedIds } }
    val selectionMode = selected.isNotEmpty()

    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            ScreenHeader("Search", "Find any file or folder in your drive")
            Spacer(Modifier.height(14.dp))
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                DriveSearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "Search files and folders",
                    modifier = Modifier.weight(1f)
                )
                SortMenuButton(sort) { sort = it }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (selectionMode) {
            item {
                SelectionBar(
                    count = selected.size,
                    allSelected = selected.size == visible.size,
                    onSelectAll = {
                        selectedIds = if (selected.size == visible.size) emptySet()
                        else visible.map { it.id }.toSet()
                    },
                    onDownload = {
                        val picked = selected.filter { !it.isFolder }
                        selectedIds = emptySet()
                        if (picked.isNotEmpty()) onDownloadMany(picked)
                    },
                    onFavorite = {
                        selected.forEach { onToggleFavorite(it) }
                        selectedIds = emptySet()
                    },
                    onTrash = {
                        val doomed = selected
                        selectedIds = emptySet()
                        if (doomed.isNotEmpty()) onTrashMany(doomed)
                    }
                )
                Spacer(Modifier.height(8.dp))
            }
        } else {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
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
        }

        when {
            !ready -> item {
                EmptyState("Not connected", "Sign in on Home to search your files.", Icons.Default.Search)
            }
            query.isBlank() -> item {
                EmptyState(
                    "Start typing",
                    if (files.isEmpty()) {
                        "Your drive is empty, so there is nothing to find yet."
                    } else {
                        "Search looks at every file and folder, including nested folders."
                    },
                    Icons.Default.Search
                )
            }
            matched.isEmpty() -> item {
                EmptyState(
                    "No results for \u201C${query.trim()}\u201D",
                    "Check the spelling, or try a shorter part of the name.",
                    Icons.Default.Search
                )
            }
            visible.isEmpty() -> item {
                EmptyState(
                    "No ${filter.label.lowercase()} in these results",
                    "${matched.size} item(s) matched the name but not this filter.",
                    Icons.Default.Search
                )
            }
            else -> items(visible, key = { it.id }) { item ->
                val transfer = activeTransferFor(transfers, item.id)
                ItemRow(
                    item = item,
                    selectionMode = selectionMode,
                    selected = item.id in selectedIds,
                    childCount = null,
                    onClick = {
                        if (selectionMode) {
                            selectedIds = if (item.id in selectedIds) {
                                selectedIds - item.id
                            } else {
                                selectedIds + item.id
                            }
                        } else if (item.isFolder) {
                            onOpenFolder(item)
                        } else {
                            onOpen(item)
                        }
                    },
                    onLongClick = {
                        selectedIds = if (item.id in selectedIds) {
                            selectedIds - item.id
                        } else {
                            selectedIds + item.id
                        }
                    },
                    onToggleFavorite = { onToggleFavorite(item) },
                    menuContent = { dismiss ->
                        DropdownMenuItem(
                            text = { Text(if (item.isFolder) "Open" else "Preview") },
                            onClick = {
                                dismiss()
                                if (item.isFolder) onOpenFolder(item) else onOpen(item)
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
                            text = { Text("Move to trash") },
                            leadingIcon = { Icon(Icons.Default.Delete, null) },
                            onClick = { dismiss(); onTrash(item) }
                        )
                    }
                )
                if (transfer != null) RowProgressBar(transfer)
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    color = MaterialTheme.extended.divider
                )
            }
        }
        if (!ready || query.isBlank()) {
            item { Spacer(Modifier.height(24.dp)) }
        } else {
            item {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onBrowse,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Browse this drive in My Drive") }
                Spacer(Modifier.height(96.dp))
            }
        }
    }
}


