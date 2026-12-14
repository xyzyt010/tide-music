package com.example.tidemusic.playback

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.example.tidemusic.domain.LibraryRepository
import com.example.tidemusic.domain.Song
import com.example.tidemusic.util.AudioArtworkFetcher
import com.example.tidemusic.util.PlaceholderArt
import com.example.tidemusic.util.orUnknown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/**
 * Bridges the Room-backed queue with the ExoPlayer instance owned by [PlaybackService].
 *
 * All operations are crash-proof with boundary checking and safe try-catch blocks.
 * Continuously persists playback state (queue IDs, active song index, seek position) to
 * SharedPreferences so the queue & playback state remain preserved across app restarts and updates.
 */
class PlaybackController constructor(
    private val context: Context,
    private val repository: LibraryRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secureRandom = java.security.SecureRandom()
    private val recentPlayedSongIds = ArrayDeque<Long>()
    private var lastPlayedMediaId: Long? = null
    private var saveStateJob: kotlinx.coroutines.Job? = null
    private var shuffleAllJob: kotlinx.coroutines.Job? = null
    private var pendingQueueAction: (() -> Unit)? = null
    private var consecutiveErrorCount = 0
    private val failedSongIdsInSession = HashSet<Long>()
    private var lastSavedQueueKey: String? = null
    private var lastSavedQueueIdsHash: Int = 0
    @Volatile var needsRelaunchQueueRefresh: Boolean = false
        private set
    @Volatile var taskRemovedByUser: Boolean = false
        internal set
    private var isReplenishingDeck = false
    private var player: Player? = null

    /** Audio-output routing (speaker / Bluetooth / wired / all-at-once) for the player screen. */
    val audioOutputManager: AudioOutputManager by lazy { AudioOutputManager(context) }

    fun markAppUiLaunched() {
        taskRemovedByUser = false
        if (player?.isPlaying != true) {
            needsRelaunchQueueRefresh = true
        }
    }

    fun markRestoredFreshQueueForLaunch() {
        needsRelaunchQueueRefresh = false
    }

    private fun recordRecentPlayed(id: Long) {
        synchronized(recentPlayedSongIds) {
            recentPlayedSongIds.remove(id)
            recentPlayedSongIds.addLast(id)
            while (recentPlayedSongIds.size > 50) {
                recentPlayedSongIds.removeFirst()
            }
        }
    }

    private fun getRecentIndicesForPlayer(p: Player): Set<Int> {
        val count = p.mediaItemCount
        if (count <= 1) return emptySet()
        val set = HashSet<Int>()
        val recentSnapshot = synchronized(recentPlayedSongIds) { recentPlayedSongIds.toList() }
        val windowSize = (count * 0.5f).toInt().coerceIn(1, 30)
        val recentSet = recentSnapshot.takeLast(windowSize).toSet()
        for (i in 0 until count) {
            val mId = p.getMediaItemAt(i).mediaId.toLongOrNull()
            if (mId != null && recentSet.contains(mId)) {
                set.add(i)
            }
        }
        return set
    }

    fun applyHardwareEntropyShuffle(
        p: Player,
        fixedFirstIndex: Int? = null,
        avoidFirstIndex: Int? = null,
        sequentialTraversal: Boolean = false,
    ): androidx.media3.exoplayer.source.ShuffleOrder {
        val exo = p as? androidx.media3.exoplayer.ExoPlayer
        val count = p.mediaItemCount
        val seed = HardwareEntropyShuffle.sampleHardwareSeed(context)
        val order = if (sequentialTraversal && count > 0) {
            val seq = IntArray(count) { it }
            androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(seq, seed)
        } else {
            HardwareEntropyShuffle.createShuffleOrder(
                count = count,
                fixedFirstIndex = fixedFirstIndex,
                avoidFirstIndex = avoidFirstIndex,
                seed = seed
            )
        }
        exo?.setShuffleOrder(order)
        return order
    }

    /**
     * Builds a physically hardware-shuffled song order with [frontSong] placed first at index 0.
     * Avoids starting the remainder with [recentTailIds] when possible and excludes known-bad IDs
     * unless no working alternatives exist.
     */
    fun buildShuffledQueueAroundSong(
        candidates: List<Song>,
        frontSong: Song?,
    ): List<Song> {
        if (candidates.isEmpty()) return emptyList()
        val playable = candidates.filter { it.id !in failedSongIdsInSession }
            .ifEmpty { candidates }
        val chosenFront = frontSong?.takeIf { f -> playable.any { it.id == f.id } } ?: run {
            val recentSnapshot = synchronized(recentPlayedSongIds) { recentPlayedSongIds.toSet() }
            val fresh = playable.filter { it.id !in recentSnapshot }.ifEmpty { playable }
            val seed = HardwareEntropyShuffle.sampleHardwareSeed(context)
            fresh[java.util.Random(seed).nextInt(fresh.size)]
        }
        val others = playable.filter { it.id != chosenFront.id }
        if (others.isEmpty()) return listOf(chosenFront)

        val recentTail = synchronized(recentPlayedSongIds) { recentPlayedSongIds.takeLast(minOf(3, others.size - 1)).toSet() }
        val avoidIdx = others.indexOfFirst { it.id in recentTail }.takeIf { it >= 0 }
        val seed = HardwareEntropyShuffle.sampleHardwareSeed(context)
        val perm = HardwareEntropyShuffle.buildPermutation(
            count = others.size,
            fixedFirstIndex = null,
            avoidFirstIndex = avoidIdx,
            seed = seed,
        )
        val result = ArrayList<Song>(others.size + 1)
        result.add(chosenFront)
        for (idx in perm) {
            result.add(others[idx])
        }
        return result
    }

    val audioSessionId: Int
        get() = (player as? androidx.media3.exoplayer.ExoPlayer)?.audioSessionId ?: 0

    val isPlaying: Boolean
        get() = player?.isPlaying == true

    val currentTitle: String?
        get() = player?.currentMediaItem?.mediaMetadata?.title?.toString()

    val currentArtist: String?
        get() = player?.currentMediaItem?.mediaMetadata?.artist?.toString()

    val currentPosition: Long
        get() = player?.currentPosition?.coerceAtLeast(0L) ?: 0L

    val duration: Long
        get() = player?.duration?.coerceAtLeast(0L) ?: 0L

    val currentMediaId: Long?
        get() = player?.currentMediaItem?.mediaId?.toLongOrNull()

    val mediaItemCount: Int
        get() = player?.mediaItemCount ?: 0

    private val _currentPlayingSongId = MutableStateFlow<Long?>(null)
    val currentPlayingSongId: StateFlow<Long?> = _currentPlayingSongId.asStateFlow()

    private val _isPlayingState = MutableStateFlow(false)
    val isPlayingState: StateFlow<Boolean> = _isPlayingState.asStateFlow()

    enum class ShuffleMode(val value: Int) {
        OFF(0),      // Straight / sequential play
        QUEUE(1),    // Shuffle within current playlist / queue
        ALL(2);      // Shuffle all songs from library

        companion object {
            fun fromValue(value: Int): ShuffleMode = entries.firstOrNull { it.value == value } ?: OFF
        }
    }

    private fun readInitialShuffleMode(): ShuffleMode {
        val prefs = context.getSharedPreferences("playback_state", Context.MODE_PRIVATE)
        val savedShuffleInt = prefs.getInt(
            "shuffle_mode_int",
            if (prefs.getBoolean("shuffle_mode_enabled", false)) ShuffleMode.QUEUE.value else ShuffleMode.OFF.value
        )
        return ShuffleMode.fromValue(savedShuffleInt)
    }

    private val _shuffleModeState = MutableStateFlow(readInitialShuffleMode())
    val shuffleModeState: StateFlow<ShuffleMode> = _shuffleModeState.asStateFlow()

    private val _isShuffleEnabledState = MutableStateFlow(_shuffleModeState.value != ShuffleMode.OFF)
    val isShuffleEnabledState: StateFlow<Boolean> = _isShuffleEnabledState.asStateFlow()

    private val _playerState = MutableStateFlow<Player?>(null)
    val playerState: StateFlow<Player?> = _playerState.asStateFlow()

    val hasPendingQueueAction: Boolean
        get() = pendingQueueAction != null

    fun toggleFavoriteCurrentSong(onResult: ((Boolean) -> Unit)? = null) {
        val id = currentMediaId ?: return
        ioScope.launch {
            try {
                val next = repository.toggleFavorite(id)
                if (onResult != null) {
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        onResult(next)
                    }
                }
            } catch (e: Exception) {
                Log.e("PlaybackController", "Error toggling favorite", e)
            }
        }
    }

    fun checkIsFavorite(songId: Long, callback: (Boolean) -> Unit) {
        ioScope.launch {
            try {
                val isFav = repository.getSong(songId)?.isFavorite == true
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    callback(isFav)
                }
            } catch (e: Exception) {
                Log.e("PlaybackController", "Error checking favorite", e)
            }
        }
    }

    fun ensureServiceStarted() {
        try {
            val intent = Intent(context, PlaybackService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    context.startService(intent)
                } catch (e: IllegalStateException) {
                    ContextCompat.startForegroundService(context, intent)
                }
            } else {
                context.startService(intent)
            }
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error starting PlaybackService", e)
        }
    }

    fun playPause() {
        togglePlayPause()
    }

    suspend fun isCurrentSongFavorite(): Boolean {
        val id = currentMediaId ?: return false
        return repository.getSong(id)?.isFavorite == true
    }

    /** Bound during [PlaybackService.onCreate]; released during onDestroy. */
    fun attachPlayer(p: Player) {
        if (player === p) return
        try {
            player?.removeListener(listener)
        } catch (_: Exception) {}
        player = p
        _playerState.value = p
        try {
            // Sync saved shuffle state onto the new ExoPlayer BEFORE attaching the listener
            // so ExoPlayer's initial false flag never clobbers persisted ShuffleMode.ALL / QUEUE.
            val targetShuffleMode = _shuffleModeState.value
            val shouldShuffle = targetShuffleMode != ShuffleMode.OFF
            p.shuffleModeEnabled = shouldShuffle
            _isShuffleEnabledState.value = shouldShuffle

            p.addListener(listener)
            try { audioOutputManager.attach(p) } catch (_: Exception) {}
            _currentPlayingSongId.value = p.currentMediaItem?.mediaId?.toLongOrNull()
            _isPlayingState.value = p.isPlaying
            val pending = pendingQueueAction
            pendingQueueAction = null
            if (pending != null) {
                pending.invoke()
            }
        } catch (_: Exception) {}
    }

    /** Restores saved [ShuffleMode] state without launching an async queue replacement. */
    fun restoreShuffleState(mode: ShuffleMode) {
        _shuffleModeState.value = mode
        _isShuffleEnabledState.value = mode != ShuffleMode.OFF
        player?.shuffleModeEnabled = mode != ShuffleMode.OFF
    }

    fun detachPlayer() {
        try {
            player?.removeListener(listener)
        } catch (_: Exception) {}
        try { audioOutputManager.detach() } catch (_: Exception) {}
        player = null
        _playerState.value = null
    }

    /** Convert domain Song → MediaItem with full [MediaMetadata] for the notification. */
    fun mediaItemFor(song: Song): MediaItem {
        val extras = android.os.Bundle().apply {
            putString(EXTRA_FILE_PATH, song.filePath)
            putString(EXTRA_MIME_TYPE, song.mimeType)
            putLong(EXTRA_SIZE, song.size)
            putInt(EXTRA_BITRATE, song.bitrate)
            putInt(EXTRA_SAMPLE_RATE, song.sampleRate)
            putLong(EXTRA_DURATION_MS, song.durationMs)
            putLong(EXTRA_DATE_ADDED, song.dateAdded)
            putLong(EXTRA_DATE_MODIFIED, song.dateModified)
            putInt(EXTRA_PLAY_COUNT, song.playCount)
            if (song.sourceUrl.isNotBlank()) putString(EXTRA_SOURCE_URL, song.sourceUrl)
            song.lastPlayedTimestamp?.let { putLong(EXTRA_LAST_PLAYED, it) }
        }
        // ALWAYS set a per-song artwork URI (tide-art:// scheme). It is resolved by
        // TideArtworkBitmapLoader: embedded art when present, else a deterministic
        // placeholder gradient. NEVER fall back to the audio file's own content URI —
        // that decodes as an image never succeeds, and a failed bitmap load makes the
        // system media card keep showing the PREVIOUS song's artwork (the stale/wrong
        // lock-screen art bug).
        val artUri = ArtworkUri.forSong(
            songId = song.id,
            filePath = song.filePath,
            sourceUri = song.uri,
            dateModified = song.dateModified,
        )
        extras.putString(EXTRA_ARTWORK_URI, artUri.toString())

        val metadata = MediaMetadata.Builder()
            .setTitle(song.title.ifBlank { "Unknown" })
            .setArtist(song.artist.orUnknown())
            .setAlbumTitle(song.album.orUnknown())
            .setAlbumArtist(song.artist.orUnknown())
            .setTrackNumber(song.trackNumber.takeIf { it > 0 })
            .setDiscNumber(song.discNumber.takeIf { it > 0 })
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setArtworkUri(artUri)
            .setExtras(extras)
            .build()
        return MediaItem.Builder()
            .setMediaId(song.id.toString())
            .setUri(song.uri)
            .setMediaMetadata(metadata)
            .build()
    }

    companion object {
        const val EXTRA_FILE_PATH = "tide_file_path"
        const val EXTRA_MIME_TYPE = "tide_mime"
        const val EXTRA_SIZE = "tide_size"
        const val EXTRA_BITRATE = "tide_bitrate"
        const val EXTRA_SAMPLE_RATE = "tide_sample_rate"
        const val EXTRA_DURATION_MS = "tide_duration_ms"
        const val EXTRA_DATE_ADDED = "tide_date_added"
        const val EXTRA_DATE_MODIFIED = "tide_date_modified"
        const val EXTRA_PLAY_COUNT = "tide_play_count"
        const val EXTRA_LAST_PLAYED = "tide_last_played"
        const val EXTRA_ARTWORK_URI = "tide_artwork_uri"
        const val EXTRA_SOURCE_URL = "tide_source_url"
    }

    fun setQueue(songs: List<Song>, startIndex: Int = 0) {
        ensureServiceStarted()
        val p = player
        if (p == null) {
            pendingQueueAction = { setQueue(songs, startIndex) }
            return
        }
        shuffleAllJob?.cancel()
        shuffleAllJob = null
        consecutiveErrorCount = 0
        try {
            if (songs.isEmpty()) {
                p.clearMediaItems()
                savePlaybackState()
                return
            }
            val mediaItems = songs.map(::mediaItemFor)
            val safeIndex = startIndex.coerceIn(0, mediaItems.lastIndex)

            // Asynchronously pre-decode artwork bitmap for the track about to play
            val targetSong = songs.getOrNull(safeIndex)
            if (targetSong != null) {
                ioScope.launch {
                    SongArtworkCache.getOrDecode(
                        context,
                        targetSong.id,
                        targetSong.filePath,
                        targetSong.uri
                    )
                }
            }

            val currentShuffleMode = _shuffleModeState.value
            val shouldShuffle = currentShuffleMode != ShuffleMode.OFF || p.shuffleModeEnabled
            val effectiveMode = when {
                currentShuffleMode != ShuffleMode.OFF -> currentShuffleMode
                p.shuffleModeEnabled -> ShuffleMode.QUEUE
                else -> ShuffleMode.OFF
            }
            _shuffleModeState.value = effectiveMode
            _isShuffleEnabledState.value = shouldShuffle
            needsRelaunchQueueRefresh = false

            p.shuffleModeEnabled = shouldShuffle
            if (effectiveMode == ShuffleMode.ALL && targetSong != null) {
                // Start tapped song immediately; expand rest of library asynchronously without cut.
                p.setMediaItems(listOf(mediaItemFor(targetSong)), 0, 0L)
                p.prepare()
                p.playWhenReady = true
                savePlaybackState(immediateSongId = targetSong.id)

                val chosenSongId = targetSong.id
                shuffleAllJob = scope.launch {
                    try {
                        val allSongs = repository.observeAllSongs().first()
                        val activeId = p.currentMediaItem?.mediaId?.toLongOrNull()
                        if (_shuffleModeState.value == ShuffleMode.ALL && activeId == chosenSongId) {
                            val deck = buildShuffledQueueAroundSong(allSongs, targetSong)
                            if (deck.size > 1) {
                                val tailItems = deck.drop(1).map(::mediaItemFor)
                                val curIdx = p.currentMediaItemIndex.coerceIn(0, (p.mediaItemCount - 1).coerceAtLeast(0))
                                if (p.mediaItemCount > curIdx + 1) p.removeMediaItems(curIdx + 1, p.mediaItemCount)
                                if (curIdx > 0) p.removeMediaItems(0, curIdx)
                                p.addMediaItems(tailItems)
                                applyHardwareEntropyShuffle(p, sequentialTraversal = true)
                                p.shuffleModeEnabled = true
                                savePlaybackState(immediateSongId = chosenSongId)
                            }
                        }
                    } catch (e: Exception) {
                        if (e !is kotlinx.coroutines.CancellationException) {
                            Log.e("PlaybackController", "Error expanding Shuffle ALL queue", e)
                        }
                    }
                }
            } else {
                p.setMediaItems(mediaItems, safeIndex, 0L)
                if (shouldShuffle && mediaItems.size > 1) {
                    applyHardwareEntropyShuffle(p, fixedFirstIndex = safeIndex)
                }
                p.prepare()
                p.playWhenReady = true
                savePlaybackState(immediateSongId = targetSong?.id)
            }
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error setting queue", e)
        }
    }

    /**
     * Shuffles all songs across the entire library using hardware-entropy sampling.
     * Builds a fresh shuffled queue and marks infinite library replenishment active.
     */
    fun shuffleAll(songs: List<Song>, startingSongId: Long? = null) {
        ensureServiceStarted()
        val p = player
        if (p == null) {
            pendingQueueAction = { shuffleAll(songs, startingSongId) }
            return
        }
        shuffleAllJob?.cancel()
        shuffleAllJob = null
        consecutiveErrorCount = 0
        needsRelaunchQueueRefresh = false
        try {
            if (songs.isEmpty()) {
                p.clearMediaItems()
                savePlaybackState()
                return
            }
            val startSong = startingSongId?.let { id -> songs.firstOrNull { it.id == id } }
            val deck = buildShuffledQueueAroundSong(songs, startSong)
            val mediaItems = deck.map(::mediaItemFor)
            val targetSong = deck.firstOrNull()

            if (targetSong != null) {
                ioScope.launch {
                    SongArtworkCache.getOrDecode(
                        context,
                        targetSong.id,
                        targetSong.filePath,
                        targetSong.uri
                    )
                }
            }

            p.setMediaItems(mediaItems, 0, 0L)
            p.shuffleModeEnabled = true
            _isShuffleEnabledState.value = true
            _shuffleModeState.value = ShuffleMode.ALL
            if (mediaItems.size > 1) {
                applyHardwareEntropyShuffle(p, sequentialTraversal = true)
            }
            p.prepare()
            p.playWhenReady = true
            savePlaybackState(immediateSongId = targetSong?.id)
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error in shuffleAll", e)
        }
    }

    /**
     * Shuffles a bounded list (album / artist / specific playlist) in [ShuffleMode.QUEUE].
     */
    fun shuffleQueue(songs: List<Song>) {
        ensureServiceStarted()
        val p = player
        if (p == null) {
            pendingQueueAction = { shuffleQueue(songs) }
            return
        }
        shuffleAllJob?.cancel()
        shuffleAllJob = null
        consecutiveErrorCount = 0
        needsRelaunchQueueRefresh = false
        try {
            if (songs.isEmpty()) {
                p.clearMediaItems()
                savePlaybackState()
                return
            }
            val seed = HardwareEntropyShuffle.sampleHardwareSeed(context)
            val chosenIndex = if (songs.size > 1) java.util.Random(seed).nextInt(songs.size) else 0
            val mediaItems = songs.map(::mediaItemFor)
            val targetSong = songs[chosenIndex]

            ioScope.launch {
                SongArtworkCache.getOrDecode(context, targetSong.id, targetSong.filePath, targetSong.uri)
            }

            p.setMediaItems(mediaItems, chosenIndex, 0L)
            p.shuffleModeEnabled = true
            _isShuffleEnabledState.value = true
            _shuffleModeState.value = ShuffleMode.QUEUE
            if (mediaItems.size > 1) {
                applyHardwareEntropyShuffle(p, fixedFirstIndex = chosenIndex)
            }
            p.prepare()
            p.playWhenReady = true
            savePlaybackState(immediateSongId = targetSong.id)
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error in shuffleQueue", e)
        }
    }

    fun playNext(currentIndex: Int, song: Song) {
        ensureServiceStarted()
        val p = player ?: return
        try {
            val count = p.mediaItemCount
            if (count == 0) {
                playSong(song)
                return
            }
            val base = if (currentIndex >= 0) currentIndex else p.currentMediaItemIndex.coerceAtLeast(0)
            val insertPos = (base + 1).coerceIn(0, count)
            p.addMediaItem(insertPos, mediaItemFor(song))
            if (_shuffleModeState.value == ShuffleMode.ALL) {
                // Keep ShuffleOrder aligned with physical list order so Play Next actually plays next!
                applyHardwareEntropyShuffle(p, sequentialTraversal = true)
            }
            savePlaybackState()
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error adding playNext", e)
        }
    }

    /** Insert [song] to play immediately after the currently playing item. */
    fun playNext(song: Song) {
        ensureServiceStarted()
        val p = player
        if (p == null || p.mediaItemCount == 0) {
            playSong(song)
            return
        }
        playNext(p.currentMediaItemIndex.coerceAtLeast(0), song)
    }

    fun addToQueue(song: Song) {
        val p = player ?: return
        try {
            p.addMediaItem(mediaItemFor(song))
            savePlaybackState()
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error adding to queue", e)
        }
    }

    fun addToQueue(songs: List<Song>) {
        val p = player ?: return
        try {
            p.addMediaItems(songs.map(::mediaItemFor))
            savePlaybackState()
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error adding multiple to queue", e)
        }
    }

    fun togglePlayPause() {
        ensureServiceStarted()
        val p = player
        if (p == null) {
            scope.launch {
                var retries = 0
                while (player == null && retries < 15) {
                    delay(50)
                    retries++
                }
                player?.let { activePlayer ->
                    handlePlayPause(activePlayer)
                }
            }
            return
        }
        handlePlayPause(p)
    }

    fun handlePlayPause(p: Player) {
        try {
            if (p.isPlaying) {
                p.pause()
            } else {
                val hasError = p.playerError != null
                val isEnded = p.playbackState == Player.STATE_ENDED
                val isIdle = p.playbackState == Player.STATE_IDLE

                if (hasError) {
                    Log.w("PlaybackController", "Recovering from player error in togglePlayPause")
                    if (p.hasNextMediaItem()) {
                        p.seekToNextMediaItem()
                    } else if (p.mediaItemCount > 0) {
                        p.seekTo(p.currentMediaItemIndex.coerceIn(0, (p.mediaItemCount - 1).coerceAtLeast(0)), 0L)
                    }
                    p.prepare()
                } else if (isEnded) {
                    if (p.shuffleModeEnabled || _shuffleModeState.value != ShuffleMode.OFF) {
                        val curIdx = p.currentMediaItemIndex
                        val newOrder = applyHardwareEntropyShuffle(p, fixedFirstIndex = null, avoidFirstIndex = curIdx)
                        val targetIndex = if (newOrder.firstIndex >= 0) newOrder.firstIndex else 0
                        p.seekTo(targetIndex, 0L)
                    } else {
                        val target = if (p.currentMediaItemIndex in 0 until p.mediaItemCount) {
                            p.currentMediaItemIndex
                        } else 0
                        p.seekTo(target, 0L)
                    }
                    p.prepare()
                } else if (isIdle) {
                    p.prepare()
                }
                p.play()
                maybeRefreshQueueAfterRelaunch(p)
            }
            savePlaybackState()
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error toggling play/pause", e)
        }
    }

    /**
     * When the user closes and reopens the app and hits Play from paused state,
     * keep the current song playing seamlessly at its position while replacing
     * the remaining queue with a freshly hardware-shuffled queue.
     */
    fun maybeRefreshQueueAfterRelaunch(p: Player) {
        if (!needsRelaunchQueueRefresh) return
        needsRelaunchQueueRefresh = false
        val mode = _shuffleModeState.value
        if (mode == ShuffleMode.OFF || p.mediaItemCount == 0) return

        val currentId = p.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        shuffleAllJob?.cancel()
        shuffleAllJob = scope.launch {
            try {
                if (mode == ShuffleMode.ALL) {
                    val allSongs = repository.observeAllSongs().first()
                    if (allSongs.size > 1 && p.currentMediaItem?.mediaId?.toLongOrNull() == currentId) {
                        val curSong = allSongs.firstOrNull { it.id == currentId }
                        val deck = buildShuffledQueueAroundSong(allSongs, curSong)
                        val curIdx = p.currentMediaItemIndex.coerceIn(0, (p.mediaItemCount - 1).coerceAtLeast(0))
                        if (p.mediaItemCount > curIdx + 1) p.removeMediaItems(curIdx + 1, p.mediaItemCount)
                        if (curIdx > 0) p.removeMediaItems(0, curIdx)
                        val tail = deck.filter { it.id != currentId }.map(::mediaItemFor)
                        if (tail.isNotEmpty()) {
                            p.addMediaItems(tail)
                            applyHardwareEntropyShuffle(p, sequentialTraversal = true)
                        }
                        p.shuffleModeEnabled = true
                        savePlaybackState(immediateSongId = currentId)
                    }
                } else if (mode == ShuffleMode.QUEUE && p.mediaItemCount > 2) {
                    val existingIds = (0 until p.mediaItemCount).mapNotNull { i -> p.getMediaItemAt(i).mediaId.toLongOrNull() }
                    val songsMap = repository.getSongsByIds(existingIds).associateBy { it.id }
                    val curSong = songsMap[currentId]
                    val queueList = existingIds.mapNotNull { songsMap[it] }
                    if (queueList.size > 1 && p.currentMediaItem?.mediaId?.toLongOrNull() == currentId) {
                        val deck = buildShuffledQueueAroundSong(queueList, curSong)
                        val curIdx = p.currentMediaItemIndex.coerceIn(0, (p.mediaItemCount - 1).coerceAtLeast(0))
                        if (p.mediaItemCount > curIdx + 1) p.removeMediaItems(curIdx + 1, p.mediaItemCount)
                        if (curIdx > 0) p.removeMediaItems(0, curIdx)
                        val tail = deck.filter { it.id != currentId }.map(::mediaItemFor)
                        if (tail.isNotEmpty()) {
                            p.addMediaItems(tail)
                            applyHardwareEntropyShuffle(p, sequentialTraversal = true)
                        }
                        p.shuffleModeEnabled = true
                        savePlaybackState(immediateSongId = currentId)
                    }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    Log.e("PlaybackController", "Error refreshing queue on relaunch", e)
                }
            }
        }
    }

    /**
     * Replenishes the Shuffle ALL queue before hitting the end so playback
     * continues across fresh full-library cycles virtually forever with zero gap.
     */
    private fun replenishInfiniteShuffleIfNeeded(p: Player) {
        if (_shuffleModeState.value != ShuffleMode.ALL || isReplenishingDeck) return
        val count = p.mediaItemCount
        if (count <= 0) return
        val curIdx = p.currentMediaItemIndex
        val atEndOfDeck = !p.hasNextMediaItem() || curIdx >= count - 1
        if (!atEndOfDeck) return

        val activeId = p.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        isReplenishingDeck = true
        scope.launch {
            try {
                val allSongs = repository.observeAllSongs().first()
                val curPlayer = player ?: return@launch
                if (_shuffleModeState.value != ShuffleMode.ALL) return@launch
                if (curPlayer.currentMediaItem?.mediaId?.toLongOrNull() != activeId) return@launch

                if (allSongs.size > 1) {
                    val curSong = allSongs.firstOrNull { it.id == activeId }
                    val deck = buildShuffledQueueAroundSong(allSongs, curSong)
                    val tailItems = deck.filter { it.id != activeId }.map(::mediaItemFor)
                    if (tailItems.isNotEmpty()) {
                        val cIdx = curPlayer.currentMediaItemIndex.coerceIn(0, (curPlayer.mediaItemCount - 1).coerceAtLeast(0))
                        // Retain up to 3 previous items so Previous skip still works cleanly across cycles
                        val keepStart = (cIdx - 3).coerceAtLeast(0)
                        if (curPlayer.mediaItemCount > cIdx + 1) {
                            curPlayer.removeMediaItems(cIdx + 1, curPlayer.mediaItemCount)
                        }
                        if (keepStart > 0) {
                            curPlayer.removeMediaItems(0, keepStart)
                        }
                        curPlayer.addMediaItems(tailItems)
                        applyHardwareEntropyShuffle(curPlayer, sequentialTraversal = true)
                        curPlayer.shuffleModeEnabled = true
                        savePlaybackState(immediateSongId = activeId)
                    }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    Log.e("PlaybackController", "Error replenishing infinite shuffle deck", e)
                }
            } finally {
                isReplenishingDeck = false
            }
        }
    }

    fun pause() {
        val p = player ?: return
        try {
            if (p.isPlaying) {
                p.pause()
                savePlaybackState()
            }
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error pausing playback", e)
        }
    }

    fun play() {
        ensureServiceStarted()
        val p = player
        if (p == null) {
            scope.launch {
                var retries = 0
                while (player == null && retries < 15) {
                    delay(50)
                    retries++
                }
                player?.let { activePlayer ->
                    if (!activePlayer.isPlaying) handlePlayPause(activePlayer)
                }
            }
            return
        }
        if (!p.isPlaying) {
            handlePlayPause(p)
        }
    }

    fun playSong(song: Song) {
        setQueue(listOf(song), 0)
    }

    fun toggleRepeat(): Int {
        return cycleRepeat()
    }

    fun next() {
        ensureServiceStarted()
        val p = player ?: return
        try {
            if (p.mediaItemCount > 0) {
                if (p.hasNextMediaItem()) {
                    p.seekToNextMediaItem()
                } else if ((p.shuffleModeEnabled || _shuffleModeState.value != ShuffleMode.OFF) && p.mediaItemCount > 1) {
                    // Reached end of current zero-repeat shuffle deck: generate a brand new hardware-entropy deck
                    val curIdx = p.currentMediaItemIndex
                    val newOrder = applyHardwareEntropyShuffle(p, fixedFirstIndex = null, avoidFirstIndex = curIdx)
                    val targetIndex = if (newOrder.firstIndex >= 0) newOrder.firstIndex else 0
                    p.seekTo(targetIndex, 0L)
                } else if (p.repeatMode == Player.REPEAT_MODE_ALL) {
                    p.seekTo(0, 0L)
                } else {
                    p.seekTo(0, 0L)
                }
                p.prepare()
                p.play()
            }
            savePlaybackState()
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error seeking to next", e)
        }
    }

    fun previous() {
        ensureServiceStarted()
        val p = player ?: return
        try {
            if (p.mediaItemCount > 0) {
                if (p.currentPosition > 3000L) {
                    p.seekTo(0L)
                } else if (p.hasPreviousMediaItem()) {
                    p.seekToPreviousMediaItem()
                } else {
                    p.seekTo(0, 0L)
                }
                if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED || p.playerError != null) {
                    p.prepare()
                }
                if (!p.isPlaying) p.play()
            }
            savePlaybackState()
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error seeking to previous", e)
        }
    }

    fun seekTo(positionMs: Long) {
        val p = player ?: return
        try {
            if (p.mediaItemCount > 0) {
                val dur = p.duration.coerceAtLeast(0L)
                val target = if (dur > 0) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
                p.seekTo(target)
            }
            savePlaybackState()
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error seeking position", e)
        }
    }

    fun stop() {
        val p = player ?: return
        shuffleAllJob?.cancel()
        shuffleAllJob = null
        try {
            savePlaybackState(synchronous = true)
            p.stop()
            p.clearMediaItems()
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error stopping playback", e)
        }
    }

    fun clearQueue() {
        val p = player ?: return
        shuffleAllJob?.cancel()
        shuffleAllJob = null
        try {
            savePlaybackState(synchronous = true)
            p.stop()
            p.clearMediaItems()
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error clearing queue", e)
        }
    }

    val isShuffleEnabled: Boolean
        get() = _shuffleModeState.value != ShuffleMode.OFF

    fun setShuffleMode(mode: ShuffleMode) {
        val p = player ?: return
        shuffleAllJob?.cancel()
        shuffleAllJob = null
        try {
            when (mode) {
                ShuffleMode.OFF -> {
                    p.shuffleModeEnabled = false
                    _shuffleModeState.value = ShuffleMode.OFF
                    _isShuffleEnabledState.value = false
                    savePlaybackState()
                }
                ShuffleMode.QUEUE -> {
                    p.shuffleModeEnabled = true
                    if (p.mediaItemCount > 1) {
                        val curIdx = p.currentMediaItemIndex.coerceIn(0, p.mediaItemCount - 1)
                        applyHardwareEntropyShuffle(p, fixedFirstIndex = curIdx)
                    }
                    _shuffleModeState.value = ShuffleMode.QUEUE
                    _isShuffleEnabledState.value = true
                    savePlaybackState()
                }
                ShuffleMode.ALL -> {
                    p.shuffleModeEnabled = true
                    _shuffleModeState.value = ShuffleMode.ALL
                    _isShuffleEnabledState.value = true
                    needsRelaunchQueueRefresh = false
                    shuffleAllJob = scope.launch {
                        try {
                            val allSongs = repository.observeAllSongs().first()
                            if (allSongs.isNotEmpty()) {
                                val currentId = p.currentMediaItem?.mediaId?.toLongOrNull()
                                val count = p.mediaItemCount
                                if (count > 0 && currentId != null) {
                                    // Keep current item playing smoothly at index 0, replace rest with fresh shuffled library
                                    val curSong = allSongs.firstOrNull { it.id == currentId }
                                    val deck = buildShuffledQueueAroundSong(allSongs, curSong)
                                    val curIdx = p.currentMediaItemIndex.coerceIn(0, (count - 1).coerceAtLeast(0))
                                    if (p.mediaItemCount > curIdx + 1) {
                                        p.removeMediaItems(curIdx + 1, p.mediaItemCount)
                                    }
                                    if (curIdx > 0) {
                                        p.removeMediaItems(0, curIdx)
                                    }
                                    val otherSongs = deck.filter { it.id != currentId }
                                    p.addMediaItems(otherSongs.map(::mediaItemFor))
                                    applyHardwareEntropyShuffle(p, sequentialTraversal = true)
                                    p.shuffleModeEnabled = true
                                    savePlaybackState(immediateSongId = currentId)
                                } else {
                                    // Player is empty / idle
                                    val deck = buildShuffledQueueAroundSong(allSongs, null)
                                    val mediaItems = deck.map(::mediaItemFor)
                                    p.setMediaItems(mediaItems, 0, 0L)
                                    p.shuffleModeEnabled = true
                                    if (mediaItems.size > 1) {
                                        applyHardwareEntropyShuffle(p, sequentialTraversal = true)
                                    }
                                    p.prepare()
                                    p.play()
                                    savePlaybackState(immediateSongId = deck.firstOrNull()?.id)
                                }
                            }
                        } catch (e: Exception) {
                            if (e !is kotlinx.coroutines.CancellationException) {
                                Log.e("PlaybackController", "Error activating Shuffle All", e)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error setting shuffle mode $mode", e)
        }
    }

    fun setShuffleMode(enabled: Boolean) {
        setShuffleMode(if (enabled) ShuffleMode.QUEUE else ShuffleMode.OFF)
    }

    fun cycleShuffleMode(): ShuffleMode {
        val nextMode = when (_shuffleModeState.value) {
            ShuffleMode.OFF -> ShuffleMode.QUEUE
            ShuffleMode.QUEUE -> ShuffleMode.ALL
            ShuffleMode.ALL -> ShuffleMode.OFF
        }
        setShuffleMode(nextMode)
        return nextMode
    }

    fun toggleShuffle(): ShuffleMode {
        return cycleShuffleMode()
    }

    data class QueueSongItem(
        val index: Int,
        val id: Long,
        val title: String,
        val artist: String,
        val filePath: String?,
        val uri: String?,
        val artworkUri: String?,
        val isCurrent: Boolean,
    )

    fun getQueueItems(): List<QueueSongItem> {
        val p = player ?: return emptyList()
        val count = p.mediaItemCount
        val currentIndex = p.currentMediaItemIndex
        val list = ArrayList<QueueSongItem>(count)
        for (i in 0 until count) {
            val item = p.getMediaItemAt(i)
            val id = item.mediaId.toLongOrNull() ?: -1L
            val title = item.mediaMetadata.title?.toString() ?: "Unknown"
            val artist = item.mediaMetadata.artist?.toString() ?: "Unknown"
            val filePath = item.mediaMetadata.extras?.getString(EXTRA_FILE_PATH)
            val uriStr = item.localConfiguration?.uri?.toString()
            val artworkUri = item.mediaMetadata.artworkUri?.toString()
            list.add(QueueSongItem(i, id, title, artist, filePath, uriStr, artworkUri, i == currentIndex))
        }
        return list
    }

    fun playQueueItem(index: Int) {
        val p = player ?: return
        try {
            if (index in 0 until p.mediaItemCount) {
                p.seekTo(index, 0L)
                if (!p.isPlaying) p.play()
                savePlaybackState()
            }
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error playing queue item $index", e)
        }
    }

    /** Repeat mode property and explicit setter. Supports toggling between Repeat Queue and Repeat One-Song. */
    var repeatMode: Int
        get() = player?.repeatMode ?: Player.REPEAT_MODE_ALL
        set(value) {
            val p = player ?: return
            try {
                p.repeatMode = value
            } catch (e: Exception) {
                Log.e("PlaybackController", "Error setting repeat mode", e)
            }
        }

    fun setRepeatMode(mode: Int): Int {
        val p = player ?: return mode
        try {
            p.repeatMode = mode
            return p.repeatMode
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error setting repeat mode", e)
            return mode
        }
    }

    /** 3-state cycle: Repeat Off (0) -> Repeat Queue (2) -> Repeat One-Song (1) -> Repeat Off (0). */
    fun cycleRepeat(): Int {
        val p = player ?: return Player.REPEAT_MODE_ALL
        try {
            p.repeatMode = when (p.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_OFF
                else -> Player.REPEAT_MODE_ALL
            }
            return p.repeatMode
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error cycling repeat", e)
            return Player.REPEAT_MODE_ALL
        }
    }

    fun setPlaybackSpeed(speed: Float, pitch: Float) {
        val p = player ?: return
        try {
            p.playbackParameters = androidx.media3.common.PlaybackParameters(speed, pitch)
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error setting playback speed", e)
        }
    }

    fun savePlaybackState(immediateSongId: Long? = null, synchronous: Boolean = false) {
        val p = player ?: return
        try {
            val count = p.mediaItemCount
            val currentIndex = p.currentMediaItemIndex.coerceAtLeast(0)
            val currentPos = p.currentPosition.coerceAtLeast(0L)
            val currentSongId = immediateSongId
                ?: p.currentMediaItem?.mediaId?.toLongOrNull()
                ?: -1L

            if (count == 0 && currentSongId == -1L) return

            val shuffleEnabled = p.shuffleModeEnabled
            val shuffleInt = _shuffleModeState.value.value
            val repeatInt = p.repeatMode

            // Compute fast structural hash over mediaIds without allocating joinToString unless changed
            var quickHash = count * 31
            if (count > 0) {
                quickHash = quickHash * 31 + (p.getMediaItemAt(0).mediaId.hashCode())
                quickHash = quickHash * 31 + (p.getMediaItemAt(count - 1).mediaId.hashCode())
                if (count > 2) quickHash = quickHash * 31 + (p.getMediaItemAt(count / 2).mediaId.hashCode())
            }
            val needWriteQueue = count > 0 && quickHash != lastSavedQueueIdsHash
            val idsToPersist: List<Long>? = if (needWriteQueue) {
                ArrayList<Long>(count).also { ids ->
                    for (i in 0 until count) {
                        val id = p.getMediaItemAt(i).mediaId.toLongOrNull()
                        if (id != null) ids.add(id)
                    }
                }
            } else null

            fun writePrefs() {
                val prefs = context.getSharedPreferences("playback_state", Context.MODE_PRIVATE)
                val editor = prefs.edit()
                if (idsToPersist != null && idsToPersist.isNotEmpty()) {
                    editor.putString("queue_ids", idsToPersist.joinToString(","))
                    lastSavedQueueIdsHash = quickHash
                }
                if (currentSongId != -1L) {
                    editor.putLong("current_song_id", currentSongId)
                }
                editor.putInt("queue_index", currentIndex)
                editor.putLong("queue_position", currentPos)
                editor.putBoolean("shuffle_mode_enabled", shuffleEnabled)
                editor.putInt("shuffle_mode_int", shuffleInt)
                editor.putInt("repeat_mode", repeatInt)
                if (synchronous) editor.commit() else editor.apply()
            }

            if (synchronous) {
                saveStateJob?.cancel()
                writePrefs()
            } else {
                saveStateJob?.cancel()
                saveStateJob = ioScope.launch {
                    try { writePrefs() } catch (_: Exception) {}
                }
            }
        } catch (e: Exception) {
            Log.e("PlaybackController", "Error saving playback state", e)
        }
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId?.toLongOrNull()
            _currentPlayingSongId.value = id
            _isPlayingState.value = player?.isPlaying == true
            _isShuffleEnabledState.value = player?.shuffleModeEnabled == true
            val p = player
            if (id != null) {
                recordRecentPlayed(id)
                lastPlayedMediaId = id
                scope.launch {
                    try {
                        val now = System.currentTimeMillis()
                        // 1. Immediately record last_played_timestamp so Recently Played is updated instantly
                        repository.recordPlayedTimestamp(id, now)

                        // 2. If auto transition (finished previous track), increment play count
                        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                            repository.markPlayed(id, now)
                        }
                    } catch (_: Exception) {}
                }
            }
            if (p != null) {
                replenishInfiniteShuffleIfNeeded(p)
            }
            savePlaybackState()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) consecutiveErrorCount = 0
            _isPlayingState.value = isPlaying
            _currentPlayingSongId.value = player?.currentMediaItem?.mediaId?.toLongOrNull()
            _isShuffleEnabledState.value = player?.shuffleModeEnabled == true
            savePlaybackState()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _isShuffleEnabledState.value = shuffleModeEnabled
            if (!shuffleModeEnabled) {
                _shuffleModeState.value = ShuffleMode.OFF
            } else if (_shuffleModeState.value == ShuffleMode.OFF) {
                _shuffleModeState.value = ShuffleMode.QUEUE
            }
            savePlaybackState()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            savePlaybackState()
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            Log.e("PlaybackController", "Player error encountered: ${error.errorCodeName} (${error.errorCode})", error)
            val p = player ?: return
            p.currentMediaItem?.mediaId?.toLongOrNull()?.let { failedSongIdsInSession.add(it) }
            consecutiveErrorCount++
            val maxAttempts = p.mediaItemCount.coerceIn(1, 25)
            if (consecutiveErrorCount > maxAttempts) {
                Log.w("PlaybackController", "Stopping auto-skip after $consecutiveErrorCount consecutive errors")
                p.pause()
                return
            }
            scope.launch {
                try {
                    delay(150L)
                    if (p.mediaItemCount > 1) {
                        if (p.hasNextMediaItem()) {
                            p.seekToNextMediaItem()
                        } else if (_shuffleModeState.value == ShuffleMode.ALL) {
                            val allSongs = repository.observeAllSongs().first()
                            val deck = buildShuffledQueueAroundSong(allSongs, null)
                            if (deck.isNotEmpty()) {
                                p.setMediaItems(deck.map(::mediaItemFor), 0, 0L)
                                applyHardwareEntropyShuffle(p, sequentialTraversal = true)
                            }
                        } else if (p.shuffleModeEnabled || _shuffleModeState.value != ShuffleMode.OFF) {
                            val curIdx = p.currentMediaItemIndex
                            val newOrder = applyHardwareEntropyShuffle(p, fixedFirstIndex = null, avoidFirstIndex = curIdx)
                            val targetIndex = if (newOrder.firstIndex >= 0) newOrder.firstIndex else 0
                            p.seekTo(targetIndex, 0L)
                        } else {
                            p.seekTo(0, 0L)
                        }
                        p.prepare()
                        p.play()
                    }
                } catch (e: Exception) {
                    Log.e("PlaybackController", "Failed auto-recovery on error", e)
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                consecutiveErrorCount = 0
            }
            _isPlayingState.value = player?.isPlaying == true
            _currentPlayingSongId.value = player?.currentMediaItem?.mediaId?.toLongOrNull()
            _isShuffleEnabledState.value = player?.shuffleModeEnabled == true
            if (playbackState == Player.STATE_ENDED) {
                val p = player
                if (p != null && p.mediaItemCount > 0) {
                    val currentId = p.currentMediaItem?.mediaId?.toLongOrNull()
                    if (currentId != null) {
                        scope.launch {
                            try {
                                repository.markPlayed(currentId, System.currentTimeMillis())
                            } catch (_: Exception) {}
                        }
                    }
                    if (_shuffleModeState.value == ShuffleMode.ALL) {
                        // Start a fresh full-library hardware-entropy cycle so Shuffle ALL never stops!
                        scope.launch {
                            try {
                                val allSongs = repository.observeAllSongs().first()
                                val deck = buildShuffledQueueAroundSong(allSongs, null)
                                if (deck.isNotEmpty()) {
                                    p.setMediaItems(deck.map(::mediaItemFor), 0, 0L)
                                    p.shuffleModeEnabled = true
                                    if (deck.size > 1) {
                                        applyHardwareEntropyShuffle(p, sequentialTraversal = true)
                                    }
                                    p.prepare()
                                    p.play()
                                    savePlaybackState(immediateSongId = deck.first().id)
                                }
                            } catch (_: Exception) {}
                        }
                        return
                    } else if (p.shuffleModeEnabled || _shuffleModeState.value != ShuffleMode.OFF) {
                        // Reached end of current queue shuffle deck. Reshuffle continuously with fresh hardware entropy!
                        val curIdx = p.currentMediaItemIndex
                        val newOrder = applyHardwareEntropyShuffle(p, fixedFirstIndex = null, avoidFirstIndex = curIdx)
                        val targetIndex = if (newOrder.firstIndex >= 0) newOrder.firstIndex else 0
                        p.seekTo(targetIndex, 0L)
                        p.prepare()
                        p.play()
                        savePlaybackState()
                        return
                    } else if (p.repeatMode == Player.REPEAT_MODE_ALL) {
                        p.seekTo(0, 0L)
                        p.prepare()
                        p.play()
                        savePlaybackState()
                        return
                    }
                }
            }
            savePlaybackState()
        }
    }
}
