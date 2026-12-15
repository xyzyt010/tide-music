package com.example.tidemusic.playback

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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

    // NOTE: there is deliberately no "all devices at once" mode. Android routes a
    // single audio stream to exactly ONE output sink, and the OS audio policy
    // mutes the speaker while Bluetooth A2DP is active (and vice versa). Playing
    // the same stream to speaker + Bluetooth simultaneously is only possible with
    // OEM/root dual-audio support, not from a normal app — an earlier duplicate-
    // player attempt just produced the same track twice through one speaker.
    // Honest behaviour: one output at a time, chosen by the user in the dropdown.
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
 * Single-device selection uses Media3's preferred-device routing, so the user can
 * pick the speaker (or a Bluetooth set, or wired/USB) explicitly — including forcing
 * the speaker while Bluetooth is connected.
 *
 * Every routing call is defensive: if the platform refuses a device, playback simply
 * stays on the system-default route instead of breaking.
 */
class AudioOutputManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _devices = MutableStateFlow<List<AudioOutputDevice>>(emptyList())
    val devices: StateFlow<List<AudioOutputDevice>> = _devices.asStateFlow()

    private val _selection = MutableStateFlow(AudioOutputSelection())
    val selection: StateFlow<AudioOutputSelection> = _selection.asStateFlow()

    /** Live AudioDeviceInfo objects by [AudioOutputDevice.key], from the last enumeration. */
    private val deviceInfos = LinkedHashMap<String, AudioDeviceInfo>()

    private var mainPlayer: Player? = null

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
        mainPlayer = player
        refreshDevices(reapply = true)
    }

    /** Called when the service player goes away. Selection is kept for the next player. */
    fun detach() {
        mainPlayer = null
    }

    // ── Public selection API (used by the player screen dropdown) ──────────────

    fun clearSelection() = applySelection(AudioOutputSelection(AudioOutputMode.AUTO, null, "Auto"))

    fun selectDevice(device: AudioOutputDevice) =
        applySelection(AudioOutputSelection(AudioOutputMode.DEVICE, device.key, device.label))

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
                // keep only the first report so the dropdown lists each device once.
                if (!seen.add("${info.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER}|$dedupe")) return@mapNotNull null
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
            AudioOutputMode.AUTO -> routeMainTo(null)
            AudioOutputMode.DEVICE -> routeMainTo(sel.deviceKey?.let { deviceInfos[it] })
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

    companion object {
        private const val TAG = "AudioOutput"
        private const val PREFS_NAME = "tide_audio_output"
        private const val KEY_MODE = "mode"
        private const val KEY_DEVICE_KEY = "device_key"
        private const val KEY_LABEL = "label"
    }
}
