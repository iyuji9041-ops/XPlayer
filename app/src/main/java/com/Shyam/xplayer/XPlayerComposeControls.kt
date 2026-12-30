package com.Shyam.xplayer

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.videolan.libvlc.MediaPlayer
import java.util.Locale
import kotlin.math.abs

fun formatTime(ms: Long): String {
    if (ms < 0) return "00:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

@Composable
fun GlassCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    containerColor: Color = Color(0x331E293B),
    borderColor: Color = Color(0x33FFFFFF),
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor)
            .border(1.dp, borderColor, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = Color.White),
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
fun XPlayerComposeControls(
    player: MediaPlayer?,
    videoTitle: String = "",
    showUi: Boolean,
    isLocked: Boolean = false,
    isZooming: Boolean = false,
    isAudioOnly: Boolean = false,
    settingsVersion: Int = 0,
    onSwipe: () -> Unit = {},
    onTapScreen: () -> Unit = {},
    onInteract: () -> Unit = {},
    onNextClick: () -> Unit = {},
    onPrevClick: () -> Unit = {},
    onSwitchToVideo: () -> Unit = {},
    onMinimizeToBackground: () -> Unit = {},
    onStopAudioAndExit: () -> Unit = {},
    onPlaybackToggled: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    val sharedPrefs = remember { context.getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE) }
    val doubleTapSetting = remember(settingsVersion, showUi) { sharedPrefs.getInt("double_tap_time", 1) }
    val doubleTapSeekMs = when (doubleTapSetting) {
        0 -> 5000L
        1 -> 10000L
        else -> 15000L
    }
    val swipeEnabled = remember(settingsVersion, showUi) { sharedPrefs.getBoolean("swipe_gestures", true) }

    var currentTime by remember { mutableLongStateOf(0L) }
    var totalTime by remember { mutableLongStateOf(0L) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var lastSeekAtMs by remember { mutableLongStateOf(0L) }
    var isPlayReadyState by remember { mutableStateOf(player?.isPlaying ?: false) }
    var currentRate by remember { mutableFloatStateOf(player?.rate ?: 1.0f) }

    fun performFastSeek(targetMs: Long) {
        val clamped = if (totalTime > 0L) targetMs.coerceIn(0L, totalTime) else targetMs.coerceAtLeast(0L)
        lastSeekAtMs = System.currentTimeMillis()
        currentTime = clamped
        player?.time = clamped
    }

    // Feedback overlay states
    var swipeFeedbackText by remember { mutableStateOf("") }
    var showFeedback by remember { mutableStateOf(false) }
    var feedbackTrigger by remember { mutableIntStateOf(0) }

    // Long press 2X Speed state
    var isLongPress2X by remember { mutableStateOf(false) }
    var savedSpeedBeforeLongPress by remember { mutableFloatStateOf(1.0f) }

    LaunchedEffect(player, isAudioOnly) {
        while (true) {
            if (player != null) {
                val sinceSeek = System.currentTimeMillis() - lastSeekAtMs
                if (!isDraggingSlider && sinceSeek > 650L) {
                    currentTime = player.time.coerceAtLeast(0L)
                }
                totalTime = player.length.coerceAtLeast(0L)
                isPlayReadyState = player.isPlaying
                currentRate = player.rate
            }
            delay(350L)
        }
    }

    LaunchedEffect(feedbackTrigger) {
        if (feedbackTrigger > 0) {
            delay(800)
            showFeedback = false
        }
    }

    if (isAudioOnly) {
        AudioPodcastOverlay(
            title = videoTitle.ifBlank { "Background Audio" },
            currentTime = currentTime,
            totalTime = totalTime,
            isPlaying = isPlayReadyState,
            playbackSpeed = currentRate,
            onSeekStart = { targetMs ->
                isDraggingSlider = true
                currentTime = targetMs
            },
            onSeekFinish = {
                isDraggingSlider = false
                player?.time = currentTime
                onPlaybackToggled()
            },
            onPlayPause = {
                if (player?.isPlaying == true) {
                    player.pause()
                    isPlayReadyState = false
                } else {
                    player?.play()
                    isPlayReadyState = true
                }
                onPlaybackToggled()
            },
            onSkipBack15 = {
                val target = ((player?.time ?: 0L) - 15_000L).coerceAtLeast(0L)
                player?.time = target
                currentTime = target
                onPlaybackToggled()
            },
            onSkipForward15 = {
                val max = (player?.length ?: totalTime).coerceAtLeast(0L)
                val target = ((player?.time ?: 0L) + 15_000L).coerceAtMost(if (max > 0L) max else Long.MAX_VALUE)
                player?.time = target
                currentTime = target
                onPlaybackToggled()
            },
            onPrev = onPrevClick,
            onNext = onNextClick,
            onCycleSpeed = {
                val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                val idx = speeds.indexOfFirst { abs(it - currentRate) < 0.05f }
                val nextSpeed = speeds[(idx + 1) % speeds.size]
                player?.rate = nextSpeed
                currentRate = nextSpeed
            },
            onSwitchToVideo = onSwitchToVideo,
            onMinimize = onMinimizeToBackground,
            onStopExit = onStopAudioAndExit
        )
        return
    }

    var swipeDirection by remember { mutableIntStateOf(0) }
    var startX by remember { mutableFloatStateOf(0f) }
    var startY by remember { mutableFloatStateOf(0f) }
    var startBrightness by remember { mutableFloatStateOf(0.5f) }
    var startVolume by remember { mutableIntStateOf(0) }
    var startSeekPos by remember { mutableLongStateOf(0L) }
    var targetSeekPos by remember { mutableLongStateOf(0L) }

    var gestureModifier = Modifier
        .fillMaxSize()
        .background(Color.Transparent)

    if (isLocked || isZooming) {
        gestureModifier = gestureModifier.pointerInput(isLocked, isZooming) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (isLocked) {
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }
    } else {
        gestureModifier = gestureModifier
            .pointerInput(isLocked, isZooming, doubleTapSeekMs) {
                detectTapGestures(
                    onTap = {
                        if (!isZooming) onTapScreen()
                    },
                    onDoubleTap = { offset ->
                        if (!isZooming) {
                            onInteract()
                            val currentPos = player?.time ?: 0L
                            val seekSec = doubleTapSeekMs / 1000
                            if (offset.x < size.width / 2) {
                                val target = (currentPos - doubleTapSeekMs).coerceAtLeast(0L)
                                performFastSeek(target)
                                swipeFeedbackText = "-${seekSec}s"
                            } else {
                                val maxDur = if (totalTime > 0L) totalTime else Long.MAX_VALUE
                                val target = (currentPos + doubleTapSeekMs).coerceAtMost(maxDur)
                                performFastSeek(target)
                                swipeFeedbackText = "+${seekSec}s"
                            }
                            showFeedback = true
                            feedbackTrigger++
                        }
                    },
                    onLongPress = {
                        if (!isZooming && player?.isPlaying == true) {
                            savedSpeedBeforeLongPress = player.rate
                            player.rate = 2.0f
                            isLongPress2X = true
                        }
                    },
                    onPress = {
                        try {
                            tryAwaitRelease()
                        } finally {
                            if (isLongPress2X) {
                                player?.rate = savedSpeedBeforeLongPress
                                isLongPress2X = false
                            }
                        }
                    }
                )
            }
            .pointerInput(isLocked, isZooming, swipeEnabled) {
                if (swipeEnabled) {
                    detectDragGestures(
                        onDragStart = { offset: Offset ->
                            if (!isZooming) {
                                onSwipe()
                                startX = offset.x
                                startY = offset.y
                                swipeDirection = 0
                                startSeekPos = player?.time ?: 0L
                                targetSeekPos = startSeekPos
                                startBrightness = activity?.window?.attributes?.screenBrightness ?: 0.5f
                                if (startBrightness < 0) startBrightness = 0.5f
                                startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                showFeedback = true
                            }
                        },
                        onDragEnd = {
                            showFeedback = false
                            if (swipeDirection == 1) {
                                performFastSeek(targetSeekPos)
                            }
                            swipeDirection = 0
                        },
                        onDragCancel = {
                            showFeedback = false
                            swipeDirection = 0
                        },
                        onDrag = { change: PointerInputChange, _: Offset ->
                            if (!isZooming) {
                                change.consume()
                                val deltaX = change.position.x - startX
                                val deltaY = change.position.y - startY

                                if (swipeDirection == 0) {
                                    if (abs(deltaX) > abs(deltaY) && abs(deltaX) > 20) swipeDirection = 1
                                    else if (abs(deltaY) > abs(deltaX) && abs(deltaY) > 20) {
                                        swipeDirection = if (startX < size.width / 2) 2 else 3
                                    }
                                }

                                when (swipeDirection) {
                                    1 -> {
                                        val seekFactor = 100L
                                        val maxDur = if (totalTime > 0L) totalTime else Long.MAX_VALUE
                                        targetSeekPos = (startSeekPos + (deltaX * seekFactor).toLong()).coerceIn(0L, maxDur)
                                        swipeFeedbackText = "${formatTime(targetSeekPos)} / ${formatTime(totalTime)}"
                                    }
                                    2 -> {
                                        val newBrightness = (startBrightness - (deltaY * 0.002f)).coerceIn(0.01f, 1f)
                                        activity?.window?.let { window ->
                                            val lp = window.attributes
                                            lp.screenBrightness = newBrightness
                                            window.attributes = lp
                                        }
                                        swipeFeedbackText = "Brightness: ${(newBrightness * 100).toInt()}%"
                                    }
                                    3 -> {
                                        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                        val newVol = (startVolume - (deltaY * 0.002f * maxVol)).toInt().coerceIn(0, maxVol)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0)
                                        swipeFeedbackText = "Volume: ${(newVol.toFloat() / maxVol * 100).toInt()}%"
                                    }
                                }
                            }
                        }
                    )
                }
            }
    }

    Box(modifier = modifier.then(gestureModifier)) {

        AnimatedVisibility(
            visible = isLongPress2X,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 28.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xD91E293B))
                    .border(1.dp, Color(0x666366F1), RoundedCornerShape(24.dp))
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painterResource(android.R.drawable.ic_media_ff),
                        contentDescription = null,
                        tint = Color(0xFF818CF8),
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "2x Playback Speed",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (showFeedback) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xB3000000))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(16.dp))
                    .padding(horizontal = 24.dp, vertical = 12.dp)
            ) {
                Text(
                    text = swipeFeedbackText,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        AnimatedVisibility(
            visible = showUi && !isLocked && !isZooming,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassCircleButton(
                    size = 42.dp,
                    onClick = { onInteract(); onPrevClick() }
                ) {
                    Icon(
                        painterResource(android.R.drawable.ic_media_previous),
                        contentDescription = "Previous",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                GlassCircleButton(
                    size = 52.dp,
                    containerColor = Color(0x4D1E293B),
                    borderColor = Color(0x4DFFFFFF),
                    onClick = {
                        onInteract()
                        if (player?.isPlaying == true) {
                            player.pause()
                            isPlayReadyState = false
                        } else {
                            player?.play()
                            isPlayReadyState = true
                        }
                        onPlaybackToggled()
                    }
                ) {
                    Icon(
                        painterResource(if (isPlayReadyState) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
                        contentDescription = "Play/Pause",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                GlassCircleButton(
                    size = 42.dp,
                    onClick = { onInteract(); onNextClick() }
                ) {
                    Icon(
                        painterResource(android.R.drawable.ic_media_next),
                        contentDescription = "Next",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Text(
                    text = formatTime(currentTime),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )

                Slider(
                    value = if (totalTime > 0) (currentTime.toFloat() / totalTime.toFloat()).coerceIn(0f, 1f) else 0f,
                    onValueChange = { percent ->
                        onInteract()
                        isDraggingSlider = true
                        currentTime = (percent * totalTime).toLong()
                    },
                    onValueChangeFinished = {
                        isDraggingSlider = false
                        performFastSeek(currentTime)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color(0xFFAECBFA),
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                    )
                )

                Text(
                    text = formatTime(totalTime),
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun AudioPodcastOverlay(
    title: String,
    currentTime: Long,
    totalTime: Long,
    isPlaying: Boolean,
    playbackSpeed: Float,
    onSeekStart: (Long) -> Unit,
    onSeekFinish: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipBack15: () -> Unit,
    onSkipForward15: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onCycleSpeed: () -> Unit,
    onSwitchToVideo: () -> Unit,
    onMinimize: () -> Unit,
    onStopExit: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0A0D18), Color(0xFF05060B), Color(0xFF0A0D18))
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0x28818CF8),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x66818CF8))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_earbud),
                        contentDescription = null,
                        tint = Color(0xFF818CF8),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "AUDIO / PODCAST MODE",
                        color = Color(0xFFE0E7FF),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(116.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF171C2E))
                    .border(1.5.dp, Color(0x66818CF8), RoundedCornerShape(28.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_earbud),
                    contentDescription = null,
                    tint = Color(0xFF818CF8),
                    modifier = Modifier.size(52.dp)
                )
            }

            Text(
                text = title,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )

            Column(modifier = Modifier.fillMaxWidth()) {
                Slider(
                    value = if (totalTime > 0) (currentTime.toFloat() / totalTime.toFloat()).coerceIn(0f, 1f) else 0f,
                    onValueChange = { pct -> onSeekStart((pct * totalTime).toLong()) },
                    onValueChangeFinished = onSeekFinish,
                    colors = SliderDefaults.colors(
                        thumbColor = Color(0xFF818CF8),
                        activeTrackColor = Color(0xFF818CF8),
                        inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatTime(currentTime), color = Color(0xFF94A3B8), fontSize = 12.sp)
                    Text(formatTime(totalTime), color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassCircleButton(size = 42.dp, onClick = onPrev) {
                    Icon(
                        painterResource(android.R.drawable.ic_media_previous),
                        contentDescription = "Previous",
                        tint = Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                }
                GlassCircleButton(size = 46.dp, onClick = onSkipBack15) {
                    Text("-15s", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                GlassCircleButton(
                    size = 64.dp,
                    containerColor = Color(0xFF6366F1),
                    borderColor = Color(0x99FFFFFF),
                    onClick = onPlayPause
                ) {
                    Icon(
                        painterResource(if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
                        contentDescription = "Play/Pause",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
                GlassCircleButton(size = 46.dp, onClick = onSkipForward15) {
                    Text("+15s", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                GlassCircleButton(size = 42.dp, onClick = onNext) {
                    Icon(
                        painterResource(android.R.drawable.ic_media_next),
                        contentDescription = "Next",
                        tint = Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0x22FFFFFF),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onCycleSpeed() }
                ) {
                    Text(
                        text = "Speed ${playbackSpeed}x",
                        color = Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0x336366F1),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x80818CF8)),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSwitchToVideo() }
                ) {
                    Text(
                        text = "Switch to Video",
                        color = Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0x2210B981),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x6610B981)),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onMinimize() }
                ) {
                    Text(
                        text = "Play in Background",
                        color = Color(0xFF6EE7B7),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0x22EF4444),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x66EF4444)),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onStopExit() }
                ) {
                    Text(
                        text = "Stop & Close",
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }
            }
        }
    }
}
