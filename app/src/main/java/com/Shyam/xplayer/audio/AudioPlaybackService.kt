package com.Shyam.xplayer.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.Shyam.xplayer.MainActivity
import com.Shyam.xplayer.PlayerActivity
import com.Shyam.xplayer.R
import com.Shyam.xplayer.music.MusicPlayerManager

interface ExternalPlaybackController {
    fun getTitle(): String
    fun getSubtitle(): String
    fun isPlaying(): Boolean
    fun getDurationMs(): Long
    fun getPositionMs(): Long
    fun getPlaybackSpeed(): Float = 1.0f
    fun setDucking(ducked: Boolean) {}
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun skipBy(deltaMs: Long)
    fun playNext()
    fun playPrevious()
    fun stopBackgroundMode()
}

class AudioPlaybackService : Service() {

    companion object {
        const val CHANNEL_ID = "xplayer_media_playback"
        const val NOTIFICATION_ID = 9021

        const val ACTION_START_MUSIC = "com.Shyam.xplayer.action.START_MUSIC"
        const val ACTION_START_VIDEO_AUDIO = "com.Shyam.xplayer.action.START_VIDEO_AUDIO"
        const val ACTION_UPDATE = "com.Shyam.xplayer.action.UPDATE_MEDIA"
        const val ACTION_PLAY_PAUSE = "com.Shyam.xplayer.action.PLAY_PAUSE"
        const val ACTION_NEXT = "com.Shyam.xplayer.action.NEXT"
        const val ACTION_PREV = "com.Shyam.xplayer.action.PREV"
        const val ACTION_REWIND_15 = "com.Shyam.xplayer.action.REWIND_15"
        const val ACTION_FORWARD_15 = "com.Shyam.xplayer.action.FORWARD_15"
        const val ACTION_STOP = "com.Shyam.xplayer.action.STOP"

        @Volatile
        var externalController: ExternalPlaybackController? = null

        @Volatile
        var isVideoAudioMode: Boolean = false

        fun startMusicService(context: Context) {
            // Pause any active background video-audio so both streams never overlap
            if (isVideoAudioMode) {
                val prevCtrl = externalController
                if (prevCtrl?.isPlaying() == true) {
                    prevCtrl.togglePlayPause()
                }
                externalController = null
            }
            isVideoAudioMode = false
            val intent = Intent(context, AudioPlaybackService::class.java).apply {
                action = ACTION_START_MUSIC
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startVideoAudioService(context: Context, controller: ExternalPlaybackController) {
            if (MusicPlayerManager.isPlaying) {
                MusicPlayerManager.stop(null)
            }
            externalController = controller
            isVideoAudioMode = true
            val intent = Intent(context, AudioPlaybackService::class.java).apply {
                action = ACTION_START_VIDEO_AUDIO
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun notifyStateChanged(context: Context) {
            val intent = Intent(context, AudioPlaybackService::class.java).apply {
                action = ACTION_UPDATE
            }
            runCatching { context.startService(intent) }
        }

        fun stopService(context: Context) {
            externalController = null
            isVideoAudioMode = false
            runCatching { context.stopService(Intent(context, AudioPlaybackService::class.java)) }
        }
    }

    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var audioManager: AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var pausedByTransientFocusLoss = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (isVideoAudioMode) {
                    if (externalController?.isPlaying() == true) {
                        externalController?.togglePlayPause()
                    }
                } else if (MusicPlayerManager.isPlaying) {
                    MusicPlayerManager.togglePlayPause(this@AudioPlaybackService)
                }
                updateNotificationAndSession()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        mediaSession = MediaSessionCompat(this, "XPlayerMediaSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    handlePlayPause(forcePlay = true)
                }

                override fun onPause() {
                    handlePlayPause(forcePause = true)
                }

                override fun onSkipToNext() {
                    handleNext()
                }

                override fun onSkipToPrevious() {
                    handlePrev()
                }

                override fun onFastForward() {
                    handleSkip(15_000L)
                }

                override fun onRewind() {
                    handleSkip(-15_000L)
                }

                override fun onSeekTo(pos: Long) {
                    if (isVideoAudioMode) {
                        externalController?.seekTo(pos)
                    } else {
                        MusicPlayerManager.seekTo(pos.toInt())
                    }
                    updateNotificationAndSession()
                }

                override fun onStop() {
                    handleStop()
                }
            })
            isActive = true
        }

        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(noisyReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(noisyReceiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_MUSIC, ACTION_START_VIDEO_AUDIO -> {
                requestAudioFocus()
                startForegroundWithNotification()
            }
            ACTION_UPDATE -> updateNotificationAndSession()
            ACTION_PLAY_PAUSE -> handlePlayPause()
            ACTION_NEXT -> handleNext()
            ACTION_PREV -> handlePrev()
            ACTION_REWIND_15 -> handleSkip(-15_000L)
            ACTION_FORWARD_15 -> handleSkip(15_000L)
            ACTION_STOP -> handleStop()
            else -> updateNotificationAndSession()
        }
        return START_NOT_STICKY
    }

    private fun handlePlayPause(forcePlay: Boolean = false, forcePause: Boolean = false) {
        if (isVideoAudioMode) {
            val ctrl = externalController ?: return
            val playing = ctrl.isPlaying()
            if (forcePlay && playing) return
            if (forcePause && !playing) return
            if (!playing) requestAudioFocus()
            ctrl.togglePlayPause()
        } else {
            val playing = MusicPlayerManager.isPlaying
            if (forcePlay && playing) return
            if (forcePause && !playing) return
            if (!playing) requestAudioFocus()
            MusicPlayerManager.togglePlayPause(this)
        }
        updateNotificationAndSession()
    }

    private fun handleNext() {
        if (isVideoAudioMode) {
            externalController?.playNext()
        } else {
            MusicPlayerManager.playNext(this)
        }
        updateNotificationAndSession()
    }

    private fun handlePrev() {
        if (isVideoAudioMode) {
            externalController?.playPrevious()
        } else {
            MusicPlayerManager.playPrevious(this)
        }
        updateNotificationAndSession()
    }

    private fun handleSkip(deltaMs: Long) {
        if (isVideoAudioMode) {
            externalController?.skipBy(deltaMs)
        } else {
            val pos = MusicPlayerManager.getCurrentPosition().toLong()
            val dur = MusicPlayerManager.getDuration().toLong()
            val target = (pos + deltaMs).coerceIn(0L, dur.coerceAtLeast(0L))
            MusicPlayerManager.seekTo(target.toInt())
        }
        updateNotificationAndSession()
    }

    private fun handleStop() {
        pausedByTransientFocusLoss = false
        if (isVideoAudioMode) {
            externalController?.stopBackgroundMode()
            externalController = null
            isVideoAudioMode = false
        } else {
            MusicPlayerManager.stop()
        }
        abandonAudioFocus()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundWithNotification() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotificationAndSession() {
        val hasActiveMedia = if (isVideoAudioMode) {
            externalController != null
        } else {
            MusicPlayerManager.getCurrentTrack() != null
        }
        if (!hasActiveMedia) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val title: String
        val subtitle: String
        val isPlaying: Boolean
        val durationMs: Long
        val positionMs: Long

        if (isVideoAudioMode) {
            val ctrl = externalController
            title = ctrl?.getTitle() ?: "Background Audio"
            subtitle = ctrl?.getSubtitle() ?: "Podcast / Audio Mode"
            isPlaying = ctrl?.isPlaying() ?: false
            durationMs = ctrl?.getDurationMs() ?: 0L
            positionMs = ctrl?.getPositionMs() ?: 0L
        } else {
            val track = MusicPlayerManager.getCurrentTrack()
            title = track?.title ?: "X Player Music"
            subtitle = track?.artist ?: "Unknown Artist"
            isPlaying = MusicPlayerManager.isPlaying
            durationMs = MusicPlayerManager.getDuration().toLong()
            positionMs = MusicPlayerManager.getCurrentPosition().toLong()
        }

        val stateCode = if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val speed = if (isVideoAudioMode) (externalController?.getPlaybackSpeed() ?: 1.0f) else MusicPlayerManager.playbackSpeed

        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackStateCompat.ACTION_REWIND or
                        PlaybackStateCompat.ACTION_FAST_FORWARD or
                        PlaybackStateCompat.ACTION_SEEK_TO or
                        PlaybackStateCompat.ACTION_STOP
                )
                .setState(stateCode, positionMs, speed)
                .build()
        )

        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
                .build()
        )

