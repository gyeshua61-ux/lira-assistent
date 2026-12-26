package com.lira.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

class LiraGroupMusicService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): LiraGroupMusicService = this@LiraGroupMusicService
    }

    private val binder = LocalBinder()

    private var player: ExoPlayer? = null
    private var currentGroupId = ""
    private var currentTrackId = ""
    private var currentTitle = "LIRA Playlist"
    private var currentArtist = "Música del grupo"
    private var preference = PREF_IN_GROUP
    private var playbackAllowed = false
    private var serviceStarted = false

    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        initializePlayer()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        when (intent?.action) {
            ACTION_PLAY -> {
                val groupId = intent.getStringExtra(EXTRA_GROUP_ID).orEmpty()
                val trackId = intent.getStringExtra(EXTRA_TRACK_ID).orEmpty()
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val title = intent.getStringExtra(EXTRA_TITLE)
                    ?: "Canción"
                val artist = intent.getStringExtra(EXTRA_ARTIST)
                    ?: "Artista desconocido"
                val selectedPreference =
                    intent.getStringExtra(EXTRA_PREFERENCE)
                        ?: PREF_IN_GROUP

                val validRequest =
                    groupId.isNotBlank() &&
                    trackId.isNotBlank() &&
                    url.startsWith("https://") &&
                    isValidPreference(selectedPreference) &&
                    selectedPreference != PREF_MUTED

                if (!validRequest) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }

                startPlayback(
                    groupId = groupId,
                    trackId = trackId,
                    url = url,
                    title = title,
                    artist = artist,
                    selectedPreference = selectedPreference
                )
            }

            ACTION_PAUSE -> {
                if (!serviceStarted) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }

                pausePlayback()
            }

            ACTION_RESUME -> {
                if (!serviceStarted || !playbackAllowed) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }

                resumePlayback()
            }

            ACTION_STOP -> {
                stopPlayback()
                return START_NOT_STICKY
            }

            ACTION_UPDATE_PREFERENCE -> {
                if (!serviceStarted) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }

                updatePreference(
                    intent.getStringExtra(EXTRA_PREFERENCE)
                        ?: PREF_IN_GROUP
                )
            }

            ACTION_GROUP_LEFT -> {
                val groupId = intent.getStringExtra(EXTRA_GROUP_ID)
                    .orEmpty()

                handleGroupLeft(groupId)

                if (!serviceStarted) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
            }

            ACTION_SYNC_POSITION -> {
                if (!serviceStarted) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }

                val position = intent.getLongExtra(
                    EXTRA_POSITION_MS,
                    C.TIME_UNSET
                )

                if (position >= 0L) {
                    player?.seekTo(position)
                }
            }

            else -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }

        return if (serviceStarted) {
            START_STICKY
        } else {
            START_NOT_STICKY
        }
    }

    private fun initializePlayer() {
        if (player != null) return

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        player = ExoPlayer.Builder(this)
            .build()
            .apply {
                setAudioAttributes(audioAttributes, true)
                setHandleAudioBecomingNoisy(true)
                repeatMode = Player.REPEAT_MODE_OFF

                addListener(object : Player.Listener {

                    override fun onIsPlayingChanged(
                        isPlaying: Boolean
                    ) {
                        updateNotification()
                    }

                    override fun onPlaybackStateChanged(
                        playbackState: Int
                    ) {
                        updateNotification()

                        if (
                            playbackState == Player.STATE_ENDED &&
                            currentGroupId.isNotBlank()
                        ) {
                            notifyTrackEnded()
                        }
                    }

                    override fun onPlayerError(
                        error: PlaybackException
                    ) {
                        playbackAllowed = false

                        updateNotification(
                            "No se pudo reproducir este audio."
                        )
                    }
                })
            }
    }

    private fun startPlayback(
        groupId: String,
        trackId: String,
        url: String,
        title: String,
        artist: String,
        selectedPreference: String
    ) {
        if (
            !isValidPreference(selectedPreference) ||
            selectedPreference == PREF_MUTED
        ) {
            stopSelf()
            return
        }

        val activePlayer = player

        if (activePlayer == null) {
            stopSelf()
            return
        }

        currentGroupId = groupId
        currentTrackId = trackId
        currentTitle = title
        currentArtist = artist
        preference = selectedPreference
        playbackAllowed = true

        startForegroundIfNeeded()

        activePlayer.setMediaItem(
            MediaItem.Builder()
                .setMediaId(trackId)
                .setUri(url)
                .build()
        )

        activePlayer.prepare()
        activePlayer.playWhenReady = true

        updateNotification()
    }

    private fun pausePlayback() {
        player?.pause()
        updateNotification()
    }

    private fun resumePlayback() {
        if (
            !serviceStarted ||
            !playbackAllowed ||
            preference == PREF_MUTED ||
            currentGroupId.isBlank()
        ) {
            return
        }

        player?.play()
        updateNotification()
    }

    private fun stopPlayback() {
        playbackAllowed = false

        player?.stop()
        player?.clearMediaItems()

        currentTrackId = ""
        currentTitle = "LIRA Playlist"
        currentArtist = "Música del grupo"

        if (serviceStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }

        serviceStarted = false
        stopSelf()
    }

    private fun updatePreference(newPreference: String) {
        if (!isValidPreference(newPreference)) return

        preference = newPreference

        when (preference) {
            PREF_MUTED -> {
                playbackAllowed = false
                pausePlayback()
            }

            PREF_IN_GROUP,
            PREF_GENERAL -> {
                playbackAllowed = true
            }
        }

        updateNotification()
    }

    private fun handleGroupLeft(groupId: String) {
        if (
            groupId.isBlank() ||
            groupId != currentGroupId
        ) {
            return
        }

        if (preference == PREF_IN_GROUP) {
            stopPlayback()
        }
    }

    private fun startForegroundIfNeeded() {
        if (serviceStarted) return

        startForeground(
            NOTIFICATION_ID,
            buildNotification()
        )

        serviceStarted = true
    }

    private fun updateNotification(
        message: String? = null
    ) {
        if (!serviceStarted) return

        notificationManager.notify(
            NOTIFICATION_ID,
            buildNotification(message)
        )
    }

    private fun buildNotification(
        message: String? = null
    ): Notification {
        val isPlaying = player?.isPlaying == true

        val openIntent = packageManager
            .getLaunchIntentForPackage(packageName)
            ?.let {
                PendingIntent.getActivity(
                    this,
                    REQUEST_OPEN,
                    it,
                    PendingIntent.FLAG_UPDATE_CURRENT or
                        PendingIntent.FLAG_IMMUTABLE
                )
            }

        val pauseOrResumeAction = if (isPlaying) {
            ACTION_PAUSE
        } else {
            ACTION_RESUME
        }

        val pauseOrResumeLabel = if (isPlaying) {
            "Pausar"
        } else {
            "Reanudar"
        }

        val pauseOrResumeIcon = if (isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }

        val pauseOrResumePendingIntent = servicePendingIntent(
            pauseOrResumeAction,
            REQUEST_TOGGLE
        )

        val stopPendingIntent = servicePendingIntent(
            ACTION_STOP,
            REQUEST_STOP
        )

        return NotificationCompat.Builder(
            this,
            NOTIFICATION_CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(currentTitle)
            .setContentText(
                message ?: "$currentArtist · Música del grupo"
            )
            .setSubText("LIRA Playlist")
            .setContentIntent(openIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(isPlaying)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                pauseOrResumeIcon,
                pauseOrResumeLabel,
                pauseOrResumePendingIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Detener",
                stopPendingIntent
            )
            .build()
    }
        private fun servicePendingIntent(
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(
            this,
            LiraGroupMusicService::class.java
        ).setAction(action)

        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            "LIRA Playlist",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Reproducción de música compartida de grupos."
            setShowBadge(false)
        }

        notificationManager.createNotificationChannel(channel)
    }

    private fun notifyTrackEnded() {
        sendBroadcast(
            Intent(ACTION_TRACK_ENDED)
                .setPackage(packageName)
                .putExtra(EXTRA_GROUP_ID, currentGroupId)
                .putExtra(EXTRA_TRACK_ID, currentTrackId)
        )
    }

    fun getCurrentPositionMs(): Long {
        return player?.currentPosition?.coerceAtLeast(0L) ?: 0L
    }

    fun getCurrentTrackId(): String = currentTrackId

    fun getCurrentGroupId(): String = currentGroupId

    fun isPlaying(): Boolean = player?.isPlaying == true

    fun seekTo(positionMs: Long) {
        if (positionMs >= 0L) {
            player?.seekTo(positionMs)
        }
    }

    fun setVolume(volume: Float) {
        player?.volume = volume.coerceIn(0f, 1f)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (preference == PREF_IN_GROUP) {
            stopPlayback()
        }

        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        serviceStarted = false
        playbackAllowed = false

        player?.release()
        player = null

        super.onDestroy()
    }

    companion object {

        const val ACTION_PLAY =
            "com.lira.ai.groupmusic.PLAY"

        const val ACTION_PAUSE =
            "com.lira.ai.groupmusic.PAUSE"

        const val ACTION_RESUME =
            "com.lira.ai.groupmusic.RESUME"

        const val ACTION_STOP =
            "com.lira.ai.groupmusic.STOP"

        const val ACTION_UPDATE_PREFERENCE =
            "com.lira.ai.groupmusic.UPDATE_PREFERENCE"

        const val ACTION_GROUP_LEFT =
            "com.lira.ai.groupmusic.GROUP_LEFT"

        const val ACTION_SYNC_POSITION =
            "com.lira.ai.groupmusic.SYNC_POSITION"

        const val ACTION_TRACK_ENDED =
            "com.lira.ai.groupmusic.TRACK_ENDED"

        const val EXTRA_GROUP_ID = "groupId"
        const val EXTRA_TRACK_ID = "trackId"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_PREFERENCE = "preference"
        const val EXTRA_POSITION_MS = "positionMs"

        const val PREF_IN_GROUP = "IN_GROUP"
        const val PREF_GENERAL = "GENERAL"
        const val PREF_MUTED = "MUTED"

        private const val NOTIFICATION_ID = 7301
        private const val NOTIFICATION_CHANNEL_ID =
            "lira_group_music_playback"

        private const val REQUEST_OPEN = 7302
        private const val REQUEST_TOGGLE = 7303
        private const val REQUEST_STOP = 7304

        private fun isValidPreference(value: String): Boolean {
            return value == PREF_IN_GROUP ||
                value == PREF_GENERAL ||
                value == PREF_MUTED
        }

        fun play(
            context: Context,
            groupId: String,
            track: LiraGroupMusicTrack,
            preference: String
        ) {
            if (
                groupId.isBlank() ||
                track.id.isBlank() ||
                !track.url.startsWith("https://") ||
                !isValidPreference(preference) ||
                preference == PREF_MUTED
            ) {
                return
            }

            val intent = Intent(
                context,
                LiraGroupMusicService::class.java
            ).apply {
                action = ACTION_PLAY
                putExtra(EXTRA_GROUP_ID, groupId)
                putExtra(EXTRA_TRACK_ID, track.id)
                putExtra(EXTRA_URL, track.url)
                putExtra(EXTRA_TITLE, track.title)
                putExtra(EXTRA_ARTIST, track.artist)
                putExtra(EXTRA_PREFERENCE, preference)
            }

            startPlaybackService(context, intent)
        }

        fun sendCommand(
            context: Context,
            action: String,
            groupId: String? = null,
            preference: String? = null,
            positionMs: Long? = null
        ) {
            val allowedActions = setOf(
                ACTION_PAUSE,
                ACTION_RESUME,
                ACTION_STOP,
                ACTION_UPDATE_PREFERENCE,
                ACTION_GROUP_LEFT,
                ACTION_SYNC_POSITION
            )

            if (action !in allowedActions) return

            val intent = Intent(
                context,
                LiraGroupMusicService::class.java
            ).apply {
                this.action = action

                groupId?.let {
                    putExtra(EXTRA_GROUP_ID, it)
                }

                preference?.let {
                    putExtra(EXTRA_PREFERENCE, it)
                }

                positionMs?.let {
                    putExtra(EXTRA_POSITION_MS, it)
                }
            }

            context.startService(intent)
        }

        private fun startPlaybackService(
            context: Context,
            intent: Intent
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
