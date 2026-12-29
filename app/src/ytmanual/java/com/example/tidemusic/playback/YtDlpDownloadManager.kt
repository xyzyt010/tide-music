package com.example.tidemusic.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Environment
import android.util.Log
import com.example.tidemusic.data.db.DownloadTaskDao
import com.example.tidemusic.data.db.DownloadTaskEntity
import com.example.tidemusic.domain.LibraryRepository
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * yt-dlp engine manager for the MANUALLY DOWNLOADED engine (Download section →
 * ⋯ → "Download yt-dlp"). Nothing is bundled: the user downloads the Android
 * CPython payload + latest yt-dlp script ([YtDlpAddonDownloader]) and this
 * manager then runs yt-dlp through youtubedl-android's Python launcher
 * ([YtDlpInitializer]).
 *
 * No FFmpeg payload is installed, so:
 *  - audio is saved in its best native container (m4a/opus/webm) instead of
 *    being transcoded to MP3;
 *  - subtitles are written as vtt/srt and converted to `.lrc` in-app by
 *    [com.example.tidemusic.util.SubtitleToLrcConverter].
 *
 * The built-in Rust engine is the default/fallback; this manager is only used
 * when the user picks yt-dlp (or for synced-lyrics downloads when yt-dlp has
 * been installed).
 */
