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
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Rust downloader engine (`rusty_ytdl` via `libtide_ytdl.so`).
 *
 * SAME techniques + SAME fallback shape + SAME offload/onload contract as
 * [YtDlpDownloadManager], but in Rust:
 *
 * Techniques mirrored:
 * 1. Best-audio extraction (yt-dlp `--extract-audio --audio-format mp3
 *    --audio-quality`  <=> Rust best-audio stream pick + FFmpeg convert below).
 * 2. `--embed-metadata` / `--embed-thumbnail`: best-effort — the Rust stream URL
 *    usually resolves with metadata; thumbnail embedding is skipped (artwork is
 *    resolved at scan time via MediaStore/MMR like any other file).
 * 3. `--write-subs/--write-auto-subs --convert-subs lrc`: NOT available in
 *    `rusty_ytdl 0.7.4` (no caption API). When lyrics are requested the task is
 *    routed to the yt-dlp engine instead — same UX, no silent lyrics loss.
 * 4. `--force-ipv4`: forwarded to Rust; honored best-effort (system resolver +
 *    `java.net.preferIPv4Stack`, same as the rest of the app).
 * 5. `--no-playlist`, `--no-mtime`, `--geo-bypass`, `--no-check-certificates`:
 *    single-video semantics are inherent (rusty_ytdl has no playlist mode);
 *    TLS verification stays ON in Rust (strictly safer).
 *
 * Fallback mirrored:
 * - Inside Rust: full info -> basic info retry (see `rust/tide-ytdl/src/lib.rs`).
 * - Across engines: unsupported site (non-YouTube) or Rust failure ->
 *   [YtDlpDownloadManager.enqueueDownload] with the same arguments.
 *
 * Offload/onload mirrored:
 * - Nothing loads at startup. [RustYtDlpBridge.ensureLoaded] maps the `.so`
 *   (≈8.5 MB arm64 vs ~48 MB/ABI of Python payload) only on the first Rust
 *   download; [YtDlpInitializer.ensureFFmpeg] prepares the FFmpeg binary
 *   WITHOUT touching Python. Idle/background playback never pays for either.
 * - Per task the Tokio runtime lives only for the download; [RustYtDlpBridge.nativeCancel]
 *   is invoked in `finally`, exactly like `destroyProcessById` on the yt-dlp path.
 */
