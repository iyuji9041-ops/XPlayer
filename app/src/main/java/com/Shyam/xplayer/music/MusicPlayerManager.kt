package com.Shyam.xplayer.music

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.Shyam.xplayer.audio.AudioPlaybackService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import kotlin.random.Random

data class MusicTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val path: String,
    val uri: Uri
)

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

object MusicPlayerManager {

    private var mediaPlayer: MediaPlayer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var sleepRunnable: Runnable? = null

    var playlist = ArrayList<MusicTrack>()
    var currentIndex = -1
    var isPlaying = false
        private set

    var playbackSpeed: Float = 1.0f
        private set
    var shuffleEnabled: Boolean = false
        private set
    var repeatMode: RepeatMode = RepeatMode.OFF
        private set
    var boostPercent: Int = 100
        private set
    var sleepMinutes: Int = 0
        private set

    private val _currentTrackFlow = MutableStateFlow<MusicTrack?>(null)
    val currentTrackFlow: StateFlow<MusicTrack?> = _currentTrackFlow.asStateFlow()

    private val _isPlayingFlow = MutableStateFlow(false)
    val isPlayingFlow: StateFlow<Boolean> = _isPlayingFlow.asStateFlow()

    private val _playbackSpeedFlow = MutableStateFlow(1.0f)
    val playbackSpeedFlow: StateFlow<Float> = _playbackSpeedFlow.asStateFlow()

    private val _shuffleFlow = MutableStateFlow(false)
    val shuffleFlow: StateFlow<Boolean> = _shuffleFlow.asStateFlow()

    private val _repeatModeFlow = MutableStateFlow(RepeatMode.OFF)
    val repeatModeFlow: StateFlow<RepeatMode> = _repeatModeFlow.asStateFlow()

    private val _boostPercentFlow = MutableStateFlow(100)
    val boostPercentFlow: StateFlow<Int> = _boostPercentFlow.asStateFlow()

    private val _sleepMinutesFlow = MutableStateFlow(0)
    val sleepMinutesFlow: StateFlow<Int> = _sleepMinutesFlow.asStateFlow()

    private val _favoriteIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    val favoriteIdsFlow: StateFlow<Set<String>> = _favoriteIdsFlow.asStateFlow()

    private val _playlistFlow = MutableStateFlow<List<MusicTrack>>(emptyList())
    val playlistFlow: StateFlow<List<MusicTrack>> = _playlistFlow.asStateFlow()

    private val _currentIndexFlow = MutableStateFlow(-1)
    val currentIndexFlow: StateFlow<Int> = _currentIndexFlow.asStateFlow()

    @Volatile
    private var playGeneration: Long = 0L

    @Volatile
    private var isPrepared: Boolean = false

    var onTrackChanged: ((MusicTrack?) -> Unit)? = null
    var onPlaybackStateChanged: ((Boolean) -> Unit)? = null

    fun setDucking(ducked: Boolean) {
        val vol = if (ducked) 0.25f else 1.0f
        runCatching { mediaPlayer?.setVolume(vol, vol) }
    }

    fun getCurrentTrack(): MusicTrack? {
        return if (currentIndex in playlist.indices) playlist[currentIndex] else null
    }

    fun playTrack(context: Context, tracks: List<MusicTrack>, index: Int) {
        playlist.clear()
        playlist.addAll(tracks)
        _playlistFlow.value = playlist.toList()
        currentIndex = index.coerceIn(0, (playlist.size - 1).coerceAtLeast(0))
        _currentIndexFlow.value = currentIndex
        playCurrent(context)
    }

