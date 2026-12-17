@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.media3.common.util.UnstableApi::class)

package com.example.tidemusic.ui.player

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import com.example.tidemusic.data.UiStyle
import com.example.tidemusic.util.DeleteLyricsResult
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.tidemusic.ui.common.verticalScrollbar
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.text.style.TextAlign
import com.example.tidemusic.util.LyricsHelper
import com.example.tidemusic.util.SongLyrics
import coil3.compose.AsyncImage
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Queue
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.ThumbUpOffAlt
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.example.tidemusic.R
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.example.tidemusic.util.orEmptyIfUnknown
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.navigation3.runtime.NavKey
import com.example.tidemusic.di.ServiceLocator
import com.example.tidemusic.domain.LibraryRepository
import com.example.tidemusic.domain.Playlist
import com.example.tidemusic.domain.Song
import com.example.tidemusic.playback.PlaybackController
import com.example.tidemusic.theme.TideColors
import com.example.tidemusic.ui.LocalMediaController
import com.example.tidemusic.ui.common.PlayerArtwork
import com.example.tidemusic.ui.common.CenteredOverflowMenu
import com.example.tidemusic.ui.common.CenteredMenuItem
import com.example.tidemusic.ui.common.CenteredMenuDivider
import com.example.tidemusic.ui.common.mediaItemToSongDomain
import com.example.tidemusic.ui.common.setAsRingtoneSafe
import com.example.tidemusic.ui.common.shareSongSafe
import com.example.tidemusic.ui.rememberTideViewModel
import com.example.tidemusic.util.formatDuration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PlayerViewModel(
    private val repository: LibraryRepository,
    private val playbackController: PlaybackController,
) : ViewModel() {
    private val _isFavorite = MutableStateFlow(false)
    val isFavorite: StateFlow<Boolean> = _isFavorite.asStateFlow()

    private val _fullSong = MutableStateFlow<Song?>(null)
    val fullSong: StateFlow<Song?> = _fullSong.asStateFlow()

    fun bind(songId: Long, filePath: String = "") {
        viewModelScope.launch {
            var targetId = songId
            if (targetId <= 0 && filePath.isNotBlank()) {
                val found = repository.findSongByFilePath(filePath)
                if (found != null) {
                    targetId = found.id
                    _isFavorite.value = found.isFavorite
                    _fullSong.value = found
                }
            }
            if (targetId > 0) {
                repository.observeSong(targetId).collect { s ->
                    if (s != null) {
                        _isFavorite.value = s.isFavorite
                        _fullSong.value = s
                    }
                }
            }
        }
    }

    fun toggleFavorite(songId: Long, v: Boolean) {
        _isFavorite.value = v
        _fullSong.value = _fullSong.value?.copy(isFavorite = v)
        viewModelScope.launch {
            try {
                if (songId > 0) {
                    repository.setFavorite(songId, v)
                }
            } catch (_: Exception) {}
        }
    }

    fun updateTags(songId: Long, title: String, artist: String, album: String) {
        viewModelScope.launch {
            repository.updateTags(songId, title, artist, album)
            val updated = repository.getSong(songId)
            if (updated != null) _fullSong.value = updated
        }
    }

    fun deletePermanently(songId: Long) {
        viewModelScope.launch { repository.deletePermanently(listOf(songId)) }
    }

    fun addSongsToPlaylist(playlistId: Long, songIds: List<Long>) {
        viewModelScope.launch { repository.addSongsToPlaylist(playlistId, songIds) }
    }

    fun removeSongsFromPlaylist(playlistId: Long, songIds: List<Long>) {
        viewModelScope.launch {
            try {
                songIds.forEach { repository.removeSongFromPlaylist(playlistId, it) }
            } catch (_: Exception) {
            }
        }
    }

    fun createPlaylist(name: String, songIds: List<Long>) {
        viewModelScope.launch {
            try {
                val id = repository.createUserPlaylist(name)
                if (songIds.isNotEmpty()) repository.addSongsToPlaylist(id, songIds)
            } catch (_: Exception) {
            }
        }
    }

    fun observePlaylists(): StateFlow<List<Playlist>> = repository.observePlaylists().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    fun addToQueue(song: Song) = playbackController.addToQueue(song)

    fun playNext(song: Song) = playbackController.playNext(song)
}

