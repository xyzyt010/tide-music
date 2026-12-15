package com.example.tidemusic.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * SLIM-build stub (no bundled yt-dlp / CPython / FFmpeg payload).
 *
 * Slim flavours (`standardSlim`, `glassDockSlim`) exclude the youtubedl-android
 * dependency entirely (~110 MB of native payload). This stub provides the exact
 * same API surface as the full implementation in `src/ytfull` so shared code
 * (ServiceLocator, Rust engine, LyricsHelper) compiles and behaves gracefully:
 * FFmpeg is simply unavailable, and the Rust engine keeps the original audio
 * container when it cannot convert to MP3.
 */
object YtDlpInitializer {

    enum class Status { IDLE, INITIALIZING, READY, FAILED }

    private val _status = MutableStateFlow(Status.IDLE)
    val status: StateFlow<Status> = _status.asStateFlow()

    val isAvailable: Boolean get() = false
    val isInitializing: Boolean get() = false
    val isInstanceAlive: Boolean get() = false

    @Suppress("UNUSED")
    val exceptionType: Class<out Throwable> = RuntimeException::class.java

    /** No FFmpeg binary in slim builds — callers fall back gracefully. */
    suspend fun ensureFFmpeg(context: Context): Boolean = false

    /** yt-dlp (Python) is not bundled in slim builds; nothing to initialise. */
    suspend fun ensureInitialized(context: Context): Boolean = false

    fun destroyTask(taskId: String) {
        // No Python processes exist in slim builds.
    }
}
