package com.example.tidemusic

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.example.tidemusic.di.ServiceLocator
import com.example.tidemusic.playback.SongArtworkCache
import kotlinx.coroutines.launch
import com.example.tidemusic.util.AudioArtworkFetcher
import com.example.tidemusic.util.SongArtworkKeyer

/**
 * TideMusicApp — manually wires the [ServiceLocator] at process start and evicts
 * heavy UI bitmap caches whenever the UI moves to the background.
 */
class TideMusicApp : Application(), SingletonImageLoader.Factory {
    companion object {
        lateinit var instance: TideMusicApp
            private set
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(SongArtworkKeyer())
                add(AudioArtworkFetcher.Factory(this@TideMusicApp))
            }
            .memoryCache {
                coil3.memory.MemoryCache.Builder()
                    .maxSizePercent(context, 0.20)
                    .build()
            }
            .build()
    }

    override fun onCreate() {
        instance = this
        super.onCreate()
        ServiceLocator.init(this)

        // Slim builds: preload the built-in Rust engine (.so) right away so it is
        // ready automatically at startup — no engine setup or download needed.
        if (!com.example.tidemusic.BuildConfig.HAS_YTDLP) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                try { com.example.tidemusic.playback.RustYtDlpBridge.ensureLoaded() } catch (_: Exception) {}
            }
        }

        // Backfill "Open on YouTube" source links for downloads made before the
        // source URL was recorded on songs (from the download-task history).
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                ServiceLocator.repository.backfillDownloadSourceUrls()
            } catch (_: Exception) {}
        }

        // IPv4 hardcoded network preference — set early, at app startup, so any auxiliary
        // networking (eg. artwork fetch, metadata revive) stays on IPv4 alongside the
        // yt-dlp downloader's --force-ipv4 flag. SEE YtDlpDownloadManager.kt.
        System.setProperty("java.net.preferIPv4Stack", "true")

        // Evict heavy decoded UI artwork caches as soon as the app UI hides or memory pressure rises,
        // keeping background music playback memory footprint minimal.
        registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                @Suppress("DEPRECATION")
                if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN || level == ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
                    trimUiCachesForBackground()
                }
            }

            override fun onConfigurationChanged(newConfig: Configuration) {}

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() {
                trimUiCachesForBackground()
            }
        })
    }

    fun trimUiCachesForBackground() {
        try {
            SingletonImageLoader.get(this).memoryCache?.clear()
        } catch (_: Throwable) {}
        try {
            SongArtworkCache.trimForBackground(ServiceLocator.playbackController.currentMediaId)
        } catch (_: Throwable) {}
    }
}
