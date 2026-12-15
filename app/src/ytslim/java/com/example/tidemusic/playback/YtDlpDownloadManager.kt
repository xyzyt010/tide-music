package com.example.tidemusic.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.tidemusic.data.db.DownloadTaskDao
import com.example.tidemusic.domain.LibraryRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * SLIM-build stub for the yt-dlp (Python) download manager.
 *
 * Slim flavours exclude the youtubedl-android dependency (CPython + FFmpeg +
 * yt-dlp payload, ~110 MB) entirely. Downloads in slim builds go through the
 * built-in Rust engine (`rusty_ytdl`, bundled `libtide_ytdl.so`, preloaded at
 * startup). If any code path still routes to yt-dlp (e.g. a lyrics download
 * whose Rust attempt falls back), this stub surfaces a clear message instead of
 * failing silently or crashing. To get yt-dlp, download the full build manually
 * from the GitHub releases page (the Download screen links to it).
 */
class YtDlpDownloadManager(
    @Suppress("unused") private val context: Context,
    @Suppress("unused") private val downloadTaskDao: DownloadTaskDao,
    @Suppress("unused") private val libraryRepository: LibraryRepository,
) {
    private val _networkStatusMessage = MutableStateFlow<String?>(null)
    val networkStatusMessage: StateFlow<String?> = _networkStatusMessage.asStateFlow()

    private val _engineStatusMessage = MutableStateFlow<String?>(null)
    val engineStatusMessage: StateFlow<String?> = _engineStatusMessage.asStateFlow()

    init {
        checkNetworkAvailability()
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
            Log.e("YtDlpDownloadSlim", "Error checking network availability", e)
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
        Log.w("YtDlpDownloadSlim", "yt-dlp requested ($url) but not included in this slim build; use the built-in Rust engine.")
        _engineStatusMessage.value =
            "yt-dlp isn't included in this slim build — use the built-in Rust engine, " +
                "or download the full build manually from GitHub Releases for yt-dlp + synced lyrics."
    }
}
