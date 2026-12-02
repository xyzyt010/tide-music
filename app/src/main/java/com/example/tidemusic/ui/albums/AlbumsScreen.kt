package com.example.tidemusic.ui.albums

import com.example.tidemusic.util.orEmptyIfUnknown
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import coil3.compose.AsyncImage
import com.example.tidemusic.domain.Album
import com.example.tidemusic.domain.LibraryRepository
import com.example.tidemusic.theme.TideColors
import com.example.tidemusic.ui.rememberTideViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * Albums screen (spec Section 6.2): a grid of album-art blocks.
 * Deduplicates album entries, excludes generic folder names, and resolves real embedded art.
 */
class AlbumsViewModel(
    repository: LibraryRepository,
) : ViewModel() {
    val albums: StateFlow<List<Album>> = repository.observeAlbums()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@Composable
fun AlbumsScreen(
    onAlbumClick: (Long) -> Unit,
    onOpenScreen: (NavKey) -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: AlbumsViewModel = rememberTideViewModel { AlbumsViewModel(it.repository) },
) {
    val rawAlbums by viewModel.albums.collectAsState()
    val distinctAlbums = remember(rawAlbums) {
        val seen = HashSet<String>()
        rawAlbums.filter { album ->
            val name = album.name.trim()
            if (name.isBlank() || name.equals("unknown", ignoreCase = true) || name.equals("<unknown>", ignoreCase = true)) {
                false
            } else {
                val key = "${name.lowercase()}|||${album.artist.trim().lowercase()}"
                seen.add(key)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        com.example.tidemusic.ui.common.ThinTopBar(title = "Albums", onBack = onBack)
        if (distinctAlbums.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = "No albums found.\nAlbums need valid tags.\nYou can download music from the Download tab.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = TideColors.textSecondary,
                    modifier = Modifier.padding(32.dp),
                )
            }
        } else {
            val gridState = com.example.tidemusic.ui.common.rememberScrollGridMemoryState("albums_list", distinctAlbums.size)
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize().weight(1f).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(distinctAlbums, key = { it.id }) { album ->
                    AlbumTile(album = album, onClick = { onAlbumClick(album.id) })
                }
            }
        }
    }
}

@Composable
private fun AlbumTile(album: Album, onClick: () -> Unit) {
    val artworkModel: Any? = remember(album.id, album.artworkUri) {
        val uri = album.artworkUri
        if (uri != null && (uri.startsWith("content://") || uri.startsWith("http://") || uri.startsWith("https://"))) {
            android.net.Uri.parse(uri)
        } else if (!uri.isNullOrBlank()) {
            com.example.tidemusic.util.SongArtworkRequest(
                songId = album.id,
                filePath = uri,
                uriString = "",
                dateModified = 0L,
            )
        } else {
            null
        }
    }
    var imageSuccess by remember(album.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(TideColors.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            if (artworkModel != null) {
                AsyncImage(
                    model = artworkModel,
                    contentDescription = album.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    onState = { state ->
                        imageSuccess = state is coil3.compose.AsyncImagePainter.State.Success
                    },
                )
            }
            if (!imageSuccess) {
                com.example.tidemusic.ui.common.VinylDiscPlaceholder(
                    modifier = Modifier.fillMaxSize(0.75f),
                    spinning = false,
                )
            }
        }
        Text(
            text = album.name.orEmptyIfUnknown(),
            style = MaterialTheme.typography.bodyMedium,
            color = TideColors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            text = album.artist.orEmptyIfUnknown(),
            style = MaterialTheme.typography.bodySmall,
            color = TideColors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