    private fun playCurrent(context: Context) {
        val track = getCurrentTrack() ?: return
        val appCtx = context.applicationContext
        val generation = ++playGeneration
        isPrepared = false

        var newPlayer: MediaPlayer? = null
        try {
            releaseEnhancer()
            runCatching {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            }
            mediaPlayer = null

            val prefs = appCtx.getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
            if (_favoriteIdsFlow.value.isEmpty()) {
                _favoriteIdsFlow.value = prefs.getStringSet("favorite_music_ids", emptySet())?.toSet() ?: emptySet()
            }
            if (boostPercent == 100 && prefs.getBoolean("audio_boost", false)) {
                boostPercent = 120
                _boostPercentFlow.value = 120
            }

            _currentIndexFlow.value = currentIndex
            _currentTrackFlow.value = track
            onTrackChanged?.invoke(track)

            newPlayer = MediaPlayer().apply {
                setWakeMode(appCtx, PowerManager.PARTIAL_WAKE_LOCK)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                if (track.path.isNotEmpty() && File(track.path).exists()) {
                    setDataSource(track.path)
                } else {
                    setDataSource(appCtx, track.uri)
                }
                setOnPreparedListener { mp ->
                    if (generation != playGeneration) {
                        runCatching { mp.release() }
                        return@setOnPreparedListener
                    }
                    isPrepared = true
                    if (playbackSpeed != 1.0f) {
                        runCatching {
                            mp.playbackParams = mp.playbackParams.setSpeed(playbackSpeed)
                        }
                    }
                    runCatching { mp.start() }
                    applyBoostToSession(mp)
                    this@MusicPlayerManager.isPlaying = true
                    _isPlayingFlow.value = true
                    onPlaybackStateChanged?.invoke(true)
                    AudioPlaybackService.startMusicService(appCtx)
                }
                setOnErrorListener { mp, _, _ ->
                    if (generation == playGeneration) {
                        isPrepared = false
                        releaseEnhancer()
                        runCatching { mp.release() }
                        if (mediaPlayer === mp) mediaPlayer = null
                        this@MusicPlayerManager.isPlaying = false
                        _isPlayingFlow.value = false
                        onPlaybackStateChanged?.invoke(false)
                        AudioPlaybackService.notifyStateChanged(appCtx)
                    }
                    true
                }
                setOnCompletionListener {
                    if (generation != playGeneration || !isPrepared) return@setOnCompletionListener
                    when (repeatMode) {
                        RepeatMode.ONE -> playCurrent(appCtx)
                        RepeatMode.ALL -> playNext(appCtx)
                        RepeatMode.OFF -> {
                            if (shuffleEnabled || currentIndex < playlist.size - 1) {
                                playNext(appCtx)
                            } else {
                                this@MusicPlayerManager.isPlaying = false
                                _isPlayingFlow.value = false
                                onPlaybackStateChanged?.invoke(false)
                                AudioPlaybackService.notifyStateChanged(appCtx)
                            }
                        }
                    }
                }
                prepareAsync()
            }
            mediaPlayer = newPlayer
        } catch (e: Exception) {
            e.printStackTrace()
            releaseEnhancer()
            runCatching { newPlayer?.release() }
            mediaPlayer = null
            isPrepared = false
            isPlaying = false
            _isPlayingFlow.value = false
            onPlaybackStateChanged?.invoke(false)
        }
    }

    fun togglePlayPause(context: Context) {
        val appCtx = context.applicationContext
        val player = mediaPlayer
        if (player != null && isPrepared) {
            if (runCatching { player.isPlaying }.getOrDefault(false)) {
                runCatching { player.pause() }
                isPlaying = false
                _isPlayingFlow.value = false
                onPlaybackStateChanged?.invoke(false)
            } else {
                runCatching { player.start() }
                isPlaying = true
                _isPlayingFlow.value = true
                onPlaybackStateChanged?.invoke(true)
            }
            AudioPlaybackService.notifyStateChanged(appCtx)
        } else if (currentIndex in playlist.indices) {
            playCurrent(appCtx)
        }
    }

    fun playNext(context: Context) {
        if (playlist.isEmpty()) return
        currentIndex = if (shuffleEnabled && playlist.size > 1) {
            var next = Random.nextInt(playlist.size)
            while (next == currentIndex) {
                next = Random.nextInt(playlist.size)
            }
            next
        } else {
            (currentIndex + 1) % playlist.size
        }
        playCurrent(context)
    }

    fun playPrevious(context: Context) {
        if (playlist.isEmpty()) return
        if (getCurrentPosition() > 3000) {
            seekTo(0)
            return
        }
        currentIndex = if (currentIndex - 1 < 0) playlist.size - 1 else currentIndex - 1
        playCurrent(context)
    }

    fun skipBy(context: Context, deltaMs: Int) {
        val dur = getDuration().coerceAtLeast(0)
        val target = (getCurrentPosition() + deltaMs).coerceIn(0, dur)
        seekTo(target)
        AudioPlaybackService.notifyStateChanged(context.applicationContext)
    }

