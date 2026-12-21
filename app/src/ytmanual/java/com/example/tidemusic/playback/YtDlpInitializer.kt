package com.example.tidemusic.playback

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Runtime initialiser for the MANUALLY DOWNLOADED yt-dlp engine.
 *
 * The APK ships youtubedl-android's small pieces only (Java library, yt-dlp
 * zipapp resource, tiny `libpython.so` launcher and `libqjs.so`). The heavy
 * ~14MB CPython stdlib payload (`libpython.zip.so`) is NOT in the APK; the
 * user downloads it manually from the Download section (see
 * [YtDlpAddonDownloader]).
 *
 * youtubedl-android's own `YoutubeDL.init(context)` assumes the payload sits in
 * `nativeLibraryDir` (read-only, APK-owned), which is why the stock init can't
 * be used with a downloaded payload. Instead this object positions the
 * library's runtime fields so it reads the payload from the app's writable
 * files dir, then lets the library unzip it into its standard package dir and
 * run `libpython.so` + yt-dlp exactly as it does when bundled.
 */
object YtDlpInitializer {

    enum class Status { IDLE, INITIALIZING, READY, FAILED }

    private const val TAG = "YtDlpRuntime"
    private val initMutex = Mutex()

    private val _status = MutableStateFlow(Status.IDLE)
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile private var runtimeReady = false

    /** True only after the manual download is in place and the runtime is up. */
    val isAvailable: Boolean get() = _status.value == Status.READY
    val isInitializing: Boolean get() = _status.value == Status.INITIALIZING

    @Suppress("UNUSED")
    val exceptionType: Class<out Throwable> = RuntimeException::class.java

    /** No bundled FFmpeg in these builds — callers fall back gracefully. */
    suspend fun ensureFFmpeg(context: Context): Boolean = false

    /** Forget the in-process initialised flag (after Remove / re-download). */
    fun resetRuntime() {
        runtimeReady = false
        _status.value = Status.IDLE
        try {
            val cls = YoutubeDL::class.java
            val f = cls.getDeclaredField("initialized")
            f.isAccessible = true
            f.setBoolean(null, false)
        } catch (_: Throwable) {}
    }

    /** Used by the installer right after files are downloaded. */
    suspend fun forceInitialize(context: Context): Boolean {
        runtimeReady = false
        return ensureInitialized(context)
    }

    /** Ready when the manually downloaded payload is present and initialised. */
    suspend fun ensureInitialized(context: Context): Boolean {
        val app = context.applicationContext
        if (!YtDlpAddonDownloader.isInstalled(app) && !YtDlpAddonDownloader.engineDir(app).resolve("libpython.zip.so").exists()) {
            _status.value = Status.IDLE
            return false
        }
        if (runtimeReady && _status.value == Status.READY) return true
        initMutex.withLock {
            if (runtimeReady && _status.value == Status.READY) return true
            _status.value = Status.INITIALIZING
            val ok = withContext(Dispatchers.IO) {
                runCatching { initRuntime(app) }
                    .onFailure { Log.e(TAG, "yt-dlp runtime init failed", it) }
                    .isSuccess
            }
            runtimeReady = ok
            _status.value = if (ok) Status.READY else Status.IDLE
            return ok
        }
    }

    private fun initRuntime(app: Context) {
        val root = File(app.noBackupFilesDir, "youtubedl-android")
        val packages = File(root, "packages")
        val pythonDir = File(packages, "python")
        val ffmpegDir = File(packages, "ffmpeg")
        val aria2cDir = File(packages, "aria2c")
        val ytdlpDir = File(root, "yt-dlp")
        val ytdlpBin = File(ytdlpDir, "yt-dlp")
        val engineDir = YtDlpAddonDownloader.engineDir(app)
        val nativeDir = File(app.applicationInfo.nativeLibraryDir)

        if (!engineDir.exists()) engineDir.mkdirs()
        if (!root.exists()) root.mkdirs()
        if (!packages.exists()) packages.mkdirs()
        if (!ytdlpDir.exists()) ytdlpDir.mkdirs()

        val payload = File(engineDir, "libpython.zip.so")
        if (!payload.exists() || payload.length() < 1_000_000L) {
            throw IllegalStateException("yt-dlp Python payload not downloaded")
        }
        if (!File(nativeDir, "libpython.so").exists()) {
            throw IllegalStateException("bundled libpython.so launcher missing from APK")
        }
        if (!ytdlpBin.exists() || ytdlpBin.length() < 500_000L) {
            // Fall back to the yt-dlp zipapp resource bundled with the library.
            YoutubeDL.getInstance().init_ytdlp(app, ytdlpDir)
        }

        // Mirror the field setup YoutubeDL.init(context) performs, except binDir
        // points at our writable directory containing the downloaded payload.
        val cls = YoutubeDL::class.java
        fun setStatic(name: String, value: Any) {
            val f = cls.getDeclaredField(name)
            f.isAccessible = true
            f.set(null, value)
        }
        setStatic("binDir", engineDir)
        setStatic("pythonPath", File(nativeDir, "libpython.so"))
        setStatic("ffmpegPath", File(nativeDir, "libffmpeg.so"))
        setStatic("quickJsPath", File(nativeDir, "libqjs.so"))
        setStatic("ytdlpPath", ytdlpBin)
        setStatic(
            "ENV_LD_LIBRARY_PATH",
            "${pythonDir.absolutePath}/usr/lib:${ffmpegDir.absolutePath}/usr/lib:${aria2cDir.absolutePath}/usr/lib",
        )
        setStatic("ENV_SSL_CERT_FILE", "${pythonDir.absolutePath}/usr/etc/tls/cert.pem")
        setStatic("ENV_PYTHONHOME", "${pythonDir.absolutePath}/usr")
        setStatic("TMPDIR", app.cacheDir.absolutePath)

        val instance = YoutubeDL.getInstance()
        // Unzips engineDir/libpython.zip.so into packages/python on first run.
        instance.initPython(app, pythonDir)
        // Mark the runtime initialised so execute() works.
        val initField = cls.getDeclaredField("initialized")
        initField.isAccessible = true
        initField.setBoolean(null, true)
        Log.i(TAG, "yt-dlp runtime ready (pythonDir=${pythonDir.absolutePath}, nativeDir=${nativeDir.absolutePath})")
    }

    fun destroyTask(taskId: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(taskId) }
            .onFailure { Log.w(TAG, "Failed to stop yt-dlp process $taskId", it) }
    }

    val isInstanceAlive: Boolean
        get() = runCatching { YoutubeDL.getInstance(); true }.getOrDefault(false)
}

private fun File.resolve(name: String) = File(this, name)
