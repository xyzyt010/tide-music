package com.example.tidemusic.ui.common

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.tidemusic.di.ServiceLocator
import com.example.tidemusic.domain.Playlist
import com.example.tidemusic.theme.TideColors
import com.example.tidemusic.ui.player.AddToPlaylistDialog
import kotlinx.coroutines.launch

/**
 * State holder for multi-select mode in song & folder lists.
 * Call [toggle] on long-press to enter selection mode and select the first item.
 * Call [toggle] on tap (while active) to toggle a single item.
 * Call [clear] to exit selection mode.
 */
@Stable
class MultiSelectState {
    var active by mutableStateOf(false)
        private set
    var selectedIds by mutableStateOf(emptySet<Long>())
        private set

    val count get() = selectedIds.size

    fun toggle(id: Long) {
        if (!active) {
            active = true
            selectedIds = setOf(id)
        } else {
            selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
            if (selectedIds.isEmpty()) active = false
        }
    }

    fun selectAll(ids: Collection<Long>) {
        selectedIds = ids.toSet()
        if (selectedIds.isNotEmpty()) active = true
    }

    fun clear() {
        active = false
        selectedIds = emptySet()
    }

    fun isSelected(id: Long) = id in selectedIds
}

@Composable
fun rememberMultiSelectState(): MultiSelectState = remember { MultiSelectState() }

