package com.Shyam.xplayer

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.Shyam.xplayer.audio.AudioPlaybackService
import com.Shyam.xplayer.audio.ExternalPlaybackController
import com.Shyam.xplayer.music.MusicPlayerManager
import com.Shyam.xplayer.util.PlaybackProgressStore
import com.bumptech.glide.Glide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

data class SideBtn(val id: Int, val iconResId: Int)

class PlayerActivity : AppCompatActivity() {

    companion object {
        private var activeInstance: WeakReference<PlayerActivity>? = null
        private val vlcReleaseExecutor = Executors.newSingleThreadExecutor()
    }

    private var libVlc: LibVLC? = null
    private var vlcPlayer: MediaPlayer? = null
    private lateinit var videoLayout: VLCVideoLayout

    private var isLocked = false
    private val isLockedState = mutableStateOf(false)
    private val isZoomingState = mutableStateOf(false)
    private var isAudioOnly = false
    private val isAudioOnlyState = mutableStateOf(false)
    private val currentTitleState = mutableStateOf("")
    private val settingsVersionState = mutableIntStateOf(0)
    private var areViewsAttached = false

    private var appliedSubtitleSizeIndex = -1
    private var appliedFastSeek: Boolean? = null
    private var currentVideoPath: String? = null

    private val sleepHandler = Handler(Looper.getMainLooper())
    private var sleepRunnable: Runnable? = null

    private val uiHideHandler = Handler(Looper.getMainLooper())
    private var uiHideRunnable: Runnable? = null
    private val isComposeUiVisible = mutableStateOf(true)

    private val progressHandler = Handler(Looper.getMainLooper())
    private val progressSaveRunnable = object : Runnable {
        override fun run() {
            saveCurrentProgress()
            progressHandler.postDelayed(this, 3000L)
        }
    }

    private var playlistFiles = listOf<File>()
    private var currentFileIndex = 0

    // Zoom and pan state
    private var currentScale = 1.0f
    private var panX = 0f
    private var panY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private lateinit var scaleGestureDetector: ScaleGestureDetector
    private val zoomResetHandler = Handler(Looper.getMainLooper())

    // Aspect ratio cycling
    private var currentAspectIndex = 0
    private val aspectModes = arrayOf("Fit", "Fill Screen", "Crop / Zoom", "16:9", "4:3")

