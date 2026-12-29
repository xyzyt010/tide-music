package com.example.tidemusic.data

import android.content.Context
import android.content.SharedPreferences
import com.example.tidemusic.ui.common.SortCriteria
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Visual style presets — each supplies a complete palette + visual effect configuration.
 * Custom colors from the RGB pickers layer on top of whatever style is active.
 */
enum class UiStyle(val label: String, val description: String) {
    /** True black AMOLED dark — the original Tide Music look. */
    AMOLED_DARK("AMOLED Dark", "True black for OLED screens"),
    /** Warm, airy paper-white with soft terracotta accents. */
    AIRY_LIGHT("Airy Light", "Warm minimalist light theme"),
    /** Deep navy with aurora-inspired gradient shimmer. */
    MIDNIGHT_AURORA("Midnight Aurora", "Deep navy with cyan-violet aurora"),
    /** Rich espresso tones with golden amber accents — vinyl warmth. */
    WARM_VINYL("Warm Vinyl", "Retro amber on espresso brown"),
}

class SettingsManager(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("tide_settings", Context.MODE_PRIVATE)

    private fun readInitialUiStyle(): UiStyle {
        val raw = prefs.getString("ui_style", null)
        if (raw != null) {
            try {
                return UiStyle.valueOf(raw)
            } catch (_: Exception) {}
        }
        return UiStyle.AIRY_LIGHT
    }

    /** Active UI style preset. Defaults to Airy Light (the new default). */
    private val _uiStyle = MutableStateFlow(readInitialUiStyle())
    val uiStyle: StateFlow<UiStyle> = _uiStyle

    private val _isDarkMode = MutableStateFlow(_uiStyle.value != UiStyle.AIRY_LIGHT)
    val isDarkMode: StateFlow<Boolean> = _isDarkMode

    fun setDarkMode(enabled: Boolean) {
        val nextStyle = if (enabled) {
            if (_uiStyle.value == UiStyle.AIRY_LIGHT) UiStyle.AMOLED_DARK else _uiStyle.value
        } else {
            UiStyle.AIRY_LIGHT
        }
        prefs.edit()
            .putBoolean("dark_mode", enabled)
            .putString("ui_style", nextStyle.name)
            .apply()
        _isDarkMode.value = enabled
        _uiStyle.value = nextStyle
    }

    fun setUiStyle(style: UiStyle, clearCustomColors: Boolean = true) {
        val isDark = style != UiStyle.AIRY_LIGHT
        val editor = prefs.edit()
            .putString("ui_style", style.name)
            .putBoolean("dark_mode", isDark)
        if (clearCustomColors) {
            editor.remove("custom_theme_color")
                .remove("custom_highlight_color")
                .remove("custom_text_color")
        }
        editor.apply()
        if (clearCustomColors) {
            _customThemeColor.value = null
            _customHighlightColor.value = null
            _customTextColor.value = null
        }
        _uiStyle.value = style
        _isDarkMode.value = isDark
    }

    /** Custom theme (background) color in ARGB Int, or null for default OLED black / white. */
    private val _customThemeColor = MutableStateFlow<Int?>(
        if (prefs.contains("custom_theme_color")) prefs.getInt("custom_theme_color", 0) else null
    )
    val customThemeColor: StateFlow<Int?> = _customThemeColor

    fun setCustomThemeColor(color: Int?) {
        if (color == null) {
            prefs.edit().remove("custom_theme_color").apply()
        } else {
            prefs.edit().putInt("custom_theme_color", color).apply()
        }
        _customThemeColor.value = color
    }

    /** Custom highlight (accent) color in ARGB Int, or null for default #0781FA. */
    private val _customHighlightColor = MutableStateFlow<Int?>(
        if (prefs.contains("custom_highlight_color")) prefs.getInt("custom_highlight_color", 0) else null
    )
    val customHighlightColor: StateFlow<Int?> = _customHighlightColor

    fun setCustomHighlightColor(color: Int?) {
        if (color == null) {
            prefs.edit().remove("custom_highlight_color").apply()
        } else {
            prefs.edit().putInt("custom_highlight_color", color).apply()
        }
        _customHighlightColor.value = color
    }

    /** Custom primary text color in ARGB Int, or null for default white/black. */
    private val _customTextColor = MutableStateFlow<Int?>(
        if (prefs.contains("custom_text_color")) prefs.getInt("custom_text_color", 0) else null
    )
    val customTextColor: StateFlow<Int?> = _customTextColor

    fun setCustomTextColor(color: Int?) {
        if (color == null) {
            prefs.edit().remove("custom_text_color").apply()
        } else {
            prefs.edit().putInt("custom_text_color", color).apply()
        }
        _customTextColor.value = color
    }

    /** Frosted-glass (blurred artwork backdrop) effects on the player & mini-player. */
    private val _isGlassEffectsEnabled = MutableStateFlow(prefs.getBoolean("glass_effects", true))
    val isGlassEffectsEnabled: StateFlow<Boolean> = _isGlassEffectsEnabled

    fun setGlassEffectsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("glass_effects", enabled).apply()
        _isGlassEffectsEnabled.value = enabled
    }

    /** Controls whether lyrics automatically scroll and track live audio position. */
    private val _isLyricsAutoScrollEnabled = MutableStateFlow(prefs.getBoolean("lyrics_auto_scroll", true))
    val isLyricsAutoScrollEnabled: StateFlow<Boolean> = _isLyricsAutoScrollEnabled

    fun setLyricsAutoScrollEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("lyrics_auto_scroll", enabled).apply()
        _isLyricsAutoScrollEnabled.value = enabled
    }

    /** Controls whether the floating mini player bar is displayed above the bottom navigation. */
    private val _isMiniPlayerEnabled = MutableStateFlow(prefs.getBoolean("mini_player_enabled", true))
    val isMiniPlayerEnabled: StateFlow<Boolean> = _isMiniPlayerEnabled

    fun setMiniPlayerEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("mini_player_enabled", enabled).apply()
        _isMiniPlayerEnabled.value = enabled
    }

    /** Controls whether the Aqua Dynamics Punch-Hole Status Bar Capsule is active over other apps. */
    private val _isAquaDynamicsPillEnabled = MutableStateFlow(prefs.getBoolean("aqua_dynamics_pill_enabled", true))
    val isAquaDynamicsPillEnabled: StateFlow<Boolean> = _isAquaDynamicsPillEnabled

    fun setAquaDynamicsPillEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("aqua_dynamics_pill_enabled", enabled).apply()
        _isAquaDynamicsPillEnabled.value = enabled
    }

    /** Controls Smart Volume Extra (hardware-accelerated loudness extension matching YouTube). */
    private val _isSmartLoudnessEnabled = MutableStateFlow(prefs.getBoolean("smart_loudness_enabled", true))
    val isSmartLoudnessEnabled: StateFlow<Boolean> = _isSmartLoudnessEnabled

    fun setSmartLoudnessEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("smart_loudness_enabled", enabled).apply()
        _isSmartLoudnessEnabled.value = enabled
    }

    /** Smart Volume boost in millibels (default 300 mB = +3.0 dB clean extension). */
    private val _smartLoudnessGainMb = MutableStateFlow(prefs.getInt("smart_loudness_gain_mb", 300))
    val smartLoudnessGainMb: StateFlow<Int> = _smartLoudnessGainMb

    fun setSmartLoudnessGainMb(gainMb: Int) {
        prefs.edit().putInt("smart_loudness_gain_mb", gainMb).apply()
        _smartLoudnessGainMb.value = gainMb
    }

    /**
     * Retrieves saved sort criteria for a given playlist (or default screen key).
     * Defaults to A-Z (TITLE_ASC) for all playlists as requested by user.
     */
    fun getSortCriteria(key: String): List<SortCriteria> {
        val saved = prefs.getString("sort_criteria_$key", null) ?: return listOf(SortCriteria.TITLE_ASC)
        if (saved.isBlank()) return listOf(SortCriteria.TITLE_ASC)
        return saved.split(",").mapNotNull { name ->
            try {
                SortCriteria.valueOf(name.trim())
            } catch (e: Exception) {
                null
            }
        }.ifEmpty { listOf(SortCriteria.TITLE_ASC) }
    }

    /**
     * Saves sort criteria for a given playlist or screen key to SharedPreferences.
     */
    fun saveSortCriteria(key: String, criteria: List<SortCriteria>) {
        val str = criteria.joinToString(",") { it.name }
        prefs.edit().putString("sort_criteria_$key", str).apply()
    }

    private val _excludedFolders = MutableStateFlow(
        prefs.getStringSet("excluded_folders", emptySet())?.toSet() ?: emptySet()
    )
    val excludedFoldersFlow: StateFlow<Set<String>> = _excludedFolders

    fun getExcludedFolders(): Set<String> {
        return prefs.getStringSet("excluded_folders", emptySet())?.toSet() ?: emptySet()
    }

    fun saveExcludedFolders(folders: Set<String>) {
        val normalized = folders.map { it.trimEnd('/').ifBlank { it } }.toSet()
        prefs.edit().putStringSet("excluded_folders", normalized).apply()
        _excludedFolders.value = normalized
    }

    private val _excludedSongs = MutableStateFlow(
        prefs.getStringSet("excluded_songs", emptySet())?.toSet() ?: emptySet()
    )
    val excludedSongsFlow: StateFlow<Set<String>> = _excludedSongs

    fun getExcludedSongs(): Set<String> {
        return prefs.getStringSet("excluded_songs", emptySet())?.toSet() ?: emptySet()
    }

    fun saveExcludedSongs(songs: Set<String>) {
        val snapshot = songs.toSet()
        prefs.edit().putStringSet("excluded_songs", snapshot).apply()
        _excludedSongs.value = snapshot
    }

    fun isTrackExcluded(
        filePath: String,
        songId: Long = -1L,
        excludedFolders: Set<String> = getExcludedFolders(),
        excludedSongs: Set<String> = getExcludedSongs(),
    ): Boolean = isPathExcluded(filePath, songId, excludedFolders, excludedSongs)

    companion object {
        fun isPathExcluded(
            filePath: String,
            songId: Long = -1L,
            excludedFolders: Set<String>,
            excludedSongs: Set<String>,
        ): Boolean {
            if (filePath.isNotBlank()) {
                for (ex in excludedFolders) {
                    val cleanEx = ex.trimEnd('/')
                    if (cleanEx.isNotEmpty() && (
                            filePath.equals(cleanEx, ignoreCase = true) ||
                            filePath.startsWith("$cleanEx/", ignoreCase = true)
                        )
                    ) {
                        return true
                    }
                }
                if (excludedSongs.any { it.equals(filePath, ignoreCase = true) }) {
                    return true
                }
            }
            if (songId > 0L && excludedSongs.contains("id:$songId")) {
                return true
            }
            return false
        }
    }

    fun getCustomIncludeFolders(): Set<String> {
        return prefs.getStringSet("custom_include_folders", emptySet()) ?: emptySet()
    }

    fun saveCustomIncludeFolders(folders: Set<String>) {
        prefs.edit().putStringSet("custom_include_folders", folders).apply()
    }

    /**
     * Downloader engine: "rust" (built in, default, ready on installation) or
     * "yt-dlp" (downloaded manually in the Download section, then selectable).
     * New installs default to the built-in Rust engine.
     */
    fun getDownloaderEngine(): String {
        return prefs.getString("downloader_engine", "rust") ?: "rust"
    }

    /**
     * Download setting: embed the video thumbnail as the song's cover art
     * (requires the on-demand FFmpeg artwork engine, downloaded once on first
     * use). ON by default; toggleable in Download section settings (⋯).
     */
    private val _embedThumbnail = MutableStateFlow(prefs.getBoolean("embed_thumbnail", true))
    val embedThumbnail: StateFlow<Boolean> = _embedThumbnail

    fun setEmbedThumbnail(enabled: Boolean) {
        prefs.edit().putBoolean("embed_thumbnail", enabled).apply()
        _embedThumbnail.value = enabled
    }

    fun setDownloaderEngine(engine: String) {
        prefs.edit().putString("downloader_engine", engine).apply()
    }
}