/**
 * Floating bottom action dock shown when multi-select is active on songs and/or folders.
 * Top strip: Close, count, and a checkbox + "Select all" toggle.
 * Bottom strip: Rename (when 1 selected, prefilled with item name), Add to playlist
 * (with inline "+ Create New Playlist"), white minimal Trash icon for Delete, and
 * 3-dot overflow menu housing "Exclude from library".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MultiSelectActionBar(
    state: MultiSelectState,
    allIds: List<Long>,
    playlists: List<Playlist>,
    onDelete: (Set<Long>) -> Unit,
    onAddToPlaylist: (playlistId: Long, selectedIds: List<Long>) -> Unit,
    modifier: Modifier = Modifier,
    onRename: ((Long, String) -> Unit)? = null,
    resolveItemName: ((Long) -> String)? = null,
    resolveIsFolder: ((Long) -> Boolean)? = null,
    onExclude: ((Set<Long>) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showPlaylistPicker by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showExcludeConfirm by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameTargetIsFolder by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var dockOverflowOpen by remember { mutableStateOf(false) }

    val allSelected = allIds.isNotEmpty() && allIds.all { state.isSelected(it) }

    AnimatedVisibility(
        visible = state.active,
        enter = slideInVertically(initialOffsetY = { it }),
        exit = slideOutVertically(targetOffsetY = { it }),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(TideColors.surfaceElevated)
                .border(1.dp, TideColors.outline, RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            // Top bar inside dock: Close, count, and Checkbox + "Select all"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { state.clear() },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Deselect all",
                            tint = TideColors.textPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${state.count} selected",
                        style = MaterialTheme.typography.titleSmall,
                        color = TideColors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // Selection box + "Select all" text button
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            if (allSelected) state.clear() else state.selectAll(allIds)
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TickmarkBox(checked = allSelected)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Select all",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (allSelected) TideColors.accent else TideColors.textPrimary,
                    )
                }
            }

            HorizontalDivider(
                color = TideColors.outline.copy(alpha = 0.6f),
                thickness = 0.8.dp,
                modifier = Modifier.padding(vertical = 4.dp),
            )

            // Bottom action icons row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Rename (when 1 selected and supported)
                if (state.count == 1 && onRename != null) {
                    IconButton(
                        onClick = {
                            val targetId = state.selectedIds.firstOrNull() ?: return@IconButton
                            renameText = resolveItemName?.invoke(targetId).orEmpty()
                            renameTargetIsFolder = resolveIsFolder?.invoke(targetId) ?: false
                            showRenameDialog = true
                        },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(Icons.Rounded.Edit, "Rename", tint = TideColors.textPrimary)
                    }
                }

                // Add to playlist
                IconButton(
                    onClick = { showPlaylistPicker = true },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(Icons.Rounded.PlaylistAdd, "Add to playlist", tint = TideColors.textPrimary)
                }

                // Delete (minimal monochrome trash can — NOT red)
                IconButton(
                    onClick = { showDeleteConfirm = true },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(Icons.Rounded.Delete, "Delete selected", tint = TideColors.textPrimary)
                }

                // Three-dot menu inside bottom dock (Exclude from library, etc.)
                Box {
                    IconButton(
                        onClick = { dockOverflowOpen = true },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(Icons.Rounded.MoreVert, "More actions", tint = TideColors.textPrimary)
                    }
                    DropdownMenu(
                        expanded = dockOverflowOpen,
                        onDismissRequest = { dockOverflowOpen = false },
                        modifier = Modifier.background(TideColors.surfaceElevated),
                    ) {
                        if (onExclude != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Exclude from library",
                                        color = TideColors.textPrimary,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.VisibilityOff,
                                        contentDescription = null,
                                        tint = TideColors.textPrimary,
                                    )
                                },
                                onClick = {
                                    dockOverflowOpen = false
                                    showExcludeConfirm = true
                                },
                            )
                        }
                        if (state.count == 1 && onRename != null) {
                            DropdownMenuItem(
                                text = {
                                    val targetId = state.selectedIds.firstOrNull()
                                    val isF = targetId != null && (resolveIsFolder?.invoke(targetId) == true)
                                    Text(
                                        text = if (isF) "Rename folder" else "Rename file",
                                        color = TideColors.textPrimary,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = null,
                                        tint = TideColors.textPrimary,
                                    )
                                },
                                onClick = {
                                    dockOverflowOpen = false
                                    val targetId = state.selectedIds.firstOrNull() ?: return@DropdownMenuItem
                                    renameText = resolveItemName?.invoke(targetId).orEmpty()
                                    renameTargetIsFolder = resolveIsFolder?.invoke(targetId) ?: false
                                    showRenameDialog = true
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    // Rename dialog pre-filled with exact current song / file / folder name
    if (showRenameDialog) {
        BasicAlertDialog(
            onDismissRequest = { showRenameDialog = false },
            content = {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(TideColors.surfaceElevated)
                        .padding(24.dp)
                        .width(300.dp),
                ) {
                    Text(
                        text = if (renameTargetIsFolder) "Rename folder" else "Rename file",
                        style = MaterialTheme.typography.titleMedium,
                        color = TideColors.textPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                        singleLine = true,
                        placeholder = {
                            Text(
                                if (renameTargetIsFolder) "Folder name" else "File name (e.g. song.mp3)",
                            )
                        },
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showRenameDialog = false }) {
                            Text("Cancel", color = TideColors.textSecondary)
                        }
                        TextButton(
                            enabled = renameText.isNotBlank(),
                            onClick = {
                                val targetId = state.selectedIds.firstOrNull()
                                if (targetId != null && renameText.isNotBlank()) {
                                    onRename?.invoke(targetId, renameText.trim())
                                }
                                showRenameDialog = false
                                state.clear()
                            },
                        ) {
                            Text(
                                text = "Rename",
                                color = if (renameText.isNotBlank()) TideColors.accent else TideColors.textSecondary,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            },
        )
    }

    // Unified Add-to-Playlist dialog (always offers "+ Create New Playlist" with naming)
    if (showPlaylistPicker) {
        val selectedSnapshot = state.selectedIds.toList()
        AddToPlaylistDialog(
            song = null,
            headerTitle = "Add ${state.count} selected item${if (state.count != 1) "s" else ""}",
            playlists = playlists.filterNot { it.isBuiltIn },
            onDismiss = { showPlaylistPicker = false },
            onAdd = { selectedPlaylistIds ->
                selectedPlaylistIds.forEach { pId ->
                    onAddToPlaylist(pId, selectedSnapshot)
                }
                showPlaylistPicker = false
                state.clear()
                Toast.makeText(context, "Added to playlist(s)", Toast.LENGTH_SHORT).show()
            },
            onCreateNew = { newName, existingSelectedIds ->
                scope.launch {
                    try {
                        val newId = ServiceLocator.repository.createUserPlaylist(newName)
                        existingSelectedIds.forEach { pId ->
                            onAddToPlaylist(pId, selectedSnapshot)
                        }
                        onAddToPlaylist(newId, selectedSnapshot)
                        showPlaylistPicker = false
                        state.clear()
                        Toast.makeText(context, "Playlist \"$newName\" created", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(context, "Could not create playlist", Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }

    // Exclude confirmation dialog (keeps files on disk)
    if (showExcludeConfirm) {
        BasicAlertDialog(
            onDismissRequest = { showExcludeConfirm = false },
            content = {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(TideColors.surfaceElevated)
                        .padding(24.dp)
                        .width(300.dp),
                ) {
                    Text(
                        text = "Exclude ${state.count} item${if (state.count != 1) "s" else ""}?",
                        style = MaterialTheme.typography.titleMedium,
                        color = TideColors.textPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Selected item(s) will be hidden from the Tide Music library without deleting files from storage. You can include them back in Folders → ⋮.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TideColors.textSecondary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showExcludeConfirm = false }) {
                            Text("Cancel", color = TideColors.textSecondary)
                        }
                        TextButton(onClick = {
                            onExclude?.invoke(state.selectedIds)
                            showExcludeConfirm = false
                            state.clear()
                        }) {
                            Text("Exclude", color = TideColors.accent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
        )
    }

    // Delete confirmation dialog
    if (showDeleteConfirm) {
        BasicAlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            content = {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(TideColors.surfaceElevated)
                        .padding(24.dp)
                        .width(300.dp),
                ) {
                    Text(
                        text = "Delete ${state.count} item${if (state.count != 1) "s" else ""}?",
                        style = MaterialTheme.typography.titleMedium,
                        color = TideColors.textPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "This will permanently remove the selected audio file(s) from your device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TideColors.textSecondary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showDeleteConfirm = false }) {
                            Text("Cancel", color = TideColors.textSecondary)
                        }
                        TextButton(onClick = {
                            onDelete(state.selectedIds)
                            showDeleteConfirm = false
                            state.clear()
                        }) {
                            Text("Delete", color = TideColors.textPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
        )
    }
}
