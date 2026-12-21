package com.example.tidemusic.playback

import android.content.Context
import android.os.Build
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Manual yt-dlp engine installer (Download section → ⋯ → "Download yt-dlp").
 *
 * What gets downloaded (with progress):
 *  1. The Android CPython stdlib payload for this device's ABI
 *     (`libpython.zip.so`, ~14MB arm64 / ~13MB armv7 — the file yt-dlp's Python
 *     runtime needs; hosted as an asset on this project's GitHub releases).
 *  2. The latest official yt-dlp zipapp script (~3MB) from yt-dlp's GitHub
 *     releases (pure-Python, runs on the bundled Python launcher).
 *
 * Both are stored in app-private storage and then handed to youtubedl-android's
 * [YoutubeDL] runtime (see [YtDlpInitializer]) which runs the bundled
 * libpython.so launcher + libqjs.so from nativeLibraryDir. Only the large
 * Python payload is downloaded here — the launcher libraries are tiny and
 * shipped in the APK. No ffmpeg payload is downloaded: yt-dlp saves the best
 * native audio container directly and subtitles are converted to .lrc in-app.
 */
object YtDlpAddonDownloader {

    sealed interface AddonState {
        data object Idle : AddonState
        data class Downloading(val fraction: Float) : AddonState
        data object Done : AddonState
        data class Error(val message: String) : AddonState
    }

    private const val TAG = "YtDlpAddon"
    private const val ENGINE_DIR = "ytdlp_engine"
    private const val PAYLOAD_NAME = "libpython.zip.so"
    private const val YTDLP_DOWNLOAD_URL =
        "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp"
    private const val PAYLOAD_ASSET_BASE =
        "https://github.com/xyzyt010/tide-music/releases/download/ytdlp-python-0.18.1/"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val _state = MutableStateFlow<AddonState>(AddonState.Idle)
    val state: StateFlow<AddonState> = _state.asStateFlow()

    private val _installed = MutableStateFlow(false)
    val installed: StateFlow<Boolean> = _installed.asStateFlow()

    /** Writable directory holding the downloaded `libpython.zip.so` payload. */
    fun engineDir(context: Context): File = File(context.filesDir, ENGINE_DIR)

    /** Expected location of the extracted Python runtime. */
    fun pythonDir(context: Context): File =
        File(File(File(context.noBackupFilesDir, "youtubedl-android"), "packages"), "python")

    /** Directory containing the yt-dlp script. */
    fun ytdlpDir(context: Context): File =
        File(File(context.noBackupFilesDir, "youtubedl-android"), "yt-dlp")

    fun ytdlpScript(context: Context): File = File(ytdlpDir(context), "yt-dlp")

    private fun payloadFile(context: Context): File = File(engineDir(context), PAYLOAD_NAME)

    private fun payloadUrl(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        return if (abi.contains("arm64")) {
            PAYLOAD_ASSET_BASE + "libpython-arm64.zip"
        } else {
            PAYLOAD_ASSET_BASE + "libpython-armv7.zip"
        }
    }

    /** True when both the Python runtime payload and yt-dlp script are in place. */
    fun isInstalled(context: Context): Boolean {
        val payload = payloadFile(context)
        val script = ytdlpScript(context)
        return payload.exists() && payload.length() > 1_000_000L &&
            script.exists() && script.length() > 500_000L &&
            pythonDir(context).exists()
    }

    fun refreshInstalled(context: Context) {
        _installed.value = isInstalled(context)
    }

    fun remove(context: Context) {
        val app = context.applicationContext
        try { engineDir(app).deleteRecursively() } catch (_: Exception) {}
        try { pythonDir(app).deleteRecursively() } catch (_: Exception) {}
        try { ytdlpDir(app).deleteRecursively() } catch (_: Exception) {}
        YtDlpInitializer.resetRuntime()
        _installed.value = false
        _state.value = AddonState.Idle
    }

    /** Starts the manual download/install (no-op while one is already running). */
    fun download(context: Context) {
        scope.launch {
            mutex.withLock {
                if (_state.value is AddonState.Downloading) return@withLock
                runInstall(context.applicationContext)
            }
        }
    }

    private suspend fun runInstall(appContext: Context) {
        _state.value = AddonState.Downloading(0f)
        val engine = engineDir(appContext)
        val ytdlpDir = ytdlpDir(appContext)
        if (!engine.exists()) engine.mkdirs()
        if (!ytdlpDir.exists()) ytdlpDir.mkdirs()
        val payloadTmp = File(engine, "$PAYLOAD_NAME.tmp")
        val scriptTmp = File(ytdlpDir, "yt-dlp.tmp")
        try {
            if (payloadTmp.exists()) payloadTmp.delete()
            if (scriptTmp.exists()) scriptTmp.delete()

            // Phase 1: CPython stdlib payload for this ABI (weight 82%).
            downloadFile(payloadUrl(), payloadTmp) { f ->
                _state.value = AddonState.Downloading((f * 0.82f).coerceIn(0f, 0.82f))
            }
            if (payloadTmp.length() < 1_000_000L) {
                throw IllegalStateException("Python payload download was empty")
            }
            val payloadFile = payloadFile(appContext)
            if (payloadFile.exists()) payloadFile.delete()
            if (!payloadTmp.renameTo(payloadFile)) {
                payloadTmp.copyTo(payloadFile, overwrite = true)
                payloadTmp.delete()
            }

            // Phase 2: latest yt-dlp zipapp script (weight 18%). If GitHub is
            // unreachable, fall back to the yt-dlp zipapp bundled as a raw
            // resource inside the youtubedl-android library AAR.
            val scriptFile = ytdlpScript(appContext)
            val scriptOk = runCatching {
                downloadFile(YTDLP_DOWNLOAD_URL, scriptTmp) { f ->
                    _state.value = AddonState.Downloading((0.82f + f * 0.18f).coerceIn(0f, 1f))
                }
                scriptTmp.length() > 500_000L
            }.getOrDefault(false)
            if (scriptOk) {
                if (scriptFile.exists()) scriptFile.delete()
                if (!scriptTmp.renameTo(scriptFile)) {
                    scriptTmp.copyTo(scriptFile, overwrite = true)
                    scriptTmp.delete()
                }
            } else {
                Log.w(TAG, "Latest yt-dlp script download failed; using bundled zipapp resource")
                try { if (scriptTmp.exists()) scriptTmp.delete() } catch (_: Exception) {}
                if (!scriptFile.exists()) {
                    // Copies R.raw.ytdlp from the library AAR to ytdlpDir/yt-dlp.
                    YoutubeDL.getInstance().init_ytdlp(appContext, ytdlpDir)
                }
            }

            // Phase 3: extract Python stdlib + initialise the runtime.
            _state.value = AddonState.Downloading(0.98f)
            val initOk = YtDlpInitializer.forceInitialize(appContext)
            if (!initOk) {
                throw IllegalStateException("yt-dlp runtime failed to initialise")
            }
            _installed.value = isInstalled(appContext)
            _state.value = AddonState.Done
            Log.i(TAG, "yt-dlp engine installed (payload=${payloadFile.length()}b, script=${ytdlpScript(appContext).length()}b)")
        } catch (e: Exception) {
            Log.e(TAG, "yt-dlp install failed", e)
            try { if (payloadTmp.exists()) payloadTmp.delete() } catch (_: Exception) {}
            try { if (scriptTmp.exists()) scriptTmp.delete() } catch (_: Exception) {}
            _state.value = AddonState.Error(e.message ?: "yt-dlp download failed")
        }
    }

    private fun downloadFile(url: String, dest: File, onProgress: (Float) -> Unit) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 30_000
                readTimeout = 120_000
                setRequestProperty("User-Agent", "TideMusic yt-dlp installer")
            }
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code while downloading $url")
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: 1L
            var done = 0L
            var lastEmit = 0L
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - lastEmit >= 131_072L || done >= total) {
                            lastEmit = done
                            onProgress((done.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            onProgress(1f)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
