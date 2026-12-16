package com.example.tidemusic.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manual-yt-dlp runtime status (both flavours ship without bundled yt-dlp).
 *
 * The Rust engine is built in and preloaded at startup. yt-dlp becomes
 * available only after the user taps "Download yt-dlp" in the Download section
 * (see [YtDlpAddonDownloader]); [ensureInitialized] then simply reports whether
 * the downloaded binary is present. There is no bundled FFmpeg in these builds
 * ([ensureFFmpeg] is false), so Rust downloads keep their original container
 * when MP3 conversion is unavailable.
 */
object YtDlpInitializer {

    enum class Status { IDLE, INITIALIZING, READY, FAILED }

    private val _status = MutableStateFlow(Status.IDLE)
    val status: StateFlow<Status> = _status.asStateFlow()

    /** True only when the manually downloaded yt-dlp binary is present. */
    val isAvailable: Boolean get() = _status.value == Status.READY
    val isInitializing: Boolean get() = _status.value == Status.INITIALIZING

    @Suppress("UNUSED")
    val exceptionType: Class<out Throwable> = RuntimeException::class.java

    /** No bundled FFmpeg in these builds — callers fall back gracefully. */
    suspend fun ensureFFmpeg(context: Context): Boolean = false

    /** Ready exactly when the user-installed yt-dlp binary is on disk. */
    suspend fun ensureInitialized(context: Context): Boolean {
        val ok = YtDlpAddonDownloader.isInstalled(context)
        _status.value = if (ok) Status.READY else Status.IDLE
        return ok
    }

    fun destroyTask(taskId: String) {
        // Process lifecycle is owned by YtDlpDownloadManager in manual mode.
    }

    val isInstanceAlive: Boolean
        get() = _status.value == Status.READY
}