    private val externalAudioController = object : ExternalPlaybackController {
        override fun getTitle(): String = currentTitleState.value.ifBlank { "Background Audio" }
        override fun getSubtitle(): String = "XPlayer Podcast / Audio Mode"
        override fun isPlaying(): Boolean = vlcPlayer?.isPlaying == true
        override fun getDurationMs(): Long = vlcPlayer?.length ?: 0L
        override fun getPositionMs(): Long = vlcPlayer?.time ?: 0L
        override fun togglePlayPause() {
            runOnUiThread {
                if (vlcPlayer?.isPlaying == true) vlcPlayer?.pause() else vlcPlayer?.play()
                AudioPlaybackService.notifyStateChanged(this@PlayerActivity)
            }
        }
        override fun seekTo(positionMs: Long) {
            runOnUiThread {
                vlcPlayer?.time = positionMs
                AudioPlaybackService.notifyStateChanged(this@PlayerActivity)
            }
        }
        override fun skipBy(deltaMs: Long) {
            runOnUiThread {
                val player = vlcPlayer ?: return@runOnUiThread
                val len = player.length.coerceAtLeast(0L)
                val target = (player.time + deltaMs).coerceIn(0L, if (len > 0L) len else Long.MAX_VALUE)
                player.time = target
                AudioPlaybackService.notifyStateChanged(this@PlayerActivity)
            }
        }
        override fun playNext() {
            runOnUiThread { playNextInPlaylist() }
        }
        override fun playPrevious() {
            runOnUiThread { playPrevInPlaylist() }
        }
        override fun stopBackgroundMode() {
            runOnUiThread {
                disableBackgroundAudioMode(silent = true)
                vlcPlayer?.pause()
                saveCurrentProgress()
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Ensure no ghost previous PlayerActivity remains playing
        activeInstance?.get()?.let { old ->
            if (old !== this && !old.isFinishing && !old.isDestroyed) {
                old.stopAndFinishSilently()
            }
        }
        activeInstance = WeakReference(this)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)

        videoLayout = findViewById(R.id.video_layout)

        val topBar = findViewById<View>(R.id.top_bar)
        topBar?.let { bar ->
            ViewCompat.setOnApplyWindowInsetsListener(bar) { v, insets ->
                val cutoutOrStatus = insets.getInsets(
                    WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
                )
                val density = resources.displayMetrics.density
                val padH = (24 * density).toInt()
                val padTop = cutoutOrStatus.top + (8 * density).toInt()
                val padBottom = (8 * density).toInt()
                v.setPadding(cutoutOrStatus.left + padH, padTop, cutoutOrStatus.right + padH, padBottom)
                insets
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isAudioOnly && vlcPlayer?.isPlaying == true) {
                    Toast.makeText(this@PlayerActivity, "Playing audio in background", Toast.LENGTH_SHORT).show()
                    moveTaskToBack(true)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        setupPinchToZoom()
        setupPlayer()
        setupRealButtonLogic()

        val sharedPrefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
        val bgAudioSetting = sharedPrefs.getBoolean("bg_audio", false)
        if (intent.getBooleanExtra("audio_only_start", false) || bgAudioSetting) {
            enableBackgroundAudioMode()
        }

        progressHandler.postDelayed(progressSaveRunnable, 3000L)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun setupPinchToZoom() {
        val osdFeedback = findViewById<TextView>(R.id.osd_feedback_text)

        scaleGestureDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                currentScale *= detector.scaleFactor
                currentScale = currentScale.coerceIn(0.5f, 4.0f)

                videoLayout.scaleX = currentScale
                videoLayout.scaleY = currentScale

                osdFeedback?.visibility = View.VISIBLE
                osdFeedback?.text = "Zoom: ${(currentScale * 100).toInt()}%"
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                zoomResetHandler.postDelayed({
                    osdFeedback?.visibility = View.GONE
                }, 1000)
            }
        })
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!isAudioOnly && ev.pointerCount >= 2) {
            isZoomingState.value = true
            scaleGestureDetector.onTouchEvent(ev)

            if (ev.actionMasked == MotionEvent.ACTION_MOVE && currentScale > 1.0f) {
                val dx = ev.x - lastTouchX
                val dy = ev.y - lastTouchY
                panX += dx * 0.5f
                panY += dy * 0.5f
                videoLayout.translationX = panX
                videoLayout.translationY = panY
            }
            lastTouchX = ev.x
            lastTouchY = ev.y
            return true
        } else {
            if (isZoomingState.value) {
                if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                    isZoomingState.value = false
                } else {
                    zoomResetHandler.postDelayed({ isZoomingState.value = false }, 150)
                }
            }
            lastTouchX = ev.x
            lastTouchY = ev.y
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun applyFlatGlassStyle(dialog: AlertDialog) {
        dialog.window?.let { window ->
            val params = window.attributes
            params.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            params.x = 40
            params.width = (Resources.getSystem().displayMetrics.widthPixels * 0.45).toInt()
            window.attributes = params

            val glassDrawable = GradientDrawable().apply {
                setColor(Color.parseColor("#99000000"))
                cornerRadius = 48f
                setStroke(3, Color.parseColor("#33FFFFFF"))
            }
            window.setBackgroundDrawable(glassDrawable)
        }
    }

    private fun startSleepTimer(mins: Long) {
        sleepRunnable?.let { sleepHandler.removeCallbacks(it) }
        if (mins > 0) {
            sleepRunnable = Runnable {
                vlcPlayer?.pause()
                saveCurrentProgress()
                AudioPlaybackService.stopService(this)
                finishAndRemoveTask()
            }
            sleepHandler.postDelayed(sleepRunnable!!, mins * 60 * 1000L)
            Toast.makeText(this, "Sleep timer set: $mins min", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showCustomTimerDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Minutes (e.g. 45)"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#80FFFFFF"))
            setPadding(50, 50, 50, 50)
            background = null
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Custom Sleep Timer")
            .setView(input)
            .setPositiveButton("Start") { _, _ ->
                val mins = input.text.toString().toLongOrNull() ?: 0L
                if (mins > 0) startSleepTimer(mins)
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
        applyFlatGlassStyle(dialog)
    }

    private fun showPlaylistDialog() {
        if (playlistFiles.isEmpty()) return

        val recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@PlayerActivity)
            setPadding(24, 24, 24, 24)
            clipToPadding = false
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Folder Videos")
            .setView(recyclerView)
            .create()

        recyclerView.adapter = PlaylistAdapter(playlistFiles, currentFileIndex) { index ->
            currentFileIndex = index
            playVideo(playlistFiles[index].absolutePath)
            dialog.dismiss()
        }

        dialog.show()

        dialog.window?.let { window ->
            val params = window.attributes
            params.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            params.x = 40
            params.width = (Resources.getSystem().displayMetrics.widthPixels * 0.55).toInt()
            params.height = (Resources.getSystem().displayMetrics.heightPixels * 0.80).toInt()
            window.attributes = params

            val glassDrawable = GradientDrawable().apply {
                setColor(Color.parseColor("#E6000000"))
                cornerRadius = 48f
                setStroke(3, Color.parseColor("#33FFFFFF"))
            }
            window.setBackgroundDrawable(glassDrawable)
        }
    }

    private fun getProperFileName(path: String?): String {
        if (path.isNullOrEmpty()) return "Unknown Video"
        return try {
            File(Uri.parse(path).path ?: path).name
        } catch (_: Exception) {
            "Unknown Video"
        }
    }

    private fun playNextInPlaylist() {
        if (playlistFiles.isNotEmpty() && currentFileIndex < playlistFiles.size - 1) {
            currentFileIndex++
            playVideo(playlistFiles[currentFileIndex].absolutePath)
        }
    }

    private fun playPrevInPlaylist() {
        if (playlistFiles.isNotEmpty() && currentFileIndex > 0) {
            currentFileIndex--
            playVideo(playlistFiles[currentFileIndex].absolutePath)
        }
    }

    private fun setupRealButtonLogic() {
        val customControlsRoot = findViewById<View>(R.id.custom_controls_root)
        val topBar = customControlsRoot?.findViewById<View>(R.id.top_bar) ?: findViewById(R.id.top_bar)
        val rvBottomButtons = customControlsRoot?.findViewById<RecyclerView>(R.id.rv_bottom_buttons) ?: findViewById(R.id.rv_bottom_buttons)
        val layoutSideLeftButtons = customControlsRoot?.findViewById<View>(R.id.layoutSideLeftButtons) ?: findViewById(R.id.layoutSideLeftButtons)
        val btnLock = customControlsRoot?.findViewById<ImageButton>(R.id.btnLockCustom) ?: findViewById(R.id.btnLockCustom)
        val btnLockTopLeft = customControlsRoot?.findViewById<ImageButton>(R.id.btnLockTopLeft) ?: findViewById(R.id.btnLockTopLeft)
        val btnHeadphone = customControlsRoot?.findViewById<ImageButton>(R.id.btnHeadphone) ?: findViewById(R.id.btnHeadphone)
        val btnBack = customControlsRoot?.findViewById<ImageButton>(R.id.btnBack) ?: findViewById(R.id.btnBack)
        val tvVideoTitle = customControlsRoot?.findViewById<TextView>(R.id.tvVideoTitle) ?: findViewById(R.id.tvVideoTitle)

        val sharedPrefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
        fun currentTimeoutMs(): Long = when (sharedPrefs.getInt("ui_timeout_mode", 1)) {
            0 -> 3000L
            1 -> 5000L
            else -> 0L
        }

        fun showCustomUi() {
            if (isLocked || isAudioOnly) return
            isComposeUiVisible.value = true
            topBar?.visibility = View.VISIBLE
            layoutSideLeftButtons?.visibility = View.VISIBLE
            rvBottomButtons?.visibility = View.VISIBLE
            btnLockTopLeft?.visibility = View.GONE

            uiHideRunnable?.let { uiHideHandler.removeCallbacks(it) }
            val timeout = currentTimeoutMs()
            if (timeout > 0L) {
                uiHideRunnable?.let { uiHideHandler.postDelayed(it, timeout) }
            }
        }

        fun hideCustomUi() {
            if (isLocked || isAudioOnly) return
            uiHideRunnable?.let { uiHideHandler.removeCallbacks(it) }
            isComposeUiVisible.value = false
            topBar?.visibility = View.GONE
            layoutSideLeftButtons?.visibility = View.GONE
            rvBottomButtons?.visibility = View.GONE
            btnLockTopLeft?.visibility = View.GONE
        }

        uiHideRunnable = Runnable {
            if (!isLocked && !isAudioOnly) hideCustomUi()
        }

        var initialTitle = intent.getStringExtra("video_title")
        if (initialTitle.isNullOrEmpty()) {
            initialTitle = getProperFileName(intent.getStringExtra("video_uri"))
        }
        currentTitleState.value = initialTitle
        tvVideoTitle?.text = initialTitle

        val composeTimelineGestures = customControlsRoot?.findViewById<ComposeView>(R.id.compose_timeline_gestures)
            ?: findViewById(R.id.compose_timeline_gestures)
        composeTimelineGestures?.setContent {
            XPlayerComposeControls(
                player = vlcPlayer,
                videoTitle = currentTitleState.value,
                showUi = isComposeUiVisible.value,
                isLocked = isLockedState.value,
                isZooming = isZoomingState.value,
                isAudioOnly = isAudioOnlyState.value,
                settingsVersion = settingsVersionState.intValue,
                onSwipe = { hideCustomUi() },
                onTapScreen = {
                    if (isComposeUiVisible.value) hideCustomUi() else showCustomUi()
                },
                onInteract = {
                    uiHideRunnable?.let { uiHideHandler.removeCallbacks(it) }
                    val timeout = currentTimeoutMs()
                    if (timeout > 0L) {
                        uiHideRunnable?.let { uiHideHandler.postDelayed(it, timeout) }
                    }
                },
                onNextClick = { playNextInPlaylist() },
                onPrevClick = { playPrevInPlaylist() },
                onSwitchToVideo = {
                    disableBackgroundAudioMode()
                    showCustomUi()
                },
                onMinimizeToBackground = {
                    Toast.makeText(this, "Playing audio in background", Toast.LENGTH_SHORT).show()
                    moveTaskToBack(true)
                },
                onStopAudioAndExit = {
                    disableBackgroundAudioMode(silent = true)
                    vlcPlayer?.pause()
                    saveCurrentProgress()
                    finish()
                },
                onPlaybackToggled = {
                    if (isAudioOnly) AudioPlaybackService.notifyStateChanged(this)
                }
            )
        }

        btnBack?.setOnClickListener { finish() }

        btnHeadphone?.setOnClickListener {
            uiHideRunnable?.let { uiHideHandler.removeCallbacks(it) }
            if (!isAudioOnly) {
                enableBackgroundAudioMode()
            } else {
                disableBackgroundAudioMode()
                showCustomUi()
            }
        }

        btnLock?.setOnClickListener { lockScreen() }
        btnLockTopLeft?.setOnClickListener { unlockScreen() }

        val btnQuickSettingsCorner = customControlsRoot?.findViewById<ImageButton>(R.id.btnQuickSettingsCorner)
            ?: findViewById(R.id.btnQuickSettingsCorner)
        btnQuickSettingsCorner?.setOnClickListener {
            uiHideRunnable?.let { uiHideHandler.removeCallbacks(it) }
            val quickPanelEnabled = sharedPrefs.getBoolean("quick_panel_enabled", true)
            if (quickPanelEnabled) {
                showQuickSettingsPanel()
            } else {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        }

        val myButtons = listOf(
            SideBtn(10, R.drawable.ic_settings_gear),
            SideBtn(1, R.drawable.ic_rotate),
            SideBtn(2, R.drawable.ic_playlist),
            SideBtn(3, R.drawable.ic_speed),
            SideBtn(4, R.drawable.ic_music),
            SideBtn(5, R.drawable.ic_subtitle),
            SideBtn(6, R.drawable.ic_eq),
            SideBtn(7, R.drawable.ic_timer),
            SideBtn(8, R.drawable.ic_pip),
            SideBtn(9, R.drawable.ic_aspect_ratio)
        )

        val adapterClickLogic: (Int) -> Unit = { buttonId ->
            uiHideRunnable?.let { uiHideHandler.removeCallbacks(it) }
            val timeout = currentTimeoutMs()
            if (timeout > 0L) uiHideRunnable?.let { uiHideHandler.postDelayed(it, timeout) }
            when (buttonId) {
                1 -> {
                    requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    } else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                }
                2 -> showPlaylistDialog()
                3 -> {
                    val speeds = arrayOf("0.5x", "0.75x", "1.0x", "1.25x", "1.5x", "2.0x")
                    val speedValues = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                    val dialog = AlertDialog.Builder(this)
                        .setTitle("Speed")
                        .setItems(speeds) { _, which -> vlcPlayer?.rate = speedValues[which] }
                        .create()
                    dialog.show()
                    applyFlatGlassStyle(dialog)
                }
                4 -> {
                    vlcPlayer?.let { player ->
                        val tracks = player.audioTracks
                        if (tracks != null && tracks.isNotEmpty()) {
                            val currentId = player.audioTrack
                            val checkedIdx = tracks.indexOfFirst { it.id == currentId }
                            val trackNames = tracks.map { it.name }.toTypedArray()
                            val dialog = AlertDialog.Builder(this)
                                .setTitle("Select Audio Track")
                                .setSingleChoiceItems(trackNames, checkedIdx) { dlg, which ->
                                    player.setAudioTrack(tracks[which].id)
                                    Toast.makeText(this, "Audio: ${tracks[which].name}", Toast.LENGTH_SHORT).show()
                                    dlg.dismiss()
                                }
                                .create()
                            dialog.show()
                            applyFlatGlassStyle(dialog)
                        } else {
                            Toast.makeText(this, "No audio tracks found", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                5 -> {
                    vlcPlayer?.let { player ->
                        val tracks = player.spuTracks
                        if (tracks != null && tracks.isNotEmpty()) {
                            val currentId = player.spuTrack
                            val checkedIdx = tracks.indexOfFirst { it.id == currentId }
                            val trackNames = tracks.map { it.name }.toTypedArray()
                            val dialog = AlertDialog.Builder(this)
                                .setTitle("Select Subtitle")
                                .setSingleChoiceItems(trackNames, checkedIdx) { dlg, which ->
                                    player.setSpuTrack(tracks[which].id)
                                    Toast.makeText(this, "Subtitle: ${tracks[which].name}", Toast.LENGTH_SHORT).show()
                                    dlg.dismiss()
                                }
                                .create()
                            dialog.show()
                            applyFlatGlassStyle(dialog)
                        } else {
                            Toast.makeText(this, "No subtitles found", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                6 -> {
                    val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
                    intent.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0)
                    intent.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                    intent.putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MOVIE)
                    try {
                        startActivityForResult(intent, 0)
                    } catch (_: Exception) {
                        Toast.makeText(this, "Equalizer not supported.", Toast.LENGTH_SHORT).show()
                    }
                }
                7 -> {
                    val timerOptions = arrayOf("15 Mins", "30 Mins", "60 Mins", "Custom", "Turn Off")
                    val dialog = AlertDialog.Builder(this)
                        .setTitle("Sleep Timer")
                        .setItems(timerOptions) { _, which ->
                            when (which) {
                                0 -> startSleepTimer(15)
                                1 -> startSleepTimer(30)
                                2 -> startSleepTimer(60)
                                3 -> showCustomTimerDialog()
                                4 -> {
                                    sleepRunnable?.let { sleepHandler.removeCallbacks(it) }
                                    sleepRunnable = null
                                    Toast.makeText(this, "Timer Off", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }.create()
                    dialog.show()
                    applyFlatGlassStyle(dialog)
                }
                8 -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().build()) }
                    }
                }
                9 -> cycleAspectRatio()
                10 -> {
                    val quickPanelEnabled = sharedPrefs.getBoolean("quick_panel_enabled", true)
                    if (quickPanelEnabled) {
                        showQuickSettingsPanel()
                    } else {
                        startActivity(Intent(this@PlayerActivity, SettingsActivity::class.java))
                    }
                }
            }
        }

        rvBottomButtons?.visibility = View.VISIBLE
        rvBottomButtons?.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rvBottomButtons?.adapter = ControlsAdapter(myButtons, false, adapterClickLogic)

        showCustomUi()
    }

    private fun showQuickSettingsPanel() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_quick_settings_panel, null)
        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .create()

        val sharedPrefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)

        val switchBoost = view.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switchQuickBoost)
        switchBoost?.isChecked = sharedPrefs.getBoolean("audio_boost", false)
        switchBoost?.setOnCheckedChangeListener { _, isChecked ->
            sharedPrefs.edit().putBoolean("audio_boost", isChecked).apply()
            vlcPlayer?.volume = if (isChecked) 200 else 100
            Toast.makeText(this, if (isChecked) "Audio Boost 200% Enabled" else "Normal Audio", Toast.LENGTH_SHORT).show()
        }

        val tvAudioValue = view.findViewById<TextView>(R.id.tvQuickAudioTrackValue)
        val tvAudioLabel = view.findViewById<TextView>(R.id.tvAudioTrackLabel)
        val currentTracks = vlcPlayer?.audioTracks
        val trackCount = currentTracks?.size ?: 0
        tvAudioLabel?.text = "Audio track ($trackCount)"
        val currentTrackId = vlcPlayer?.audioTrack ?: -1
        val selectedTrack = currentTracks?.firstOrNull { it.id == currentTrackId }
        tvAudioValue?.text = selectedTrack?.name ?: "Default"

        view.findViewById<View>(R.id.rowAudioTrack)?.setOnClickListener {
            val latestTracks = vlcPlayer?.audioTracks ?: currentTracks
            if (latestTracks != null && latestTracks.isNotEmpty()) {
                val activeId = vlcPlayer?.audioTrack ?: -1
                val checkedIdx = latestTracks.indexOfFirst { it.id == activeId }
                val trackNames = latestTracks.map { it.name }.toTypedArray()
                val dialog = AlertDialog.Builder(this)
                    .setTitle("Select Audio Track")
                    .setSingleChoiceItems(trackNames, checkedIdx) { dlg, which ->
                        vlcPlayer?.setAudioTrack(latestTracks[which].id)
                        tvAudioValue?.text = latestTracks[which].name
                        dlg.dismiss()
                    }
                    .create()
                dialog.show()
                applyFlatGlassStyle(dialog)
            } else {
                Toast.makeText(this, "No alternate audio tracks", Toast.LENGTH_SHORT).show()
            }
        }

        val tvSubValue = view.findViewById<TextView>(R.id.tvQuickSubtitlesValue)
        val tvSubLabel = view.findViewById<TextView>(R.id.tvSubtitlesLabel)
        val currentSubs = vlcPlayer?.spuTracks
        val subCount = currentSubs?.size ?: 0
        tvSubLabel?.text = "Subtitles / CC ($subCount)"
        val currentSubId = vlcPlayer?.spuTrack ?: -1
        val selectedSub = currentSubs?.firstOrNull { it.id == currentSubId }
        tvSubValue?.text = selectedSub?.name ?: "Off"

        view.findViewById<View>(R.id.rowSubtitles)?.setOnClickListener {
            val latestSubs = vlcPlayer?.spuTracks ?: currentSubs
            if (latestSubs != null && latestSubs.isNotEmpty()) {
                val activeId = vlcPlayer?.spuTrack ?: -1
                val checkedIdx = latestSubs.indexOfFirst { it.id == activeId }
                val names = latestSubs.map { it.name }.toTypedArray()
                val dialog = AlertDialog.Builder(this)
                    .setTitle("Select Subtitle")
                    .setSingleChoiceItems(names, checkedIdx) { dlg, which ->
                        vlcPlayer?.setSpuTrack(latestSubs[which].id)
                        tvSubValue?.text = latestSubs[which].name
                        dlg.dismiss()
                    }
                    .create()
                dialog.show()
                applyFlatGlassStyle(dialog)
            } else {
                Toast.makeText(this, "No subtitles found", Toast.LENGTH_SHORT).show()
            }
        }

        val tvTimerValue = view.findViewById<TextView>(R.id.tvQuickTimerValue)
        tvTimerValue?.text = if (sleepRunnable != null) "Active" else "Off"

        view.findViewById<View>(R.id.rowSleepTimer)?.setOnClickListener {
            val timerOptions = arrayOf("15 Mins", "30 Mins", "60 Mins", "Custom", "Turn Off")
            AlertDialog.Builder(this)
                .setTitle("Sleep Timer")
                .setItems(timerOptions) { _, which ->
                    when (which) {
                        0 -> { startSleepTimer(15); tvTimerValue?.text = "15m" }
                        1 -> { startSleepTimer(30); tvTimerValue?.text = "30m" }
                        2 -> { startSleepTimer(60); tvTimerValue?.text = "60m" }
                        3 -> showCustomTimerDialog()
                        4 -> {
                            sleepRunnable?.let { sleepHandler.removeCallbacks(it) }
                            sleepRunnable = null
                            tvTimerValue?.text = "Off"
                            Toast.makeText(this, "Timer Off", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .show()
        }

        val tvSpeedValue = view.findViewById<TextView>(R.id.tvQuickSpeedValue)
        val currentRate = vlcPlayer?.rate ?: 1.0f
        tvSpeedValue?.text = if (currentRate == 1.0f) "Normal (1.0x)" else "${currentRate}x"

        view.findViewById<View>(R.id.rowPlaybackSpeed)?.setOnClickListener {
            val speeds = arrayOf("0.5x", "0.75x", "Normal (1.0x)", "1.25x", "1.5x", "2.0x")
            val speedValues = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
            AlertDialog.Builder(this)
                .setTitle("Playback Speed")
                .setItems(speeds) { _, which ->
                    vlcPlayer?.rate = speedValues[which]
                    tvSpeedValue?.text = speeds[which]
                }
                .show()
        }

        val tvAspectValue = view.findViewById<TextView>(R.id.tvQuickAspectValue)
        tvAspectValue?.text = aspectModes[currentAspectIndex]

        view.findViewById<View>(R.id.rowAspectRatio)?.setOnClickListener {
            cycleAspectRatio()
            tvAspectValue?.text = aspectModes[currentAspectIndex]
        }

        val switchBg = view.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switchQuickBgAudio)
        switchBg?.isChecked = isAudioOnly
        switchBg?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                dialog.dismiss()
                enableBackgroundAudioMode()
            } else {
                disableBackgroundAudioMode()
            }
        }

        dialog.show()

        dialog.window?.let { w ->
            val lp = w.attributes
            val displayMetrics = resources.displayMetrics
            val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            if (isLandscape) {
                lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                lp.x = 48
                lp.width = (displayMetrics.widthPixels * 0.44).toInt().coerceAtLeast(320)
            } else {
                lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                lp.y = 36
                lp.width = (displayMetrics.widthPixels * 0.92).toInt()
            }
            w.attributes = lp
            val glassDrawable = GradientDrawable().apply {
                setColor(Color.parseColor("#E6181818"))
                cornerRadius = 36f
                setStroke(2, Color.parseColor("#26FFFFFF"))
            }
            w.setBackgroundDrawable(glassDrawable)
        }
    }

    private fun cycleAspectRatio() {
        currentAspectIndex = (currentAspectIndex + 1) % aspectModes.size
        val mode = aspectModes[currentAspectIndex]

        when (currentAspectIndex) {
            0 -> {
                vlcPlayer?.aspectRatio = null
                vlcPlayer?.scale = 0f
            }
            1 -> {
                val display = resources.displayMetrics
                vlcPlayer?.aspectRatio = "${display.widthPixels}:${display.heightPixels}"
                vlcPlayer?.scale = 0f
            }
            2 -> {
                vlcPlayer?.aspectRatio = null
                vlcPlayer?.scale = 1.35f
            }
            3 -> {
                vlcPlayer?.aspectRatio = "16:9"
                vlcPlayer?.scale = 0f
            }
            4 -> {
                vlcPlayer?.aspectRatio = "4:3"
                vlcPlayer?.scale = 0f
            }
        }

        val osdFeedback = findViewById<TextView>(R.id.osd_feedback_text)
        osdFeedback?.visibility = View.VISIBLE
        osdFeedback?.text = "Aspect: $mode"
        zoomResetHandler.postDelayed({ osdFeedback?.visibility = View.GONE }, 1200)
    }

    private fun lockScreen() {
        isLocked = true
        isLockedState.value = true
        uiHideRunnable?.let { uiHideHandler.removeCallbacks(it) }
        isComposeUiVisible.value = false

        findViewById<View>(R.id.top_bar)?.visibility = View.GONE
        findViewById<View>(R.id.layoutSideLeftButtons)?.visibility = View.GONE
        findViewById<View>(R.id.rv_bottom_buttons)?.visibility = View.GONE

        findViewById<ImageButton>(R.id.btnLockTopLeft)?.visibility = View.VISIBLE
        Toast.makeText(this, "Screen Locked. Tap top-left to unlock.", Toast.LENGTH_SHORT).show()
    }

    private fun unlockScreen() {
        isLocked = false
        isLockedState.value = false
        findViewById<ImageButton>(R.id.btnLockTopLeft)?.visibility = View.GONE
        setupRealButtonLogic()
        Toast.makeText(this, "Screen Unlocked", Toast.LENGTH_SHORT).show()
    }

    private fun enableBackgroundAudioMode() {
        isAudioOnly = true
        isAudioOnlyState.value = true
        isComposeUiVisible.value = false

        findViewById<View>(R.id.top_bar)?.visibility = View.GONE
        findViewById<View>(R.id.layoutSideLeftButtons)?.visibility = View.GONE
        findViewById<View>(R.id.rv_bottom_buttons)?.visibility = View.GONE
        findViewById<ImageButton>(R.id.btnLockTopLeft)?.visibility = View.GONE

        val btnHeadphone = findViewById<ImageButton>(R.id.btnHeadphone)
        btnHeadphone?.setColorFilter(Color.parseColor("#818CF8"))

        safeDetachViews()
        AudioPlaybackService.startVideoAudioService(this, externalAudioController)
        Toast.makeText(this, "Audio / Podcast mode active in background", Toast.LENGTH_SHORT).show()
    }

    private fun disableBackgroundAudioMode(silent: Boolean = false) {
        isAudioOnly = false
        isAudioOnlyState.value = false
        val btnHeadphone = findViewById<ImageButton>(R.id.btnHeadphone)
        btnHeadphone?.setColorFilter(Color.WHITE)

        safeAttachViews()
        if (AudioPlaybackService.isVideoAudioMode) {
            AudioPlaybackService.stopService(this)
        }
        if (!silent) {
            Toast.makeText(this, "Video mode restored", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveCurrentProgress() {
        vlcPlayer?.let { player ->
            val time = player.time
            val length = player.length
            val path = currentVideoPath ?: playlistFiles.getOrNull(currentFileIndex)?.absolutePath
                ?: intent.getStringExtra("video_uri")
            if (time > 0L && !path.isNullOrBlank() && !path.startsWith("http")) {
                PlaybackProgressStore.saveProgress(this, path, time, length)
            }
        }
    }

    private fun clearCurrentProgress() {
        val path = currentVideoPath ?: playlistFiles.getOrNull(currentFileIndex)?.absolutePath
            ?: intent.getStringExtra("video_uri")
        if (!path.isNullOrBlank() && !path.startsWith("http")) {
            PlaybackProgressStore.clearProgress(this, path)
        }
    }

    private fun loadFolderFilesAsync(currentPath: String) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                var file = File(currentPath)
                if (!file.exists()) {
                    val uri = Uri.parse(currentPath)
                    if (uri.path != null) file = File(uri.path!!)
                }

                val parent = file.parentFile
                if (parent != null && parent.isDirectory) {
                    val videos = parent.listFiles { f ->
                        f.isFile && f.name.matches(Regex(".*\\.(mp4|mkv|avi|webm|mov)$", RegexOption.IGNORE_CASE))
                    }?.sortedBy { it.name } ?: emptyList()

                    val idx = videos.indexOfFirst { it.absolutePath == file.absolutePath }.coerceAtLeast(0)
                    withContext(Dispatchers.Main) {
                        playlistFiles = videos
                        currentFileIndex = idx
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun applyLiveAudioSettings(forceReset: Boolean = false) {
        val player = vlcPlayer ?: return
        val sharedPrefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
        val audioBoost = sharedPrefs.getBoolean("audio_boost", false)
        if (audioBoost) {
            if (player.volume != 200) player.volume = 200
        } else if (forceReset && player.volume != 100) {
            player.volume = 100
        }

        val audioDelayMs = sharedPrefs.getLong("audio_delay_ms", 0L)
        if (audioDelayMs != 0L) {
            player.setAudioDelay(audioDelayMs * 1000L)
        } else if (forceReset && player.audioDelay != 0L) {
            player.setAudioDelay(0L)
        }

        val speedIndex = sharedPrefs.getInt("default_speed_index", 2).coerceIn(0, 5)
        val speeds = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val targetRate = speeds[speedIndex]
        if (targetRate != 1.0f || forceReset) {
            if (player.rate != targetRate) player.rate = targetRate
        }
    }

    private fun stopAndFinishSilently() {
        saveCurrentProgress()
        safeDetachViews()
        val oldPlayer = vlcPlayer
        val oldVlc = libVlc
        vlcPlayer = null
        libVlc = null
        vlcReleaseExecutor.execute {
            runCatching {
                oldPlayer?.stop()
                oldPlayer?.release()
                oldVlc?.release()
            }
        }
        finishAndRemoveTask()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        saveCurrentProgress()
        val newPath = intent.getStringExtra("video_uri")
        if (!newPath.isNullOrBlank()) {
            val newAudioOnly = intent.getBooleanExtra("audio_only_start", false)
            if (newAudioOnly && !isAudioOnly) {
                enableBackgroundAudioMode()
            } else if (!newAudioOnly && isAudioOnly) {
                disableBackgroundAudioMode(silent = true)
            }
            playVideo(newPath)
            loadFolderFilesAsync(newPath)
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // If user dismissed PiP via the 'X' button, lifecycle moves to CREATED (not RESUMED)
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED && !isAudioOnly) {
            saveCurrentProgress()
            vlcPlayer?.pause()
            stopAndFinishSilently()
        }
    }

    private fun playVideo(path: String, overrideStartTimeMs: Long? = null) {
        try {
            if (MusicPlayerManager.isPlaying) {
                MusicPlayerManager.stop(this)
            }
            saveCurrentProgress()
            currentVideoPath = path

            val title = if (path == intent.getStringExtra("video_uri")) {
                intent.getStringExtra("video_title")?.takeIf { it.isNotBlank() } ?: getProperFileName(path)
            } else {
                getProperFileName(path)
            }
            currentTitleState.value = title
            findViewById<TextView>(R.id.tvVideoTitle)?.text = title

            val media = if (path.startsWith("content://") || path.startsWith("http")) {
                Media(libVlc, Uri.parse(path))
            } else {
                Media(libVlc, path)
            }

            val sharedPrefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
            val hwMode = sharedPrefs.getInt("hw_decoder_mode", 0)
            media.setHWDecoderEnabled(hwMode == 0, false)
            val fastSeek = sharedPrefs.getBoolean("fast_seek", true)
            media.addOption(if (fastSeek) ":input-fast-seek" else ":no-input-fast-seek")

            val resumeMode = sharedPrefs.getInt("auto_resume_mode", 0)
            val savedTime = overrideStartTimeMs ?: PlaybackProgressStore.getSavedPosition(this, path)

            if (savedTime > 0L && (overrideStartTimeMs != null || resumeMode == 0)) {
                media.addOption(":start-time=${savedTime / 1000}")
            }

            vlcPlayer?.media = media
            media.release()
            vlcPlayer?.play()

            if (overrideStartTimeMs == null && savedTime > 0L && resumeMode == 1) {
                val timeStr = PlaybackProgressStore.formatDuration(savedTime)
                val dialog = AlertDialog.Builder(this, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
                    .setTitle("Resume Video?")
                    .setMessage("Do you want to resume from $timeStr?")
                    .setPositiveButton("Resume") { d, _ ->
                        vlcPlayer?.time = savedTime
                        d.dismiss()
                    }
                    .setNegativeButton("Start Over", null)
                    .show()
                applyFlatGlassStyle(dialog)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Video Play Error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun buildLibVlcArgs(): ArrayList<String> {
        val sharedPrefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
        val subSizeIdx = sharedPrefs.getInt("subtitle_size", 1).coerceIn(0, 3)
        val fastSeek = sharedPrefs.getBoolean("fast_seek", true)
        appliedSubtitleSizeIndex = subSizeIdx
        appliedFastSeek = fastSeek

        return ArrayList<String>().apply {
            add("--vout=android-display")
            add("--drop-late-frames")
            add("--skip-frames")
            add(if (fastSeek) "--input-fast-seek" else "--no-input-fast-seek")
            if (subSizeIdx != 1) {
                val relFontSize = when (subSizeIdx) {
                    0 -> "22"
                    2 -> "14"
                    else -> "11"
                }
                add("--freetype-rel-fontsize=$relFontSize")
            }
        }
    }

    private fun attachPlayerEventListener() {
        vlcPlayer?.setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Playing -> {
                    runOnUiThread {
                        applyLiveAudioSettings(forceReset = false)
                        if (isAudioOnly) {
                            AudioPlaybackService.notifyStateChanged(this)
                        }
                    }
                }
                MediaPlayer.Event.Paused -> {
                    runOnUiThread {
                        if (isAudioOnly) {
                            AudioPlaybackService.notifyStateChanged(this)
                        }
                    }
                }
                MediaPlayer.Event.MediaChanged -> {
                    val title = getProperFileName(playlistFiles.getOrNull(currentFileIndex)?.absolutePath ?: currentVideoPath)
                    runOnUiThread {
                        currentTitleState.value = title
                        findViewById<TextView>(R.id.tvVideoTitle)?.text = title
                        if (isAudioOnly) AudioPlaybackService.notifyStateChanged(this)
                    }
                }
                MediaPlayer.Event.EndReached -> {
                    clearCurrentProgress()
                    if (currentFileIndex < playlistFiles.size - 1) {
                        currentFileIndex++
                        runOnUiThread { playVideo(playlistFiles[currentFileIndex].absolutePath) }
                    }
                }
                MediaPlayer.Event.EncounteredError -> {
                    runOnUiThread {
                        Toast.makeText(this, "Playback error. Try switching HW/SW decoder in Settings.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun setupPlayer() {
        try {
            libVlc = LibVLC(this, buildLibVlcArgs())
            vlcPlayer = MediaPlayer(libVlc)
            attachPlayerEventListener()
            safeAttachViews()

            val videoPath = intent.getStringExtra("video_uri")
            if (videoPath != null) {
                playVideo(videoPath)
                loadFolderFilesAsync(videoPath)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Engine Load Error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun rebuildLibVlcAtCurrentPosition() {
        val path = currentVideoPath ?: return
        val resumeMs = vlcPlayer?.time ?: 0L
        safeDetachViews()
        val oldPlayer = vlcPlayer
        val oldVlc = libVlc
        vlcPlayer = null
        libVlc = null
        vlcReleaseExecutor.execute {
            runCatching {
                oldPlayer?.stop()
                oldPlayer?.release()
                oldVlc?.release()
            }
        }
        libVlc = LibVLC(this, buildLibVlcArgs())
        vlcPlayer = MediaPlayer(libVlc)
        attachPlayerEventListener()
        if (!isAudioOnly) safeAttachViews()
        setupRealButtonLogic()
        playVideo(path, overrideStartTimeMs = resumeMs)
    }

    private fun safeAttachViews() {
        try {
            if (!areViewsAttached && vlcPlayer != null && !isAudioOnly) {
                vlcPlayer?.attachViews(videoLayout, null, false, false)
                areViewsAttached = true
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun safeDetachViews() {
        try {
            if (areViewsAttached && vlcPlayer != null) {
                vlcPlayer?.detachViews()
                areViewsAttached = false
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onResume() {
        super.onResume()
        settingsVersionState.intValue++
        val sharedPref = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
        val subSizeIdx = sharedPref.getInt("subtitle_size", 1).coerceIn(0, 3)
        val fastSeek = sharedPref.getBoolean("fast_seek", true)
        if ((appliedSubtitleSizeIndex != -1 && subSizeIdx != appliedSubtitleSizeIndex) ||
            (appliedFastSeek != null && fastSeek != appliedFastSeek)
        ) {
            rebuildLibVlcAtCurrentPosition()
            return
        }

        if (!isAudioOnly) {
            safeAttachViews()
        }
        applyLiveAudioSettings(forceReset = true)
    }

    override fun onPause() {
        super.onPause()
        saveCurrentProgress()
    }

    override fun onStop() {
        super.onStop()
        saveCurrentProgress()
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode
        if (!isAudioOnly && !inPip) {
            vlcPlayer?.pause()
            safeDetachViews()
        } else if (isAudioOnly) {
            safeDetachViews()
            AudioPlaybackService.notifyStateChanged(this)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        progressHandler.removeCallbacks(progressSaveRunnable)
        saveCurrentProgress()
        if (AudioPlaybackService.isVideoAudioMode) {
            AudioPlaybackService.stopService(this)
        }
        sleepRunnable?.let { sleepHandler.removeCallbacks(it) }
        uiHideRunnable?.let { uiHideHandler.removeCallbacks(it) }
        safeDetachViews()
        val oldPlayer = vlcPlayer
        val oldVlc = libVlc
        vlcPlayer = null
        libVlc = null
        vlcReleaseExecutor.execute {
            runCatching {
                oldPlayer?.stop()
                oldPlayer?.release()
                oldVlc?.release()
            }
        }
    }

    inner class PlaylistAdapter(
        private val files: List<File>,
        private val currentPlayingIndex: Int,
        private val onItemClick: (Int) -> Unit
    ) : RecyclerView.Adapter<PlaylistAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val root = view as LinearLayout
            val imgThumbnail = ImageView(view.context)
            val tvTitle = TextView(view.context)

            init {
                root.orientation = LinearLayout.HORIZONTAL
                root.setPadding(0, 16, 0, 16)
                root.gravity = Gravity.CENTER_VERTICAL

                imgThumbnail.layoutParams = LinearLayout.LayoutParams(240, 135).apply {
                    marginEnd = 32
                }
                imgThumbnail.scaleType = ImageView.ScaleType.CENTER_CROP
                imgThumbnail.setBackgroundColor(Color.parseColor("#333333"))

                tvTitle.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                tvTitle.textSize = 15f
                tvTitle.maxLines = 2
                tvTitle.ellipsize = android.text.TextUtils.TruncateAt.END

                root.addView(imgThumbnail)
                root.addView(tvTitle)
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val layout = LinearLayout(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                val typedValue = android.util.TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, typedValue, true)
                background = androidx.core.content.ContextCompat.getDrawable(context, typedValue.resourceId)
                isClickable = true
                isFocusable = true
            }
            return ViewHolder(layout)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val file = files[position]
            holder.tvTitle.text = file.name

            if (currentPlayingIndex == position) {
                holder.tvTitle.setTextColor(Color.parseColor("#4CAF50"))
                holder.tvTitle.setTypeface(null, android.graphics.Typeface.BOLD)
            } else {
                holder.tvTitle.setTextColor(Color.WHITE)
                holder.tvTitle.setTypeface(null, android.graphics.Typeface.NORMAL)
            }

            Glide.with(holder.itemView.context)
                .load(Uri.fromFile(file))
                .override(240, 135)
                .into(holder.imgThumbnail)

            holder.root.setOnClickListener { onItemClick(position) }
        }

        override fun getItemCount(): Int = files.size
    }
}

class ControlsAdapter(
    private val buttons: List<SideBtn>,
    private val isInfinite: Boolean,
    private val onClick: (Int) -> Unit
) : RecyclerView.Adapter<ControlsAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val btnIcon: ImageButton = view.findViewById(R.id.btnSideIcon)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_side_button, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val actualPosition = if (isInfinite) position % buttons.size else position
        val buttonItem = buttons[actualPosition]

        holder.btnIcon.setImageResource(buttonItem.iconResId)
        holder.btnIcon.setOnClickListener { onClick(buttonItem.id) }
    }

    override fun getItemCount(): Int = if (isInfinite) Int.MAX_VALUE else buttons.size
}
