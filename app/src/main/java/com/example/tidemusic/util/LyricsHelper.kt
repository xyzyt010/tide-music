package com.example.tidemusic.util

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.util.Log
import com.example.tidemusic.domain.Song
import com.example.tidemusic.playback.YtDlpInitializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/** Represents a single synchronized timestamped lyric line. */
data class LyricLine(
    val timestampMs: Long,
    val text: String,
)

/** Represents parsed lyrics for a song (either timestamp-synchronized or plain text). */
data class SongLyrics(
    val isSynced: Boolean,
    val lines: List<LyricLine>,
    val plainLines: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = lines.isEmpty() && plainLines.isEmpty()
}

sealed interface DeleteLyricsResult {
    data class Deleted(val removedSidecars: Int, val removedEmbedded: Boolean) : DeleteLyricsResult
    data object NoneFound : DeleteLyricsResult
    data object PermissionDenied : DeleteLyricsResult
}

/**
 * Lyrics discovery, parsing, attachment, and removal engine.
 *
 * Checks:
 * 1. Sidecar `.lrc` in the same directory as the song (`<basename>.lrc`).
 * 2. Fallback `.lrc` saved in `Music/TideMusic/<title>.lrc` (or `<basename>.lrc`).
 * 3. Sidecar `.vtt` / `.srt` subtitle files.
 * 4. Embedded ID3 / MP4 / Vorbis lyrics via [MediaMetadataRetriever].
 */
object LyricsHelper {

    private const val TAG = "LyricsHelper"
    private val LRC_LINE_PATTERN = Pattern.compile("\\[(\\d{2}):(\\d{2})[.:](\\d{2,3})\\](.*)")

    private val _lyricsVersion = MutableStateFlow(0)
    val lyricsVersion: StateFlow<Int> = _lyricsVersion.asStateFlow()

    fun notifyLyricsChanged() {
        _lyricsVersion.value = _lyricsVersion.value + 1
    }

