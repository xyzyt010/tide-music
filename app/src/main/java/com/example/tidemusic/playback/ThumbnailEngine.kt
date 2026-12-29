package com.example.tidemusic.playback

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * On-demand FFmpeg artwork engine used by BOTH download engines to embed the
 * video thumbnail as the song's cover art (and convert audio to MP3).
 *
 * - The APK ships only FFmpeg's tiny native executables (libffmpeg.so ~0.3MB,
 *   libffprobe.so). The heavy shared-library payload (~35MB arm64 / ~30MB
 *   armv7, libffmpeg.zip.so) is downloaded ONCE on first use (hosted as an
 *   asset on this project's GitHub releases, release tag `ffmpeg-0.18.1`) and
 *   extracted into youtubedl-android's packages/ffmpeg directory.
 * - [fetchMeta] uses YouTube's public oEmbed endpoint to get the real
 *   title/artist/thumbnail URL for a link (used by the Rust engine, which only
 *   receives raw audio bytes).
 * - [convertAndEmbed] runs ffmpeg to encode MP3 and mux the thumbnail as the
 *   front-cover ID3v2 APIC frame (plus title/artist tags), so the music player
 *   and Android media scanner show the image as the song's artwork.
 */
object ThumbnailEngine {

    data class TrackMeta(
        val title: String?,
        val artist: String?,
        val thumbnailUrl: String?,
    )

    private const val TAG = "ThumbnailEngine"
    private const val ENGINE_DIR = "ffmpeg_engine"
    private const val PAYLOAD_NAME = "libffmpeg.zip.so"
    private const val PAYLOAD_ASSET_BASE =
        "https://github.com/xyzyt010/tide-music/releases/download/ffmpeg-0.18.1/"

    private val mutex = Mutex()
    private val installMutex = Mutex()

    private val _installProgress = MutableStateFlow<Float?>(null)
    val installProgress: StateFlow<Float?> = _installProgress.asStateFlow()

    private fun engineDir(context: Context) = File(context.filesDir, ENGINE_DIR)
    private fun payloadFile(context: Context) = File(engineDir(context), PAYLOAD_NAME)
    private fun ffmpegDir(context: Context) =
        File(File(File(context.noBackupFilesDir, "youtubedl-android"), "packages"), "ffmpeg")
    private fun ffmpegLibDir(context: Context) = File(ffmpegDir(context), "usr/lib")
    private fun ffmpegBinary(context: Context) =
        File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")

    /** True when the FFmpeg payload is downloaded and extracted. */
    fun isInstalled(context: Context): Boolean {
        val p = payloadFile(context)
        return p.exists() && p.length() > 1_000_000L && ffmpegLibDir(context).exists()
    }

    private fun isReady(context: Context): Boolean =
        isInstalled(context) && ffmpegBinary(context).exists()

    /**
     * Ensures the FFmpeg payload is downloaded + extracted and the ffmpeg
     * executable is usable. Safe to call concurrently; reports download
     * progress via [onProgress] and [installProgress].
     */
    suspend fun ensureReady(context: Context, onProgress: ((Float) -> Unit)? = null): Boolean {
        val app = context.applicationContext
        if (isReady(app)) {
            onProgress?.invoke(1f)
            return true
        }
        return installMutex.withLock {
            if (isReady(app)) {
                onProgress?.invoke(1f)
                return@withLock true
            }
            val engine = engineDir(app)
            if (!engine.exists()) engine.mkdirs()
            val payload = payloadFile(app)
            if (!payload.exists() || payload.length() < 1_000_000L) {
                val tmp = File(engine, "$PAYLOAD_NAME.tmp")
                try {
                    if (tmp.exists()) tmp.delete()
                    val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
                    val url = PAYLOAD_ASSET_BASE + if (abi.contains("arm64")) {
                        "libffmpeg-arm64.zip"
                    } else {
                        "libffmpeg-armv7.zip"
                    }
                    download(url, tmp) { f ->
                        _installProgress.value = f * 0.95f
                        onProgress?.invoke(f * 0.95f)
                    }
                    if (payload.exists()) payload.delete()
                    if (!tmp.renameTo(payload)) {
                        tmp.copyTo(payload, overwrite = true)
                        tmp.delete()
                    }
                } catch (e: Exception) {
                    try { if (tmp.exists()) tmp.delete() } catch (_: Exception) {}
                    Log.e(TAG, "FFmpeg payload download failed", e)
                    _installProgress.value = null
                    onProgress?.invoke(1f)
                    return@withLock false
                }
            }
            // Extract via youtubedl-android's FFmpeg helper, with binDir pointing
            // at our downloaded-payload directory instead of nativeLibraryDir.
            val extracted = runCatching {
                val cls = com.yausername.ffmpeg.FFmpeg::class.java
                val binField = cls.getDeclaredField("binDir")
                binField.isAccessible = true
                binField.set(null, engine)
                val fDir = ffmpegDir(app)
                if (!fDir.exists()) fDir.mkdirs()
                val initMethod = cls.getDeclaredMethod("initFFmpeg", Context::class.java, File::class.java)
                initMethod.isAccessible = true
                initMethod.invoke(com.yausername.ffmpeg.FFmpeg.getInstance(), app, fDir)
                val initField = cls.getDeclaredField("initialized")
                initField.isAccessible = true
                initField.setBoolean(null, true)
                true
            }.onFailure { Log.e(TAG, "FFmpeg extract/init failed", it) }.getOrDefault(false)
            _installProgress.value = null
            onProgress?.invoke(1f)
            if (extracted) Log.i(TAG, "FFmpeg artwork engine ready (${ffmpegLibDir(app).absolutePath})")
            isReady(app)
        }
    }

    /**
     * Extracts real title/artist/thumbnail URL for a media link using YouTube's
     * public oEmbed endpoint. Returns null for unsupported links/offline.
     */
    suspend fun fetchMeta(url: String): TrackMeta? = withContext(Dispatchers.IO) {
        try {
            val endpoint = "https://www.youtube.com/oembed?url=" +
                URLEncoder.encode(url, "UTF-8") + "&format=json"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) TideMusic")
            }
            if (conn.responseCode !in 200..299) return@withContext null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            TrackMeta(
                title = json.optString("title").takeIf { it.isNotBlank() },
                artist = json.optString("author_name").takeIf { it.isNotBlank() },
                thumbnailUrl = json.optString("thumbnail_url").takeIf { it.isNotBlank() },
            )
        } catch (_: Exception) {
            null
        }
    }

    /** Extracts a YouTube video id from common URL shapes (or null). */
    fun youtubeVideoId(url: String?): String? {
        val u = url.orEmpty()
        return Regex("(?:[?&]v=|youtu\\.be/|/shorts/|/embed/|/live/)([A-Za-z0-9_-]{6,})")
            .find(u)?.groupValues?.getOrNull(1)
    }

    /**
     * Downloads the thumbnail image for a link into [destDir] and returns the
     * file, or null if none could be fetched. Tries the oEmbed thumbnail URL
     * first, then YouTube's i.ytimg.com variants derived from the video id.
     */
    suspend fun fetchThumbnail(url: String, meta: TrackMeta?, destDir: File): File? =
        withContext(Dispatchers.IO) {
            val candidates = LinkedHashSet<String>()
            meta?.thumbnailUrl?.takeIf { it.startsWith("http") }?.let { candidates.add(it) }
            youtubeVideoId(url)?.let { id ->
                candidates.add("https://i.ytimg.com/vi/$id/maxresdefault.jpg")
                candidates.add("https://i.ytimg.com/vi/$id/hqdefault.jpg")
            }
            if (candidates.isEmpty()) return@withContext null
            if (!destDir.exists()) destDir.mkdirs()
            for ((index, imgUrl) in candidates.withIndex()) {
                val dest = File(destDir, "thumb_$index.img")
                try {
                    download(imgUrl, dest) { }
                    if (dest.exists() && dest.length() > 2_000L) {
                        return@withContext dest
                    }
                } catch (_: Exception) {
                    try { if (dest.exists()) dest.delete() } catch (_: Exception) {}
                }
            }
            null
        }

    /**
     * Converts [rawAudio] to MP3 in [outFile] and (when [thumbFile] is given)
     * embeds it as the front cover art using FFmpeg, plus title/artist tags.
     * Returns true on success. Never throws.
     */
    suspend fun convertAndEmbed(
        context: Context,
        rawAudio: File,
        thumbFile: File?,
        outFile: File,
        title: String?,
        artist: String?,
        qualityKbps: Int,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!isReady(context)) return@withContext false
        if (!rawAudio.exists() || rawAudio.length() == 0L) return@withContext false
        val ffmpeg = ffmpegBinary(context)
        val q = when (qualityKbps) {
            320 -> "0"; 192 -> "2"; 128 -> "5"; else -> "0"
        }
        val hasThumb = thumbFile != null && thumbFile.exists() && thumbFile.length() > 0L
        try {
            if (outFile.exists()) outFile.delete()
            val cmd = mutableListOf(
                ffmpeg.absolutePath,
                "-y", "-hide_banner", "-loglevel", "error",
                "-i", rawAudio.absolutePath,
            )
            if (hasThumb) cmd += listOf("-i", thumbFile!!.absolutePath)
            cmd += listOf("-map", "0:a:0")
            if (hasThumb) {
                cmd += listOf(
                    "-map", "1:v:0",
                    "-c:v", "mjpeg",
                    "-disposition:v:0", "attached_pic",
                    "-metadata:s:v", "title=Album cover",
                    "-metadata:s:v", "comment=Cover (front)",
                )
            }
            cmd += listOf(
                "-c:a", "libmp3lame", "-q:a", q,
                "-id3v2_version", "3",
            )
            if (!title.isNullOrBlank()) cmd += listOf("-metadata", "title=$title")
            if (!artist.isNullOrBlank()) cmd += listOf("-metadata", "artist=$artist")
            cmd += outFile.absolutePath

            val pb = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .apply {
                    environment()["LD_LIBRARY_PATH"] = ffmpegLibDir(context).absolutePath
                    environment()["HOME"] = context.filesDir.absolutePath
                    environment()["TMPDIR"] = context.cacheDir.absolutePath
                }
            val proc = pb.start()
            // Drain output so ffmpeg never blocks on a full pipe.
            val output = StringBuilder()
            val drainer = Thread {
                try {
                    proc.inputStream.bufferedReader().use { r -> r.forEachLine { output.appendLine(it) } }
                } catch (_: Exception) {}
            }.apply { isDaemon = true; start() }
            val finished = proc.waitFor(5, TimeUnit.MINUTES)
            if (!finished) {
                try { proc.destroyForcibly() } catch (_: Exception) {}
            }
            drainer.join(2_000)
            val ok = finished && proc.exitValue() == 0 && outFile.exists() && outFile.length() > 0L
            if (!ok) {
                Log.w(TAG, "ffmpeg embed failed (exit=${runCatching { proc.exitValue() }.getOrNull()}): ${output.takeLast(400)}")
                try { if (outFile.exists()) outFile.delete() } catch (_: Exception) {}
            }
            ok
        } catch (e: Exception) {
            Log.w(TAG, "ffmpeg embed exception", e)
            try { if (outFile.exists()) outFile.delete() } catch (_: Exception) {}
            false
        }
    }

    private fun download(url: String, dest: File, onProgress: (Float) -> Unit) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 30_000
                readTimeout = 120_000
                setRequestProperty("User-Agent", "TideMusic artwork engine")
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
