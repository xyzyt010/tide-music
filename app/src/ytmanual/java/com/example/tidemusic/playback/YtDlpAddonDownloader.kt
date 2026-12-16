package com.example.tidemusic.playback

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Manual yt-dlp addon: downloads the official standalone yt-dlp binary
 * (arm64 / armv7l Linux builds from yt-dlp's GitHub releases) into the app's
 * private files dir when the user taps "Download yt-dlp" in the Download
 * section, reporting byte-accurate progress the whole way.
 *
 * The Rust engine is built into the APK and ready at startup; yt-dlp is the
 * optional extra engine the user downloads manually here. Once downloaded,
 * [YtDlpDownloadManager] runs the binary as a subprocess.
 */
object YtDlpAddonDownloader {

    sealed interface AddonState {
        data object Idle : AddonState
        data class Downloading(val fraction: Float) : AddonState
        data object Done : AddonState
        data class Error(val message: String) : AddonState
    }

    private const val TAG = "YtDlpAddon"
    private const val BIN_DIR_NAME = "bin"
    private const val BIN_NAME = "yt-dlp"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val _state = MutableStateFlow<AddonState>(AddonState.Idle)
    val state: StateFlow<AddonState> = _state.asStateFlow()

    private val _installed = MutableStateFlow(false)
    val installed: StateFlow<Boolean> = _installed.asStateFlow()

    fun binaryFile(context: Context): File =
        File(File(context.filesDir, BIN_DIR_NAME), BIN_NAME)

    fun refreshInstalled(context: Context) {
        _installed.value = isInstalled(context)
    }

    fun isInstalled(context: Context): Boolean {
        val f = binaryFile(context)
        return f.exists() && f.length() > 1_000_000L && f.canExecute()
    }

    fun remove(context: Context) {
        try { binaryFile(context).delete() } catch (_: Exception) {}
        _installed.value = false
        _state.value = AddonState.Idle
    }

    private fun downloadUrls(): Pair<String, Boolean> {
        // (url, isZip)
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        return if (abi.contains("arm64")) {
            "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_linux_aarch64" to false
        } else {
            "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_linux_armv7l.zip" to true
        }
    }

    /** Starts the manual download (no-op while one is already running). */
    fun download(context: Context) {
        scope.launch {
            mutex.withLock {
                if (_state.value is AddonState.Downloading) return@withLock
                runDownload(context.applicationContext)
            }
        }
    }

    private suspend fun runDownload(appContext: Context) {
        _state.value = AddonState.Downloading(0f)
        try {
            val (url, isZip) = downloadUrls()
            val binDir = File(appContext.filesDir, BIN_DIR_NAME)
            if (!binDir.exists()) binDir.mkdirs()
            val tmp = File(binDir, "yt-dlp.tmp")
            val zipTmp = File(binDir, "yt-dlp.zip.tmp")
            if (tmp.exists()) tmp.delete()
            if (zipTmp.exists()) zipTmp.delete()

            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 30_000
                readTimeout = 120_000
                setRequestProperty("User-Agent", "TideMusic yt-dlp addon downloader")
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code while downloading yt-dlp")
            }
            val total = connection.contentLengthLong.coerceAtLeast(1L)
            val dest = if (isZip) zipTmp else tmp
            var downloaded = 0L
            withContext(Dispatchers.IO) {
                connection.inputStream.use { input ->
                    FileOutputStream(dest).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            _state.value = AddonState.Downloading(
                                (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            )
                        }
                    }
                }
            }

            val target = binaryFile(appContext)
            if (isZip) {
                var extracted = false
                ZipInputStream(zipTmp.inputStream().buffered()).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null && !extracted) {
                        if (!entry.isDirectory && entry.name.contains("yt-dlp")) {
                            FileOutputStream(tmp).use { out -> zip.copyTo(out) }
                            extracted = true
                        }
                        entry = zip.nextEntry
                    }
                }
                if (!extracted) throw IllegalStateException("yt-dlp binary not found in downloaded zip")
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            zipTmp.delete()
            target.setReadable(true, false)
            target.setExecutable(true, false)
            _installed.value = isInstalled(appContext)
            _state.value = AddonState.Done
            Log.i(TAG, "yt-dlp addon downloaded (${target.length()} bytes) to ${target.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "yt-dlp addon download failed", e)
            try { File(File(appContext.filesDir, BIN_DIR_NAME), "yt-dlp.tmp").delete() } catch (_: Exception) {}
            try { File(File(appContext.filesDir, BIN_DIR_NAME), "yt-dlp.zip.tmp").delete() } catch (_: Exception) {}
            _state.value = AddonState.Error(e.message ?: "yt-dlp download failed")
        } finally {
            try { /* connection already consumed/closed via stream use */ } catch (_: Exception) {}
        }
    }
}