class YtDlpDownloadManager(
    private val context: Context,
    private val downloadTaskDao: DownloadTaskDao,
    private val libraryRepository: LibraryRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _networkStatusMessage = MutableStateFlow<String?>(null)
    val networkStatusMessage: StateFlow<String?> = _networkStatusMessage.asStateFlow()

    private val _engineStatusMessage = MutableStateFlow<String?>(null)
    val engineStatusMessage: StateFlow<String?> = _engineStatusMessage.asStateFlow()

    /** Manual addon install state (progress bar in the Download screen). */
    val ytDlpAddonState: StateFlow<YtDlpAddonDownloader.AddonState> =
        YtDlpAddonDownloader.state

    private val _isYtDlpInstalled = MutableStateFlow(false)
    val isYtDlpInstalledState: StateFlow<Boolean> = _isYtDlpInstalled.asStateFlow()

    private val activeTasksCount = java.util.concurrent.atomic.AtomicInteger(0)

    init {
        checkNetworkAvailability()
        refreshInstalledState()
        scope.launch {
            YtDlpAddonDownloader.state.collect { st ->
                when (st) {
                    is YtDlpAddonDownloader.AddonState.Done -> {
                        refreshInstalledState()
                        _engineStatusMessage.value = null
                    }
                    is YtDlpAddonDownloader.AddonState.Error -> {
                        _engineStatusMessage.value = "yt-dlp download failed: ${st.message}"
                    }
                    else -> {}
                }
            }
        }
    }

    /** True when the manual yt-dlp engine is downloaded and ready to use. */
    fun isYtDlpInstalled(): Boolean = YtDlpAddonDownloader.isInstalled(context)

    fun refreshInstalledState() {
        _isYtDlpInstalled.value = isYtDlpInstalled()
    }

    /** Manual download of the yt-dlp engine (with progress state). */
    fun downloadYtDlpAddon() {
        _engineStatusMessage.value = null
        YtDlpAddonDownloader.download(context)
    }

    fun removeYtDlpAddon() {
        YtDlpAddonDownloader.remove(context)
        refreshInstalledState()
        _engineStatusMessage.value = null
    }

    fun checkNetworkAvailability(): String {
        var isConnected = false
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val activeNetwork = cm.activeNetwork
                val caps = cm.getNetworkCapabilities(activeNetwork)
                isConnected = caps != null && (
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    )
            }
        } catch (e: Exception) {
            Log.e("YtDlpDownload", "Error checking network availability", e)
            isConnected = true
        }
        val msg = if (!isConnected) "No internet connection" else null
        _networkStatusMessage.value = msg
        return msg ?: "Connected"
    }

    fun enqueueDownload(
        url: String,
        downloadWithLyrics: Boolean = true,
        qualityKbps: Int = 320,
        engine: String = "yt-dlp",
        embedThumbnail: Boolean = true,
    ) {
        scope.launch {
            val networkStatus = checkNetworkAvailability()
            if (networkStatus == "No internet connection") {
                Log.w("YtDlpDownload", "Aborting download: $networkStatus")
                return@launch
            }
            refreshInstalledState()
            if (!isYtDlpInstalled()) {
                val msg = "yt-dlp isn't downloaded yet — open the ⋯ menu and tap \"Download yt-dlp\" first. " +
                    "The built-in Rust engine works without any download."
                _engineStatusMessage.value = msg
                Log.w("YtDlpDownload", msg)
                return@launch
            }

            _engineStatusMessage.value = null
            val engineReady = YtDlpInitializer.ensureInitialized(context)
            if (!engineReady) {
                val msg = "yt-dlp runtime could not start — try Remove yt-dlp then Download yt-dlp again."
                _engineStatusMessage.value = msg
                Log.e("YtDlpDownload", msg)
                DownloadService.stop(context)
                return@launch
            }

            val addedAt = System.currentTimeMillis()
            val entity = DownloadTaskEntity(
                sourceUrl = url,
                status = "Queued",
                progress = 0,
                destinationPath = null,
                addedAt = addedAt,
            )
            val taskId = downloadTaskDao.insert(entity)

            val taskDir = File(context.cacheDir, "ytdlp_task_${taskId}_${System.currentTimeMillis()}")
            if (!taskDir.exists()) taskDir.mkdirs()

            val active = activeTasksCount.incrementAndGet()
            DownloadService.update(context, active, 0, url)

            try {
                downloadTaskDao.updateProgress(taskId, "Fetching info...", 8)
                val lastReportedProgress = java.util.concurrent.atomic.AtomicInteger(8)

                fun reportMonotonicProgress(rawPercent: Float, stageLabel: String) {
                    val prev = lastReportedProgress.get()
                    val mapped = if (rawPercent < 0f) {
                        (prev + 2).coerceIn(10, 24)
                    } else {
                        (15 + (rawPercent * 0.72f)).toInt().coerceIn(15, 87)
                    }
                    if (mapped > prev && lastReportedProgress.compareAndSet(prev, mapped)) {
                        DownloadService.update(context, activeTasksCount.get(), mapped, url)
                        scope.launch {
                            downloadTaskDao.updateProgress(taskId, stageLabel, mapped)
                        }
                    }
                }

                // Embed-thumbnail needs the on-demand FFmpeg artwork engine
                // (one-time download). If it can't be prepared, fall back to
                // native audio without artwork so the download still succeeds.
                var useEmbedArt = embedThumbnail
                if (useEmbedArt) {
                    downloadTaskDao.updateProgress(taskId, "Preparing artwork engine…", maxOf(lastReportedProgress.get(), 8))
                    val ready = ThumbnailEngine.ensureReady(context) { frac ->
                        val mapped = (8f + frac.coerceIn(0f, 1f) * 10f).toInt().coerceIn(8, 18)
                        val prev = lastReportedProgress.get()
                        if (mapped > prev && lastReportedProgress.compareAndSet(prev, mapped)) {
                            DownloadService.update(context, activeTasksCount.get(), mapped, url)
                            scope.launch {
                                downloadTaskDao.updateProgress(taskId, "Preparing artwork engine…", mapped)
                            }
                        }
                    }
                    if (!ready) {
                        Log.w("YtDlpDownload", "Artwork engine unavailable; continuing without embedded thumbnail")
                        useEmbedArt = false
                    }
                }
                val embedArtUsed = useEmbedArt
                val qualityOpt = when (qualityKbps) { 320 -> "0"; 192 -> "2"; 128 -> "5"; else -> "0" }

                fun buildRequest(withLyrics: Boolean): YoutubeDLRequest {
                    val req = YoutubeDLRequest(url)
                    req.addOption("-o", taskDir.absolutePath + "/%(title)s.%(ext)s")
                    if (embedArtUsed) {
                        // MP3 + embedded thumbnail cover art + title/artist tags.
                        req.addOption("-x")
                        req.addOption("--audio-format", "mp3")
                        req.addOption("--audio-quality", qualityOpt)
                        req.addOption("--embed-thumbnail")
                        req.addOption("--convert-thumbnails", "jpg")
                        req.addOption("--embed-metadata")
                    } else {
                        // No FFmpeg: pick the best single native audio container.
                        req.addOption("-f", "bestaudio[ext=m4a]/bestaudio[ext=opus]/bestaudio[ext=webm]/bestaudio/best")
                    }
                    req.addOption("--no-playlist")
                    req.addOption("--no-mtime")
                    req.addOption("--force-ipv4")
                    req.addOption("--no-check-certificates")
                    req.addOption("--geo-bypass")
                    if (withLyrics) {
                        req.addOption("--write-subs")
                        req.addOption("--write-auto-subs")
                        req.addOption("--sub-langs", "en.*,en,eng,en-US,en-GB,.*-orig,-live_chat")
                        req.addOption("--sub-format", "vtt/srt/best")
                        // Subtitles are converted to .lrc in-app.
                    }
                    return req
                }

                try {
                    val request = buildRequest(downloadWithLyrics)
                    YoutubeDL.getInstance().execute(request, taskId.toString()) { progress, _, _ ->
                        reportMonotonicProgress(progress, "Downloading")
                    }
                } catch (firstAttemptError: Exception) {
                    Log.w("YtDlpDownload", "Primary download failed. Trying audio-only fallback...", firstAttemptError)
                    if (downloadWithLyrics) {
                        lastReportedProgress.updateAndGet { maxOf(it, 12) }
                        downloadTaskDao.updateProgress(taskId, "Retrying Audio...", lastReportedProgress.get())
                        val fallbackRequest = buildRequest(false)
                        YoutubeDL.getInstance().execute(fallbackRequest, taskId.toString()) { progress, _, _ ->
                            reportMonotonicProgress(progress, "Downloading Audio")
                        }
                    } else {
                        throw firstAttemptError
                    }
                }

                lastReportedProgress.set(93)
                DownloadService.update(context, activeTasksCount.get(), 93, url)
                downloadTaskDao.updateProgress(taskId, "Finalizing...", 93)

                val publicMusicDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    "TideMusic",
                )
                if (!publicMusicDir.exists()) publicMusicDir.mkdirs()

                val allFiles = taskDir.listFiles()?.filter {
                    it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl")
                } ?: emptyList()
                val audioExts = setOf("m4a", "mp3", "opus", "ogg", "weba", "webm", "aac", "mp4")
                val audioFiles = allFiles.filter { it.extension.lowercase() in audioExts }
                val lrcFiles = allFiles.filter { it.extension.equals("lrc", true) }
                val subFiles = allFiles.filter { it.extension.equals("vtt", true) || it.extension.equals("srt", true) }

                var lyricsSynced = false
                val lyricsAttempted = downloadWithLyrics
                val scanPaths = mutableListOf<String>()

                for (audioFile in audioFiles) {
                    val publicAudio = File(publicMusicDir, audioFile.name)
                    try {
                        audioFile.copyTo(publicAudio, overwrite = true)
                        scanPaths.add(publicAudio.absolutePath)
                    } catch (e: Exception) {
                        Log.e("YtDlpDownload", "Failed to copy audio file", e)
                        scanPaths.add(audioFile.absolutePath)
                    }

                    if (downloadWithLyrics) {
                        val baseName = audioFile.nameWithoutExtension
                        val publicLrc = File(publicMusicDir, "$baseName.lrc")

                        val matchingLrc = lrcFiles.firstOrNull { it.nameWithoutExtension.equals(baseName, true) }
                            ?: lrcFiles.firstOrNull {
                                it.name.startsWith(baseName, true) && it.nameWithoutExtension.endsWith("-orig", true)
                            }
                            ?: lrcFiles.firstOrNull { it.name.startsWith(baseName, true) || it.name.contains(baseName) }

                        if (matchingLrc != null && matchingLrc.length() > 0L) {
                            try {
                                matchingLrc.copyTo(publicLrc, overwrite = true)
                                if (publicLrc.exists() && publicLrc.length() > 0L) lyricsSynced = true
                            } catch (e: Exception) {
                                Log.w("YtDlpDownload", "Failed copying native .lrc: ${matchingLrc.name}", e)
                            }
                        } else {
                            val matchingSub = subFiles.firstOrNull {
                                it.name.startsWith(baseName, true) && it.nameWithoutExtension.endsWith("-orig", true)
                            } ?: subFiles.firstOrNull { it.name.startsWith(baseName, true) || it.name.contains(baseName) }
                            if (matchingSub != null) {
                                try {
                                    val success = com.example.tidemusic.util.SubtitleToLrcConverter.convertToLrc(matchingSub, publicLrc)
                                    if (success && publicLrc.exists() && publicLrc.length() > 0L) {
                                        lyricsSynced = true
                                    } else {
                                        try { if (publicLrc.exists()) publicLrc.delete() } catch (_: Exception) {}
                                    }
                                } catch (e: Exception) {
                                    Log.w("YtDlpDownload", "Failed converting subtitle: ${matchingSub.name}", e)
                                    try { if (publicLrc.exists()) publicLrc.delete() } catch (_: Exception) {}
                                }
                            } else {
                                Log.i("YtDlpDownload", "No subtitles found for track: ${audioFile.name}")
                                try { if (publicLrc.exists()) publicLrc.delete() } catch (_: Exception) {}
                            }
                        }
                    }
                }

                try { taskDir.deleteRecursively() } catch (_: Exception) {}

                try {
                    libraryRepository.ensureYtDlpPlaylist()
                    libraryRepository.rescanIncremental()
                    for (path in scanPaths) addPathToYtDlpPlaylist(path, url)
                } catch (e: Exception) {
                    Log.e("YtDlpDownload", "Failed direct rescanIncremental / Download playlist", e)
                }

                val hasEmbeddedArt = embedArtUsed && audioFiles.any { it.extension.equals("mp3", true) }
                val finalStatus = when {
                    hasEmbeddedArt && lyricsSynced -> "Done • Synced Lyrics • cover art embedded"
                    hasEmbeddedArt -> "Done • Audio (MP3) • cover art embedded"
                    lyricsSynced -> "Done • Subtitles / Synced Lyrics"
                    lyricsAttempted -> "Done • No Subtitles or Lyrics Found"
                    else -> "Done • Audio Only"
                }
                val finalPath = scanPaths.firstOrNull() ?: publicMusicDir.absolutePath
                downloadTaskDao.updateFinal(taskId, finalStatus, finalPath)

                if (scanPaths.isNotEmpty()) {
                    android.media.MediaScannerConnection.scanFile(context, scanPaths.toTypedArray(), null) { _, _ ->
                        scope.launch {
                            try {
                                libraryRepository.rescanIncremental()
                                for (path in scanPaths) addPathToYtDlpPlaylist(path, url)
                            } catch (_: Exception) {}
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("YtDlpDownload", "Download failed for $url", e)
                downloadTaskDao.updateFinal(taskId, "Failed: ${e.message}", null)
                _engineStatusMessage.value =
                    "yt-dlp download failed: ${e.message}. The built-in Rust engine works without any download."
            } finally {
                YtDlpInitializer.destroyTask(taskId.toString())
                val remaining = activeTasksCount.decrementAndGet()
                if (remaining <= 0) DownloadService.stop(context)
                else DownloadService.update(context, remaining, 100, "Processing queue...")
            }
        }
    }

    private suspend fun addPathToYtDlpPlaylist(path: String, sourceUrl: String = "") {
        try {
            if (sourceUrl.isNotBlank()) libraryRepository.setSongSourceUrlByPath(path, sourceUrl)
            val song = libraryRepository.findSongByFilePath(path)
            if (song != null) {
                libraryRepository.addSongToYtDlpPlaylist(song.id)
                if (sourceUrl.isNotBlank()) libraryRepository.setSongSourceUrl(song.id, sourceUrl)
            } else {
                Log.w("YtDlpDownload", "Song not yet in library for path=$path")
            }
        } catch (e: Exception) {
            Log.e("YtDlpDownload", "Failed adding to yt-dlp playlist", e)
        }
    }
}
