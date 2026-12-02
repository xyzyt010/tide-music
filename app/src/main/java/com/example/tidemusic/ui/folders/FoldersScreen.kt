package com.example.tidemusic.ui.folders

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tidemusic.di.ServiceLocator
import com.example.tidemusic.domain.Folder
import com.example.tidemusic.domain.LibraryRepository
import com.example.tidemusic.theme.TideColors
import com.example.tidemusic.ui.common.MultiSelectActionBar
import com.example.tidemusic.ui.common.MultiSelectState
import com.example.tidemusic.ui.common.ThinTopBar
import com.example.tidemusic.ui.common.rememberMultiSelectState
import com.example.tidemusic.ui.common.verticalScrollbar
import com.example.tidemusic.ui.rememberTideViewModel
import com.example.tidemusic.util.formatAggregateDuration
import com.example.tidemusic.util.formatCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FoldersViewModel(
    private val repository: LibraryRepository,
) : ViewModel() {
    val roots: StateFlow<List<Folder>> = repository.observeRootFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun excludeFolder(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.excludeFoldersAndSongs(listOf(path), emptyList())
        }
    }

    fun removeFolderExclusion(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.includeBackFolder(path)
        }
    }

    fun removeSongExclusion(entry: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.includeBackSong(entry)
        }
    }

    fun rescan() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.rescanFull()
        }
    }
}