    suspend fun attachLrcFromUri(context: Context, song: Song, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val lrcText = context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
            ?: return@withContext false
        if (lrcText.isBlank()) return@withContext false

        val audioFile = File(song.filePath)
        val targetLrc = if (song.filePath.isNotBlank() && audioFile.exists() && audioFile.parentFile?.canWrite() == true) {
            File(audioFile.parentFile, "${audioFile.nameWithoutExtension}.lrc")
        } else {
            val tideDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "TideMusic")
            if (!tideDir.exists()) tideDir.mkdirs()
            val stem = song.title.ifBlank { audioFile.nameWithoutExtension.ifBlank { "song_${song.id}" } }
            File(tideDir, "$stem.lrc")
        }
        targetLrc.writeText(lrcText)
        notifyLyricsChanged()
        true
    }

    suspend fun loadLyrics(song: Song): SongLyrics = withContext(Dispatchers.IO) {
        if (song.filePath.isNotBlank()) {
            val audioFile = File(song.filePath)
            if (audioFile.exists()) {
                val parentDir = audioFile.parentFile
                val baseName = audioFile.nameWithoutExtension

                // 1. Direct match: <song_path_without_ext>.lrc
                val exactLrc = File(parentDir, "$baseName.lrc")
                if (exactLrc.exists() && exactLrc.length() > 0L) {
                    val parsed = parseLrcText(exactLrc.readText())
                    if (!parsed.isEmpty) return@withContext parsed
                }

                // 2. Case-insensitive exact name match in same folder
                val folderFiles = parentDir?.listFiles() ?: emptyArray()
                for (f in folderFiles) {
                    if (f.isFile && f.extension.equals("lrc", ignoreCase = true)) {
                        if (f.nameWithoutExtension.equals(baseName, ignoreCase = true) ||
                            (song.title.isNotBlank() && f.nameWithoutExtension.equals(song.title, ignoreCase = true))
                        ) {
                            val parsed = parseLrcText(f.readText())
                            if (!parsed.isEmpty) return@withContext parsed
                        }
                    }
                }

                // 3. Check fallback Music/TideMusic/<title>.lrc
                val tideDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "TideMusic")
                if (tideDir.exists() && tideDir != parentDir) {
                    val fallbackCandidates = listOfNotNull(
                        File(tideDir, "$baseName.lrc"),
                        if (song.title.isNotBlank()) File(tideDir, "${song.title}.lrc") else null,
                    )
                    for (cand in fallbackCandidates) {
                        if (cand.exists() && cand.length() > 0L) {
                            val parsed = parseLrcText(cand.readText())
                            if (!parsed.isEmpty) return@withContext parsed
                        }
                    }
                }

                // 4. Check for .vtt or .srt in same folder and convert on-the-fly
                for (f in folderFiles) {
                    if (f.isFile && (f.extension.equals("vtt", true) || f.extension.equals("srt", true))) {
                        if (f.nameWithoutExtension.equals(baseName, true) ||
                            (song.title.isNotBlank() && f.nameWithoutExtension.equals(song.title, true))
                        ) {
                            val targetLrc = File(parentDir, "$baseName.lrc")
                            if (SubtitleToLrcConverter.convertToLrc(f, targetLrc)) {
                                val parsed = parseLrcText(targetLrc.readText())
                                if (!parsed.isEmpty) return@withContext parsed
                            }
                        }
                    }
                }

                // 5. Extract embedded lyrics from file metadata
                val rawLyrics = extractEmbeddedLyrics(song.filePath)
                if (!rawLyrics.isNullOrBlank()) {
                    val parsed = parseLrcText(rawLyrics)
                    if (!parsed.isEmpty) return@withContext parsed
                }
            }
        }

        SongLyrics(isSynced = false, lines = emptyList(), plainLines = emptyList())
    }

    /**
     * Removes any sidecar lyrics files (.lrc/.vtt/.srt) AND embedded audio tag lyrics
     * (ID3v2 USLT/SYLT/TXXX:lyrics, M4A ©lyr, Vorbis LYRICS/UNSYNCEDLYRICS) for [song].
     */
    suspend fun deleteAllLyrics(context: Context, song: Song): DeleteLyricsResult = withContext(Dispatchers.IO) {
        var removedSidecars = 0
        var removedEmbedded = false
        var hadEmbeddedBefore = false
        var permissionDenied = false

        val audioFile = if (song.filePath.isNotBlank()) File(song.filePath) else null
        val baseName = audioFile?.nameWithoutExtension.orEmpty()

        // 1. Delete sidecar files in the audio folder and fallback Music/TideMusic folder
        val candidateDirs = linkedSetOf<File>().apply {
            audioFile?.parentFile?.let { add(it) }
            add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "TideMusic"))
        }
        for (dir in candidateDirs) {
            val files = try { dir.listFiles() } catch (_: Exception) { null } ?: continue
            for (f in files) {
                if (!f.isFile) continue
                val ext = f.extension.lowercase()
                if (ext != "lrc" && ext != "vtt" && ext != "srt") continue
                val matchesBase = baseName.isNotBlank() && f.nameWithoutExtension.equals(baseName, ignoreCase = true)
                val matchesTitle = song.title.isNotBlank() && f.nameWithoutExtension.equals(song.title, ignoreCase = true)
                if (matchesBase || matchesTitle) {
                    val deleted = try { f.delete() && !f.exists() } catch (_: Exception) { false }
                    if (deleted) {
                        removedSidecars++
                    } else {
                        permissionDenied = true
                    }
                }
            }
        }

        // 2. Strip embedded lyrics inside the audio file itself
        if (audioFile != null && audioFile.exists()) {
            hadEmbeddedBefore = !extractEmbeddedLyrics(audioFile.absolutePath).isNullOrBlank()
            val isMp3 = audioFile.extension.equals("mp3", ignoreCase = true)

            if (isMp3) {
                if (!audioFile.canWrite()) {
                    if (hadEmbeddedBefore) permissionDenied = true
                } else {
                    val strippedId3 = stripId3v2LyricsInPlace(audioFile)
                    if (strippedId3 && extractEmbeddedLyrics(audioFile.absolutePath).isNullOrBlank()) {
                        removedEmbedded = true
                    }
                }
            }

            // Fallback / non-MP3 containers (M4A, FLAC, OGG, OPUS, WAV, or stubborn ID3) via bundled FFmpeg
            val stillHasEmbedded = !extractEmbeddedLyrics(audioFile.absolutePath).isNullOrBlank()
            if (stillHasEmbedded || (isMp3 && !removedEmbedded && hadEmbeddedBefore)) {
                if (!audioFile.canWrite()) {
                    permissionDenied = true
                } else {
                    val strippedFfmpeg = stripEmbeddedLyricsWithFfmpeg(context, audioFile)
                    if (strippedFfmpeg && extractEmbeddedLyrics(audioFile.absolutePath).isNullOrBlank()) {
                        removedEmbedded = true
                    } else if (stillHasEmbedded) {
                        permissionDenied = true
                    }
                }
            }

            if (removedEmbedded || removedSidecars > 0) {
                try {
                    MediaScannerConnection.scanFile(
                        context,
                        arrayOf(audioFile.absolutePath),
                        arrayOf(song.mimeType.ifBlank { "audio/*" }),
                        null,
                    )
                } catch (_: Exception) {}
            }
        }

        if (removedSidecars > 0 || removedEmbedded) {
            notifyLyricsChanged()
            DeleteLyricsResult.Deleted(removedSidecars, removedEmbedded)
        } else if (permissionDenied && hadEmbeddedBefore) {
            DeleteLyricsResult.PermissionDenied
        } else if (permissionDenied) {
            DeleteLyricsResult.PermissionDenied
        } else {
            DeleteLyricsResult.NoneFound
        }
    }

    fun extractEmbeddedLyrics(filePath: String): String? {
        var mmr: MediaMetadataRetriever? = null
        return try {
            mmr = MediaMetadataRetriever()
            mmr.setDataSource(filePath)
            val keyLyrics = MediaMetadataRetriever::class.java.getField("METADATA_KEY_LYRICS").getInt(null)
            mmr.extractMetadata(keyLyrics)?.takeIf { it.isNotBlank() }
        } catch (e: Throwable) {
            Log.v(TAG, "MediaMetadataRetriever lyrics extraction skipped: ${e.message}")
            null
        } finally {
            try { mmr?.release() } catch (_: Throwable) {}
        }
    }

    /**
     * Strips USLT, SYLT, and lyrics-related TXXX frames from ID3v2.3 / ID3v2.4 headers in-place.
     * Pads freed bytes with 0x00 trailing ID3v2 padding so the tag size header and MPEG audio
     * frames remain untouched (O(tagSize), sub-5ms, lossless).
     */
    internal fun stripId3v2LyricsInPlace(file: File): Boolean {
        return try {
            RandomAccessFile(file, "rw").use { raf ->
                if (raf.length() < 16) return@use false
                val header = ByteArray(10)
                raf.seek(0)
                raf.readFully(header)
                if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
                    return@use false
                }
                val verMajor = header[3].toInt() and 0xFF
                if (verMajor != 3 && verMajor != 4) return@use false
                val flags = header[5].toInt() and 0xFF
                if ((flags and 0x80) != 0) return@use false // unsynchronisation — delegate to FFmpeg

                val tagSize = decodeSynchsafe(header, 6)
                if (tagSize <= 10 || tagSize > 24_000_000 || 10L + tagSize > raf.length()) return@use false

                val tagBytes = ByteArray(tagSize)
                raf.seek(10)
                raf.readFully(tagBytes)

                val kept = ByteArrayOutputStream(tagSize)
                var pos = 0

                // Preserve extended header untouched if present
                if ((flags and 0x40) != 0 && tagBytes.size >= 4) {
                    val extLen = if (verMajor == 4) {
                        decodeSynchsafe(tagBytes, 0)
                    } else {
                        4 + decodeBigEndianInt(tagBytes, 0)
                    }
                    if (extLen in 1..tagBytes.size) {
                        kept.write(tagBytes, 0, extLen)
                        pos = extLen
                    }
                }

                var strippedAny = false
                while (pos + 10 <= tagBytes.size) {
                    if (tagBytes[pos] == 0.toByte()) break // reached zero padding

                    val idStr = String(tagBytes, pos, 4, Charsets.ISO_8859_1)
                    val frameSize = if (verMajor == 4) {
                        decodeSynchsafe(tagBytes, pos + 4)
                    } else {
                        decodeBigEndianInt(tagBytes, pos + 4)
                    }
                    if (frameSize <= 0 || pos + 10L + frameSize > tagBytes.size) break

                    val isLyricsFrame = idStr == "USLT" || idStr == "SYLT" ||
                        (idStr == "TXXX" && isTxxxLyricsFrame(tagBytes, pos + 10, frameSize))

                    if (isLyricsFrame) {
                        strippedAny = true
                    } else {
                        kept.write(tagBytes, pos, 10 + frameSize)
                    }
                    pos += 10 + frameSize
                }

                if (!strippedAny) return@use false

                val newBody = kept.toByteArray()
                val outBuf = ByteArray(tagSize) // zero-initialized padding at tail
                val copyLen = minOf(newBody.size, tagSize)
                System.arraycopy(newBody, 0, outBuf, 0, copyLen)
                raf.seek(10)
                raf.write(outBuf)
                true
            }
        } catch (e: Exception) {
            Log.w(TAG, "ID3v2 strip failed for ${file.name}: ${e.message}")
            false
        }
    }

    private fun isTxxxLyricsFrame(buf: ByteArray, payloadOffset: Int, payloadSize: Int): Boolean {
        if (payloadSize < 4 || payloadOffset + payloadSize > buf.size) return false
        val preview = String(buf, payloadOffset, minOf(payloadSize, 64), Charsets.ISO_8859_1)
            .replace("\u0000", "")
            .lowercase()
        return preview.contains("lyrics")
    }

    private fun decodeSynchsafe(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0x7F) shl 21) or
            ((buf[offset + 1].toInt() and 0x7F) shl 14) or
            ((buf[offset + 2].toInt() and 0x7F) shl 7) or
            (buf[offset + 3].toInt() and 0x7F)
    }

    private fun decodeBigEndianInt(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 24) or
            ((buf[offset + 1].toInt() and 0xFF) shl 16) or
            ((buf[offset + 2].toInt() and 0xFF) shl 8) or
            (buf[offset + 3].toInt() and 0xFF)
    }

    private suspend fun stripEmbeddedLyricsWithFfmpeg(context: Context, audioFile: File): Boolean {
        val ready = YtDlpInitializer.ensureFFmpeg(context)
        if (!ready) return false
        val ffmpegBin = findFfmpegBinary(context) ?: return false

        val ext = audioFile.extension.ifBlank { "mp3" }
        val tmpOut = File(context.cacheDir, "lyrics_strip_${System.currentTimeMillis()}.$ext")
        return try {
            val proc = ProcessBuilder(
                ffmpegBin.absolutePath,
                "-y",
                "-i", audioFile.absolutePath,
                "-map", "0",
                "-c", "copy",
                "-metadata", "lyrics=",
                "-metadata", "LYRICS=",
                "-metadata", "unsyncedlyrics=",
                "-metadata", "UNSYNCEDLYRICS=",
                tmpOut.absolutePath,
            ).redirectErrorStream(true).start()
            val finished = proc.waitFor(60, TimeUnit.SECONDS)
            if (!finished) {
                try { proc.destroyForcibly() } catch (_: Exception) {}
                return false
            }
            if (proc.exitValue() == 0 && tmpOut.exists() && tmpOut.length() > (audioFile.length() / 2L).coerceAtLeast(128L)) {
                tmpOut.copyTo(audioFile, overwrite = true)
                true
            } else {
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "FFmpeg lyrics strip failed: ${e.message}")
            false
        } finally {
            try { if (tmpOut.exists()) tmpOut.delete() } catch (_: Exception) {}
        }
    }

    private fun findFfmpegBinary(context: Context): File? = try {
        val root = File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg")
        if (!root.exists()) null
        else root.walkTopDown().firstOrNull { it.isFile && (it.name == "ffmpeg" || it.name.startsWith("ffmpeg")) && it.canExecute() }
            ?: root.walkTopDown().firstOrNull { it.isFile && it.name == "ffmpeg" }
    } catch (_: Exception) {
        null
    }

    /** Parses LRC or plain text lyrics. */
    fun parseLrcText(content: String): SongLyrics {
        val syncedLines = mutableListOf<LyricLine>()
        val plainLines = mutableListOf<String>()

        val rawLines = content.lines()
        for (raw in rawLines) {
            val line = raw.trim()
            if (line.isBlank()) continue

            // Skip standard ID3/LRC header metadata [ar:...], [ti:...], etc.
            if (line.matches(Regex("^\\[[a-zA-Z]+:.*\\]$"))) continue

            val matcher = LRC_LINE_PATTERN.matcher(line)
            if (matcher.matches()) {
                val min = matcher.group(1)?.toLongOrNull() ?: 0L
                val sec = matcher.group(2)?.toLongOrNull() ?: 0L
                val msStr = matcher.group(3) ?: "0"
                val ms = if (msStr.length == 2) msStr.toLong() * 10 else msStr.take(3).padEnd(3, '0').toLong()
                val timestampMs = (min * 60 + sec) * 1000 + ms
                val text = matcher.group(4)?.trim() ?: ""
                syncedLines.add(LyricLine(timestampMs, text))
            } else {
                plainLines.add(line)
            }
        }

        return if (syncedLines.isNotEmpty()) {
            SongLyrics(isSynced = true, lines = syncedLines.sortedBy { it.timestampMs })
        } else if (plainLines.isNotEmpty()) {
            SongLyrics(isSynced = false, lines = emptyList(), plainLines = plainLines)
        } else {
            SongLyrics(isSynced = false, lines = emptyList(), plainLines = emptyList())
        }
    }
}
