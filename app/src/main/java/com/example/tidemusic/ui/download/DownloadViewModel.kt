package com.example.tidemusic.ui.download

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tidemusic.data.db.DownloadTaskEntity
import com.example.tidemusic.domain.LibraryRepository
import com.example.tidemusic.domain.Song
import com.example.tidemusic.playback.PlaybackController
import com.example.tidemusic.playback.RustYtDlpBridge
import com.example.tidemusic.playback.RustYtDlpDownloadManager
import com.example.tidemusic.playback.YtDlpDownloadManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Download screen ViewModel (spec Section 6.6 + 8.6).
 *
 * Active download tasks + songs from the auto-created "yt-dlp" playlist.
 * Removing a song from this screen removes it from the playlist; permanent
 * delete also removes the file from the library.
 */
class DownloadViewModel(
    private val repository: LibraryRepository,
    private val downloadManager: YtDlpDownloadManager,
    private val playbackController: PlaybackController,
    private val rustDownloadManager: RustYtDlpDownloadManager? = null,
) : ViewModel() {

    private val _url = MutableStateFlow("")
    val url: StateFlow<String> = _url

    val networkStatusMessage: StateFlow<String?> = downloadManager.networkStatusMessage

    /** Set only if the lazy yt-dlp/FFmpeg load fails on the first download. */
    val engineStatusMessage: StateFlow<String?> = downloadManager.engineStatusMessage

    /** Manual "Download yt-dlp" addon state (progress in the Download screen). */
    val ytDlpAddonState: StateFlow<com.example.tidemusic.playback.YtDlpAddonDownloader.AddonState> =
        downloadManager.ytDlpAddonState

    /** True once the user has manually downloaded the yt-dlp binary. */
    val isYtDlpInstalled: StateFlow<Boolean> = downloadManager.isYtDlpInstalledState

    fun downloadYtDlpAddon() = downloadManager.downloadYtDlpAddon()

    fun removeYtDlpAddon() = downloadManager.removeYtDlpAddon()

    fun refreshYtDlpInstalledState() = downloadManager.refreshInstalledState()

    private val _tasks = repository.observeDownloadTasks().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList(),
    )

    val tasks: StateFlow<List<DownloadTaskEntity>> = _tasks

    val activeTasks = _tasks.map { list ->
        list.filter { !it.status.startsWith("Done") }
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList(),
    )

    /** Songs in the yt-dlp playlist — primary list on the Download page. */
    val ytDlpSongs: StateFlow<List<Song>> = repository.observeYtDlpSongs().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList(),
    )

    val playlists: StateFlow<List<com.example.tidemusic.domain.Playlist>> = repository.observePlaylists().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList(),
    )

    private val _downloadWithLyrics = MutableStateFlow(true)
    val downloadWithLyrics: StateFlow<Boolean> = _downloadWithLyrics

    private val _qualityKbps = MutableStateFlow(320)
    val qualityKbps: StateFlow<Int> = _qualityKbps

    private val _engine = MutableStateFlow(
        com.example.tidemusic.di.ServiceLocator.settingsManager.getDownloaderEngine()
    )
    val engine: StateFlow<String> = _engine

    fun setUrl(v: String) { _url.value = v }

    fun setDownloadWithLyrics(value: Boolean) {
        _downloadWithLyrics.value = value
    }

    /** Download setting: embed the video thumbnail as the song's cover art. */
    val embedThumbnail: StateFlow<Boolean> =
        com.example.tidemusic.di.ServiceLocator.settingsManager.embedThumbnail

    fun setEmbedThumbnail(value: Boolean) {
        com.example.tidemusic.di.ServiceLocator.settingsManager.setEmbedThumbnail(value)
    }

    fun setQualityKbps(value: Int) {
        _qualityKbps.value = value
    }

    fun setEngine(value: String) {
        _engine.value = value
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try { com.example.tidemusic.di.ServiceLocator.settingsManager.setDownloaderEngine(value) }
            catch (_: Exception) {}
        }
    }

    /** Rust engine availability (false on ABIs without the bundled .so). */
    val isRustEngineReady: Boolean get() = RustYtDlpBridge.isAvailable

    val isUrlValid: Boolean get() {
        val s = _url.value.trim()
        return s.startsWith("http://") || s.startsWith("https://")
    }

    val canDownload: Boolean
        get() = isUrlValid

    fun refreshNetworkStatus() {
        downloadManager.checkNetworkAvailability()
    }

    fun enqueueDownload() {
        downloadManager.checkNetworkAvailability()
        if (!isUrlValid || networkStatusMessage.value != null) return
        // Re-ensure playlist exists in case user deleted it earlier
        viewModelScope.launch {
            try { repository.ensureYtDlpPlaylist() } catch (_: Exception) {}
        }
        // Rust is built in and ready on installation (fast path; falls back to
        // the manually downloaded yt-dlp by itself for other sites / failures /
        // lyrics). yt-dlp is the manual extra engine downloaded above.
        val embedThumb = embedThumbnail.value
        if (_engine.value == "rust" && rustDownloadManager != null) {
            rustDownloadManager.enqueueDownload(
                url = _url.value.trim(),
                downloadWithLyrics = _downloadWithLyrics.value,
                qualityKbps = _qualityKbps.value,
                embedThumbnail = embedThumb,
            )
        } else {
            downloadManager.enqueueDownload(
                url = _url.value.trim(),
                downloadWithLyrics = _downloadWithLyrics.value,
                qualityKbps = _qualityKbps.value,
                engine = _engine.value,
                embedThumbnail = embedThumb,
            )
        }
        _url.value = ""
    }

    fun clearAll() {
        viewModelScope.launch {
            try { repository.clearDownloadTasks() } catch (_: Exception) {}
        }
    }

    fun removeTask(taskId: Long) {
        viewModelScope.launch {
            try { repository.deleteDownloadTask(taskId) } catch (_: Exception) {}
        }
    }

    /** Remove song from yt-dlp playlist only (keeps file in library). */
    fun removeFromYtDlpPlaylist(songId: Long) {
        viewModelScope.launch {
            try { repository.removeSongFromYtDlpPlaylist(songId) } catch (_: Exception) {}
        }
    }

    /** Remove from playlist + delete file permanently. */
    fun deleteSongPermanently(songId: Long) {
        viewModelScope.launch {
            try {
                repository.removeSongFromYtDlpPlaylist(songId)
                repository.deletePermanently(listOf(songId))
            } catch (_: Exception) {}
        }
    }

    fun playSongAt(index: Int, songs: List<Song>) {
        try {
            playbackController.setQueue(songs, startIndex = index)
        } catch (_: Exception) {}
    }

    fun rescanLibrary() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                repository.rescanFull()
            } catch (_: Exception) {}
        }
    }

    fun deleteMultipleSongsPermanently(songIds: Set<Long>) {
        viewModelScope.launch {
            try {
                songIds.forEach { id -> repository.removeSongFromYtDlpPlaylist(id) }
                repository.deletePermanently(songIds.toList())
            } catch (_: Exception) {}
        }
    }

    fun addSongsToQueue(songs: List<Song>) {
        try {
            playbackController.addToQueue(songs)
        } catch (_: Exception) {}
    }

    fun addSongsToPlaylist(playlistId: Long, songIds: List<Long>) {
        viewModelScope.launch {
            try {
                repository.addSongsToPlaylist(playlistId, songIds)
            } catch (_: Exception) {}
        }
    }
}
