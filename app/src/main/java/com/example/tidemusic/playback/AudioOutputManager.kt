package com.example.tidemusic.playback

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** One selectable/system output (speaker, a Bluetooth headset, wired/USB audio, …). */
data class AudioOutputDevice(
    /** Stable-ish identity: type + address + name (device ids change across reconnects). */
    val key: String,
    val label: String,
    val type: Int,
    val isSpeaker: Boolean,
    val isBluetooth: Boolean,
)

enum class AudioOutputMode {
    /** System default routing (Bluetooth wins when connected, like stock Android). */
    AUTO,

    /** Force the one chosen output, even when another (e.g. Bluetooth) is connected. */
    DEVICE,

    /**
     * Play the same song on every connected output at once: the main player is routed
     * to the phone speaker (or auto) and a synced duplicate player is routed to each
     * other connected device (Bluetooth / wired / USB).
     */
    ALL,
}

/** Current output choice shown by the player-screen dropdown. */
data class AudioOutputSelection(
    val mode: AudioOutputMode = AudioOutputMode.AUTO,
    val deviceKey: String? = null,
    val label: String = "Auto",
)

/**
 * Owns audio-output routing for the (single) ExoPlayer in PlaybackService.
 *
 * - [AudioOutputMode.DEVICE] uses Media3's preferred-device routing, so the user can
 *   pick the speaker (or a Bluetooth set, or wired/USB) explicitly.
 * - [AudioOutputMode.ALL] cannot be done by one player — Android routes one stream to
 *   one device — so this manager runs one extra, silent-main-duplicate ExoPlayer per
 *   additional connected device, kept in sync (same item/position/play state) with the
 *   main player. Duplicates never take audio focus and are released as soon as the
 *   mode is left or their device disconnects.
 *
 * Every routing call is defensive: if the platform refuses a device, playback simply
 * stays on the main player instead of breaking.
 */
class AudioOutputManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _devices = MutableStateFlow<List<AudioOutputDevice>>(emptyList())
    val devices: StateFlow<List<AudioOutputDevice>> = _devices.asStateFlow()

    private val _selection = MutableStateFlow(AudioOutputSelection())
    val selection: StateFlow<AudioOutputSelection> = _selection.asStateFlow()

    /** Live AudioDeviceInfo objects by [AudioOutputDevice.key], from the last enumeration. */
    private val deviceInfos = LinkedHashMap<String, AudioDeviceInfo>()

    private var mainPlayer: Player? = null
    private val duplicates = LinkedHashMap<String, ExoPlayer>()
    private var syncJob: Job? = null

    private val mainListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            // In ALL mode a track may be the first thing played after selecting it
            // (no item existed when the duplicates were first built) — rebuild then.
            if (_selection.value.mode == AudioOutputMode.ALL) applyAllRouting() else syncDuplicatesNow()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            duplicates.values.forEach { dup ->
                try { dup.playWhenReady = playWhenReady } catch (_: Exception) {}
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            duplicates.values.forEach { dup ->
                try {
                    if ((mainPlayer?.playWhenReady == true) != dup.playWhenReady) {
                        dup.playWhenReady = mainPlayer?.playWhenReady == true
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refreshDevices(reapply = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            refreshDevices(reapply = true)
        }
    }

    init {
        _selection.value = AudioOutputSelection(
            mode = runCatching {
                AudioOutputMode.valueOf(prefs.getString(KEY_MODE, AudioOutputMode.AUTO.name) ?: AudioOutputMode.AUTO.name)
            }.getOrDefault(AudioOutputMode.AUTO),
            deviceKey = prefs.getString(KEY_DEVICE_KEY, null),
            label = prefs.getString(KEY_LABEL, "Auto") ?: "Auto",
        )
        try {
            val handler = Handler(Looper.getMainLooper())
            audioManager.registerAudioDeviceCallback(deviceCallback, handler)
        } catch (e: Exception) {
            Log.w(TAG, "Could not register audio-device callbacks", e)
        }
        refreshDevices(reapply = false)
    }

    /** Called by PlaybackController when the service player is created/replaced. */
    fun attach(player: Player) {
        if (mainPlayer === player) return
        mainPlayer?.removeListener(mainListener)
        releaseDuplicates()
        mainPlayer = player
        try { player.addListener(mainListener) } catch (_: Exception) {}
        refreshDevices(reapply = true)
    }

    /** Called when the service player goes away. Selection is kept for the next player. */
    fun detach() {
        try { mainPlayer?.removeListener(mainListener) } catch (_: Exception) {}
        mainPlayer = null
        releaseDuplicates()
    }

    // ── Public selection API (used by the player screen dropdown) ──────────────

    fun clearSelection() = applySelection(AudioOutputSelection(AudioOutputMode.AUTO, null, "Auto"))

    fun selectDevice(device: AudioOutputDevice) =
        applySelection(AudioOutputSelection(AudioOutputMode.DEVICE, device.key, device.label))

    fun selectAllDevices() =
        applySelection(AudioOutputSelection(AudioOutputMode.ALL, null, "All devices"))

    /** Effective one-line label for the dropdown chip. */
    fun chipLabel(): String = when (_selection.value.mode) {
        AudioOutputMode.AUTO -> "Auto"
        AudioOutputMode.ALL -> "All devices"
        AudioOutputMode.DEVICE -> _selection.value.label
    }

    // ── Volume helpers (STREAM_MUSIC, i.e. what hardware keys control) ────────

    fun musicVolumeMax(): Int =
        runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0).coerceAtLeast(1)

    fun musicVolume(): Int =
        runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)

    fun setMusicVolume(volume: Int) {
        try {
            audioManager.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                volume.coerceIn(0, musicVolumeMax()),
                0,
            )
        } catch (e: Exception) {
            Log.w(TAG, "setMusicVolume failed", e)
        }
    }

    // ── Device enumeration ─────────────────────────────────────────────────────

    fun refreshDevices(reapply: Boolean = true) {
        val found = enumerate()
        deviceInfos.clear()
        found.forEach { (ui, info) -> deviceInfos[ui.key] = info }
        _devices.value = found.map { it.first }

        val sel = _selection.value
        when (sel.mode) {
            AudioOutputMode.DEVICE -> {
                if (sel.deviceKey == null || sel.deviceKey !in deviceInfos) {
                    // Chosen device disconnected: fall back to Auto instead of silence.
                    applySelection(AudioOutputSelection(AudioOutputMode.AUTO, null, "Auto"))
                } else if (reapply) {
                    routeMainTo(deviceInfos[sel.deviceKey])
                }
            }
            AudioOutputMode.ALL -> if (reapply) applyAllRouting()
            AudioOutputMode.AUTO -> if (reapply) routeMainTo(null)
        }
    }

    private fun enumerate(): List<Pair<AudioOutputDevice, AudioDeviceInfo>> {
        val infos = try {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        } catch (e: Exception) {
            Log.w(TAG, "getDevices failed", e)
            emptyList()
        }
        val keptTypes = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_HDMI,
        )
        val seen = HashSet<String>()
        return infos
            .filter { !it.isSource && it.type in keptTypes }
            .mapNotNull { info ->
                val name = info.productName?.toString()?.trim().orEmpty()
                val address = runCatching { info.address }.getOrNull().orEmpty()
                val dedupe = listOf(address.lowercase(), name.lowercase())
                    .firstOrNull { it.isNotBlank() } ?: "type-${info.type}"
                // Bluetooth A2DP + BLE reports of the same headset share address/name:
                // keep the first (A2DP sorts first in the platform list order we keep).
                if (!seen.add("${info.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER}|$dedupe")) return@mapNotNull null
                // Also collapse A2DP/BLE twins by preferring to keep both types out of the list twice:
                val isBt = info.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    info.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                val isSpeaker = info.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                val label = name.ifBlank {
                    when (info.type) {
                        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
                        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES ->
                            "Wired headphones"
                        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY,
                        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB audio"
                        AudioDeviceInfo.TYPE_HDMI -> "HDMI audio"
                        else -> if (isBt) "Bluetooth audio" else "Audio output"
                    }
                }
                val ui = AudioOutputDevice(
                    key = "${info.type}:$address:$name",
                    label = label,
                    type = info.type,
                    isSpeaker = isSpeaker,
                    isBluetooth = isBt,
                )
                ui to info
            }
            .sortedWith(
                compareBy(
                    { if (it.first.isSpeaker) 0 else if (it.first.isBluetooth) 1 else 2 },
                    { it.first.label.lowercase() },
                )
            )
    }

    // ── Routing ────────────────────────────────────────────────────────────────

    private fun applySelection(sel: AudioOutputSelection) {
        _selection.value = sel
        prefs.edit()
            .putString(KEY_MODE, sel.mode.name)
            .putString(KEY_DEVICE_KEY, sel.deviceKey)
            .putString(KEY_LABEL, sel.label)
            .apply()
        when (sel.mode) {
            AudioOutputMode.AUTO -> {
                releaseDuplicates()
                routeMainTo(null)
            }
            AudioOutputMode.DEVICE -> {
                releaseDuplicates()
                val info = sel.deviceKey?.let { deviceInfos[it] }
                routeMainTo(info)
            }
            AudioOutputMode.ALL -> applyAllRouting()
        }
    }

    private fun routeMainTo(info: AudioDeviceInfo?) {
        // The service player is always an ExoPlayer; preferred-device routing is
        // an ExoPlayer API (the generic Player interface has no such method).
        val exo = mainPlayer as? ExoPlayer ?: return
        try {
            exo.setPreferredAudioDevice(info)
        } catch (e: Exception) {
            Log.w(TAG, "setPreferredAudioDevice failed", e)
        }
    }

    private fun applyAllRouting() {
        val main = mainPlayer ?: return
        val speaker = deviceInfos.values.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        routeMainTo(speaker)

        val wanted = deviceInfos.values.filter { it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        val wantedKeys = wanted.map { keyFor(it) }.toSet()

        // Release duplicates whose device is gone / no longer wanted.
        duplicates.keys.filter { it !in wantedKeys }.forEach { key ->
            try { duplicates.remove(key)?.release() } catch (_: Exception) {}
        }
        wanted.forEach { info ->
            val key = keyFor(info)
            val existing = duplicates[key]
            if (existing == null) {
                createDuplicate(key, info, main)?.let { duplicates[key] = it }
            } else {
                try { existing.setPreferredAudioDevice(info) } catch (_: Exception) {}
            }
        }
        startSyncLoop()
        syncDuplicatesNow()
    }

    private fun keyFor(info: AudioDeviceInfo): String {
        val name = info.productName?.toString()?.trim().orEmpty()
        val address = runCatching { info.address }.getOrNull().orEmpty()
        return "${info.type}:$address:$name"
    }

    private fun createDuplicate(key: String, info: AudioDeviceInfo, main: Player): ExoPlayer? {
        val currentItem = try { main.currentMediaItem } catch (_: Exception) { null } ?: return null
        return try {
            val attrs = Media3AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build()
            val dup = ExoPlayer.Builder(context)
                .setAudioAttributes(attrs, false) // never fight the main player for focus
                .setHandleAudioBecomingNoisy(false)
                .build()
            try { dup.setPreferredAudioDevice(info) } catch (_: Exception) {}
            try { dup.playbackParameters = main.playbackParameters } catch (_: Exception) {}
            try { dup.repeatMode = Player.REPEAT_MODE_OFF } catch (_: Exception) {}
            val pos = try { main.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }
            dup.setMediaItem(currentItem, pos)
            dup.prepare()
            dup.playWhenReady = main.playWhenReady
            Log.i(TAG, "Duplicate player created for ${info.productName} (key=$key)")
            dup
        } catch (e: Exception) {
            Log.w(TAG, "Could not create duplicate player for $key", e)
            null
        }
    }

    private fun startSyncLoop() {
        if (syncJob?.isActive == true) return
        syncJob = scope.launch {
            while (isActive) {
                delay(SYNC_INTERVAL_MS)
                if (_selection.value.mode != AudioOutputMode.ALL || duplicates.isEmpty()) break
                syncDuplicatesNow()
            }
            syncJob = null
        }
    }

    private fun syncDuplicatesNow() {
        val main = mainPlayer ?: return
        if (duplicates.isEmpty()) return
        val item = try { main.currentMediaItem } catch (_: Exception) { null } ?: return
        val pos = try { main.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }
        val playWhenReady = try { main.playWhenReady } catch (_: Exception) { false }
        duplicates.values.forEach { dup ->
            try {
                val dupItemId = dup.currentMediaItem?.mediaId
                if (dupItemId != item.mediaId) {
                    dup.setMediaItem(item, pos)
                    dup.prepare()
                } else if (abs(dup.currentPosition - pos) > DRIFT_TOLERANCE_MS) {
                    dup.seekTo(pos)
                }
                if (dup.playWhenReady != playWhenReady) dup.playWhenReady = playWhenReady
            } catch (_: Exception) {}
        }
    }

    private fun releaseDuplicates() {
        syncJob?.cancel()
        syncJob = null
        duplicates.values.forEach { try { it.release() } catch (_: Exception) {} }
        duplicates.clear()
    }

    companion object {
        private const val TAG = "AudioOutput"
        private const val PREFS_NAME = "tide_audio_output"
        private const val KEY_MODE = "mode"
        private const val KEY_DEVICE_KEY = "device_key"
        private const val KEY_LABEL = "label"
        private const val SYNC_INTERVAL_MS = 300L
        private const val DRIFT_TOLERANCE_MS = 600L

        /** Unused-receiver constant kept for parity with C.USAGE_MEDIA naming in logs. */
        @Suppress("unused")
        private val usageMedia = C.USAGE_MEDIA
    }
}
