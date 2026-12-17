package com.example.tidemusic.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Environment
import android.util.Log
import com.example.tidemusic.data.db.DownloadTaskDao
import com.example.tidemusic.data.db.DownloadTaskEntity
import com.example.tidemusic.domain.LibraryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Manual yt-dlp engine: runs the yt-dlp binary the user downloaded in the
 * Download section ("Download yt-dlp" button, [YtDlpAddonDownloader]) as a
 * subprocess — yt-dlp is NOT bundled in the APK. The built-in Rust engine is
 * the default/fallback; this manager is used when the user picks yt-dlp, or as
 * the Rust engine's fallback for lyrics/non-YouTube downloads.
 *
 * No FFmpeg is bundled, so audio is downloaded in its best native container
 * (m4a/opus/webm — all playable and indexed by the app) instead of being
 * transcoded to MP3, and subtitles are downloaded as vtt/srt and converted to
 * .lrc by the app itself.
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

    /** Manual addon download state (progress bar in the Download screen). */
    val ytDlpAddonState: StateFlow<YtDlpAddonDownloader.AddonState> =
        YtDlpAddonDownloader.state

    private val _isYtDlpInstalled = MutableStateFlow(false)
    val isYtDlpInstalledState: StateFlow<Boolean> = _isYtDlpInstalled.asStateFlow()

    private val activeTasksCount = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var currentProcess: Process? = null

    init {
        checkNetworkAvailability()
        refreshInstalledState()
        // Single collector for the manual addon download lifecycle.
        scope.launch {
            YtDlpAddonDownloader.state.collect { st ->
                when (st) {
                    is YtDlpAddonDownloader.AddonState.Done -> {
                        refreshInstalledState()
                        // No persistent status text: the progress card disappears
                        // and download/remove is managed from the ⋯ menu.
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

    fun isYtDlpInstalled(): Boolean = YtDlpAddonDownloader.isInstalled(context)

    fun refreshInstalledState() {
        _isYtDlpInstalled.value = isYtDlpInstalled()
    }

    /** Manual download of the yt-dlp engine binary (with progress state). */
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
                val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                isConnected = caps != null && (
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking network availability", e)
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
    ) {
        scope.launch {
            if (checkNetworkAvailability() == "No internet connection") {
                Log.w(TAG, "Aborting download: no internet")
                return@launch
            }
            refreshInstalledState()
            if (!isYtDlpInstalled()) {
                _engineStatusMessage.value =
                    "yt-dlp isn't downloaded yet — tap \"Download yt-dlp\" above first. " +
                        "The built-in Rust engine needs no download."
                return@launch
            }
            _engineStatusMessage.value = null

            val binary = YtDlpAddonDownloader.binaryFile(context)
            val addedAt = System.currentTimeMillis()
            val taskId = downloadTaskDao.insert(
                DownloadTaskEntity(
                    sourceUrl = url,
                    status = "Queued",
                    progress = 0,
                    destinationPath = null,
                    addedAt = addedAt,
                )
            )
            val taskDir = File(context.cacheDir, "yttask_${taskId}_${System.currentTimeMillis()}")
            if (!taskDir.exists()) taskDir.mkdirs()

            val active = activeTasksCount.incrementAndGet()
            DownloadService.update(context, active, 0, url)

            var process: Process? = null
            try {
                downloadTaskDao.updateProgress(taskId, "Fetching info...", 8)
                val lastReported = java.util.concurrent.atomic.AtomicInteger(8)

                fun report(rawPercent: Float, label: String) {
                    val mapped = (15f + rawPercent.coerceIn(0f, 100f) * 0.72f).toInt().coerceIn(15, 87)
                    val prev = lastReported.get()
                    if (mapped > prev && lastReported.compareAndSet(prev, mapped)) {
                        DownloadService.update(context, activeTasksCount.get(), mapped, url)
                        scope.launch { downloadTaskDao.updateProgress(taskId, label, mapped) }
                    }
                }

                val cmd = mutableListOf(
                    binary.absolutePath,
                    "--newline",
                    "--no-playlist",
                    "--no-mtime",
                    "--force-ipv4",
                    "-o", taskDir.absolutePath + "/%(title)s.%(ext)s",
                    // No bundled FFmpeg: take the best native audio container.
                    "-f", "bestaudio[ext=m4a]/bestaudio[ext=opus]/bestaudio/best",
                )
                if (downloadWithLyrics) {
                    cmd += listOf(
                        "--write-subs",
                        "--write-auto-subs",
                        "--sub-langs", "en.*,en,eng,en-US,en-GB,.*-orig,-live_chat",
                        "--sub-format", "vtt/srt/best",
                    )
                }
                cmd += url

                Log.i(TAG, "Running manually downloaded yt-dlp: ${cmd.first()} …")
                process = ProcessBuilder(cmd)
                    .directory(taskDir)
                    .redirectErrorStream(true)
                    .apply {
                        environment().apply {
                            put("HOME", context.filesDir.absolutePath)
                            put("TMPDIR", context.cacheDir.absolutePath)
                            put("PATH", "/sbin:/system/sbin:/system/bin:/system/xbin")
                            put("XDG_CACHE_HOME", context.cacheDir.absolutePath)
                        }
                    }
                    .start()
                currentProcess = process

                val outLines = mutableListOf<String>()
                process.inputStream.bufferedReader().use { reader ->
                    reader.lineSequence().forEach { line ->
                        if (line.isNotBlank()) {
                            outLines += line
                            val pct = Regex("""(\d+(?:\.\d+)?)%""").find(line)
                                ?.groupValues?.getOrNull(1)?.toFloatOrNull()
                            if (line.contains("[download]") && pct != null) {
                                report(pct, "Downloading")
                            }
                        }
                    }
                }
                val exit = process.waitFor(30, TimeUnit.MINUTES)
                if (!exit || process.exitValue() != 0) {
                    val tail = outLines.takeLast(3).joinToString(" | ")
                    throw IllegalStateException(
                        "yt-dlp binary could not run/download (exit=${runCatching { process.exitValue() }.getOrNull()}). $tail"
                    )
                }

                lastReported.set(93)
                DownloadService.update(context, activeTasksCount.get(), 93, url)
                downloadTaskDao.updateProgress(taskId, "Finalizing...", 93)

                val publicMusicDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    "TideMusic",
                )
                if (!publicMusicDir.exists()) publicMusicDir.mkdirs()

                val allFiles = taskDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: emptyList()
                val audioExts = setOf("m4a", "mp3", "opus", "ogg", "aac", "webm")
                val audioFiles = allFiles.filter { it.extension.lowercase() in audioExts }
                val subFiles = allFiles.filter { it.extension.lowercase() in setOf("vtt", "srt", "lrc") }
                val scanPaths = mutableListOf<String>()
                var lyricsSynced = false

                for (audioFile in audioFiles) {
                    val publicAudio = File(publicMusicDir, audioFile.name)
                    try {
                        audioFile.copyTo(publicAudio, overwrite = true)
                        scanPaths.add(publicAudio.absolutePath)
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to copy audio file", e)
                        scanPaths.add(audioFile.absolutePath)
                    }
                    if (downloadWithLyrics) {
                        val base = audioFile.nameWithoutExtension
                        val publicLrc = File(publicMusicDir, "$base.lrc")
                        val lrc = subFiles.firstOrNull { it.extension.equals("lrc", true) && it.name.startsWith(base) }
                        val sub = subFiles.firstOrNull { it.name.startsWith(base) }
                        try {
                            when {
                                lrc != null && lrc.length() > 0 -> {
                                    lrc.copyTo(publicLrc, overwrite = true)
                                    lyricsSynced = publicLrc.length() > 0L
                                }
                                sub != null -> {
                                    lyricsSynced =
                                        com.example.tidemusic.util.SubtitleToLrcConverter.convertToLrc(sub, publicLrc) &&
                                            publicLrc.exists() && publicLrc.length() > 0L
                                    if (!lyricsSynced) try { if (publicLrc.exists()) publicLrc.delete() } catch (_: Exception) {}
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }

                try { taskDir.deleteRecursively() } catch (_: Exception) {}

                try {
                    libraryRepository.ensureYtDlpPlaylist()
                    libraryRepository.rescanIncremental()
                    for (path in scanPaths) addPathToYtDlpPlaylist(path, url)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed rescan/playlist", e)
                }

                val finalStatus = when {
                    lyricsSynced -> "Done • Subtitles / Synced Lyrics"
                    downloadWithLyrics -> "Done • No Subtitles or Lyrics Found"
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
                Log.e(TAG, "Manual yt-dlp download failed for $url", e)
                downloadTaskDao.updateFinal(taskId, "Failed: ${e.message}", null)
                _engineStatusMessage.value =
                    "yt-dlp download failed: ${e.message}. The built-in Rust engine is ready to use."
            } finally {
                try { process?.destroy() } catch (_: Exception) {}
                if (currentProcess === process) currentProcess = null
                try { taskDir.deleteRecursively() } catch (_: Exception) {}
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
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed adding to playlist", e)
        }
    }

    companion object {
        private const val TAG = "YtDlpManual"
    }
}
