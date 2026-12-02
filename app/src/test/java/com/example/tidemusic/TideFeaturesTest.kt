package com.example.tidemusic

import com.example.tidemusic.data.SettingsManager
import com.example.tidemusic.util.LyricsHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class TideFeaturesTest {

    @Test
    fun `isPathExcluded matches nested folders and songs without false prefix matches`() {
        val excludedFolders = setOf("/storage/emulated/0/Music/Pop", "/storage/emulated/0/Music/Rock/Live")
        val excludedSongs = setOf("/storage/emulated/0/Music/Jazz/skip.mp3")

        // Direct song inside excluded folder & nested subfolder inside excluded folder
        assertTrue(SettingsManager.isPathExcluded("/storage/emulated/0/Music/Pop/track.mp3", 1L, excludedFolders, excludedSongs))
        assertTrue(SettingsManager.isPathExcluded("/storage/emulated/0/Music/Pop/Album1/track.mp3", 2L, excludedFolders, excludedSongs))
        assertTrue(SettingsManager.isPathExcluded("/storage/emulated/0/Music/Rock/Live/2025/intro.flac", 3L, excludedFolders, excludedSongs))

        // Prefix-collision folder "Pop Rock" MUST NOT be excluded by "Pop"
        assertFalse(SettingsManager.isPathExcluded("/storage/emulated/0/Music/Pop Rock/anthem.mp3", 4L, excludedFolders, excludedSongs))
        // Parent folder song outside "Live" subfolder stays included
        assertFalse(SettingsManager.isPathExcluded("/storage/emulated/0/Music/Rock/studio.mp3", 5L, excludedFolders, excludedSongs))

        // Individual excluded song matches, sibling song does not
        assertTrue(SettingsManager.isPathExcluded("/storage/emulated/0/Music/Jazz/skip.mp3", 6L, excludedFolders, excludedSongs))
        assertFalse(SettingsManager.isPathExcluded("/storage/emulated/0/Music/Jazz/keep.mp3", 7L, excludedFolders, excludedSongs))
    }

    @Test
    fun `stripId3v2LyricsInPlace removes USLT and keeps TIT2 and audio bytes`() {
        val tit2Payload = byteArrayOf(0x03) + "My Song".toByteArray(Charsets.UTF_8)
        val usltPayload = byteArrayOf(0x03, 'e'.code.toByte(), 'n'.code.toByte(), 'g'.code.toByte(), 0x00) +
            "[00:01.00]Hello world".toByteArray(Charsets.UTF_8)

        fun buildId3v23Frame(id: String, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(id.toByteArray(Charsets.ISO_8859_1))
            val s = payload.size
            out.write(byteArrayOf(((s shr 24) and 0xFF).toByte(), ((s shr 16) and 0xFF).toByte(), ((s shr 8) and 0xFF).toByte(), (s and 0xFF).toByte()))
            out.write(byteArrayOf(0, 0)) // flags
            out.write(payload)
            return out.toByteArray()
        }

        val frames = buildId3v23Frame("TIT2", tit2Payload) + buildId3v23Frame("USLT", usltPayload)
        val tagSize = frames.size
        val header = ByteArray(10)
        header[0] = 'I'.code.toByte(); header[1] = 'D'.code.toByte(); header[2] = '3'.code.toByte()
        header[3] = 3; header[4] = 0; header[5] = 0
        header[6] = ((tagSize shr 21) and 0x7F).toByte()
        header[7] = ((tagSize shr 14) and 0x7F).toByte()
        header[8] = ((tagSize shr 7) and 0x7F).toByte()
        header[9] = (tagSize and 0x7F).toByte()

        val fakeAudio = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)
        val tmp = File.createTempFile("id3test", ".mp3")
        try {
            tmp.writeBytes(header + frames + fakeAudio)
            val originalSize = tmp.length()

            val stripped = LyricsHelper.stripId3v2LyricsInPlace(tmp)
            assertTrue(stripped)
            assertEquals(originalSize, tmp.length())

            val resultStr = String(tmp.readBytes(), Charsets.ISO_8859_1)
            assertTrue(resultStr.contains("TIT2"))
            assertTrue(resultStr.contains("My Song"))
            assertFalse(resultStr.contains("USLT"))
            assertFalse(resultStr.contains("Hello world"))
        } finally {
            tmp.delete()
        }
    }
}
