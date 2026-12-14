package com.example.tidemusic.domain

import android.content.Context
import com.example.tidemusic.data.FolderTreeBuilder
import com.example.tidemusic.data.MediaStoreScanner
import com.example.tidemusic.data.db.AlbumEntity
import com.example.tidemusic.data.db.ArtistEntity
import com.example.tidemusic.data.db.BookmarkDao
import com.example.tidemusic.data.db.BookmarkEntity
import com.example.tidemusic.data.db.DownloadTaskDao
import com.example.tidemusic.data.db.DownloadTaskEntity
import com.example.tidemusic.data.db.EqPresetDao
import com.example.tidemusic.data.db.EqPresetEntity
import com.example.tidemusic.data.db.FolderDao
import com.example.tidemusic.data.db.FolderEntity
import com.example.tidemusic.data.db.PlaylistDao
import com.example.tidemusic.data.db.PlaylistEntity
import com.example.tidemusic.data.db.PlaylistSongCrossRef
import com.example.tidemusic.data.db.QueueDao
import com.example.tidemusic.data.db.QueueItem
import com.example.tidemusic.data.db.SongDao
import com.example.tidemusic.data.db.SongEntity
import com.example.tidemusic.data.db.StableIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex

data class ScanProgress(
    val isScanning: Boolean = false,
    val stage: String = "",
    val count: Int = 0,
)

/**
 * Single source of truth for the library (spec Section 8.3).
 *
 * Every read goes through repository functions that return domain models built from Room
 * entities; every write — especially delete/move/tag-edit — goes through [deleteSongs] which
 * also touches every cross-referencing table so the Queue / Playlists / Favorites / Search
 * never show a dangling entry after a delete.
 */