    fun setSpeed(context: Context, speed: Float) {
        playbackSpeed = speed.coerceIn(0.5f, 2.5f)
        _playbackSpeedFlow.value = playbackSpeed
        mediaPlayer?.let { player ->
            runCatching {
                val wasPlaying = player.isPlaying
                player.playbackParams = player.playbackParams.setSpeed(playbackSpeed)
                if (!wasPlaying && player.isPlaying) {
                    player.pause()
                }
            }
        }
        AudioPlaybackService.notifyStateChanged(context.applicationContext)
    }

    fun toggleShuffle() {
        shuffleEnabled = !shuffleEnabled
        _shuffleFlow.value = shuffleEnabled
    }

    fun cycleRepeatMode() {
        repeatMode = when (repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _repeatModeFlow.value = repeatMode
    }

    fun cycleBoostPercent() {
        val levels = listOf(100, 120, 150, 200)
        val nextIdx = (levels.indexOf(boostPercent) + 1) % levels.size
        boostPercent = levels[nextIdx]
        _boostPercentFlow.value = boostPercent
        applyBoostToSession(mediaPlayer)
    }

    fun cycleSleepTimer(context: Context) {
        val options = listOf(0, 15, 30, 60)
        val nextIdx = (options.indexOf(sleepMinutes) + 1) % options.size
        sleepMinutes = options[nextIdx]
        _sleepMinutesFlow.value = sleepMinutes

        sleepRunnable?.let { mainHandler.removeCallbacks(it) }
        sleepRunnable = null

        if (sleepMinutes > 0) {
            val appCtx = context.applicationContext
            val task = Runnable {
                sleepMinutes = 0
                _sleepMinutesFlow.value = 0
                if (isPlaying) {
                    mediaPlayer?.pause()
                    isPlaying = false
                    _isPlayingFlow.value = false
                    onPlaybackStateChanged?.invoke(false)
                    AudioPlaybackService.notifyStateChanged(appCtx)
                }
            }
            sleepRunnable = task
            mainHandler.postDelayed(task, sleepMinutes * 60_000L)
        }
    }

    fun toggleFavorite(context: Context, trackId: Long) {
        val key = trackId.toString()
        val current = _favoriteIdsFlow.value.toMutableSet()
        if (!current.add(key)) {
            current.remove(key)
        }
        _favoriteIdsFlow.value = current
        context.applicationContext.getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
            .edit()
            .putStringSet("favorite_music_ids", current)
            .apply()
    }

    private fun releaseEnhancer() {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
    }

    private fun applyBoostToSession(player: MediaPlayer?) {
        val mp = player ?: return
        runCatching {
            if (loudnessEnhancer == null) {
                loudnessEnhancer = LoudnessEnhancer(mp.audioSessionId)
            }
            val gainMb = when {
                boostPercent <= 100 -> 0
                boostPercent <= 120 -> 450
                boostPercent <= 150 -> 900
                else -> 1450
            }
            loudnessEnhancer?.setTargetGain(gainMb)
            loudnessEnhancer?.enabled = boostPercent > 100
        }
    }

    fun seekTo(positionMs: Int) {
        runCatching { mediaPlayer?.seekTo(positionMs) }
    }

    fun getDuration(): Int {
        return runCatching { mediaPlayer?.duration ?: 0 }.getOrDefault(0)
    }

    fun getCurrentPosition(): Int {
        return runCatching { mediaPlayer?.currentPosition ?: 0 }.getOrDefault(0)
    }

    fun stop(context: Context? = null) {
        playGeneration++
        isPrepared = false
        sleepRunnable?.let { mainHandler.removeCallbacks(it) }
        sleepRunnable = null
        sleepMinutes = 0
        _sleepMinutesFlow.value = 0
        releaseEnhancer()
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        isPlaying = false
        _isPlayingFlow.value = false
        _currentTrackFlow.value = null
        _currentIndexFlow.value = -1
        onPlaybackStateChanged?.invoke(false)
        onTrackChanged?.invoke(null)
        context?.let { AudioPlaybackService.stopService(it.applicationContext) }
    }
}