@Composable
fun PlayerScreen(
    onBack: (() -> Unit)? = null,
    onNavigate: (NavKey) -> Unit,
    viewModel: PlayerViewModel = rememberTideViewModel {
        PlayerViewModel(it.repository, it.playbackController)
    },
) {
    val controller = LocalMediaController.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var overflowOpen by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showTagEditorDialog by remember { mutableStateOf(false) }
    var showBookmarksDialog by remember { mutableStateOf(false) }
    var showLyricsDialog by remember { mutableStateOf(false) }
    var showAbRepeatDialog by remember { mutableStateOf(false) }
    var abPointA by remember { mutableStateOf<Long?>(null) }
    var abPointB by remember { mutableStateOf<Long?>(null) }
    var speedValue by remember { mutableStateOf(1.0f) }
    var pitchValue by remember { mutableStateOf(1.0f) }
    var shuffleToast by remember { mutableStateOf<String?>(null) }
    var repeatToast by remember { mutableStateOf<String?>(null) }
    var showPhotoPreview by remember { mutableStateOf(false) }

    var currentItem by remember { mutableStateOf<MediaItem?>(controller?.currentMediaItem) }
    var isPlaying by remember { mutableStateOf(controller?.isPlaying ?: false) }
    var position by remember { mutableStateOf(controller?.currentPosition ?: 0L) }
    var duration by remember { mutableStateOf(controller?.duration ?: 0L) }
    val shuffleMode by ServiceLocator.playbackController.shuffleModeState.collectAsState()
    var repeatMode by remember { mutableStateOf(controller?.repeatMode ?: ServiceLocator.playbackController.repeatMode) }

    LaunchedEffect(controller) {
        controller?.run {
            val listener = object : Player.Listener {
                override fun onMediaItemTransition(m: MediaItem?, r: Int) {
                    currentItem = m
                    position = currentPosition
                    duration = this@run.duration.coerceAtLeast(0L)
                }

                override fun onIsPlayingChanged(p: Boolean) {
                    isPlaying = p
                    position = currentPosition
                    duration = this@run.duration.coerceAtLeast(0L)
                }

                override fun onPlaybackStateChanged(state: Int) {
                    isPlaying = this@run.isPlaying
                    position = currentPosition
                    duration = this@run.duration.coerceAtLeast(0L)
                }

                override fun onRepeatModeChanged(mode: Int) {
                    repeatMode = mode
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    position = newPosition.positionMs
                    duration = this@run.duration.coerceAtLeast(0L)
                }
            }
            addListener(listener)
            currentItem = currentMediaItem
            isPlaying = this.isPlaying
            position = currentPosition
            duration = this.duration.coerceAtLeast(0L)
            repeatMode = this.repeatMode
            speedValue = playbackParameters.speed
            pitchValue = playbackParameters.pitch
        }
    }

    // Live position loop with A-B repeat support — automatically paused when backgrounded
    val isForeground = com.example.tidemusic.ui.common.rememberIsForeground()
    LaunchedEffect(controller, isPlaying, isForeground, abPointA, abPointB) {
        if (controller != null && isPlaying && isForeground) {
            val pollMs = if (abPointA != null && abPointB != null) 250L else 500L
            while (true) {
                val curr = controller.currentPosition
                val start = abPointA
                val end = abPointB
                if (start != null && end != null && end > start && curr >= end) {
                    controller.seekTo(start)
                    position = start
                } else {
                    position = curr
                }
                duration = controller.duration.coerceAtLeast(0L)
                kotlinx.coroutines.delay(pollMs)
            }
        }
    }

    LaunchedEffect(shuffleToast) {
        val msg = shuffleToast ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        shuffleToast = null
    }

    LaunchedEffect(repeatToast) {
        val msg = repeatToast ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        repeatToast = null
    }

    val mediaSong = currentItem?.let { mediaItemToSongDomain(it) }
    LaunchedEffect(mediaSong?.id, mediaSong?.filePath) {
        if (mediaSong != null) {
            viewModel.bind(mediaSong.id, mediaSong.filePath)
            controller?.let {
                position = it.currentPosition
                duration = it.duration.coerceAtLeast(0L)
            }
        }
    }
    val isFavorite by viewModel.isFavorite.collectAsState()
    val fullSong by viewModel.fullSong.collectAsState()
    val playlists by viewModel.observePlaylists().collectAsState()
    val infoSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Prefer full Room song (artwork, path, bitrate…); fall back to media metadata.
    val s = fullSong?.takeIf { mediaSong == null || it.id == mediaSong.id } ?: mediaSong

    if (s == null) {
        Box(
            Modifier
                .fillMaxSize()
                .background(TideColors.background)
                .pointerInput(Unit) {
                    detectTapGestures { }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("Nothing playing", style = MaterialTheme.typography.bodyLarge, color = TideColors.textSecondary)
        }
        return
    }

    val displayDuration = if (duration > 0) duration else s.durationMs

    val artworkModel = remember(s.id, s.filePath, s.uri, s.dateModified) {
        com.example.tidemusic.util.SongArtworkRequest(
            songId = s.id,
            filePath = s.filePath,
            uriString = s.uri,
            dateModified = s.dateModified,
        )
    }
    var hasArtwork by remember(s.id) { mutableStateOf(false) }
    val glassEnabled by ServiceLocator.settingsManager.isGlassEffectsEnabled.collectAsState()
    val activeStyle = TideColors.style
    val paletteIsDark = TideColors.isDark
    val bgColor = TideColors.background
    val gradStart = TideColors.gradientStart
    val gradMid = TideColors.gradientMid
    val gradEnd = TideColors.gradientEnd
    var showDeleteLyricsConfirm by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(bgColor)
            .pointerInput(Unit) {
                // Absorb any unhandled taps across the entire PlayerScreen surface so empty areas,
                // title/artist labels, spacers, and margins never do anything or leak beneath.
                detectTapGestures { }
            },
    ) {
        // 1. Frosted glass blurred background if song has image and glassEnabled is true.
        if (glassEnabled) {
            AsyncImage(
                model = artworkModel,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.15f
                        scaleY = 1.15f
                    }
                    .blur(64.dp),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                onState = { state ->
                    hasArtwork = state is coil3.compose.AsyncImagePainter.State.Success
                },
            )
        }

        // 2. Style-aware tint & atmospheric gradient backdrop
        when (activeStyle) {
            UiStyle.MIDNIGHT_AURORA -> {
                val auroraPhase = if (isForeground) {
                    val inf = rememberInfiniteTransition(label = "auroraPlayer")
                    val p by inf.animateFloat(
                        initialValue = 0f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 12000, easing = LinearEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                        label = "auroraShift",
                    )
                    p
                } else 0.5f

                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRect(
                        color = if (hasArtwork && glassEnabled) bgColor.copy(alpha = 0.54f) else bgColor
                    )
                    if (glassEnabled) {
                        val w = size.width
                        val h = size.height
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    gradStart.copy(alpha = 0.24f),
                                    Color.Transparent,
                                ),
                                center = Offset(w * (0.25f + 0.5f * auroraPhase), h * 0.22f),
                                radius = w * 0.85f,
                            ),
                            radius = w * 0.85f,
                            center = Offset(w * (0.25f + 0.5f * auroraPhase), h * 0.22f),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    gradEnd.copy(alpha = 0.22f),
                                    Color.Transparent,
                                ),
                                center = Offset(w * (0.75f - 0.5f * auroraPhase), h * 0.58f),
                                radius = w * 0.9f,
                            ),
                            radius = w * 0.9f,
                            center = Offset(w * (0.75f - 0.5f * auroraPhase), h * 0.58f),
                        )
                    }
                }
            }
            UiStyle.AIRY_LIGHT -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (hasArtwork && glassEnabled) {
                                Brush.verticalGradient(
                                    listOf(
                                        gradStart.copy(alpha = 0.56f),
                                        bgColor.copy(alpha = 0.68f),
                                        gradEnd.copy(alpha = 0.64f),
                                    )
                                )
                            } else if (gradStart != Color.Transparent) {
                                Brush.verticalGradient(
                                    listOf(
                                        gradStart.copy(alpha = 0.55f),
                                        bgColor,
                                        gradEnd.copy(alpha = 0.45f),
                                    )
                                )
                            } else {
                                androidx.compose.ui.graphics.SolidColor(bgColor)
                            }
                        ),
                )
            }
            UiStyle.WARM_VINYL -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (hasArtwork && glassEnabled) {
                                Brush.radialGradient(
                                    colors = listOf(
                                        gradStart.copy(alpha = 0.42f),
                                        bgColor.copy(alpha = 0.62f),
                                    )
                                )
                            } else if (gradStart != Color.Transparent) {
                                Brush.radialGradient(
                                    colors = listOf(
                                        gradStart.copy(alpha = 0.55f),
                                        bgColor,
                                    )
                                )
                            } else {
                                androidx.compose.ui.graphics.SolidColor(bgColor)
                            }
                        ),
                )
            }
            UiStyle.AMOLED_DARK -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (hasArtwork && glassEnabled) {
                                if (paletteIsDark) Color.Black.copy(alpha = 0.32f)
                                else Color.White.copy(alpha = 0.35f)
                            } else {
                                bgColor
                            }
                        ),
                )
            }
        }

        Column(Modifier.fillMaxSize()) {
            // Top bar: collapse button on the left, and the previously-empty top
            // space now carries the volume slider + discreet audio-output dropdown.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 0.dp),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Collapse Player",
                            tint = TideColors.textPrimary,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                PlayerVolumeAndOutputBar(modifier = Modifier.weight(1f))
                // Small download button (top-right): saves the song's image.
                IconButton(
                    onClick = {
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val saved = downloadArtworkImage(context, s)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                Toast.makeText(
                                    context,
                                    if (saved) "Image saved to Pictures/TideMusic" else "No image found for this song",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "Download image",
                        tint = TideColors.textPrimary.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 11.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })

                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) { page ->
                    if (page == 0) {
                        // Large 1:1 album square: as big as the pager area allows
                        // (width- or height-bound, whichever is smaller) with NO
                        // border, outline or shadow around the image — just the
                        // photo itself. Double-tap still opens the full-view preview.
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val artSize = (minOf(maxWidth, maxHeight) - 4.dp).coerceAtLeast(120.dp)
                            PlayerArtwork(
                                song = s,
                                modifier = Modifier
                                    .size(artSize)
                                    .pointerInput(s.id) {
                                        // Single tap opens the full-view image preview.
                                        detectTapGestures(
                                            onTap = { showPhotoPreview = true },
                                        )
                                    },
                                isPlaying = isPlaying,
                            )
                        }
                    } else {
                        LyricsCanvasView(
                            song = s,
                            positionMs = position.toLong(),
                            onSeek = { controller?.seekTo(it) },
                            canAutoScroll = pagerState.currentPage == 1 && !pagerState.isScrollInProgress && pagerState.currentPageOffsetFraction == 0f,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(vertical = 4.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Animated 2-dot / oval pill indicator in pure white
                Row(
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (i in 0..1) {
                        val isSelected = pagerState.currentPage == i
                        val targetWidth = if (isSelected) 20.dp else 6.dp
                        val widthAnim by animateDpAsState(
                            targetValue = targetWidth,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            label = "indicatorWidth"
                        )
                        val color = if (isSelected) TideColors.textPrimary else TideColors.textPrimary.copy(alpha = 0.35f)

                        Box(
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    scope.launch {
                                        pagerState.animateScrollToPage(i)
                                    }
                                }
                                .padding(horizontal = 3.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(widthAnim)
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(2.5.dp))
                                    .background(color),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = s.title.ifBlank { "Unknown" },
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = TideColors.textPrimary,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(
                            iterations = Int.MAX_VALUE,
                            velocity = 30.dp,
                        ),
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    val artistDisplay = s.artist.orEmptyIfUnknown()
                    if (artistDisplay.isNotEmpty()) {
                        Text(
                            text = artistDisplay,
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp),
                            color = TideColors.textPrimary.copy(alpha = 0.75f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val albumDisplay = s.album.orEmptyIfUnknown()
                    if (albumDisplay.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = albumDisplay,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = TideColors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Clean action row: Like (thumbs-up), Repeat, Shuffle, 3-dot Menu (no clutter!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { viewModel.toggleFavorite(s.id, !isFavorite) }) {
                        // Liked: thumbs-up filled fully in the contrast (primary
                        // text) colour — deliberately NOT the accent highlight.
                        // Not liked: the same thumbs-up as a THICK outline.
                        if (isFavorite) {
                            Icon(
                                imageVector = Icons.Rounded.ThumbUp,
                                contentDescription = "Liked",
                                tint = TideColors.textPrimary,
                            )
                        } else {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_notif_like_outline),
                                contentDescription = "Like",
                                tint = TideColors.textPrimary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            val nextMode = if (repeatMode == Player.REPEAT_MODE_ONE) {
                                Player.REPEAT_MODE_ALL
                            } else {
                                Player.REPEAT_MODE_ONE
                            }
                            repeatMode = nextMode
                            controller?.repeatMode = nextMode
                            ServiceLocator.playbackController.setRepeatMode(nextMode)
                            repeatToast = if (nextMode == Player.REPEAT_MODE_ONE) {
                                "Repeating current song"
                            } else {
                                "Repeating queue"
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (repeatMode == Player.REPEAT_MODE_ONE) {
                                Icons.Rounded.RepeatOne
                            } else {
                                Icons.Rounded.Repeat
                            },
                            contentDescription = if (repeatMode == Player.REPEAT_MODE_ONE) "Repeat current song" else "Repeat queue",
                            tint = if (repeatMode == Player.REPEAT_MODE_ONE) {
                                TideColors.accent
                            } else {
                                TideColors.textPrimary.copy(alpha = 0.9f)
                            },
                        )
                    }
                    // 3-state Shuffle: OFF (Straight) -> QUEUE (Playlist) -> ALL (Shuffle All Library)
                    IconButton(
                        onClick = {
                            val next = ServiceLocator.playbackController.cycleShuffleMode()
                            shuffleToast = when (next) {
                                PlaybackController.ShuffleMode.OFF -> "Straight play (Shuffle off)"
                                PlaybackController.ShuffleMode.QUEUE -> "Shuffling current playlist"
                                PlaybackController.ShuffleMode.ALL -> "Shuffling all songs in library"
                            }
                        },
                    ) {
                        val shuffleRes = when (shuffleMode) {
                            PlaybackController.ShuffleMode.OFF -> R.drawable.ic_notif_shuffle_off
                            PlaybackController.ShuffleMode.QUEUE -> R.drawable.ic_notif_shuffle_on
                            PlaybackController.ShuffleMode.ALL -> R.drawable.ic_notif_shuffle_all
                        }
                        Icon(
                            painter = painterResource(id = shuffleRes),
                            contentDescription = when (shuffleMode) {
                                PlaybackController.ShuffleMode.OFF -> "Straight play"
                                PlaybackController.ShuffleMode.QUEUE -> "Shuffle playlist"
                                PlaybackController.ShuffleMode.ALL -> "Shuffle all"
                            },
                            tint = if (shuffleMode != PlaybackController.ShuffleMode.OFF) TideColors.accent else TideColors.textPrimary.copy(alpha = 0.8f),
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Box {
                        IconButton(onClick = { overflowOpen = true }) {
                            Icon(Icons.Rounded.MoreHoriz, "More", tint = TideColors.textPrimary.copy(alpha = 0.8f))
                        }
                        PlayerOverflowMenu(
                            expanded = overflowOpen,
                            onDismiss = { overflowOpen = false },
                            song = s,
                            onSpeedPitch = { showSpeedDialog = true },
                            onAddToQueue = {
                                viewModel.addToQueue(s)
                                Toast.makeText(context, "Added to queue", Toast.LENGTH_SHORT).show()
                            },
                            onAddToPlaylists = { showPlaylistDialog = true },
                            onSongDetails = { showInfoSheet = true },
                            onShare = { shareSongSafe(context, s) },
                            onRingtone = { setAsRingtoneSafe(context, s) },
                            onDelete = {
                                viewModel.deletePermanently(s.id)
                                Toast.makeText(context, "Deleted", Toast.LENGTH_SHORT).show()
                            },
                            onEqualizer = { onNavigate(com.example.tidemusic.Equalizer) },
                            onSleepTimer = { onNavigate(com.example.tidemusic.SleepTimer) },
                            onSettings = { onNavigate(com.example.tidemusic.Settings) },
                            onEditTags = { showTagEditorDialog = true },
                            onBookmarks = { showBookmarksDialog = true },
                            onAbRepeat = { showAbRepeatDialog = true },
                            onShowLyrics = { showLyricsDialog = true },
                            onDeleteLyrics = { showDeleteLyricsConfirm = true },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Seek bar
                var sliderPosition by remember { mutableStateOf<Float?>(null) }
                val maxDuration = displayDuration.toFloat().coerceAtLeast(1f)
                val currentValue = sliderPosition ?: position.toFloat().coerceIn(0f, maxDuration)
                val fraction = (currentValue / maxDuration).coerceIn(0f, 1f)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatDuration(sliderPosition?.toLong() ?: position),
                        color = TideColors.textPrimary.copy(alpha = 0.8f),
                        fontSize = 13.sp,
                        modifier = Modifier.width(42.dp),
                    )
                    val trackActive = TideColors.textPrimary
                    val trackInactive = TideColors.textPrimary.copy(alpha = 0.25f)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(20.dp)
                            .pointerInput(maxDuration) {
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        sliderPosition = (offset.x / size.width) * maxDuration
                                    },
                                    onDragEnd = {
                                        sliderPosition?.let {
                                            controller?.seekTo(it.toLong())
                                            position = it.toLong()
                                        }
                                        sliderPosition = null
                                    },
                                    onDragCancel = { sliderPosition = null },
                                    onHorizontalDrag = { _, dragAmount ->
                                        val current = sliderPosition ?: position.toFloat()
                                        val delta = (dragAmount / size.width) * maxDuration
                                        sliderPosition = (current + delta).coerceIn(0f, maxDuration)
                                    },
                                )
                            }
                            .pointerInput(maxDuration) {
                                detectTapGestures { offset ->
                                    val tapped = (offset.x / size.width) * maxDuration
                                    controller?.seekTo(tapped.toLong())
                                    position = tapped.toLong()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        val isDragging = sliderPosition != null
                        val animatedThumbRadius by animateDpAsState(
                            targetValue = if (isDragging) 9.dp else 7.dp,
                            label = "playerThumbRadius"
                        )
                        val animatedTrackHeight by animateDpAsState(
                            targetValue = if (isDragging) 4.5.dp else 2.5.dp,
                            label = "playerTrackHeight"
                        )

                        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                            val trackY = size.height / 2f
                            val trackHeight = animatedTrackHeight.toPx()
                            val thumbRadius = animatedThumbRadius.toPx()
                            val activeWidth = size.width * fraction

                            drawLine(
                                color = trackInactive,
                                start = androidx.compose.ui.geometry.Offset(0f, trackY),
                                end = androidx.compose.ui.geometry.Offset(size.width, trackY),
                                strokeWidth = trackHeight,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            )
                            drawLine(
                                color = trackActive,
                                start = androidx.compose.ui.geometry.Offset(0f, trackY),
                                end = androidx.compose.ui.geometry.Offset(activeWidth, trackY),
                                strokeWidth = trackHeight,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            )
                            if (isDragging) {
                                // Slightly highlighted translucent halo around the main circle
                                drawCircle(
                                    color = trackActive.copy(alpha = 0.25f),
                                    radius = thumbRadius + 7.dp.toPx(),
                                    center = androidx.compose.ui.geometry.Offset(activeWidth, trackY),
                                )
                            }
                            drawCircle(
                                color = trackActive,
                                radius = thumbRadius,
                                center = androidx.compose.ui.geometry.Offset(activeWidth, trackY),
                            )
                        }
                    }
                    Text(
                        text = formatDuration(displayDuration),
                        color = TideColors.textPrimary.copy(alpha = 0.8f),
                        fontSize = 13.sp,
                        modifier = Modifier.width(42.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Transport controls: Previous, Play/Pause, Next
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { ServiceLocator.playbackController.previous() },
                        modifier = Modifier.size(50.dp),
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, "Previous", tint = TideColors.textPrimary, modifier = Modifier.size(38.dp))
                    }
                    IconButton(
                        onClick = { ServiceLocator.playbackController.togglePlayPause() },
                        modifier = Modifier.size(72.dp),
                    ) {
                        Icon(
                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            if (isPlaying) "Pause" else "Play",
                            tint = TideColors.textPrimary,
                            modifier = Modifier.size(56.dp),
                        )
                    }
                    IconButton(
                        onClick = { ServiceLocator.playbackController.next() },
                        modifier = Modifier.size(50.dp),
                    ) {
                        Icon(Icons.Rounded.SkipNext, "Next", tint = TideColors.textPrimary, modifier = Modifier.size(38.dp))
                    }
                }

                Spacer(modifier = Modifier.height(25.dp))
            }
        }

        if (showPhotoPreview) {
            PhotoZoomPreview(
                song = s,
                isPlaying = isPlaying,
                onClose = { showPhotoPreview = false },
            )
        }
    }

    if (showInfoSheet) {
        ModalBottomSheet(
            onDismissRequest = { showInfoSheet = false },
            sheetState = infoSheetState,
            containerColor = TideColors.surfaceElevated,
        ) {
            SongInfoContent(
                song = s,
                playbackDurationMs = displayDuration,
                onDone = { showInfoSheet = false },
                onEditTags = {
                    showInfoSheet = false
                    showTagEditorDialog = true
                },
            )
        }
    }

    if (showTagEditorDialog) {
        TagEditorDialog(
            song = s,
            onDismiss = { showTagEditorDialog = false },
            onSave = { title, artist, album ->
                viewModel.updateTags(s.id, title, artist, album)
                scope.launch {
                    com.example.tidemusic.util.FileTagWriter.writeTags(context, s, title, artist, album)
                }
                showTagEditorDialog = false
                Toast.makeText(context, "Tags updated", Toast.LENGTH_SHORT).show()
            },
        )
    }

    if (showBookmarksDialog) {
        BookmarksDialog(
            song = s,
            currentPositionMs = position,
            onSeekTo = { targetMs ->
                controller?.seekTo(targetMs)
                position = targetMs
            },
            onDismiss = { showBookmarksDialog = false },
        )
    }

    if (showLyricsDialog) {
        LyricsDialog(
            song = s,
            onDismiss = { showLyricsDialog = false },
        )
    }

    if (showAbRepeatDialog) {
        ABRepeatDialog(
            currentPos = position,
            pointA = abPointA,
            pointB = abPointB,
            onSetPointA = { ptA ->
                abPointA = ptA
                Toast.makeText(context, "Point A set to ${formatDuration(ptA)}", Toast.LENGTH_SHORT).show()
            },
            onSetPointB = { ptB ->
                abPointB = ptB
                Toast.makeText(context, "Point B set to ${formatDuration(ptB)}", Toast.LENGTH_SHORT).show()
            },
            onClearLoop = {
                abPointA = null
                abPointB = null
                Toast.makeText(context, "A-B loop cleared", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showAbRepeatDialog = false },
        )
    }

    if (showSpeedDialog) {
        androidx.compose.material3.BasicAlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            content = {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(TideColors.surfaceElevated)
                        .padding(24.dp)
                        .width(300.dp),
                ) {
                    Text("Playback Speed & Pitch", style = MaterialTheme.typography.titleMedium, color = TideColors.textPrimary, fontWeight = FontWeight.Bold)
                    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Speed: ${String.format(Locale.US, "%.2f", speedValue)}x", color = TideColors.accent, fontWeight = FontWeight.SemiBold)
                        Slider(
                            value = speedValue,
                            onValueChange = { speedValue = it },
                            valueRange = 0.5f..2.0f,
                            steps = 15,
                            modifier = Modifier.fillMaxWidth(),
                            colors = androidx.compose.material3.SliderDefaults.colors(
                                thumbColor = TideColors.accent,
                                activeTrackColor = TideColors.accent,
                            ),
                        )
                        Text("Pitch: ${String.format(Locale.US, "%.2f", pitchValue)}x", color = TideColors.accent, fontWeight = FontWeight.SemiBold)
                        Slider(
                            value = pitchValue,
                            onValueChange = { pitchValue = it },
                            valueRange = 0.5f..2.0f,
                            steps = 15,
                            modifier = Modifier.fillMaxWidth(),
                            colors = androidx.compose.material3.SliderDefaults.colors(
                                thumbColor = TideColors.accent,
                                activeTrackColor = TideColors.accent,
                            ),
                        )
                    }
                    Row(
                        Modifier.padding(top = 24.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { showSpeedDialog = false }) {
                            Text("Cancel", color = TideColors.textSecondary)
                        }
                        TextButton(
                            onClick = {
                                controller?.playbackParameters = PlaybackParameters(speedValue, pitchValue)
                                showSpeedDialog = false
                            },
                        ) {
                            Text("Apply", color = TideColors.accent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
        )
    }

    if (showDeleteLyricsConfirm) {
        DeleteLyricsConfirmDialog(
            songTitle = s.title.ifBlank { "this song" },
            onConfirm = {
                showDeleteLyricsConfirm = false
                scope.launch {
                    val res = LyricsHelper.deleteAllLyrics(context, s)
                    val msg = when (res) {
                        is DeleteLyricsResult.Deleted -> "Lyrics deleted"
                        DeleteLyricsResult.NoneFound -> "No embedded or attached lyrics found"
                        DeleteLyricsResult.PermissionDenied -> "Could not edit audio file — grant All-Files Access in Folders"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showDeleteLyricsConfirm = false },
        )
    }

    if (showPlaylistDialog) {
        AddToPlaylistDialog(
            song = s,
            headerTitle = null,
            playlists = playlists.filterNot { it.isBuiltIn },
            onDismiss = { showPlaylistDialog = false },
            onAdd = { selectedIds ->
                selectedIds.forEach { id -> viewModel.addSongsToPlaylist(id, listOf(s.id)) }
                showPlaylistDialog = false
                Toast.makeText(context, "Added to playlist(s)", Toast.LENGTH_SHORT).show()
            },
            onCreateNew = { name, existingSelected ->
                existingSelected.forEach { id -> viewModel.addSongsToPlaylist(id, listOf(s.id)) }
                viewModel.createPlaylist(name, listOf(s.id))
                showPlaylistDialog = false
                Toast.makeText(context, "Playlist created & song added", Toast.LENGTH_SHORT).show()
            },
        )
    }
}

@Composable
private fun PlayerOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    song: Song,
    onSpeedPitch: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylists: () -> Unit,
    onShare: () -> Unit,
    onRingtone: () -> Unit,
    onDelete: () -> Unit,
    onEqualizer: () -> Unit,
    onSleepTimer: () -> Unit,
    onSettings: () -> Unit,
    onEditTags: () -> Unit,
    onBookmarks: () -> Unit,
    onAbRepeat: () -> Unit,
    onShowLyrics: () -> Unit,
    onDeleteLyrics: () -> Unit,
    onSongDetails: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lrcPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri: android.net.Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val ok = LyricsHelper.attachLrcFromUri(context, song, uri)
                    android.widget.Toast.makeText(
                        context,
                        if (ok) "Lyrics attached successfully!" else "Could not read lyrics file",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                } catch (e: Exception) {
                    android.widget.Toast.makeText(context, "Failed to attach lyrics: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    CenteredOverflowMenu(
        visible = expanded,
        onDismiss = onDismiss,
        title = "More Options",
    ) {
        CenteredMenuItem(Icons.Rounded.Description, "Add / Embed Lyrics (.lrc)") {
            onDismiss()
            lrcPickerLauncher.launch(arrayOf("*/*", "text/*", "application/octet-stream"))
        }
        CenteredMenuItem(Icons.Rounded.DeleteOutline, "Delete Lyrics") {
            onDismiss()
            onDeleteLyrics()
        }
        CenteredMenuItem(Icons.Rounded.MusicNote, "Show lyrics") {
            onDismiss()
            onShowLyrics()
        }
        CenteredMenuItem(Icons.Rounded.Bookmark, "Bookmarks/Notes") {
            onDismiss()
            onBookmarks()
        }
        CenteredMenuItem(Icons.Rounded.Repeat, "A-B repeat") {
            onDismiss()
            onAbRepeat()
        }
        CenteredMenuItem(Icons.Rounded.Speed, "Play speed and Pitch") {
            onDismiss()
            onSpeedPitch()
        }
        CenteredMenuDivider()
        CenteredMenuItem(Icons.Rounded.Queue, "Add to a queue") {
            onDismiss()
            onAddToQueue()
        }
        CenteredMenuItem(Icons.Rounded.PlaylistAdd, "Add to playlists") {
            onDismiss()
            onAddToPlaylists()
        }
        CenteredMenuItem(Icons.Rounded.Info, "Song details") {
            onDismiss()
            onSongDetails()
        }
        if (com.example.tidemusic.util.SourceUrlHelper.isOpenableWebUrl(song.sourceUrl)) {
            val ytLabel = com.example.tidemusic.util.SourceUrlHelper.labelFor(song.sourceUrl)
            CenteredMenuItem(
                painter = painterResource(id = R.drawable.ic_youtube),
                label = ytLabel,
                tint = TideColors.accent,
            ) {
                onDismiss()
                com.example.tidemusic.util.SourceUrlHelper.open(context, song.sourceUrl)
            }
        }
        CenteredMenuDivider()
        CenteredMenuItem(Icons.Rounded.Edit, "Edit tags") {
            onDismiss()
            onEditTags()
        }
        CenteredMenuItem(Icons.Rounded.Notifications, "Set as ringtone") {
            onDismiss()
            onRingtone()
        }
        CenteredMenuItem(Icons.Rounded.Share, "Share song") {
            onDismiss()
            onShare()
        }
        CenteredMenuItem(Icons.Rounded.Delete, "Delete permanently", destructive = true) {
            onDismiss()
            onDelete()
        }
        CenteredMenuDivider()
        CenteredMenuItem(Icons.Rounded.Equalizer, "Equalizer") {
            onDismiss()
            onEqualizer()
        }
        CenteredMenuItem(Icons.Rounded.Timer, "Sleep Timer") {
            onDismiss()
            onSleepTimer()
        }
        CenteredMenuItem(Icons.Rounded.Settings, "Settings") {
            onDismiss()
            onSettings()
        }
    }
}

@Composable
private fun LyricsDialog(
    song: Song,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.BasicAlertDialog(
        onDismissRequest = onDismiss,
        content = {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(TideColors.surfaceElevated)
                    .padding(24.dp)
                    .width(320.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.MusicNote, null, tint = TideColors.accent)
                    Spacer(Modifier.width(10.dp))
                    Text("Lyrics", style = MaterialTheme.typography.titleMedium, color = TideColors.textPrimary, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "No embedded lyrics found in \"${song.title}\".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TideColors.textSecondary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = TideColors.accent, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
    )
}

@Composable
private fun ABRepeatDialog(
    currentPos: Long,
    pointA: Long?,
    pointB: Long?,
    onSetPointA: (Long) -> Unit,
    onSetPointB: (Long) -> Unit,
    onClearLoop: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.BasicAlertDialog(
        onDismissRequest = onDismiss,
        content = {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(TideColors.surfaceElevated)
                    .padding(24.dp)
                    .width(320.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Repeat, null, tint = TideColors.accent)
                    Spacer(Modifier.width(10.dp))
                    Text("A-B Loop Repeat", style = MaterialTheme.typography.titleMedium, color = TideColors.textPrimary, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Repeat a specific section of the track seamlessly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TideColors.textSecondary,
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Point A: ${pointA?.let { formatDuration(it) } ?: "Not set"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (pointA != null) TideColors.accent else TideColors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    androidx.compose.material3.OutlinedButton(onClick = { onSetPointA(currentPos) }) {
                        Text("Set A (${formatDuration(currentPos)})")
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Point B: ${pointB?.let { formatDuration(it) } ?: "Not set"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (pointB != null) TideColors.accent else TideColors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    androidx.compose.material3.OutlinedButton(onClick = { onSetPointB(currentPos) }) {
                        Text("Set B (${formatDuration(currentPos)})")
                    }
                }
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onClearLoop) {
                        Text("Clear Loop", color = TideColors.error)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Done", color = TideColors.accent, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
    )
}

@Composable
fun SongInfoContent(
    song: Song,
    playbackDurationMs: Long,
    onDone: () -> Unit,
    onEditTags: () -> Unit,
) {
    val context = LocalContext.current
    val dateFmt = remember { SimpleDateFormat("d MMMM yyyy HH:mm", Locale.getDefault()) }
    val fileName = remember(song.filePath, song.title) {
        when {
            song.filePath.isNotBlank() -> java.io.File(song.filePath).name
            song.uri.isNotBlank() -> song.uri.substringAfterLast('/').substringBefore('?')
            else -> "${song.title}.mp3"
        }
    }
    val location = remember(song.filePath) {
        if (song.filePath.isBlank()) "Unknown location"
        else {
            val parent = java.io.File(song.filePath).parent ?: song.filePath
            parent
                .replace("/storage/emulated/0", "Internal Storage")
                .replace("/sdcard", "Internal Storage")
                .trim('/')
                .replace("/", " › ")
                .ifBlank { parent }
        }
    }
    val formatLabel = remember(song.mimeType, fileName) {
        val ext = fileName.substringAfterLast('.', "").uppercase(Locale.getDefault())
        when {
            ext.isNotBlank() -> ext.replaceFirstChar { it.titlecase(Locale.getDefault()) }
            song.mimeType.contains("mpeg", true) -> "Mp3"
            song.mimeType.contains("flac", true) -> "Flac"
            song.mimeType.contains("mp4", true) || song.mimeType.contains("aac", true) -> "M4a"
            song.mimeType.contains("ogg", true) -> "Ogg"
            song.mimeType.isNotBlank() -> song.mimeType.substringAfter('/')
            else -> "Unknown"
        }
    }
    val encoding = remember(formatLabel, song.mimeType) {
        when {
            formatLabel.equals("Mp3", true) || song.mimeType.contains("mpeg", true) -> "MPEG-1 Layer 3"
            formatLabel.equals("Flac", true) -> "FLAC"
            formatLabel.equals("M4a", true) || formatLabel.equals("Aac", true) -> "AAC"
            formatLabel.equals("Ogg", true) -> "Ogg Vorbis"
            formatLabel.equals("Wav", true) -> "PCM"
            else -> song.mimeType.ifBlank { "—" }
        }
    }
    val sizeLabel = remember(song.size) {
        if (song.size <= 0L) "—"
        else {
            val mb = song.size / (1024.0 * 1024.0)
            String.format(Locale.US, "%.2f MB", mb)
        }
    }
    val durMs = if (playbackDurationMs > 0) playbackDurationMs else song.durationMs

    val infoScrollState = rememberScrollState()
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(infoScrollState)
            .verticalScrollbar(infoScrollState)
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Info, null, tint = TideColors.textSecondary)
            Spacer(Modifier.width(8.dp))
            Text("Song info", style = MaterialTheme.typography.titleMedium, color = TideColors.textPrimary)
        }
        Spacer(Modifier.height(16.dp))

        InfoBlock("File name", fileName)
        InfoBlock("Location", location)
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = TideColors.outline)
        InfoBlock("Title", song.title.ifBlank { "—" })
        InfoBlock("Album", song.album.ifBlank { "[unknown]" })
        InfoBlock("Artist", song.artist.ifBlank { "[unknown]" })
        InfoBlock("Album-Artist", song.artist.ifBlank { "[unknown]" })
        InfoBlock("Composer", "[unknown]")
        InfoBlock("Genre", "[unknown]")
        InfoBlock("Track number", song.trackNumber.toString())
        InfoBlock("Disc number", song.discNumber.coerceAtLeast(1).toString())
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = TideColors.outline)
        InfoBlock("Duration", formatDuration(durMs))
        InfoBlock(
            "Bitrate",
            if (song.bitrate > 0) "${song.bitrate} kbps" else "—",
        )
        InfoBlock(
            "Sample rate",
            if (song.sampleRate > 0) "${song.sampleRate} Hz" else "—",
        )
        InfoBlock("Bits per sample", "16")
        InfoBlock("Format", formatLabel)
        InfoBlock("Encoding", encoding)
        InfoBlock("Channels", "Stereo")
        InfoBlock("Size", sizeLabel)
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = TideColors.outline)
        InfoBlock(
            "Date added to library",
            if (song.dateAdded > 0) dateFmt.format(Date(song.dateAdded * (if (song.dateAdded < 10_000_000_000L) 1000 else 1))) else "—",
        )
        InfoBlock(
            "Date modified",
            if (song.dateModified > 0) dateFmt.format(Date(song.dateModified * (if (song.dateModified < 10_000_000_000L) 1000 else 1))) else "—",
        )
        InfoBlock(
            "Date last played",
            song.lastPlayedTimestamp?.let { ts ->
                dateFmt.format(Date(ts * (if (ts < 10_000_000_000L) 1000 else 1)))
            } ?: "—",
        )
        InfoBlock(
            "Played",
            when {
                song.playCount <= 0 -> "Never"
                song.playCount == 1 -> "1 time before"
                else -> "${song.playCount} times before"
            },
        )
        if (song.filePath.isNotBlank()) {
            InfoBlock("Full path", song.filePath)
        }
        if (song.uri.isNotBlank()) {
            InfoBlock("URI", song.uri)
        }

        if (com.example.tidemusic.util.SourceUrlHelper.isOpenableWebUrl(song.sourceUrl)) {
            // Downloaded song: prominent source button (YouTube icon in theme colour)
            // that opens the original page this track was downloaded from.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(TideColors.accent.copy(alpha = 0.14f))
                    .clickable {
                        com.example.tidemusic.util.SourceUrlHelper.open(context, song.sourceUrl)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_youtube),
                    contentDescription = com.example.tidemusic.util.SourceUrlHelper.labelFor(song.sourceUrl),
                    tint = TideColors.accent,
                    modifier = Modifier.size(26.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = com.example.tidemusic.util.SourceUrlHelper.labelFor(song.sourceUrl),
                        color = TideColors.accent,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = song.sourceUrl,
                        color = TideColors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 16.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onEditTags) {
                Text("EDIT TAGS", color = TideColors.accent, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = onDone) {
                Text("DONE", color = TideColors.accent, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun InfoBlock(label: String, value: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = TideColors.textPrimary, fontWeight = FontWeight.SemiBold)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = TideColors.textSecondary)
    }
}

@Composable
fun DeleteLyricsConfirmDialog(
    songTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.BasicAlertDialog(
        onDismissRequest = onDismiss,
        content = {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(TideColors.surfaceElevated)
                    .padding(24.dp)
                    .width(300.dp),
            ) {
                Text(
                    text = "Delete Lyrics?",
                    style = MaterialTheme.typography.titleMedium,
                    color = TideColors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Remove embedded audio lyrics and any attached .lrc/.vtt/.srt lyrics files for \"$songTitle\"?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TideColors.textSecondary,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("CANCEL", color = TideColors.textSecondary)
                    }
                    TextButton(onClick = onConfirm) {
                        Text("DELETE", color = TideColors.textPrimary, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
    )
}

@Composable
fun AddToPlaylistDialog(
    song: Song? = null,
    headerTitle: String? = null,
    playlists: List<Playlist>,
    onDismiss: () -> Unit,
    onAdd: (Set<Long>) -> Unit,
    onCreateNew: (String, Set<Long>) -> Unit,
) {
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var showNewName by remember { mutableStateOf(playlists.isEmpty()) }
    var newName by remember { mutableStateOf("") }

    androidx.compose.material3.BasicAlertDialog(
        onDismissRequest = onDismiss,
        content = {
            Column(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(TideColors.surfaceElevated)
                    .padding(20.dp)
                    .width(320.dp)
                    .heightIn(max = 480.dp),
            ) {
                Text(
                    headerTitle ?: song?.title.orEmpty(),
                    style = MaterialTheme.typography.titleSmall,
                    color = TideColors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                Text("Add to playlists", style = MaterialTheme.typography.titleMedium, color = TideColors.accent)
                Spacer(Modifier.height(8.dp))
                val playlistScrollState = rememberScrollState()
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(playlistScrollState)
                        .verticalScrollbar(playlistScrollState),
                ) {
                    playlists.forEach { pl ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selected = if (pl.id in selected) selected - pl.id else selected + pl.id
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = pl.id in selected,
                                onCheckedChange = {
                                    selected = if (it) selected + pl.id else selected - pl.id
                                },
                            )
                            Text(pl.name, color = TideColors.textPrimary, modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                    if (playlists.isEmpty()) {
                        Text(
                            "No playlists yet — enter a name below to create one.",
                            color = TideColors.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
                if (showNewName) {
                    androidx.compose.material3.OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("New playlist name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                } else {
                    TextButton(onClick = { showNewName = true }) {
                        Text("+  Create New Playlist", color = TideColors.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("CANCEL", color = TideColors.textSecondary)
                    }
                    val canConfirm = (showNewName && newName.isNotBlank()) || selected.isNotEmpty()
                    TextButton(
                        enabled = canConfirm,
                        onClick = {
                            if (showNewName && newName.isNotBlank()) {
                                onCreateNew(newName.trim(), selected)
                            } else if (selected.isNotEmpty()) {
                                onAdd(selected)
                            }
                        },
                    ) {
                        Text(
                            text = if (showNewName && newName.isNotBlank()) "CREATE & ADD" else "ADD",
                            color = if (canConfirm) TideColors.accent else TideColors.textSecondary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        },
    )
}

@Composable
fun AddToPlaylistDialog(
    song: Song,
    playlists: List<Playlist>,
    onDismiss: () -> Unit,
    onAdd: (Set<Long>) -> Unit,
    onCreateNew: (String) -> Unit,
) {
    AddToPlaylistDialog(
        song = song,
        headerTitle = null,
        playlists = playlists,
        onDismiss = onDismiss,
        onAdd = onAdd,
        onCreateNew = { name, existingSelected ->
            existingSelected.forEach { _ -> }
            onCreateNew(name)
        },
    )
}

@Composable
fun LyricsCanvasView(
    song: Song,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    canAutoScroll: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var lyrics by remember(song.id) { mutableStateOf<SongLyrics?>(null) }
    var isLoading by remember(song.id) { mutableStateOf(true) }
    var allowVerticalScroll by remember { mutableStateOf(true) }
    val lyricsVersion by LyricsHelper.lyricsVersion.collectAsState()

    LaunchedEffect(song.id, lyricsVersion) {
        isLoading = true
        lyrics = LyricsHelper.loadLyrics(song)
        isLoading = false
    }

    Box(
        modifier = modifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .pointerInput(Unit) {
                // Early Initial-pass directional arbiter so natural/diagonal right swipes yield
                // vertical LazyColumn scroll before touchSlop locks it, letting HorizontalPager
                // smoothly transition back to Album Cover 1:1 with the finger.
                awaitEachGesture {
                    allowVerticalScroll = true
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val startPos = down.position
                    val slopPx = viewConfiguration.touchSlop
                    val commitHorizontalPx = (slopPx * 0.45f).coerceAtLeast(3.dp.toPx())
                    val commitVerticalPx = slopPx * 1.15f
                    var lockedAxis = 0 // 0 = undecided, 1 = horizontal, 2 = vertical
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val activePointers = event.changes.filter { it.pressed }
                        if (activePointers.isEmpty()) break
                        if (lockedAxis == 0) {
                            val pt = event.changes.firstOrNull { it.id == down.id } ?: activePointers.first()
                            val dx = pt.position.x - startPos.x
                            val dy = pt.position.y - startPos.y
                            val absDx = kotlin.math.abs(dx)
                            val absDy = kotlin.math.abs(dy)
                            if (dx > commitHorizontalPx && absDx >= absDy * 0.72f) {
                                lockedAxis = 1
                                allowVerticalScroll = false
                            } else if (absDx > commitHorizontalPx * 1.25f && absDx > absDy * 1.1f) {
                                lockedAxis = 1
                                allowVerticalScroll = false
                            } else if (absDy > commitVerticalPx && absDy > absDx * 1.35f) {
                                lockedAxis = 2
                                allowVerticalScroll = true
                            }
                        }
                    }
                    allowVerticalScroll = true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val currentLyrics = lyrics
        if (isLoading) {
            CircularProgressIndicator(
                color = TideColors.accent,
                modifier = Modifier.size(32.dp),
                strokeWidth = 2.dp,
            )
        } else if (currentLyrics == null || currentLyrics.isEmpty) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(16.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = TideColors.textSecondary.copy(alpha = 0.5f),
                    modifier = Modifier.size(36.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "No lyrics found",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TideColors.textSecondary,
                )
            }
        } else if (currentLyrics.isSynced) {
            val listState = rememberLazyListState()
            val activeIndex = remember(positionMs, currentLyrics.lines) {
                val idx = currentLyrics.lines.indexOfLast { it.timestampMs <= positionMs }
                if (idx >= 0) idx else 0
            }

            // Automatically scroll to center active lyric as song plays or seeks (only when lyrics view is steady and active)
            LaunchedEffect(activeIndex, listState.isScrollInProgress, canAutoScroll) {
                if (canAutoScroll && !listState.isScrollInProgress && activeIndex in currentLyrics.lines.indices) {
                    try {
                        listState.animateScrollToItem(
                            index = activeIndex,
                            scrollOffset = 0,
                        )
                    } catch (_: Exception) {}
                }
            }

            BoxWithConstraints(Modifier.fillMaxSize()) {
                val verticalCenterPadding = (maxHeight / 2 - 32.dp).coerceAtLeast(16.dp)

                LazyColumn(
                    state = listState,
                    userScrollEnabled = allowVerticalScroll,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = verticalCenterPadding, bottom = verticalCenterPadding),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    itemsIndexed(currentLyrics.lines, key = { index, item -> "${index}_${item.timestampMs}" }) { index, line ->
                        val isActive = index == activeIndex
                        val lyricTextPrimary = TideColors.textPrimary
                        val textColor by androidx.compose.animation.animateColorAsState(
                            targetValue = if (isActive) lyricTextPrimary else lyricTextPrimary.copy(alpha = 0.38f),
                            animationSpec = tween(durationMillis = 280),
                            label = "lyricColor"
                        )

                        Text(
                            text = line.text,
                            style = if (isActive) {
                                MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    lineHeight = 36.sp,
                                )
                            } else {
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 17.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 28.sp,
                                )
                            },
                            color = textColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { onSeek(line.timestampMs) }
                                )
                                .padding(vertical = 4.dp, horizontal = 12.dp),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        } else {
            // Plain text unsynchronized lyrics with generous readable typography
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                userScrollEnabled = allowVerticalScroll,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(currentLyrics.plainLines) { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 18.sp,
                            lineHeight = 28.sp,
                        ),
                        color = TideColors.textPrimary.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

private fun outputKindLabel(device: com.example.tidemusic.playback.AudioOutputDevice): String =
    when {
        device.isSpeaker -> "Phone speaker"
        device.isBluetooth -> "Bluetooth"
        device.type == android.media.AudioDeviceInfo.TYPE_USB_DEVICE ||
            device.type == android.media.AudioDeviceInfo.TYPE_USB_ACCESSORY ||
            device.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET -> "USB audio"
        device.type == android.media.AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        device.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            device.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired"
        else -> "Audio output"
    }

private fun outputIconFor(device: com.example.tidemusic.playback.AudioOutputDevice): ImageVector = when {
    device.isSpeaker -> Icons.Rounded.Speaker
    device.isBluetooth -> Icons.Rounded.Bluetooth
    device.type == android.media.AudioDeviceInfo.TYPE_USB_DEVICE ||
        device.type == android.media.AudioDeviceInfo.TYPE_USB_ACCESSORY ||
        device.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET ||
        device.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
        device.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> Icons.Rounded.Headphones
    else -> Icons.Rounded.Speaker
}

/**
 * Thin volume slider styled exactly like the playback seek bar below: a hairline
 * track at rest that grows — slightly longer (drawn end-insets collapse), thicker
 * track and a larger thumb with a soft halo — while the finger is down, then
 * settles back thin on release (spring-animated). No percentage readout.
 *
 * Gesture handling is a single manual awaitEachGesture loop using ABSOLUTE
 * finger positions (no delta accumulation, no competing tap/drag detectors, and
 * the length growth is draw-only so the hit mapping never shifts mid-drag) —
 * this keeps tracking perfectly smooth with no jumps or stuck steps.
 */
@Composable
private fun PlayerVolumeThinSlider(
    volume: Int,
    volumeMax: Int,
    onVolume: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pressed by remember { mutableStateOf(false) }
    val maxF = volumeMax.coerceAtLeast(1)
    val fraction = (volume.toFloat() / maxF.toFloat()).coerceIn(0f, 1f)
    val onVolumeState by androidx.compose.runtime.rememberUpdatedState(onVolume)

    val trackHeight by animateDpAsState(
        targetValue = if (pressed) 5.dp else 2.5.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "volumeTrackHeight",
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (pressed) 8.5.dp else 6.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "volumeThumbRadius",
    )
    // Draw-only end inset: track looks shorter at rest and grows in length when
    // pressed. Hit mapping always uses the FULL width, so this never shifts
    // the value under the finger mid-gesture.
    val drawInset by animateDpAsState(
        targetValue = if (pressed) 0.dp else 10.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "volumeDrawInset",
    )

    Box(
        modifier = modifier.height(30.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(maxF) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        pressed = true
                        fun volumeAt(x: Float): Int =
                            (x / size.width.coerceAtLeast(1) * maxF).let { kotlin.math.round(it).toInt() }.coerceIn(0, maxF)
                        onVolumeState(volumeAt(down.position.x))
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) break
                            onVolumeState(volumeAt(change.position.x))
                        }
                        pressed = false
                    }
                },
        ) {
            val trackActive = TideColors.textPrimary
            val trackInactive = TideColors.textPrimary.copy(alpha = 0.25f)
            androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                val insetPx = drawInset.toPx()
                val innerW = (size.width - 2f * insetPx).coerceAtLeast(0f)
                val trackY = size.height / 2f
                val th = trackHeight.toPx()
                val tr = thumbRadius.toPx()
                val activeEndX = insetPx + innerW * fraction
                drawLine(
                    color = trackInactive,
                    start = androidx.compose.ui.geometry.Offset(insetPx, trackY),
                    end = androidx.compose.ui.geometry.Offset(insetPx + innerW, trackY),
                    strokeWidth = th,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
                drawLine(
                    color = trackActive,
                    start = androidx.compose.ui.geometry.Offset(insetPx, trackY),
                    end = androidx.compose.ui.geometry.Offset(activeEndX, trackY),
                    strokeWidth = th,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
                if (pressed) {
                    drawCircle(
                        color = trackActive.copy(alpha = 0.22f),
                        radius = tr + 6.dp.toPx(),
                        center = androidx.compose.ui.geometry.Offset(activeEndX, trackY),
                    )
                }
                drawCircle(
                    color = trackActive,
                    radius = tr,
                    center = androidx.compose.ui.geometry.Offset(activeEndX, trackY),
                )
            }
        }
    }
}

/**
 * Saves the song's embedded/external artwork image (full resolution bytes)
 * into Pictures/TideMusic and indexes it. Returns false when the song has
 * no real image (only the vinyl placeholder would exist).
 */
private fun downloadArtworkImage(context: Context, song: Song): Boolean {
    return try {
        var bytes = com.example.tidemusic.util.AudioArtworkFetcher.extractEmbeddedPicture(
            song.filePath, song.uri, context
        )
        val artworkUriStr = song.artworkUri.orEmpty()
        if ((bytes == null || bytes.isEmpty()) && artworkUriStr.isNotBlank()) {
            bytes = try {
                val uri = android.net.Uri.parse(artworkUriStr)
                if (artworkUriStr.startsWith("file://")) {
                    java.io.File(uri.path.orEmpty()).takeIf { it.exists() }?.readBytes()
                } else {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }
            } catch (_: Exception) {
                null
            }
        }
        val imageBytes = bytes?.takeIf { it.isNotEmpty() } ?: return false
        val ext = when {
            imageBytes.size > 2 && imageBytes[0] == 0xFF.toByte() && imageBytes[1] == 0xD8.toByte() -> "jpg"
            imageBytes.size > 3 && imageBytes[0] == 0x89.toByte() && imageBytes[1] == 0x50.toByte() -> "png"
            else -> "jpg"
        }
        val safeTitle = song.title.ifBlank { "artwork" }
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim().take(80).ifBlank { "artwork" }
        val dir = java.io.File(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES),
            "TideMusic",
        )
        if (!dir.exists()) dir.mkdirs()
        val out = java.io.File(dir, "$safeTitle.$ext")
        out.writeBytes(imageBytes)
        android.media.MediaScannerConnection.scanFile(context, arrayOf(out.absolutePath), arrayOf("image/*"), null)
        true
    } catch (_: Exception) {
        false
    }
}

/**
 * Top-of-player bar filling the previously empty space next to the collapse button:
 * a thin music-volume slider (synced with the hardware volume keys) and a small,
 * discreet but readable audio-output dropdown — Auto, or one specific output
 * (speaker even while Bluetooth is connected, a Bluetooth set, wired/USB).
 * Android can only route one stream to one output at a time, so no
 * "all devices at once" option is offered.
 */
@Composable
private fun PlayerVolumeAndOutputBar(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val manager = ServiceLocator.playbackController.audioOutputManager
    val devices by manager.devices.collectAsState()
    val selection by manager.selection.collectAsState()

    var volumeMax by remember { mutableIntStateOf(manager.musicVolumeMax()) }
    var volume by remember { mutableIntStateOf(manager.musicVolume()) }
    var outputMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        manager.refreshDevices()
        volumeMax = manager.musicVolumeMax()
        volume = manager.musicVolume()
    }

    DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, intent: Intent?) {
                if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                    volumeMax = manager.musicVolumeMax()
                    volume = manager.musicVolume()
                }
            }
        }
        val filter = android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, android.content.Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter)
            }
        } catch (_: Exception) {}
        onDispose {
            try { context.unregisterReceiver(receiver) } catch (_: Exception) {}
        }
    }

    val volumeFraction = if (volumeMax > 0) volume.toFloat() / volumeMax.toFloat() else 0f
    val volumeIcon = when {
        volume <= 0 -> Icons.Rounded.VolumeOff
        volumeFraction < 0.5f -> Icons.Rounded.VolumeDown
        else -> Icons.Rounded.VolumeUp
    }

    val effectiveDevice = devices.firstOrNull { it.isBluetooth } ?: devices.firstOrNull { it.isSpeaker }
    val chipText = when (selection.mode) {
        com.example.tidemusic.playback.AudioOutputMode.AUTO ->
            effectiveDevice?.label?.takeIf { it.isNotBlank() } ?: "Auto"
        com.example.tidemusic.playback.AudioOutputMode.DEVICE ->
            devices.firstOrNull { it.key == selection.deviceKey }?.label ?: selection.label
    }
    val chipIcon = when (selection.mode) {
        com.example.tidemusic.playback.AudioOutputMode.DEVICE ->
            devices.firstOrNull { it.key == selection.deviceKey }?.let { outputIconFor(it) } ?: Icons.Rounded.Speaker
        com.example.tidemusic.playback.AudioOutputMode.AUTO ->
            effectiveDevice?.let { outputIconFor(it) } ?: Icons.Rounded.Speaker
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = volumeIcon,
            contentDescription = "Volume",
            tint = TideColors.textPrimary.copy(alpha = 0.75f),
            modifier = Modifier.size(18.dp),
        )
        PlayerVolumeThinSlider(
            volume = volume,
            volumeMax = volumeMax,
            onVolume = { next ->
                val clamped = next.coerceIn(0, volumeMax)
                volume = clamped
                manager.setMusicVolume(clamped)
            },
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp),
        )

        // Discreet output dropdown chip.
        Box {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(TideColors.surfaceElevated.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { outputMenuOpen = true }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = chipIcon,
                    contentDescription = "Audio output",
                    tint = TideColors.textPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = chipText,
                    color = TideColors.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 104.dp),
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Choose audio output",
                    tint = TideColors.textPrimary.copy(alpha = 0.75f),
                    modifier = Modifier.size(16.dp),
                )
            }

            DropdownMenu(
                expanded = outputMenuOpen,
                onDismissRequest = { outputMenuOpen = false },
                containerColor = TideColors.surfaceElevated,
            ) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text("Auto", color = TideColors.textPrimary, fontWeight = FontWeight.SemiBold)
                            Text(
                                "System default — Bluetooth when connected",
                                color = TideColors.textSecondary,
                                fontSize = 11.sp,
                            )
                        }
                    },
                    leadingIcon = {
                        Icon(Icons.Rounded.Speaker, null, tint = TideColors.textSecondary, modifier = Modifier.size(20.dp))
                    },
                    trailingIcon = if (selection.mode == com.example.tidemusic.playback.AudioOutputMode.AUTO) {
                        { Icon(Icons.Rounded.Check, null, tint = TideColors.accent, modifier = Modifier.size(18.dp)) }
                    } else null,
                    onClick = {
                        manager.clearSelection()
                        outputMenuOpen = false
                    },
                )
                HorizontalDivider(color = TideColors.outline)

                if (devices.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("No audio outputs found", color = TideColors.textSecondary) },
                        onClick = { outputMenuOpen = false },
                    )
                }
                devices.forEach { device ->
                    val isChosen = selection.mode == com.example.tidemusic.playback.AudioOutputMode.DEVICE &&
                        selection.deviceKey == device.key
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(device.label, color = TideColors.textPrimary, fontWeight = FontWeight.SemiBold)
                                Text(outputKindLabel(device), color = TideColors.textSecondary, fontSize = 11.sp)
                            }
                        },
                        leadingIcon = {
                            Icon(outputIconFor(device), null, tint = TideColors.textSecondary, modifier = Modifier.size(20.dp))
                        },
                        trailingIcon = if (isChosen) {
                            { Icon(Icons.Rounded.Check, null, tint = TideColors.accent, modifier = Modifier.size(18.dp)) }
                        } else null,
                        onClick = {
                            manager.selectDevice(device)
                            outputMenuOpen = false
                        },
                    )
                }
            }
        }
    }
}

/** Full-screen zoomable photo preview with pinch-to-zoom, pan, black background, and close cross. */
@Composable
fun PhotoZoomPreview(
    song: Song,
    isPlaying: Boolean = true,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    val artworkModel = remember(song.id, song.filePath, song.uri, song.dateModified) {
        com.example.tidemusic.util.SongArtworkRequest(
            songId = song.id,
            filePath = song.filePath,
            uriString = song.uri,
            dateModified = song.dateModified,
        )
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var imageSuccess by remember(song.id) { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.94f))
            .zIndex(100f)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 5f)
                    scale = newScale
                    if (newScale > 1f) {
                        val maxOffsetX = (size.width * (newScale - 1f)) / 2f
                        val maxOffsetY = (size.height * (newScale - 1f)) / 2f
                        offsetX = (offsetX + pan.x * newScale).coerceIn(-maxOffsetX, maxOffsetX)
                        offsetY = (offsetY + pan.y * newScale).coerceIn(-maxOffsetY, maxOffsetY)
                    } else {
                        offsetX = 0f
                        offsetY = 0f
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.2f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            scale = 2.5f
                        }
                    },
                    onTap = { /* absorb single tap inside preview */ },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = artworkModel,
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                    translationY = offsetY
                },
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            onState = { state ->
                imageSuccess = state is coil3.compose.AsyncImagePainter.State.Success
            },
        )

        if (!imageSuccess) {
            com.example.tidemusic.ui.common.VinylDiscPlaceholder(
                modifier = Modifier
                    .size(280.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    },
                spinning = isPlaying,
            )
        }

        IconButton(
            onClick = {
                scale = 1f
                offsetX = 0f
                offsetY = 0f
                onClose()
            },
            modifier = Modifier
                .statusBarsPadding()
                .align(Alignment.TopEnd)
                .padding(16.dp)
                .size(44.dp)
                .background(Color.Black.copy(alpha = 0.5f), shape = CircleShape),
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close preview",
                tint = Color.White,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}