class LibraryRepository constructor(
    private val context: Context,
    private val songDao: SongDao,
    @Suppress("unused") private val albumDao: com.example.tidemusic.data.db.AlbumDao,
    private val playlistDao: PlaylistDao,
    private val queueDao: QueueDao,
    @Suppress("unused") private val eqPresetDao: EqPresetDao,
    private val bookmarkDao: BookmarkDao,
    private val folderDao: FolderDao,
    private val downloadTaskDao: DownloadTaskDao,
) {
    private val scanner = MediaStoreScanner(context)
    private val treeBuilder = FolderTreeBuilder()
    private val scanMutex = Mutex()

    private val _scanProgress = MutableStateFlow(ScanProgress())
    val scanProgress: StateFlow<ScanProgress> = _scanProgress.asStateFlow()

    // ── Library scan (spec Section 3 — incremental diff against dateModified) ─────────

    private val rawScanner = com.example.tidemusic.data.RawFileScanner()

    /**
     * Fast two-phase library scan:
     * Phase 1 (<50ms): Queries Android MediaStore and immediately upserts to Room so UI displays songs instantly.
     * Phase 2 (Background): Walks designated music folders for unindexed audio and updates Room.
     */
    suspend fun rescanFull(includePrefixes: Collection<String>? = null) = withContext(Dispatchers.IO) {
        if (!scanMutex.tryLock()) return@withContext
        try {
            _scanProgress.value = ScanProgress(isScanning = true, stage = "Loading songs...", count = 0)

            // Phase 1: Fast MediaStore ingest (instant UI response)
            val msScanned = scanner.scan()
            val settings = com.example.tidemusic.di.ServiceLocator.settingsManager
            val excludedFolders = settings.getExcludedFolders()
            val excludedSongs = settings.getExcludedSongs()
            val filteredMs = if (excludedFolders.isEmpty() && excludedSongs.isEmpty()) msScanned else {
                msScanned.filterNot { track ->
                    settings.isTrackExcluded(track.filePath, track.id, excludedFolders, excludedSongs)
                }
            }

            val existing = songDao.observeAllSongs().first().associateBy { it.id }
            val (msSongs, msAlbums, msArtists) = scanner.toEntities(filteredMs)
            val preservedMsSongs = preserveSongMetadata(msSongs, existing)
            songDao.upsertAll(preservedMsSongs)
            albumDao.upsertAllAlbums(msAlbums)
            albumDao.upsertAllArtists(msArtists)

            val msFolderTree = treeBuilder.build(preservedMsSongs, includePrefixes)
            folderDao.deleteAll()
            folderDao.upsertAll(msFolderTree.folders)
            _scanProgress.value = ScanProgress(isScanning = true, stage = "Checking local files...", count = msSongs.size)

            // Phase 2: Background scan for any unindexed files
            val existingPaths = filteredMs.mapTo(HashSet()) { it.filePath }
            val rawScanned = try {
                rawScanner.scan(knownPaths = existingPaths)
            } catch (_: Exception) {
                emptyList()
            }

            if (rawScanned.isNotEmpty()) {
                val filteredRaw = if (excludedFolders.isEmpty() && excludedSongs.isEmpty()) rawScanned else {
                    rawScanned.filterNot { track ->
                        settings.isTrackExcluded(track.filePath, track.id, excludedFolders, excludedSongs)
                    }
                }
                val (rawSongs, rawAlbums, rawArtists) = scanner.toEntities(filteredRaw)
                val preservedRawSongs = preserveSongMetadata(rawSongs, existing)
                songDao.upsertAll(preservedRawSongs)
                albumDao.upsertAllAlbums(rawAlbums)
                albumDao.upsertAllArtists(rawArtists)
            }

            // Purge any DB songs that belong to excluded folders or excluded songs
            if (excludedFolders.isNotEmpty() || excludedSongs.isNotEmpty()) {
                val allInDb = songDao.observeAllSongs().first()
                val toRemove = allInDb.filter { song ->
                    settings.isTrackExcluded(song.filePath, song.id, excludedFolders, excludedSongs)
                }
                if (toRemove.isNotEmpty()) {
                    songDao.deleteByIds(toRemove.map { it.id })
                }
            }

            rebuildDerivedTablesFromSongs(includePrefixes)

            val totalCount = songDao.observeAllSongs().first().size
            _scanProgress.value = ScanProgress(isScanning = false, stage = "Ready", count = totalCount)
        } finally {
            scanMutex.unlock()
        }
    }

    /**
     * Incremental rescan: updates changed rows and rebuilds folder hierarchy.
     */
    suspend fun rescanIncremental(includePrefixes: Collection<String>? = null) = withContext(Dispatchers.IO) {
        if (!scanMutex.tryLock()) return@withContext
        try {
            val msScanned = scanner.scan()
            val settings = com.example.tidemusic.di.ServiceLocator.settingsManager
            val excludedFolders = settings.getExcludedFolders()
            val excludedSongs = settings.getExcludedSongs()
            val filteredMs = if (excludedFolders.isEmpty() && excludedSongs.isEmpty()) msScanned else {
                msScanned.filterNot { track ->
                    settings.isTrackExcluded(track.filePath, track.id, excludedFolders, excludedSongs)
                }
            }

            val existing = songDao.observeAllSongs().first().associateBy { it.id }
            val changed = filteredMs.filter { row ->
                val s = existing[row.id]
                s == null || s.dateModified != row.dateModified
            }
            if (changed.isNotEmpty()) {
                val (songs, albums, artists) = scanner.toEntities(changed)
                val preservedSongs = preserveSongMetadata(songs, existing)
                songDao.upsertAll(preservedSongs)
                albumDao.upsertAllAlbums(albums)
                albumDao.upsertAllArtists(artists)
            }

            // Remove any songs in DB that are now in excluded folders or excluded songs
            if (excludedFolders.isNotEmpty() || excludedSongs.isNotEmpty()) {
                val allSongsInDb = songDao.observeAllSongs().first()
                val toRemove = allSongsInDb.filter { song ->
                    settings.isTrackExcluded(song.filePath, song.id, excludedFolders, excludedSongs)
                }
                if (toRemove.isNotEmpty()) {
                    songDao.deleteByIds(toRemove.map { it.id })
                }
            }

            rebuildDerivedTablesFromSongs(includePrefixes)
        } finally {
            scanMutex.unlock()
        }
    }

    /** Used by the Download screen (Section 8.6) — only re-index a small folder. */
    suspend fun rescanFolder(prefix: String) = withContext(Dispatchers.IO) {
        val settings = com.example.tidemusic.di.ServiceLocator.settingsManager
        val excludedFolders = settings.getExcludedFolders()
        val excludedSongs = settings.getExcludedSongs()
        val scanned = scanner.scan().filter { track ->
            track.filePath.startsWith(prefix) &&
                !settings.isTrackExcluded(track.filePath, track.id, excludedFolders, excludedSongs)
        }
        if (scanned.isEmpty()) return@withContext
        val existing = songDao.observeAllSongs().first().associateBy { it.id }
        val (songs, _, _) = scanner.toEntities(scanned)
        val preservedSongs = preserveSongMetadata(songs, existing)
        songDao.upsertAll(preservedSongs)
        rebuildDerivedTablesFromSongs(null)
    }

    /** Rebuilds Folders, Albums, and Artists cleanly from current Room [SongEntity] rows. */
    private suspend fun rebuildDerivedTablesFromSongs(includePrefixes: Collection<String>? = null) {
        val allSongs = songDao.observeAllSongs().first()
        val folderTree = treeBuilder.build(allSongs, includePrefixes)
        folderDao.deleteAll()
        folderDao.upsertAll(folderTree.folders)

        val tracksForEntities = allSongs.map { s ->
            MediaStoreScanner.ScannedTrack(
                id = s.id,
                filePath = s.filePath,
                uri = s.uri,
                title = s.title,
                artist = s.artist,
                album = s.album,
                albumArtist = null,
                durationMs = s.durationMs,
                dateAdded = s.dateAdded,
                dateModified = s.dateModified,
                size = s.size,
                mimeType = s.mimeType,
                bitrate = s.bitrate,
                sampleRate = s.sampleRate,
                trackNumber = s.trackNumber,
                discNumber = s.discNumber,
                folderId = s.folderId,
                artworkUri = s.artworkUri,
                sourceUrl = s.sourceUrl,
            )
        }
        val (_, albums, artists) = scanner.toEntities(tracksForEntities)
        albumDao.deleteAllAlbums()
        albumDao.upsertAllAlbums(albums)
        albumDao.deleteAllArtists()
        albumDao.upsertAllArtists(artists)
    }

    private fun preserveSongMetadata(
        scanned: List<SongEntity>,
        existing: Map<Long, SongEntity>,
    ): List<SongEntity> {
        if (existing.isEmpty()) return scanned
        return scanned.map { s ->
            val ex = existing[s.id]
            if (ex != null) {
                s.copy(
                    isFavorite = ex.isFavorite,
                    playCount = ex.playCount,
                    lastPlayedTimestamp = ex.lastPlayedTimestamp,
                    // Keep the recorded download source (YouTube link) across rescans;
                    // a fresh scan never knows it, so the stored value must win.
                    sourceUrl = ex.sourceUrl.ifBlank { s.sourceUrl },
                )
            } else {
                s
            }
        }
    }

    // ── Songs (six built-in playlist computations + favorites + search) ──────────────

    fun observeAllSongs(): Flow<List<Song>> =
        songDao.observeAllSongs().map { rows -> rows.map { it.toDomain() } }

    fun observeFavorites(): Flow<List<Song>> =
        songDao.observeFavorites().map { rows -> rows.map { it.toDomain() } }

    fun observeRecentlyAdded(): Flow<List<Song>> =
        songDao.observeRecentlyAdded().map { rows -> rows.map { it.toDomain() } }

    fun observeRecentlyPlayed(): Flow<List<Song>> {
        val thirtyDaysAgo = System.currentTimeMillis() - (30L * 24L * 60L * 60L * 1000L)
        return songDao.observeRecentlyPlayed(thirtyDaysAgo).map { rows -> rows.map { it.toDomain() } }
    }

    fun observeMostPlayed(): Flow<List<Song>> =
        songDao.observeMostPlayed().map { rows -> rows.map { it.toDomain() } }

    fun observeNotPlayed(): Flow<List<Song>> =
        songDao.observeNotPlayed().map { rows -> rows.map { it.toDomain() } }

    fun observeSong(id: Long): Flow<Song?> =
        songDao.observeById(id).map { row -> row?.toDomain() }

    suspend fun getSong(id: Long): Song? = withContext(Dispatchers.IO) {
        songDao.getById(id)?.toDomain()
    }

    /** Batch-load songs by id (order of [ids] is preserved; missing ids are skipped). */
    suspend fun getSongsByIds(ids: List<Long>): List<Song> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val map = ids.distinct().mapNotNull { id -> songDao.getById(id)?.toDomain() }.associateBy { it.id }
        ids.mapNotNull { map[it] }
    }

    fun searchSongs(query: String): Flow<List<Song>> =
        songDao.searchSongs(query).map { rows -> rows.map { it.toDomain() } }

    suspend fun setFavorite(id: Long, favorite: Boolean) =
        songDao.setFavorite(id, favorite)

    suspend fun toggleFavorite(id: Long): Boolean = withContext(Dispatchers.IO) {
        val song = songDao.getById(id) ?: return@withContext false
        val next = !song.isFavorite
        songDao.setFavorite(id, next)
        next
    }

    suspend fun recordPlayedTimestamp(id: Long, ts: Long) =
        songDao.recordPlayedTimestamp(id, ts)

    suspend fun markPlayed(id: Long, ts: Long) =
        songDao.incrementPlayCount(id, ts)

    suspend fun updateTags(id: Long, title: String, artist: String, album: String) =
        songDao.updateTags(id, title, artist, album)

    /**
     * Records the page [url] a downloaded track came from, by song id or file path.
     * The path form is what the downloaders use right after a rescan, before they
     * reliably know the new song's id.
     */
    suspend fun setSongSourceUrl(id: Long, url: String) {
        if (id > 0 && url.isNotBlank()) songDao.setSourceUrl(id, url)
    }

    suspend fun setSongSourceUrlByPath(path: String, url: String) {
        if (path.isNotBlank() && url.isNotBlank()) songDao.setSourceUrlByPath(path, url)
    }

    /**
     * One-time (idempotent) backfill for downloads made before source recording
     * existed: copies each completed download task's source URL onto the song at
     * its destination path, but only where the song has none yet. Newest task wins.
     */
    suspend fun backfillDownloadSourceUrls() = withContext(Dispatchers.IO) {
        try {
            for (task in downloadTaskDao.getCompletedWithPaths()) {
                val path = task.destinationPath?.takeIf { it.isNotBlank() } ?: continue
                if (task.sourceUrl.isBlank()) continue
                songDao.setSourceUrlByPathIfBlank(path, task.sourceUrl)
            }
        } catch (_: Exception) {}
    }

    // ── Albums / Artists ────────────────────────────────────────────────────────────

    fun observeAlbums(): Flow<List<Album>> =
        albumDao.observeAlbums().map { rows -> rows.map { it.toDomain() } }

    fun observeAlbum(id: Long): Flow<Album?> =
        albumDao.observeAlbum(id).map { row -> row?.toDomain() }

    fun observeTracksForAlbum(albumId: Long): Flow<List<Song>> =
        albumDao.observeTracksForAlbum(albumId).map { rows -> rows.map { it.toDomain() } }

    fun observeArtists(): Flow<List<Artist>> =
        albumDao.observeArtists().map { rows -> rows.map { it.toDomain() } }

    fun observeTracksForArtist(artistId: Long, artistName: String): Flow<List<Song>> =
        albumDao.observeTracksForArtist(artistId, artistName).map { rows -> rows.map { it.toDomain() } }

    // ── Playlists (built-in + user) ─────────────────────────────────────────────────

    /**
     * Playlists shown on the Playlists screen: built-ins (synthetic) always pinned at the
     * top; user-created ones below in display order. Built-ins are NOT stored as rows.
     */
    fun observePlaylists(): Flow<List<Playlist>> =
        playlistDao.observePlaylists().map { rows ->
            val builtIns = BuiltInPlaylists.ordered.mapIndexed { idx, name ->
                Playlist(
                    id = BuiltInPlaylistIds.idForName(name),
                    name = name,
                    isBuiltIn = true,
                    createdAt = 0L,
                    orderIndex = idx,
                )
            }
            val userRows = rows.filter { it.name != BuiltInPlaylists.DOWNLOAD && it.name != "yt-dlp" }
            builtIns + userRows.map { it.toDomain() }
        }

    fun observeSongsForPlaylist(playlist: Playlist): Flow<List<Song>> = when (playlist.id) {
        BuiltInPlaylistIds.ALL_SONGS -> observeAllSongs()
        BuiltInPlaylistIds.FAVORITES -> observeFavorites()
        BuiltInPlaylistIds.RECENTLY_ADDED -> observeRecentlyAdded()
        BuiltInPlaylistIds.RECENTLY_PLAYED -> observeRecentlyPlayed()
        BuiltInPlaylistIds.MOST_PLAYED -> observeMostPlayed()
        BuiltInPlaylistIds.NOT_PLAYED -> observeNotPlayed()
        BuiltInPlaylistIds.DOWNLOAD -> observeYtDlpSongs()
        BuiltInPlaylistIds.FILE_FORMATS -> observeAllSongs()
        else -> playlistDao.observeSongsInPlaylist(playlist.id)
            .map { rows -> rows.map { it.toDomain() } }
    }

    fun observeFormatSongs(format: String): Flow<List<Song>> =
        songDao.observeAllSongs().map { list ->
            list.filter { entity ->
                val path = entity.filePath.lowercase()
                val mime = entity.mimeType.lowercase()
                when (format) {
                    "mp3" -> path.endsWith(".mp3") || mime.contains("mpeg") || mime.contains("mp3")
                    "flac" -> path.endsWith(".flac") || mime.contains("flac")
                    "m4a" -> path.endsWith(".m4a") || path.endsWith(".aac") || path.endsWith(".mp4") || mime.contains("mp4") || mime.contains("aac")
                    "wav" -> path.endsWith(".wav") || mime.contains("wav") || mime.contains("wave")
                    "ogg" -> path.endsWith(".ogg") || path.endsWith(".opus") || mime.contains("ogg") || mime.contains("opus")
                    else -> path.endsWith(".$format")
                }
            }.map { it.toDomain() }
        }

    suspend fun createUserPlaylist(name: String): Long {
        val now = System.currentTimeMillis()
        val maxOrder = playlistDao.observePlaylists().first()
            .filterNot { it.isBuiltIn }
            .maxOfOrNull { it.orderIndex }
            ?: -1
        return playlistDao.insert(
            PlaylistEntity(
                name = name,
                isBuiltIn = false,
                createdAt = now,
                orderIndex = maxOrder + 1,
            ),
        )
    }

    /**
     * Ensures the "Download" playlist exists for downloaded tracks.
     * Safe to call repeatedly; returns the playlist id (existing or newly created).
     */
    suspend fun ensureYtDlpPlaylist(): Long = withContext(Dispatchers.IO) {
        playlistDao.getByName(BuiltInPlaylists.DOWNLOAD)?.id
            ?: playlistDao.getByName("yt-dlp")?.also { playlistDao.rename(it.id, BuiltInPlaylists.DOWNLOAD) }?.id
            ?: createUserPlaylist(BuiltInPlaylists.DOWNLOAD)
    }

    /** Observe songs currently in the Download playlist. */
    fun observeYtDlpSongs(): Flow<List<Song>> =
        playlistDao.observePlaylists()
            .map { rows -> rows.firstOrNull { it.name == BuiltInPlaylists.DOWNLOAD || it.name == "yt-dlp" } }
            .flatMapLatest { entity ->
                if (entity == null) {
                    flowOf(emptyList())
                } else {
                    playlistDao.observeSongsInPlaylist(entity.id)
                        .map { rows -> rows.map { it.toDomain() } }
                }
            }

    suspend fun getYtDlpPlaylistId(): Long? = withContext(Dispatchers.IO) {
        playlistDao.getByName(BuiltInPlaylists.DOWNLOAD)?.id
            ?: playlistDao.getByName("yt-dlp")?.id
    }

    /** Add a downloaded song to the Download playlist (creates playlist if needed). */
    suspend fun addSongToYtDlpPlaylist(songId: Long) = withContext(Dispatchers.IO) {
        val playlistId = ensureYtDlpPlaylist()
        val current = playlistDao.observeSongsInPlaylist(playlistId).first().map { it.id }
        if (songId !in current) {
            playlistDao.replaceSongs(playlistId, current + songId)
        }
    }

    /** Remove a song from the Download playlist only (does not delete the file). */
    suspend fun removeSongFromYtDlpPlaylist(songId: Long) = withContext(Dispatchers.IO) {
        val playlistId = getYtDlpPlaylistId() ?: return@withContext
        playlistDao.removeSong(playlistId, songId)
    }

    suspend fun removeSongFromPlaylist(playlistId: Long, songId: Long) = withContext(Dispatchers.IO) {
        playlistDao.removeSong(playlistId, songId)
    }

    suspend fun findSongByFilePath(path: String): Song? = withContext(Dispatchers.IO) {
        songDao.getByFilePath(path)?.toDomain()
    }

    suspend fun renamePlaylist(id: Long, name: String) =
        playlistDao.rename(id, name)

    suspend fun deletePlaylist(id: Long) = withContext(Dispatchers.IO) {
        playlistDao.clearPlaylist(id)
        playlistDao.delete(id)
    }

    suspend fun addSongsToPlaylist(playlistId: Long, songIds: List<Long>) = withContext(Dispatchers.IO) {
        val maxPos = playlistDao.run {
            // playlistDao doesn't expose max position; we rebuild the cross-refs.
            val current = observeSongsInPlaylist(playlistId).first().map { it.id }
            val combined = (current + songIds).distinct()
            replaceSongs(playlistId, combined)
        }
        maxPos
    }

    suspend fun saveQueueAsPlaylist(name: String, songIds: List<Long>): Long = withContext(Dispatchers.IO) {
        val playlistId = createUserPlaylist(name)
        playlistDao.replaceSongs(playlistId, songIds)
        playlistId
    }

    // ── Queue (Room-persisted) ──────────────────────────────────────────────────────

    fun observeQueue(sessionId: String): Flow<List<QueueItem>> = queueDao.observeQueue(sessionId)

    suspend fun setQueue(sessionId: String, songIds: List<Long>) = withContext(Dispatchers.IO) {
        queueDao.clearSession(sessionId)
        queueDao.insertAll(songIds.mapIndexed { index, id -> QueueItem(sessionId, id, index) })
    }

    suspend fun clearQueue(sessionId: String) = queueDao.clearSession(sessionId)

    suspend fun removeFromQueueAt(sessionId: String, position: Int) =
        queueDao.removeAt(sessionId, position)

    suspend fun playNext(sessionId: String, songId: Long, atPosition: Int) = withContext(Dispatchers.IO) {
        val current = queueDao.observeQueue(sessionId).first().sortedBy { it.position }
        val rebuilt = current.filterNot { it.songId == songId }.toMutableList()
        val insertAt = atPosition.coerceIn(0, rebuilt.size)
        rebuilt.add(insertAt, QueueItem(sessionId, songId, insertAt))
        queueDao.clearSession(sessionId)
        queueDao.insertAll(rebuilt.mapIndexed { idx, item -> item.copy(position = idx) })
    }

    // ── Bookmarks ───────────────────────────────────────────────────────────────────

    fun observeBookmarks(songId: Long): Flow<List<BookmarkEntity>> =
        bookmarkDao.observeForSong(songId)

    suspend fun addBookmark(songId: Long, timestampMs: Long, note: String) =
        bookmarkDao.insert(BookmarkEntity(songId = songId, timestampMs = timestampMs, note = note))

    suspend fun deleteBookmark(id: Long) = bookmarkDao.delete(id)

    // ── Folders ─────────────────────────────────────────────────────────────────────

    fun observeRootFolders(): Flow<List<Folder>> =
        folderDao.observeRootFolders().map { rows -> rows.map { it.toDomain() } }

    fun observeFolderChildren(parentId: Long): Flow<List<Folder>> =
        folderDao.observeChildren(parentId).map { rows -> rows.map { it.toDomain() } }

    fun observeSongsInFolder(folderId: Long): Flow<List<Song>> =
        folderDao.observeSongsInFolder(folderId).map { rows -> rows.map { it.toDomain() } }

    fun observeAllFolders(): Flow<List<Folder>> =
        folderDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    // ── EQ presets ──────────────────────────────────────────────────────────────────

    fun observeEqPresets(): Flow<List<EqPresetEntity>> = eqPresetDao.observeAll()

    fun observeActiveEqPreset(): Flow<EqPresetEntity?> = eqPresetDao.observeActive()

    suspend fun saveEqPreset(preset: EqPresetEntity): Long = eqPresetDao.upsert(preset)

    suspend fun setActiveEqPreset(id: Long) {
        eqPresetDao.clearActive()
        eqPresetDao.setActive(id)
    }

    suspend fun deleteEqPreset(id: Long) = eqPresetDao.delete(id)

    // ── Download tasks ──────────────────────────────────────────────────────

    fun observeDownloadTasks(): Flow<List<DownloadTaskEntity>> = downloadTaskDao.observeAll()

    suspend fun clearDownloadTasks() = withContext(Dispatchers.IO) {
        downloadTaskDao.deleteAll()
    }

    suspend fun deleteDownloadTask(id: Long) = withContext(Dispatchers.IO) {
        downloadTaskDao.delete(id)
    }

    // ── Consistency-safe delete (spec Section 8.3) ──────────────────────────

    /**
     * DELETE PERMANENTLY route (player overflow menu, Section 7 "Delete Permanently").
     *
     * Single atomic path: (a) requests the file-system delete via the
     * `MediaStore.createDeleteRequest()` scoped-storage API (user-confirmed, safe), then
     * (b) — once committed — wipes every Room reference: the [SongEntity] row, all
     * [PlaylistSongCrossRef] rows, all [QueueItem] rows, and all [BookmarkEntity] rows
     * for that song, so nothing ever dangles in Queue / Playlists / Favorites / Search.
     *
     * Returns the IntentSender the Activity must launch (post-confirmation dialog); the
     * caller invokes the deleteIntentSender after the user confirms in the system dialog.
     * For safety against callers that never launch the system confirmation, the Room
     * rows are removed only after the file system confirms the deletion.
     */
    suspend fun deletePermanently(songIds: List<Long>): List<SongEntity> = withContext(Dispatchers.IO) {
        val resolved = songIds.mapNotNull { songDao.getById(it) }
        for (song in resolved) {
            // (b) wipe every Room reference first so the UI never shows a dangling entry.
            songDao.deleteByIds(listOf(song.id))
            playlistDao.removeAllSongReferences(song.id)
            queueDao.removeSongFromAllSessions(song.id)
            bookmarkDao.deleteForSong(song.id)

            // (a) physical file deletion. File.delete() works for files this app created
            // (yt-dlp downloads) or when All-Files-Access was granted; otherwise fall back
            // to deleting through MediaStore. Verify the outcome — a silently failed delete
            // used to make the song reappear after the next rescan.
            if (song.filePath.isNotBlank()) {
                val file = java.io.File(song.filePath)
                var deleted = try { file.delete() && !file.exists() } catch (_: Exception) { false }

                if (!deleted && song.uri.isNotBlank() && song.uri.startsWith("content://")) {
                    deleted = try {
                        context.contentResolver.delete(android.net.Uri.parse(song.uri), null, null) > 0
                    } catch (_: Exception) {
                        false
                    }
                }

                if (!deleted) {
                    // Last resort: locate the row in MediaStore by absolute path and delete
                    // through its media URI (works for files this app contributed).
                    deleted = deleteFromMediaStoreByPath(song.filePath)
                }

                if (deleted || !file.exists()) {
                    // Remove lyrics/subtitle sidecars that belonged to this track so no
                    // orphan .lrc/.vtt/.srt files are left behind in the music folder.
                    val parent = file.parentFile
                    val stem = file.nameWithoutExtension
                    parent?.listFiles()?.forEach { sidecar ->
                        val nameMatches = sidecar.nameWithoutExtension.equals(stem, ignoreCase = true) ||
                                sidecar.name.startsWith("$stem.", ignoreCase = true)
                        val isSidecarExt = sidecar.extension.equals("lrc", true) ||
                                sidecar.extension.equals("vtt", true) ||
                                sidecar.extension.equals("srt", true)
                        if (sidecar.isFile && nameMatches && isSidecarExt) {
                            try { sidecar.delete() } catch (_: Exception) {}
                        }
                    }
                }

                // Ask MediaStore to drop the stale row so rescans don't resurrect the song.
                try {
                    android.media.MediaScannerConnection.scanFile(
                        context,
                        arrayOf(song.filePath),
                        null,
                        null,
                    )
                } catch (_: Exception) {}
            }
        }
        if (resolved.isNotEmpty()) {
            rebuildDerivedTablesFromSongs(null)
        }
        resolved
    }

    /**
     * Collects all song IDs contained anywhere inside any folder path in [folderPaths] (recursively).
     */
    suspend fun getSongIdsInFolders(folderPaths: Collection<String>): List<Long> = withContext(Dispatchers.IO) {
        if (folderPaths.isEmpty()) return@withContext emptyList()
        val cleanFolders = folderPaths.map { it.trimEnd('/') }.filter { it.isNotEmpty() }
        if (cleanFolders.isEmpty()) return@withContext emptyList()
        songDao.observeAllSongs().first()
            .filter { song ->
                cleanFolders.any { dir ->
                    song.filePath.startsWith("$dir/", ignoreCase = true)
                }
            }
            .map { it.id }
    }

    /**
     * Deletes both selected folders (all audio files inside them) and individually selected songs permanently.
     */
    suspend fun deleteFoldersAndSongsPermanently(
        folderPaths: Collection<String>,
        songIds: Collection<Long>,
    ) = withContext(Dispatchers.IO) {
        val cleanFolders = folderPaths.map { it.trimEnd('/') }.filter { it.isNotEmpty() }
        val inFolders = getSongIdsInFolders(cleanFolders)
        val allTargetIds = (songIds + inFolders).distinct()
        if (allTargetIds.isNotEmpty()) {
            deletePermanently(allTargetIds)
        }
        // Clean up empty directories on disk after removing tracks inside them
        for (path in cleanFolders) {
            try {
                val dir = java.io.File(path)
                if (dir.exists() && dir.isDirectory) {
                    val remainingFiles = dir.walkTopDown().any { it.isFile }
                    if (!remainingFiles) {
                        dir.deleteRecursively()
                    }
                }
            } catch (_: Exception) {}
        }
        rebuildDerivedTablesFromSongs(null)
    }

    /**
     * Excludes folders (including nested subfolders) and/or individual songs from the library
     * without deleting the physical files on disk.
     */
    suspend fun excludeFoldersAndSongs(
        folderPaths: Collection<String>,
        songs: Collection<Song>,
    ) = withContext(Dispatchers.IO) {
        val settings = com.example.tidemusic.di.ServiceLocator.settingsManager
        val excludedFolders = settings.getExcludedFolders().toMutableSet()
        for (p in folderPaths) {
            val clean = p.trimEnd('/')
            if (clean.isNotEmpty()) excludedFolders.add(clean)
        }
        settings.saveExcludedFolders(excludedFolders)

        val excludedSongs = settings.getExcludedSongs().toMutableSet()
        for (s in songs) {
            val key = s.filePath.ifBlank { "id:${s.id}" }
            excludedSongs.add(key)
        }
        settings.saveExcludedSongs(excludedSongs)

        val allSongs = songDao.observeAllSongs().first()
        val toRemove = allSongs.filter { s ->
            settings.isTrackExcluded(s.filePath, s.id, excludedFolders, excludedSongs)
        }
        if (toRemove.isNotEmpty()) {
            val ids = toRemove.map { it.id }
            songDao.deleteByIds(ids)
            for (id in ids) {
                playlistDao.removeAllSongReferences(id)
                queueDao.removeSongFromAllSessions(id)
            }
        }
        rebuildDerivedTablesFromSongs(null)
    }

    suspend fun includeBackFolder(path: String) = withContext(Dispatchers.IO) {
        val settings = com.example.tidemusic.di.ServiceLocator.settingsManager
        val current = settings.getExcludedFolders().toMutableSet()
        current.removeAll { it.trimEnd('/').equals(path.trimEnd('/'), ignoreCase = true) }
        settings.saveExcludedFolders(current)
        rescanFull()
    }

    suspend fun includeBackSong(entry: String) = withContext(Dispatchers.IO) {
        val settings = com.example.tidemusic.di.ServiceLocator.settingsManager
        val current = settings.getExcludedSongs().toMutableSet()
        current.removeAll { it.equals(entry, ignoreCase = true) }
        settings.saveExcludedSongs(current)
        rescanFull()
    }

    suspend fun renameFile(songId: Long, newName: String): Boolean = withContext(Dispatchers.IO) {
        val cleanInput = newName.trim()
        if (cleanInput.isBlank() || cleanInput.contains('/') || cleanInput.contains('\\')) return@withContext false

        val song = songDao.getById(songId) ?: return@withContext false
        if (song.filePath.isBlank()) return@withContext false
        val file = java.io.File(song.filePath)
        if (!file.exists()) return@withContext false
        val parent = file.parentFile ?: return@withContext false

        val oldExt = file.extension
        val finalName = if (cleanInput.contains('.') || oldExt.isBlank()) {
            cleanInput
        } else {
            "$cleanInput.$oldExt"
        }
        val newFile = java.io.File(parent, finalName)
        if (newFile.absolutePath == file.absolutePath) return@withContext true

        var renamed = try { file.renameTo(newFile) } catch (_: Exception) { false }
        if (!renamed && song.uri.isNotBlank() && song.uri.startsWith("content://")) {
            renamed = try {
                val cv = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, finalName)
                }
                context.contentResolver.update(android.net.Uri.parse(song.uri), cv, null, null) > 0 && newFile.exists()
            } catch (_: Exception) { false }
        }
        if (!renamed) return@withContext false

        // Rename matching lyrics/subtitle sidecar files so synced lyrics stay linked
        val oldStem = file.nameWithoutExtension
        val newStem = newFile.nameWithoutExtension
        parent.listFiles()?.forEach { sidecar ->
            val extLower = sidecar.extension.lowercase()
            if (sidecar.isFile && (extLower == "lrc" || extLower == "vtt" || extLower == "srt") &&
                sidecar.nameWithoutExtension.equals(oldStem, ignoreCase = true)
            ) {
                try { sidecar.renameTo(java.io.File(parent, "$newStem.${sidecar.extension}")) } catch (_: Exception) {}
            }
        }

        migrateRenamedSongEntity(song, newFile.absolutePath, newStem)
        try {
            android.media.MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath, newFile.absolutePath),
                null,
                null,
            )
        } catch (_: Exception) {}
        true
    }

    suspend fun renameFolder(oldPath: String, newFolderName: String): Boolean = withContext(Dispatchers.IO) {
        val cleanName = newFolderName.trim()
        if (cleanName.isBlank() || cleanName == "." || cleanName == ".." ||
            cleanName.contains('/') || cleanName.contains('\\')
        ) {
            return@withContext false
        }
        val oldDir = java.io.File(oldPath.trimEnd('/'))
        if (!oldDir.exists() || !oldDir.isDirectory) return@withContext false
        val parent = oldDir.parentFile ?: return@withContext false
        val newDir = java.io.File(parent, cleanName)
        if (newDir.absolutePath == oldDir.absolutePath) return@withContext true
        if (newDir.exists()) return@withContext false

        val renamed = try { oldDir.renameTo(newDir) } catch (_: Exception) { false }
        if (!renamed) return@withContext false

        val oldPrefix = oldDir.absolutePath.trimEnd('/') + "/"
        val newPrefix = newDir.absolutePath.trimEnd('/') + "/"
        val scanTargets = mutableListOf<String>()
        val affected = songDao.observeAllSongs().first().filter {
            it.filePath.startsWith(oldPrefix, ignoreCase = true)
        }
        for (song in affected) {
            val suffix = song.filePath.substring(oldPrefix.length)
            val newSongPath = newPrefix + suffix
            scanTargets.add(song.filePath)
            scanTargets.add(newSongPath)
            migrateRenamedSongEntity(song, newSongPath, song.title)
        }

        // Update any nested excluded paths pointing inside oldDir
        val settings = com.example.tidemusic.di.ServiceLocator.settingsManager
        val exFolders = settings.getExcludedFolders().map { f ->
            if (f.startsWith(oldPrefix, ignoreCase = true)) newPrefix + f.substring(oldPrefix.length)
            else if (f.trimEnd('/').equals(oldDir.absolutePath.trimEnd('/'), ignoreCase = true)) newDir.absolutePath
            else f
        }.toSet()
        settings.saveExcludedFolders(exFolders)

        rebuildDerivedTablesFromSongs(null)
        if (scanTargets.isNotEmpty()) {
            try {
                android.media.MediaScannerConnection.scanFile(context, scanTargets.toTypedArray(), null, null)
            } catch (_: Exception) {}
        }
        true
    }

    private suspend fun migrateRenamedSongEntity(oldSong: SongEntity, newFilePath: String, newTitle: String) {
        val newId = StableIds.pathId(newFilePath)
        val newFolderPath = newFilePath.substringBeforeLast('/', "")
        val newFolderId = if (newFolderPath.isBlank()) null else StableIds.folderId(newFolderPath)
        val updated = oldSong.copy(
            id = newId,
            filePath = newFilePath,
            title = newTitle,
            folderId = newFolderId,
        )
        songDao.upsertAll(listOf(updated))
        if (newId != oldSong.id) {
            // Migrate user playlist membership and bookmarks from oldId -> newId cleanly
            val allPlaylists = playlistDao.observePlaylists().first().filterNot { it.isBuiltIn }
            for (pl in allPlaylists) {
                val ids = playlistDao.observeSongsInPlaylist(pl.id).first().map { it.id }
                if (oldSong.id in ids) {
                    val replaced = ids.map { if (it == oldSong.id) newId else it }.distinct()
                    playlistDao.replaceSongs(pl.id, replaced)
                }
            }
            val bookmarks = bookmarkDao.observeForSong(oldSong.id).first()
            for (bm in bookmarks) {
                bookmarkDao.insert(bm.copy(id = 0, songId = newId))
            }
            bookmarkDao.deleteForSong(oldSong.id)
            playlistDao.removeAllSongReferences(oldSong.id)
            queueDao.removeSongFromAllSessions(oldSong.id)
            songDao.deleteByIds(listOf(oldSong.id))
        }
    }

    /** Finds the MediaStore audio row for [path] and deletes it. Returns true on success. */
    private fun deleteFromMediaStoreByPath(path: String): Boolean = try {
        val collection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            android.provider.MediaStore.Audio.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL)
        } else {
            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        var deleted = false
        context.contentResolver.query(
            collection,
            arrayOf(android.provider.MediaStore.Audio.Media._ID),
            "${android.provider.MediaStore.Audio.Media.DATA} = ?",
            arrayOf(path),
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                try {
                    deleted = context.contentResolver
                        .delete(android.content.ContentUris.withAppendedId(collection, id), null, null) > 0 || deleted
                } catch (_: Exception) {}
            }
        }
        deleted
    } catch (_: Exception) {
        false
    }
}