@Composable
fun FoldersScreen(
    onFolderClick: (Folder) -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: FoldersViewModel = rememberTideViewModel { FoldersViewModel(it.repository) },
) {
    val roots by viewModel.roots.collectAsState()
    val playlists by ServiceLocator.repository.observePlaylists().collectAsState(initial = emptyList())
    val multiSelect = rememberMultiSelectState()
    var showMenu by remember { mutableStateOf(false) }
    var showExclusionsDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    BackHandler(enabled = multiSelect.active) {
        multiSelect.clear()
    }

    Column(modifier = Modifier.fillMaxSize().background(TideColors.background)) {
        ThinTopBar(
            title = "Folders",
            onBack = onBack,
            trailing = {
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "Folder Settings", tint = TideColors.textPrimary)
                    }
                    com.example.tidemusic.ui.common.CenteredOverflowMenu(
                        visible = showMenu,
                        onDismiss = { showMenu = false },
                        title = "Folder Options",
                    ) {
                        com.example.tidemusic.ui.common.CenteredMenuItem(
                            icon = Icons.Rounded.FolderOff,
                            label = "Folder & Song Exclusion / Inclusion",
                        ) {
                            showMenu = false
                            showExclusionsDialog = true
                        }
                        com.example.tidemusic.ui.common.CenteredMenuItem(
                            icon = Icons.Rounded.Refresh,
                            label = "Rescan Folders",
                        ) {
                            showMenu = false
                            viewModel.rescan()
                        }
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
                            !android.os.Environment.isExternalStorageManager()
                        ) {
                            // User-initiated only: auto-firing this intent from
                            // onResume is what produced the settings-screen spam.
                            com.example.tidemusic.ui.common.CenteredMenuItem(
                                icon = Icons.Rounded.FolderOpen,
                                label = "Grant All-Files Access (optional)",
                            ) {
                                showMenu = false
                                grantAllFilesAccess(context)
                            }
                        }
                    }
                }
            }
        )

        val listState = com.example.tidemusic.ui.common.rememberScrollMemoryState("folders_list", roots.size)
        Box(modifier = Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 8.dp)
                    .verticalScrollbar(listState)
            ) {
                items(roots, key = { it.id }) { folder ->
                    FolderRow(
                        folder = folder,
                        onClick = { onFolderClick(folder) },
                        multiSelect = multiSelect,
                    )
                }
            }

            MultiSelectActionBar(
                state = multiSelect,
                allIds = roots.map { it.id },
                playlists = playlists,
                modifier = Modifier.align(Alignment.BottomCenter),
                resolveIsFolder = { true },
                resolveItemName = { id ->
                    roots.firstOrNull { it.id == id }?.path?.substringAfterLast('/')?.ifBlank { "Folder" } ?: ""
                },
                onRename = { id, newName ->
                    val target = roots.firstOrNull { it.id == id } ?: return@MultiSelectActionBar
                    scope.launch {
                        val ok = ServiceLocator.repository.renameFolder(target.path, newName)
                        Toast.makeText(
                            context,
                            if (ok) "Folder renamed" else "Could not rename folder (check All-Files Access)",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                onDelete = { ids ->
                    val folderPaths = roots.filter { it.id in ids }.map { it.path }
                    scope.launch {
                        ServiceLocator.repository.deleteFoldersAndSongsPermanently(folderPaths, emptyList())
                        Toast.makeText(context, "Deleted selected folder(s)", Toast.LENGTH_SHORT).show()
                    }
                },
                onExclude = { ids ->
                    val folderPaths = roots.filter { it.id in ids }.map { it.path }
                    scope.launch {
                        ServiceLocator.repository.excludeFoldersAndSongs(folderPaths, emptyList())
                        Toast.makeText(context, "Excluded from library", Toast.LENGTH_SHORT).show()
                    }
                },
                onAddToPlaylist = { playlistId, selectedIds ->
                    val folderPaths = roots.filter { it.id in selectedIds }.map { it.path }
                    scope.launch {
                        val songIds = ServiceLocator.repository.getSongIdsInFolders(folderPaths)
                        if (songIds.isNotEmpty()) {
                            ServiceLocator.repository.addSongsToPlaylist(playlistId, songIds)
                        }
                    }
                },
            )
        }
    }

    // Exclusion Management Dialog (Folders + Songs)
    if (showExclusionsDialog) {
        val excludedFolders by ServiceLocator.settingsManager.excludedFoldersFlow.collectAsState()
        val excludedSongs by ServiceLocator.settingsManager.excludedSongsFlow.collectAsState()
        var customPath by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showExclusionsDialog = false },
            containerColor = TideColors.surfaceElevated,
            title = { Text("Exclusion & Inclusion", color = TideColors.textPrimary) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        "Excluded Folders:",
                        style = MaterialTheme.typography.titleSmall,
                        color = TideColors.textPrimary,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    if (excludedFolders.isEmpty()) {
                        Text(
                            "No folders excluded.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TideColors.textSecondary
                        )
                    } else {
                        excludedFolders.sorted().forEach { path ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = path.substringAfterLast('/').ifBlank { path },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TideColors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { viewModel.removeFolderExclusion(path) }) {
                                    Text("Include Back", color = TideColors.accent)
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = TideColors.outline,
                    )

                    Text(
                        "Excluded Songs:",
                        style = MaterialTheme.typography.titleSmall,
                        color = TideColors.textPrimary,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    if (excludedSongs.isEmpty()) {
                        Text(
                            "No individual songs excluded.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TideColors.textSecondary
                        )
                    } else {
                        excludedSongs.sorted().forEach { entry ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = entry.substringAfterLast('/'),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TideColors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { viewModel.removeSongExclusion(entry) }) {
                                    Text("Include Back", color = TideColors.accent)
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = TideColors.outline,
                    )

                    Text(
                        "Exclude Custom Folder Path:",
                        style = MaterialTheme.typography.titleSmall,
                        color = TideColors.textPrimary
                    )
                    OutlinedTextField(
                        value = customPath,
                        onValueChange = { customPath = it },
                        placeholder = { Text("/storage/emulated/0/WhatsApp") },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (customPath.isNotBlank()) {
                        viewModel.excludeFolder(customPath.trim())
                    }
                    showExclusionsDialog = false
                }) {
                    Text("Done", color = TideColors.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showExclusionsDialog = false }) {
                    Text("Close", color = TideColors.textSecondary)
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderRow(
    folder: Folder,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    multiSelect: MultiSelectState? = null,
) {
    val isSelected = multiSelect?.isSelected(folder.id) ?: false
    val bgColor = if (isSelected) TideColors.accent.copy(alpha = 0.15f) else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgColor)
            .combinedClickable(
                onClick = {
                    if (multiSelect != null && multiSelect.active) {
                        multiSelect.toggle(folder.id)
                    } else {
                        onClick()
                    }
                },
                onLongClick = {
                    if (multiSelect != null) {
                        multiSelect.toggle(folder.id)
                    } else {
                        onLongClick?.invoke()
                    }
                }
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (multiSelect != null && multiSelect.active) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { multiSelect.toggle(folder.id) },
                    colors = CheckboxDefaults.colors(
                        checkedColor = TideColors.accent,
                        uncheckedColor = TideColors.textSecondary,
                    ),
                )
                Spacer(Modifier.width(4.dp))
            }
            Icon(
                imageVector = Icons.Rounded.Folder,
                contentDescription = null,
                tint = TideColors.accent,
                modifier = Modifier.padding(end = 16.dp).size(32.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.path.substringAfterLast('/').ifBlank { folder.path },
                    style = MaterialTheme.typography.bodyLarge,
                    color = TideColors.textPrimary,
                    modifier = Modifier.basicMarquee(),
                    maxLines = 1
                )
                Text(
                    text = "${formatCount(folder.songCount)} songs",
                    style = MaterialTheme.typography.bodySmall,
                    color = TideColors.textSecondary,
                    maxLines = 1
                )
            }
        }
        Text(
            text = formatAggregateDuration(folder.totalDurationMs),
            style = MaterialTheme.typography.bodySmall,
            color = TideColors.textSecondary,
            modifier = Modifier.padding(start = 16.dp)
        )
    }
}

/**
 * User-initiated all-files-access grant. Called ONLY from the Folders menu tap —
 * never from onResume or permission callbacks — so the system Settings screen can
 * never pop up unprompted (a top source of "background/system popup" complaints).
 */
private fun grantAllFilesAccess(context: android.content.Context) {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return
    if (android.os.Environment.isExternalStorageManager()) return
    try {
        val intent = android.content.Intent(
            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        ).apply { data = android.net.Uri.parse("package:${context.packageName}") }
        context.startActivity(intent)
    } catch (_: Exception) {
        try {
            context.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION,
                ),
            )
        } catch (_: Exception) {}
    }
}
