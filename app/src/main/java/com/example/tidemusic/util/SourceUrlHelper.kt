package com.example.tidemusic.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * Helpers for the source page recorded on downloaded songs (see Song.sourceUrl).
 * The UI shows an "Open on YouTube" button (YouTube icon in the theme accent
 * colour) whenever a song has an openable http(s) source URL.
 */
object SourceUrlHelper {

    fun isOpenableWebUrl(url: String?): Boolean {
        val u = url?.trim().orEmpty()
        return u.startsWith("https://", ignoreCase = true) || u.startsWith("http://", ignoreCase = true)
    }

    fun isYouTubeUrl(url: String?): Boolean {
        val host = runCatching { Uri.parse(url.orEmpty()).host }.getOrNull()?.lowercase().orEmpty()
        return host == "youtu.be" ||
            host == "youtube.com" || host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
    }

    /** Menu/button label for a source URL. */
    fun labelFor(url: String?): String =
        if (isYouTubeUrl(url)) "Open on YouTube" else "Open source page"

    /** Opens [url] in the browser / YouTube app. Returns false (and toasts) on failure. */
    fun open(context: Context, url: String?): Boolean {
        val clean = url?.trim().orEmpty()
        if (!isOpenableWebUrl(clean)) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Toast.makeText(context, "No app found to open this link", Toast.LENGTH_SHORT).show()
            false
        }
    }
}