        val contentIntent = if (isVideoAudioMode) {
            Intent(this, PlayerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        } else {
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("open_music_controls", true)
            }
        }

        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevIntent = servicePendingIntent(if (isVideoAudioMode) ACTION_REWIND_15 else ACTION_PREV, 1)
        val playPauseIntent = servicePendingIntent(ACTION_PLAY_PAUSE, 2)
        val nextIntent = servicePendingIntent(if (isVideoAudioMode) ACTION_FORWARD_15 else ACTION_NEXT, 3)
        val stopIntent = servicePendingIntent(ACTION_STOP, 4)

        val playPauseIcon = if (isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val prevIcon = if (isVideoAudioMode) android.R.drawable.ic_media_rew else android.R.drawable.ic_media_previous
        val prevLabel = if (isVideoAudioMode) "-15s" else "Previous"
        val nextIcon = if (isVideoAudioMode) android.R.drawable.ic_media_ff else android.R.drawable.ic_media_next
        val nextLabel = if (isVideoAudioMode) "+15s" else "Next"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (isVideoAudioMode) R.drawable.ic_earbud else R.drawable.ic_music)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setSubText(if (isVideoAudioMode) "Audio / Podcast Mode" else "Music Player")
            .setContentIntent(contentPendingIntent)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(prevIcon, prevLabel, prevIntent)
            .addAction(playPauseIcon, if (isPlaying) "Pause" else "Play", playPauseIntent)
            .addAction(nextIcon, nextLabel, nextIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, AudioPlaybackService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun requestAudioFocus() {
        abandonAudioFocus()
        val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    pausedByTransientFocusLoss = false
                    handlePlayPause(forcePause = true)
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    val wasPlaying = if (isVideoAudioMode) externalController?.isPlaying() == true else MusicPlayerManager.isPlaying
                    pausedByTransientFocusLoss = wasPlaying
                    if (wasPlaying) handlePlayPause(forcePause = true)
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    if (isVideoAudioMode) externalController?.setDucking(true)
                    else MusicPlayerManager.setDucking(true)
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (isVideoAudioMode) externalController?.setDucking(false)
                    else MusicPlayerManager.setDucking(false)
                    if (pausedByTransientFocusLoss) {
                        pausedByTransientFocusLoss = false
                        handlePlayPause(forcePlay = true)
                    }
                }
            }
        }
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(focusChangeListener)
            .build()
            .also { audioManager.requestAudioFocus(it) }
    }

    private fun abandonAudioFocus() {
        audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        audioFocusRequest = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "XPlayer Background Audio & Music",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Media playback controls for music and background video audio"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(noisyReceiver) }
        abandonAudioFocus()
        externalController = null
        mediaSession.isActive = false
        mediaSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
