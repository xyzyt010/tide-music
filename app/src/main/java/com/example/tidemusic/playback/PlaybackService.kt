package com.example.tidemusic.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.media.MediaBrowserServiceCompat
import androidx.media.VolumeProviderCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.example.tidemusic.MainActivity
import com.example.tidemusic.R
import com.example.tidemusic.di.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 1:1 VLC for Android Architecture PlaybackService.
 *
 * Extends [MediaBrowserServiceCompat] (the standard Android media service used by VLC, Spotify,
 * and Pocket Casts). Completely eliminates Media3 hybrid session conflicts and provides 100%
 * native integration with ColorOS 14 / Realme UI 5.0 Aqua Dynamics (Fluid Cloud) status bar
 * punch-hole capsule (pill with album art thumbnail and dancing equalizer bars):
 *
 * 1. Exactly ONE [MediaSessionCompat] instance (tag "TideMusic").
 * 2. Session published directly to [sessionToken] on the [MediaBrowserServiceCompat].
 * 3. Flags: FLAG_HANDLES_MEDIA_BUTTONS or FLAG_HANDLES_TRANSPORT_CONTROLS.
 * 4. isActive = true maintained throughout playback.
 * 5. MediaButtonReceiver handles hardware, Bluetooth, and ColorOS SystemUI intents.
 * 6. PlaybackStateCompat synchronously published on every ExoPlayer state change (STATE_PLAYING,
 *    position, speed 1.0f, transport actions bitmask) to trigger the dancing 4-bar equalizer.
 * 7. MediaMetadataCompat synchronously updated with 1:1 square Bitmap cover art for the capsule thumbnail.
 * 8. NotificationCompat.MediaStyle bound to sessionToken with compact actions (0, 1, 2).
 * 9. Direct foreground lifecycle via startForeground when playing and stopForeground(STOP_FOREGROUND_DETACH)
 *    when paused.
 */
@UnstableApi
class PlaybackService : MediaBrowserServiceCompat() {

    private val playbackController: PlaybackController get() = ServiceLocator.playbackController
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var player: ExoPlayer? = null
    lateinit var mediaSession: MediaSessionCompat
        private set

    @Volatile
    var isCurrentSongFavorite: Boolean = false
        private set

    private var lastPublishedMediaId: String? = null
    private var pausedShutdownJob: kotlinx.coroutines.Job? = null
    private var lastQueueCount: Int = -1
    private var lastQueueFirstId: String? = null

    companion object {
        const val TAG = "PlaybackService"
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "tide_fluid_dynamics_live_v6"

        const val ACTION_PLAY_PAUSE = "com.example.tidemusic.ACTION_PLAY_PAUSE"
        const val ACTION_PREVIOUS = "com.example.tidemusic.ACTION_PREVIOUS"
        const val ACTION_NEXT = "com.example.tidemusic.ACTION_NEXT"
        const val ACTION_TOGGLE_FAVORITE = "com.example.tidemusic.ACTION_TOGGLE_FAVORITE"
        const val ACTION_TOGGLE_SHUFFLE = "com.example.tidemusic.ACTION_TOGGLE_SHUFFLE"
        const val ACTION_TOGGLE_REPEAT = "com.example.tidemusic.ACTION_TOGGLE_REPEAT"
        const val ACTION_CLOSE = "com.example.tidemusic.ACTION_CLOSE"

        private const val STANDARD_ACTIONS: Long =
            PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SET_REPEAT_MODE or
            PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE
    }