class RustYtDlpDownloadManager(
    private val context: Context,
    private val downloadTaskDao: DownloadTaskDao,
    private val libraryRepository: LibraryRepository,
    private val ytdlpFallback: YtDlpDownloadManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _engineStatusMessage = MutableStateFlow<String?>(null)
    val engineStatusMessage: StateFlow<String?> = _engineStatusMessage.asStateFlow()

    private val activeTasksCount = java.util.concurrent.atomic.AtomicInteger(0)

    fun checkNetworkAvailability(): String = ytdlpFallback.checkNetworkAvailability()

    fun enqueueDownload(
        url: String,
        downloadWithLyrics: Boolean = true,
        qualityKbps: Int = 320,
        engine: String = "rust",
        embedThumbnail: Boolean = true,
    ) {
        scope.launch {
            val networkStatus = checkNetworkAvailability()
            if (networkStatus == "No internet connection") {
                Log.w(TAG, "Aborting Rust download: $networkStatus")
                return@launch
            }

            _engineStatusMessage.value = null

            // Lyrics need captions: route to the optional yt-dlp engine ONLY when
            // it has actually been downloaded (Download section → ⋯ → Download
            // yt-dlp). Otherwise the built-in Rust engine downloads the audio
            // without lyrics — it must NEVER silently hand the job to a missing
            // yt-dlp, which previously made every default download do nothing.
            val ytDlpReady = runCatching { ytdlpFallback.isYtDlpInstalled() }.getOrDefault(false)
            if (downloadWithLyrics && ytDlpReady) {
                Log.i(TAG, "Lyrics requested and yt-dlp installed, routing to yt-dlp engine")
                ytdlpFallback.enqueueDownload(url, downloadWithLyrics, qualityKbps, "yt-dlp", embedThumbnail)
                return@launch
            }
            if (downloadWithLyrics && !ytDlpReady) {
                Log.i(TAG, "Lyrics requested but yt-dlp not downloaded; Rust downloads audio only")
            }

            // Load the bundled Rust native library (preloaded at app startup).
            val rustOk = RustYtDlpBridge.ensureLoaded()
            if (!rustOk) {
                if (ytDlpReady) {
                    Log.i(TAG, "Rust engine unavailable, falling back to installed yt-dlp")
                    ytdlpFallback.enqueueDownload(url, downloadWithLyrics, qualityKbps, "yt-dlp", embedThumbnail)
                } else {
                    _engineStatusMessage.value =
                        "Rust engine could not load on this device (${RustYtDlpBridge.loadError ?: "unknown error"}). " +
                            "Download yt-dlp from the ⋯ menu to enable downloads."
                }
                return@launch
            }
            if (!YtDlpInitializer.ensureFFmpeg(context)) {
                Log.w(TAG, "FFmpeg unavailable; Rust download continues without MP3 convert")
            }

            val addedAt = System.currentTimeMillis()
            val entity = DownloadTaskEntity(
                sourceUrl = url,
                status = "Queued (Rust)",
                progress = 0,
                destinationPath = null,
                addedAt = addedAt,
            )
            val taskId = downloadTaskDao.insert(entity)
            val taskIdStr = taskId.toString()

            val taskDir = File(context.cacheDir, "rustytdl_task_${taskId}_${System.currentTimeMillis()}")
            if (!taskDir.exists()) taskDir.mkdirs()

            val active = activeTasksCount.incrementAndGet()
            DownloadService.update(context, active, 0, url)

            try {
                downloadTaskDao.updateProgress(taskId, "Fetching stream (Rust)...", 8)
                val lastReportedProgress = java.util.concurrent.atomic.AtomicInteger(8)

                val rawName = "audio_$taskId"
                val destRaw = File(taskDir, "$rawName.bin").absolutePath

                val callback = object : RustYtDlpBridge.DownloadCallback {
                    override fun onProgress(progress01: Float) {
                        val mapped = (10f + progress01.coerceIn(0f, 1f) * 76f).toInt().coerceIn(10, 86)
                        val prev = lastReportedProgress.get()
                        if (mapped > prev && lastReportedProgress.compareAndSet(prev, mapped)) {
                            DownloadService.update(context, activeTasksCount.get(), mapped, url)
                            scope.launch {
                                downloadTaskDao.updateProgress(taskId, "Downloading (Rust)", mapped)
                            }
                        }
                    }
                }

                val rc = withContext(Dispatchers.IO) {
                    RustYtDlpBridge.nativeDownload(
                        url, destRaw, taskIdStr, qualityKbps, false, true, callback,
                    )
                }

                when (rc) {
                    1 -> {
                        // Unsupported site: only hand over to yt-dlp if installed.
                        if (ytDlpReady) {
                            Log.i(TAG, "Rust engine: unsupported site, falling back to yt-dlp")
                            downloadTaskDao.updateProgress(taskId, "Switching engine...", 5)
                            ytdlpFallback.enqueueDownload(url, downloadWithLyrics, qualityKbps, "yt-dlp", embedThumbnail)
                            downloadTaskDao.updateFinal(taskId, "Done • Handed to yt-dlp", null)
                        } else {
                            downloadTaskDao.updateFinal(
                                taskId,
                                "Failed: unsupported link for the built-in engine (yt-dlp not downloaded)",
                                null,
                            )
                            _engineStatusMessage.value =
                                "That link isn't supported by the built-in Rust engine. " +
                                    "Download yt-dlp from the ⋯ menu for full site support."
                        }
                        return@launch
                    }
                    2 -> {
                        downloadTaskDao.updateFinal(taskId, "Failed: cancelled", null)
                        return@launch
                    }
                    3 -> throw java.io.IOException("Rust engine failed (see logcat $TAG)")
                }

                lastReportedProgress.set(90)
                DownloadService.update(context, activeTasksCount.get(), 90, url)
                downloadTaskDao.updateProgress(taskId, "Converting & finalizing...", 90)

                val rawFile = File(destRaw)
                if (!rawFile.exists() || rawFile.length() == 0L) {
                    throw java.io.IOException("Rust engine produced no audio")
                }

                val publicMusicDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    "TideMusic",
                )
                if (!publicMusicDir.exists()) publicMusicDir.mkdirs()

                // Resolve real title/artist/thumbnail via YouTube oEmbed when
                // possible (Rust only returns raw audio bytes).
                val meta = withContext(Dispatchers.IO) { ThumbnailEngine.fetchMeta(url) }
                val displayTitle = meta?.title?.takeIf { it.isNotBlank() }
                val baseTitle = sanitizeTitle(displayTitle) ?: sanitizeFileName(url)

                var publicAudio: File
                var converted = false
                var embedded = false
                if (embedThumbnail) {
                    // One-time ~35MB FFmpeg payload download on first use (progress shown).
                    val ready = ThumbnailEngine.ensureReady(context) { frac ->
                        val mapped = (88f + frac.coerceIn(0f, 1f) * 6f).toInt().coerceIn(88, 94)
                        val prev = lastReportedProgress.get()
                        if (mapped > prev && lastReportedProgress.compareAndSet(prev, mapped)) {
                            DownloadService.update(context, activeTasksCount.get(), mapped, url)
                            scope.launch { downloadTaskDao.updateProgress(taskId, "Preparing artwork engine…", mapped) }
                        }
                    }
                    val thumbFile = if (ready) ThumbnailEngine.fetchThumbnail(url, meta, taskDir) else null
                    val outMp3 = File(publicMusicDir, "$baseTitle.mp3")
                    lastReportedProgress.set(96)
                    DownloadService.update(context, activeTasksCount.get(), 96, url)
                    downloadTaskDao.updateProgress(taskId, "Embedding artwork…", 96)
                    val ok = if (ready) {
                        ThumbnailEngine.convertAndEmbed(
                            context, rawFile, thumbFile, outMp3,
                            displayTitle, meta?.artist, qualityKbps,
                        )
                    } else false
                    if (ok) {
                        publicAudio = outMp3
                        converted = true
                        embedded = thumbFile != null
                    } else {
                        val keep = File(publicMusicDir, "$baseTitle.m4a")
                        publicAudio = try {
                            rawFile.copyTo(keep, overwrite = true); keep
                        } catch (_: Exception) { rawFile }
                    }
                } else {
                    // No thumbnail request: keep original container (fast, no FFmpeg).
                    val keep = File(publicMusicDir, "$baseTitle.m4a")
                    publicAudio = try {
                        rawFile.copyTo(keep, overwrite = true); keep
                    } catch (_: Exception) { rawFile }
                }

                val scanPaths = mutableListOf(publicAudio.absolutePath)
                try { taskDir.deleteRecursively() } catch (_: Exception) {}

                try {
                    libraryRepository.ensureYtDlpPlaylist()
                    libraryRepository.rescanIncremental()
                    addPathToYtDlpPlaylist(publicAudio.absolutePath, url)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed rescan/playlist (Rust)", e)
                }

                val finalStatus = when {
                    !converted -> "Done • Audio (Rust, original format)"
                    embedded -> "Done • Audio (Rust) • cover art embedded"
                    downloadWithLyrics && !ytDlpReady -> "Done • Audio (Rust) • lyrics need yt-dlp"
                    else -> "Done • Audio (Rust)"
                }
                downloadTaskDao.updateFinal(taskId, finalStatus, publicAudio.absolutePath)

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
                // Cross-engine fallback on Rust failure (mirrors yt-dlp's own retry).
                if ((e.message ?: "").contains("Rust engine failed")) {
                    if (ytDlpReady) {
                        Log.w(TAG, "Rust download failed, falling back to installed yt-dlp for $url", e)
                        try {
                            ytdlpFallback.enqueueDownload(url, downloadWithLyrics, qualityKbps, "yt-dlp", embedThumbnail)
                            downloadTaskDao.updateFinal(taskId, "Done • Handed to yt-dlp", null)
                        } catch (fe: Exception) {
                            Log.e(TAG, "Fallback also failed", fe)
                            downloadTaskDao.updateFinal(taskId, "Failed: ${e.message}", null)
                        }
                    } else {
                        Log.e(TAG, "Rust download failed for $url (yt-dlp not downloaded)", e)
                        downloadTaskDao.updateFinal(taskId, "Failed: built-in engine could not fetch this link", null)
                        _engineStatusMessage.value =
                            "Built-in download failed for this link. Download yt-dlp from the ⋯ menu to retry with it."
                    }
                } else {
                    Log.e(TAG, "Rust download failed for $url", e)
                    downloadTaskDao.updateFinal(taskId, "Failed: ${e.message}", null)
                }
            } finally {
                // Same unload contract: no Rust worker survives the task.
                runCatching { RustYtDlpBridge.nativeCancel(taskIdStr) }
                val remaining = activeTasksCount.decrementAndGet()
                if (remaining <= 0) DownloadService.stop(context)
                else DownloadService.update(context, remaining, 100, "Processing queue...")
            }
        }
    }

    fun cancelTask(taskId: Long) {
        scope.launch {
            runCatching { RustYtDlpBridge.nativeCancel(taskId.toString()) }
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
            else Log.w(TAG, "Song not yet in library for path=$path")
        } catch (e: Exception) {
            Log.e(TAG, "Failed adding to yt-dlp playlist", e)
        }
    }

    private fun sanitizeFileName(url: String): String {
        val id = Regex("(v=|youtu\\.be/|shorts/)([A-Za-z0-9_-]{6,})").find(url)
            ?.groupValues?.getOrNull(2) ?: System.currentTimeMillis().toString()
        return "rust_$id"
    }

    private fun sanitizeTitle(title: String?): String? {
        val cleaned = title?.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            ?.replace(Regex("\\s+"), " ")?.trim()?.take(90)
        return cleaned?.takeIf { it.isNotBlank() }
    }

    companion object {
        private const val TAG = "RustYtDlp"
    }
}