    private var volumeProvider: VolumeProviderCompat? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private fun applySmartLoudness() {
        try {
            val exo = player as? androidx.media3.exoplayer.ExoPlayer ?: return
            val sId = exo.audioSessionId
            if (sId <= 0) return

            val settings = ServiceLocator.settingsManager
            val isEnabled = settings.isSmartLoudnessEnabled.value
            val gainMb = settings.smartLoudnessGainMb.value

            if (!isEnabled) {
                try { loudnessEnhancer?.enabled = false } catch (_: Throwable) {}
                try { loudnessEnhancer?.release() } catch (_: Throwable) {}
                loudnessEnhancer = null
                return
            }

            if (loudnessEnhancer == null) {
                loudnessEnhancer = LoudnessEnhancer(sId).apply {
                    setTargetGain(gainMb)
                    enabled = true
                }
                Log.i(TAG, "Smart Volume Extra (LoudnessEnhancer) active on session $sId (+${gainMb / 100.0} dB)")
            } else {
                loudnessEnhancer?.apply {
                    setTargetGain(gainMb)
                    enabled = true
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error applying Smart Volume LoudnessEnhancer", e)
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val cur = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: return
                volumeProvider?.currentVolume = cur
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ServiceLocator.init(this)
        System.setProperty("java.net.preferIPv4Stack", "true")

        setupNotificationChannel()

        try {
            val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(volumeReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(volumeReceiver, filter)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error registering volume receiver", e)
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build().also { exo ->
                playbackController.attachPlayer(exo)
                exo.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (events.containsAny(
                                Player.EVENT_IS_PLAYING_CHANGED,
                                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                                Player.EVENT_PLAYBACK_STATE_CHANGED,
                                Player.EVENT_MEDIA_ITEM_TRANSITION,
                                Player.EVENT_TIMELINE_CHANGED,
                                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                                Player.EVENT_REPEAT_MODE_CHANGED,
                                Player.EVENT_PLAYER_ERROR
                            )
                        ) {
                            val metadataDirty = events.containsAny(
                                Player.EVENT_MEDIA_ITEM_TRANSITION,
                                Player.EVENT_TIMELINE_CHANGED
                            )
                            val queueDirty = events.contains(Player.EVENT_TIMELINE_CHANGED)
                            syncPlaybackAndNotification(
                                updateMetadata = metadataDirty,
                                updateQueue = queueDirty,
                            )
                            if (events.containsAny(
                                    Player.EVENT_IS_PLAYING_CHANGED,
                                    Player.EVENT_MEDIA_ITEM_TRANSITION
                                )
                            ) {
                                applySmartLoudness()
                            }
                        }
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        Log.e(TAG, "PlaybackService onPlayerError: ${error.errorCodeName} (${error.errorCode})", error)
                        syncPlaybackAndNotification(updateMetadata = false, updateQueue = false)
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val mediaId = mediaItem?.mediaId?.toLongOrNull() ?: -1L
                        if (mediaId > 0L) {
                            serviceScope.launch(Dispatchers.IO) {
                                isCurrentSongFavorite = ServiceLocator.repository.getSong(mediaId)?.isFavorite == true
                            }
                        }
                    }

                    override fun onPositionDiscontinuity(
                        oldPosition: Player.PositionInfo,
                        newPosition: Player.PositionInfo,
                        reason: Int
                    ) {
                        publishPlaybackState()
                    }
                })
            }

        // Live observation of Smart Volume Extra settings
        serviceScope.launch {
            ServiceLocator.settingsManager.isSmartLoudnessEnabled.collect {
                applySmartLoudness()
            }
        }
        serviceScope.launch {
            ServiceLocator.settingsManager.smartLoudnessGainMb.collect {
                applySmartLoudness()
            }
        }

        restoreState()

        // Initialize MediaSessionCompat exactly mirroring VLC for Android
        initMediaSession()

        // Initial state synchronization
        syncPlaybackAndNotification()
    }

    private fun setupVolumeControl() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)

            val provider = object : VolumeProviderCompat(
                VOLUME_CONTROL_ABSOLUTE,
                maxVol,
                curVol
            ) {
                override fun onSetVolumeTo(volume: Int) {
                    try {
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
                        currentVolume = volume
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error setting stream volume", e)
                    }
                }

                override fun onAdjustVolume(direction: Int) {
                    try {
                        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
                        currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error adjusting stream volume", e)
                    }
                }
            }
            volumeProvider = provider
            mediaSession.setPlaybackToRemote(provider)
        } catch (e: Throwable) {
            Log.e(TAG, "Error setting up VolumeProviderCompat", e)
            mediaSession.setPlaybackToLocal(AudioManager.STREAM_MUSIC)
        }
    }

    private fun initMediaSession() {
        val mbrIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            component = ComponentName(this@PlaybackService, MediaButtonReceiver::class.java)
        }
        val mbrPendingIntent = PendingIntent.getBroadcast(
            this,
            0,
            mbrIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sessionActivityIntent = Intent(this, MainActivity::class.java).apply {
            data = "tidemusic://player".toUri()
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            sessionActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSessionCompat(
            this,
            "TideMusic",
            ComponentName(this, MediaButtonReceiver::class.java),
            mbrPendingIntent
        ).apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setSessionActivity(sessionActivityPendingIntent)
            setCallback(MediaSessionCallback())
            isActive = true
        }

        // Enable system volume slider integration for expanded pill/card
        setupVolumeControl()

        // Publish sessionToken to MediaBrowserServiceCompat
        sessionToken = mediaSession.sessionToken
        Log.i(TAG, "MediaSessionCompat initialized, activated, and bound to MediaBrowserServiceCompat (isActive=${mediaSession.isActive})")
    }

    private inner class MediaSessionCallback : MediaSessionCompat.Callback() {
        override fun onPlay() {
            val p = player ?: return
            try {
                if (p.playerError != null) {
                    Log.w(TAG, "MediaSession onPlay: recovering from player error")
                    if (p.hasNextMediaItem()) {
                        p.seekToNextMediaItem()
                    } else if (p.mediaItemCount > 0) {
                        p.seekTo(p.currentMediaItemIndex.coerceIn(0, (p.mediaItemCount - 1).coerceAtLeast(0)), 0L)
                    }
                    p.prepare()
                } else if (p.playbackState == Player.STATE_ENDED) {
                    if (p.shuffleModeEnabled || playbackController.shuffleModeState.value != PlaybackController.ShuffleMode.OFF) {
                        val curIdx = p.currentMediaItemIndex
                        val newOrder = playbackController.applyHardwareEntropyShuffle(p, fixedFirstIndex = null, avoidFirstIndex = curIdx)
                        val targetIndex = if (newOrder.firstIndex >= 0) newOrder.firstIndex else 0
                        p.seekTo(targetIndex, 0L)
                    } else {
                        p.seekTo(p.currentMediaItemIndex.coerceIn(0, (p.mediaItemCount - 1).coerceAtLeast(0)), 0L)
                    }
                    p.prepare()
                } else if (p.playbackState == Player.STATE_IDLE) {
                    p.prepare()
                }
                p.play()
                playbackController.maybeRefreshQueueAfterRelaunch(p)
                syncPlaybackAndNotification()
            } catch (e: Throwable) {
                Log.e(TAG, "Error in MediaSession onPlay", e)
            }
        }

        override fun onPause() {
            player?.pause()
            syncPlaybackAndNotification()
        }

        override fun onSkipToNext() {
            playbackController.next()
            syncPlaybackAndNotification()
        }

        override fun onSkipToPrevious() {
            playbackController.previous()
            syncPlaybackAndNotification()
        }

        override fun onSeekTo(pos: Long) {
            player?.seekTo(pos)
            syncPlaybackAndNotification()
        }

        override fun onSetShuffleMode(shuffleMode: Int) {
            val mode = when (shuffleMode) {
                PlaybackStateCompat.SHUFFLE_MODE_NONE -> PlaybackController.ShuffleMode.OFF
                PlaybackStateCompat.SHUFFLE_MODE_ALL -> PlaybackController.ShuffleMode.ALL
                else -> PlaybackController.ShuffleMode.QUEUE
            }
            playbackController.setShuffleMode(mode)
            syncPlaybackAndNotification(updateMetadata = false, updateQueue = false)
        }

        override fun onSetRepeatMode(repeatMode: Int) {
            val exoRepeat = when (repeatMode) {
                PlaybackStateCompat.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ONE
                PlaybackStateCompat.REPEAT_MODE_NONE -> Player.REPEAT_MODE_OFF
                else -> Player.REPEAT_MODE_ALL
            }
            playbackController.repeatMode = exoRepeat
            syncPlaybackAndNotification(updateMetadata = false, updateQueue = false)
        }

        override fun onSkipToQueueItem(id: Long) {
            val index = id.toInt()
            val p = player ?: return
            if (index in 0 until p.mediaItemCount) {
                p.seekTo(index, 0L)
                if (!p.isPlaying) p.play()
                syncPlaybackAndNotification()
            }
        }

        override fun onStop() {
            player?.pause()
            playbackController.savePlaybackState(synchronous = true)
            stopForegroundCompat(true)
            stopSelf()
        }

        override fun onCustomAction(action: String?, extras: Bundle?) {
            when (action) {
                ACTION_TOGGLE_FAVORITE -> {
                    playbackController.toggleFavoriteCurrentSong()
                    syncPlaybackAndNotification(updateMetadata = false, updateQueue = false)
                }
                ACTION_TOGGLE_SHUFFLE -> {
                    playbackController.toggleShuffle()
                    syncPlaybackAndNotification(updateMetadata = false, updateQueue = false)
                }
                ACTION_TOGGLE_REPEAT -> {
                    playbackController.cycleRepeat()
                    syncPlaybackAndNotification(updateMetadata = false, updateQueue = false)
                }
                ACTION_CLOSE -> {
                    playbackController.savePlaybackState(synchronous = true)
                    player?.stop()
                    player?.clearMediaItems()
                    stopForegroundCompat(true)
                    stopSelf()
                }
            }
        }
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        val rootExtras = Bundle().apply {
            putBoolean("android.service.media.extra.RECENT", true)
            putBoolean("android.service.media.extra.OFFLINE", true)
        }
        return BrowserRoot("tide_media_root", rootExtras)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        try {
            val p = player
            if (p != null && p.mediaItemCount > 0) {
                val list = mutableListOf<MediaBrowserCompat.MediaItem>()
                for (i in 0 until p.mediaItemCount.coerceAtMost(50)) {
                    val item = p.getMediaItemAt(i)
                    val title = item.mediaMetadata.title?.toString()
                        ?: item.mediaMetadata.displayTitle?.toString()
                        ?: "Track ${i + 1}"
                    val artist = item.mediaMetadata.artist?.toString() ?: "Unknown Artist"
                    val desc = MediaDescriptionCompat.Builder()
                        .setMediaId(item.mediaId)
                        .setTitle(title)
                        .setSubtitle(artist)
                        .setDescription(item.mediaMetadata.albumTitle?.toString())
                        .setIconUri(item.mediaMetadata.artworkUri)
                        .build()
                    list.add(MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE))
                }
                result.sendResult(list)
            } else {
                result.sendResult(mutableListOf())
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error in onLoadChildren", e)
            result.sendResult(mutableListOf())
        }
    }

    private fun publishQueue() {
        try {
            val p = player ?: return
            val count = p.mediaItemCount
            if (count == 0) {
                mediaSession.setQueue(emptyList())
                return
            }
            val queueItems = ArrayList<MediaSessionCompat.QueueItem>(count.coerceAtMost(50))
            for (i in 0 until count.coerceAtMost(50)) {
                val item = p.getMediaItemAt(i)
                val title = item.mediaMetadata.title?.toString()
                    ?: item.mediaMetadata.displayTitle?.toString()
                    ?: "Track ${i + 1}"
                val artist = item.mediaMetadata.artist?.toString() ?: "Unknown Artist"
                val desc = MediaDescriptionCompat.Builder()
                    .setMediaId(item.mediaId)
                    .setTitle(title)
                    .setSubtitle(artist)
                    .setDescription(item.mediaMetadata.albumTitle?.toString())
                    .setIconUri(item.mediaMetadata.artworkUri)
                    .build()
                queueItems.add(MediaSessionCompat.QueueItem(desc, i.toLong()))
            }
            mediaSession.setQueue(queueItems)
            mediaSession.setQueueTitle("Current Queue")
        } catch (e: Throwable) {
            Log.e(TAG, "Error publishing queue", e)
        }
    }

    private fun publishPlaybackState() {
        try {
            val p = player ?: return
            val isPlaying = p.isPlaying || (p.playWhenReady && p.playbackState != Player.STATE_IDLE && p.playbackState != Player.STATE_ENDED)
            val state = when {
                p.playbackState == Player.STATE_BUFFERING -> PlaybackStateCompat.STATE_BUFFERING
                isPlaying -> PlaybackStateCompat.STATE_PLAYING
                else -> PlaybackStateCompat.STATE_PAUSED
            }
            val speed = if (isPlaying) p.playbackParameters.speed else 0f
            val position = p.currentPosition.coerceAtLeast(0L)

            val stateBuilder = PlaybackStateCompat.Builder()
                .setActions(STANDARD_ACTIONS)
                .setState(state, position, speed, SystemClock.elapsedRealtime())

            mediaSession.setPlaybackState(stateBuilder.build())
            val shuffleMode = playbackController.shuffleModeState.value
            val sessionShuffleMode = when (shuffleMode) {
                PlaybackController.ShuffleMode.OFF -> PlaybackStateCompat.SHUFFLE_MODE_NONE
                PlaybackController.ShuffleMode.QUEUE -> PlaybackStateCompat.SHUFFLE_MODE_GROUP
                PlaybackController.ShuffleMode.ALL -> PlaybackStateCompat.SHUFFLE_MODE_ALL
            }
            mediaSession.setShuffleMode(sessionShuffleMode)
            mediaSession.setRepeatMode(if (p.repeatMode == Player.REPEAT_MODE_ONE) PlaybackStateCompat.REPEAT_MODE_ONE else PlaybackStateCompat.REPEAT_MODE_ALL)
            mediaSession.isActive = true
        } catch (e: Throwable) {
            Log.e(TAG, "Error publishing playback state", e)
        }
    }

    private fun updateMetadata() {
        try {
            val p = player ?: return
            val currentItem = p.currentMediaItem ?: run {
                mediaSession.setMetadata(null)
                return
            }

            val songId = currentItem.mediaId.toLongOrNull() ?: 0L
            val filePath = currentItem.mediaMetadata.extras?.getString(PlaybackController.EXTRA_FILE_PATH) ?: ""
            val sourceUri = currentItem.requestMetadata?.mediaUri?.toString() ?: ""
            val title = currentItem.mediaMetadata.title?.toString()
                ?: currentItem.mediaMetadata.displayTitle?.toString()
                ?: "Unknown Track"
            val artist = currentItem.mediaMetadata.artist?.toString() ?: "Unknown Artist"
            val album = currentItem.mediaMetadata.albumTitle?.toString() ?: ""
            val duration = p.duration.coerceAtLeast(0L)

            val metaBuilder = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, album)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ARTIST, artist)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration)

            val artBitmap = SongArtworkCache.getOrDecode(this, songId, filePath, sourceUri)
            if (!artBitmap.isRecycled) {
                metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artBitmap)
                metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ART, artBitmap)
                metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, artBitmap)
            }

            mediaSession.setMetadata(metaBuilder.build())
        } catch (e: Throwable) {
            Log.e(TAG, "Error updating metadata", e)
        }
    }

    fun buildNotification(): Notification {
        val p = player
        val isPlaying = p != null && (p.isPlaying || (p.playWhenReady && p.playbackState != Player.STATE_IDLE && p.playbackState != Player.STATE_ENDED))
        val currentItem = p?.currentMediaItem

        val songId = currentItem?.mediaId?.toLongOrNull() ?: 0L
        val filePath = currentItem?.mediaMetadata?.extras?.getString(PlaybackController.EXTRA_FILE_PATH) ?: ""
        val sourceUri = currentItem?.requestMetadata?.mediaUri?.toString() ?: ""
        val title = currentItem?.mediaMetadata?.title?.toString()
            ?: currentItem?.mediaMetadata?.displayTitle?.toString()
            ?: "Unknown Track"
        val artist = currentItem?.mediaMetadata?.artist?.toString() ?: "Unknown Artist"
        val album = currentItem?.mediaMetadata?.albumTitle?.toString() ?: ""

        val artBitmap = SongArtworkCache.getOrDecode(this, songId, filePath, sourceUri)

        val prevIntent = buildActionIntent(ACTION_PREVIOUS)
        val playPauseIntent = buildActionIntent(ACTION_PLAY_PAUSE)
        val nextIntent = buildActionIntent(ACTION_NEXT)
        val closeIntent = buildActionIntent(ACTION_CLOSE)
        val favIntent = buildActionIntent(ACTION_TOGGLE_FAVORITE)

        val repeatMode = p?.repeatMode ?: Player.REPEAT_MODE_OFF
        val (repeatIcon, repeatTitle) = when (repeatMode) {
            Player.REPEAT_MODE_ALL -> Pair(R.drawable.ic_notif_repeat_all, "Repeat Queue")
            Player.REPEAT_MODE_ONE -> Pair(R.drawable.ic_notif_repeat_one, "Repeat One")
            else -> Pair(R.drawable.ic_notif_repeat_off, "Repeat Off")
        }
        val repeatIntent = buildActionIntent(ACTION_TOGGLE_REPEAT)

        val sessionActivityIntent = Intent(this, MainActivity::class.java).apply {
            data = "tidemusic://player".toUri()
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            sessionActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val shuffleMode = playbackController.shuffleModeState.value
        val (shuffleIcon, shuffleTitle) = when (shuffleMode) {
            PlaybackController.ShuffleMode.OFF -> Pair(R.drawable.ic_notif_shuffle_off, "Shuffle Off")
            PlaybackController.ShuffleMode.QUEUE -> Pair(R.drawable.ic_notif_shuffle_on, "Shuffle Playlist")
            PlaybackController.ShuffleMode.ALL -> Pair(R.drawable.ic_notif_shuffle_all, "Shuffle All")
        }
        val shuffleIntent = buildActionIntent(ACTION_TOGGLE_SHUFFLE)

        val playPauseIcon = if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
        val favIcon = if (isCurrentSongFavorite) R.drawable.ic_notif_favorite_filled else R.drawable.ic_notif_favorite_border

        val mediaStyle = MediaStyle()
            .setMediaSession(mediaSession.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)
            .setShowCancelButton(true)
            .setCancelButtonIntent(closeIntent)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle(title)
            .setContentText(artist)
            .setSubText(album)
            .setLargeIcon(artBitmap)
            .setContentIntent(contentIntent)
            .setDeleteIntent(closeIntent)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setStyle(mediaStyle)
            .addAction(R.drawable.ic_notif_prev, "Previous", prevIntent)                       // Action 0
            .addAction(playPauseIcon, if (isPlaying) "Pause" else "Play", playPauseIntent)     // Action 1
            .addAction(R.drawable.ic_notif_next, "Next", nextIntent)                           // Action 2
            .addAction(repeatIcon, repeatTitle, repeatIntent)                                   // Action 3 (Repeat toggle)
            .addAction(shuffleIcon, shuffleTitle, shuffleIntent)                                // Action 4 (dynamic transforming button)

        return builder.build()
    }

    private fun buildActionIntent(action: String): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            action.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun syncPlaybackAndNotification(
        updateMetadata: Boolean = true,
        updateQueue: Boolean = true,
    ) {
        try {
            publishPlaybackState()
            val p = player
            val curId = p?.currentMediaItem?.mediaId
            val count = p?.mediaItemCount ?: 0
            val firstId = if (count > 0) p?.getMediaItemAt(0)?.mediaId else null
            if (updateMetadata || curId != lastPublishedMediaId) {
                updateMetadata()
                lastPublishedMediaId = curId
            }
            if (updateQueue && (count != lastQueueCount || firstId != lastQueueFirstId)) {
                publishQueue()
                lastQueueCount = count
                lastQueueFirstId = firstId
            }
            val notif = buildNotification()
            val isPlaying = p != null && (p.isPlaying || (p.playWhenReady && p.playbackState != Player.STATE_IDLE && p.playbackState != Player.STATE_ENDED))
            if (isPlaying) {
                pausedShutdownJob?.cancel()
                pausedShutdownJob = null
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                    } else {
                        startForeground(NOTIFICATION_ID, notif)
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed startForeground (FSSR), falling back to notify", e)
                    NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notif)
                }
            } else {
                stopForegroundCompat(false)
                NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notif)
                if (playbackController.taskRemovedByUser) {
                    scheduleDetachedShutdownIfStopped(p)
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error in syncPlaybackAndNotification", e)
        }
    }

    private fun scheduleDetachedShutdownIfStopped(p: Player?) {
        val state = p?.playbackState ?: Player.STATE_IDLE
        val immediatelyStopped = p == null || p.mediaItemCount == 0 || state == Player.STATE_IDLE
        if (immediatelyStopped) {
            pausedShutdownJob?.cancel()
            playbackController.savePlaybackState(synchronous = true)
            stopForegroundCompat(true)
            stopSelf()
            return
        }
        if (pausedShutdownJob?.isActive == true) return
        // Give a brief grace window if paused right after task removal (or 600ms if ended),
        // then automatically shut down the service & notification cleanly if still not playing.
        val waitMs = if (state == Player.STATE_ENDED) 600L else 8_000L
        pausedShutdownJob = serviceScope.launch {
            kotlinx.coroutines.delay(waitMs)
            val cur = player
            val activeNow = cur != null && (cur.isPlaying || (cur.playWhenReady && cur.playbackState != Player.STATE_IDLE && cur.playbackState != Player.STATE_ENDED))
            if (playbackController.taskRemovedByUser && !activeNow) {
                Log.i(TAG, "Playback stopped after app removal from Recents — closing service cleanly")
                playbackController.savePlaybackState(synchronous = true)
                stopForegroundCompat(true)
                stopSelf()
            }
        }
    }

    private fun stopForegroundCompat(removeNotification: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(removeNotification)
        }
    }

    private fun setupNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            try {
                nm?.deleteNotificationChannel("tide_fluid_dynamics_live")
                nm?.deleteNotificationChannel("tide_playback_v1")
                nm?.deleteNotificationChannel("tide_media_playback_v2")
                nm?.deleteNotificationChannel("tide_media_playback_v3")
                nm?.deleteNotificationChannel("tide_media_playback_v4")
                nm?.deleteNotificationChannel("tide_media_playback_v5")
            } catch (_: Exception) {}

            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.media_notification_channel),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Music playback controls and status bar capsule"
                setShowBadge(true)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
            }
            nm?.createNotificationChannel(channel)
        }
    }

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    private fun restoreState() {
        serviceScope.launch(Dispatchers.IO) {
            try {
                val prefs = getSharedPreferences("playback_state", Context.MODE_PRIVATE)
                val savedIds = prefs.getString("queue_ids", "") ?: ""
                val savedSongId = prefs.getLong("current_song_id", -1L)
                val allSongsList = ServiceLocator.repository.observeAllSongs().first()
                if (allSongsList.isEmpty()) {
                    // Library might still be scanning on launch; observe until songs are loaded
                    serviceScope.launch(Dispatchers.IO) {
                        ServiceLocator.repository.observeAllSongs().first { it.isNotEmpty() }
                        if (player?.mediaItemCount == 0) {
                            restoreState()
                        }
                    }
                    return@launch
                }
                val allSongs = allSongsList.associateBy { it.id }

                val queueSongs: List<com.example.tidemusic.domain.Song> = if (savedIds.isNotBlank()) {
                    val ids = savedIds.split(",").mapNotNull { it.toLongOrNull() }
                    ids.mapNotNull { allSongs[it] }
                } else if (savedSongId != -1L && allSongs.containsKey(savedSongId)) {
                    listOfNotNull(allSongs[savedSongId])
                } else {
                    emptyList()
                }

                val savedIndex = prefs.getInt("queue_index", 0)
                val savedPosition = prefs.getLong("queue_position", 0L)
                val savedShuffleInt = prefs.getInt("shuffle_mode_int", if (prefs.getBoolean("shuffle_mode_enabled", false)) 1 else 0)
                val savedShuffleMode = PlaybackController.ShuffleMode.fromValue(savedShuffleInt)
                val savedRepeat = prefs.getInt("repeat_mode", Player.REPEAT_MODE_ALL)

                withContext(Dispatchers.Main) {
                    val p = player ?: return@withContext
                    // Do not overwrite an explicit user/pending queue that started before IO finished.
                    if (p.mediaItemCount > 0 || playbackController.hasPendingQueueAction) {
                        return@withContext
                    }
                    // Keep the exact current song at its saved position while changing the overall queue on launch.
                    val currentSong = (if (savedSongId != -1L) {
                        allSongs[savedSongId] ?: queueSongs.firstOrNull { it.id == savedSongId }
                    } else {
                        queueSongs.getOrNull(savedIndex)
                    }) ?: queueSongs.firstOrNull()

                    val (finalQueue, exactIndex, useSequentialTraversal) = when {
                        savedShuffleMode == PlaybackController.ShuffleMode.ALL && allSongsList.isNotEmpty() -> {
                            Triple(
                                playbackController.buildShuffledQueueAroundSong(allSongsList, currentSong),
                                0,
                                true,
                            )
                        }
                        savedShuffleMode == PlaybackController.ShuffleMode.QUEUE && queueSongs.size > 1 -> {
                            Triple(
                                playbackController.buildShuffledQueueAroundSong(queueSongs, currentSong),
                                0,
                                true,
                            )
                        }
                        else -> {
                            val idx = if (savedSongId != -1L) {
                                val found = queueSongs.indexOfFirst { it.id == savedSongId }
                                if (found >= 0) found else savedIndex.coerceIn(0, (queueSongs.lastIndex).coerceAtLeast(0))
                            } else {
                                savedIndex.coerceIn(0, (queueSongs.lastIndex).coerceAtLeast(0))
                            }
                            Triple(queueSongs, idx, false)
                        }
                    }

                    val mediaItems = finalQueue.map { playbackController.mediaItemFor(it) }
                    if (mediaItems.isNotEmpty()) {
                        p.shuffleModeEnabled = savedShuffleMode != PlaybackController.ShuffleMode.OFF
                        p.repeatMode = savedRepeat
                        p.setMediaItems(mediaItems, exactIndex.coerceIn(0, mediaItems.lastIndex), savedPosition)
                        if (savedShuffleMode != PlaybackController.ShuffleMode.OFF && mediaItems.size > 1) {
                            playbackController.applyHardwareEntropyShuffle(
                                p,
                                fixedFirstIndex = if (useSequentialTraversal) null else exactIndex,
                                sequentialTraversal = useSequentialTraversal,
                            )
                        }
                        playbackController.restoreShuffleState(savedShuffleMode)
                        if (savedShuffleMode != PlaybackController.ShuffleMode.OFF) {
                            playbackController.markRestoredFreshQueueForLaunch()
                        }
                        p.prepare()
                        syncPlaybackAndNotification(updateMetadata = true, updateQueue = true)
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Error restoring state", e)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            MediaButtonReceiver.handleIntent(mediaSession, intent)

            when (intent.action) {
                ACTION_PLAY_PAUSE -> {
                    playbackController.togglePlayPause()
                    syncPlaybackAndNotification()
                    return START_NOT_STICKY
                }
                ACTION_PREVIOUS -> {
                    playbackController.previous()
                    syncPlaybackAndNotification()
                    return START_NOT_STICKY
                }
                ACTION_NEXT -> {
                    playbackController.next()
                    syncPlaybackAndNotification()
                    return START_NOT_STICKY
                }
                ACTION_TOGGLE_FAVORITE -> {
                    playbackController.toggleFavoriteCurrentSong()
                    syncPlaybackAndNotification(updateMetadata = false, updateQueue = false)
                    return START_NOT_STICKY
                }
                ACTION_TOGGLE_SHUFFLE -> {
                    playbackController.toggleShuffle()
                    syncPlaybackAndNotification(updateMetadata = false, updateQueue = false)
                    return START_NOT_STICKY
                }
                ACTION_TOGGLE_REPEAT -> {
                    playbackController.cycleRepeat()
                    syncPlaybackAndNotification(updateMetadata = false, updateQueue = false)
                    return START_NOT_STICKY
                }
                ACTION_CLOSE -> {
                    playbackController.savePlaybackState(synchronous = true)
                    pausedShutdownJob?.cancel()
                    player?.stop()
                    player?.clearMediaItems()
                    stopForegroundCompat(true)
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        super.onStartCommand(intent, flags, startId)
        val p = player
        val isActivelyPlaying = p != null && (p.isPlaying || p.playWhenReady)
        return if (isActivelyPlaying) START_STICKY else START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        playbackController.savePlaybackState(synchronous = true)
        val p = player
        val isPlaying = p != null && (p.isPlaying || (p.playWhenReady && p.playbackState != Player.STATE_IDLE && p.playbackState != Player.STATE_ENDED))
        if (isPlaying) {
            playbackController.taskRemovedByUser = true
            pausedShutdownJob?.cancel()
            Log.i(TAG, "App task removed while playing: maintaining active foreground service")
            val notif = buildNotification()
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                } else {
                    startForeground(NOTIFICATION_ID, notif)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Unable to elevate foreground on task removed", e)
            }
        } else {
            // App removed from Recents while not playing — shut down cleanly so nothing stays in background.
            playbackController.taskRemovedByUser = true
            pausedShutdownJob?.cancel()
            stopForegroundCompat(true)
            stopSelf()
        }
    }

    override fun onDestroy() {
        pausedShutdownJob?.cancel()
        if (player != null && player!!.mediaItemCount > 0) {
            playbackController.savePlaybackState(synchronous = true)
        }
        try {
            unregisterReceiver(volumeReceiver)
        } catch (_: Throwable) {}
        try {
            mediaSession.isActive = false
            mediaSession.release()
        } catch (e: Throwable) {
            Log.e(TAG, "Error releasing mediaSession", e)
        }
        playbackController.detachPlayer()
        try {
            loudnessEnhancer?.release()
            loudnessEnhancer = null
        } catch (_: Throwable) {}
        player?.release()
        player = null
        super.onDestroy()
    }
}
