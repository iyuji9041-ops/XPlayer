package com.Shyam.xplayer.ui

import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Shyam.xplayer.R
import com.Shyam.xplayer.formatTime
import com.Shyam.xplayer.music.MusicPlayerManager
import com.Shyam.xplayer.music.MusicTrack
import com.Shyam.xplayer.music.RepeatMode
import com.Shyam.xplayer.util.NovaIcons
import com.Shyam.xplayer.util.XPlayerPalette
import kotlinx.coroutines.delay
import java.util.Locale

private fun detectAudioFormatBadge(path: String): String {
    val ext = path.substringAfterLast('.', "").lowercase(Locale.US)
    return when (ext) {
        "flac" -> "FLAC • LOSSLESS"
        "wav" -> "WAV • LOSSLESS"
        "alac" -> "ALAC • LOSSLESS"
        "m4a", "aac" -> "M4A • AAC"
        "opus" -> "OPUS • AUDIO"
        "ogg" -> "OGG • VORBIS"
        "mp3" -> "MP3 • AUDIO"
        else -> if (ext.isNotBlank()) "${ext.uppercase(Locale.US)} • AUDIO" else "STEREO • AUDIO"
    }
}

@Composable
fun MiniMusicPlayerBar(
    track: MusicTrack,
    isPlaying: Boolean,
    palette: XPlayerPalette,
    onOpenFullPlayer: () -> Unit,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var positionMs by remember(track.id) { mutableIntStateOf(MusicPlayerManager.getCurrentPosition()) }
    var durationMs by remember(track.id) { mutableIntStateOf(MusicPlayerManager.getDuration().coerceAtLeast(track.durationMs.toInt())) }

    LaunchedEffect(track.id, isPlaying) {
        while (true) {
            positionMs = MusicPlayerManager.getCurrentPosition()
            val d = MusicPlayerManager.getDuration()
            if (d > 0) durationMs = d
            delay(400L)
        }
    }

    val progress = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Surface(
        shape = RoundedCornerShape(30.dp),
        color = palette.card,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, palette.borderStrong),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(30.dp))
            .clickable { onOpenFullPlayer() }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(palette.pillSurface)
                        .border(1.dp, palette.outlineVariant, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = NovaIcons.MusicNote,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = palette.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${track.artist} • Tap for controls",
                        color = palette.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(onClick = onPrev, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = NovaIcons.SkipPrevious,
                        contentDescription = "Previous",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(palette.accent)
                        .clickable { onPlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) NovaIcons.Pause else NovaIcons.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = palette.onAccent,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(onClick = onNext, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = NovaIcons.SkipNext,
                        contentDescription = "Next",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = NovaIcons.Close,
                        contentDescription = "Stop",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 6.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(palette.pillSurface)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress)
                        .clip(RoundedCornerShape(50))
                        .background(palette.accent)
                )
            }
        }
    }
}

@Composable
fun FullMusicPlayerSheet(
    palette: XPlayerPalette,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val currentTrack by MusicPlayerManager.currentTrackFlow.collectAsState()
    val isPlaying by MusicPlayerManager.isPlayingFlow.collectAsState()
    val speed by MusicPlayerManager.playbackSpeedFlow.collectAsState()
    val shuffle by MusicPlayerManager.shuffleFlow.collectAsState()
    val repeatMode by MusicPlayerManager.repeatModeFlow.collectAsState()
    val boostPercent by MusicPlayerManager.boostPercentFlow.collectAsState()
    val sleepMinutes by MusicPlayerManager.sleepMinutesFlow.collectAsState()
    val favoriteIds by MusicPlayerManager.favoriteIdsFlow.collectAsState()
    val playlist by MusicPlayerManager.playlistFlow.collectAsState()
    val currentQueueIndex by MusicPlayerManager.currentIndexFlow.collectAsState()

    val track = currentTrack ?: return
    val isFavorite = favoriteIds.contains(track.id.toString())

    var positionMs by remember(track.id) { mutableIntStateOf(MusicPlayerManager.getCurrentPosition()) }
    var durationMs by remember(track.id) {
        mutableIntStateOf(MusicPlayerManager.getDuration().coerceAtLeast(track.durationMs.toInt()))
    }
    var isDragging by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }

    // Frame-rate independent vinyl disc rotation (~21 deg/sec on both 60Hz and 120Hz displays)
    var discAngle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying) {
        var lastFrameNs = 0L
        while (isPlaying) {
            withFrameNanos { frameNs ->
                if (lastFrameNs != 0L) {
                    val deltaSec = ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    discAngle = (discAngle + deltaSec * 21f) % 360f
                }
                lastFrameNs = frameNs
            }
        }
    }

    LaunchedEffect(track.id, isPlaying) {
        while (true) {
            if (!isDragging) {
                positionMs = MusicPlayerManager.getCurrentPosition()
                val d = MusicPlayerManager.getDuration()
                if (d > 0) durationMs = d
            }
            delay(300L)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        contentColor = palette.textPrimary,
        shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = palette.borderStrong) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top bar: Title + Queue / Controls toggle pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (showQueue) "UP NEXT (${playlist.size})" else "X MUSIC",
                    color = palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )

                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (showQueue) palette.accent else palette.pillSurface,
                    border = BorderStroke(
                        1.dp,
                        if (showQueue) palette.accent else palette.outlineVariant
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { showQueue = !showQueue }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = NovaIcons.QueueMusic,
                            contentDescription = null,
                            tint = if (showQueue) palette.onAccent else palette.textPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (showQueue) "Player" else "Queue (${playlist.size})",
                            color = if (showQueue) palette.onAccent else palette.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (showQueue) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp, max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(playlist, key = { idx, item -> "${idx}_${item.id}" }) { index, item ->
                        val active = item.id == track.id && index == currentQueueIndex
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (active) palette.activePill else palette.pillSurface,
                            border = BorderStroke(
                                1.dp,
                                if (active) palette.accent else palette.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(50))
                                .clickable { MusicPlayerManager.playTrack(context, playlist, index) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(if (active) palette.accent else palette.card),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (active && isPlaying) NovaIcons.Pause else NovaIcons.MusicNote,
                                        contentDescription = null,
                                        tint = if (active) palette.onAccent else palette.textSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        color = if (active) palette.accent else palette.textPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = item.artist,
                                        color = palette.textSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = formatTime(item.durationMs),
                                    color = palette.textSecondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(end = 4.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                // =========================================================================
                // Super-Rounded Capsule Album Art Showcase (RoundedCornerShape(34.dp))
                // Matching Screen 2 of X Player 12-Theme Interactive UI Prototype
                // =========================================================================
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.18f)
                        .clip(RoundedCornerShape(34.dp))
                        .background(palette.card)
                        .border(1.dp, palette.outlineVariant, RoundedCornerShape(34.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    // Rotating Vinyl Disc Canvas
                    Canvas(modifier = Modifier.size(196.dp)) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val rOuter = size.minDimension * 0.465f
                        val rMidDash = size.minDimension * 0.373f
                        val rMidSolid = size.minDimension * 0.291f
                        val rInnerPill = size.minDimension * 0.209f
                        val rArc = size.minDimension * 0.391f
                        val rCenterLabel = size.minDimension * 0.10f
                        val rSpindle = size.minDimension * 0.027f

                        // Disc outer fill & ring
                        drawCircle(color = palette.background, radius = rOuter, center = center)
                        drawCircle(
                            color = palette.borderStrong,
                            radius = rOuter,
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )

                        // Rotating vinyl grooves + dual tone arcs
                        rotate(degrees = discAngle, pivot = center) {
                            drawCircle(
                                color = palette.outlineVariant,
                                radius = rMidDash,
                                center = center,
                                style = Stroke(
                                    width = 1.5.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f)
                                )
                            )
                            drawCircle(
                                color = palette.borderStrong,
                                radius = rMidSolid,
                                center = center,
                                style = Stroke(width = 1.5.dp.toPx())
                            )
                            drawCircle(color = palette.pillSurface, radius = rInnerPill, center = center)
                            drawCircle(
                                color = palette.borderStrong,
                                radius = rInnerPill,
                                center = center,
                                style = Stroke(width = 1.5.dp.toPx())
                            )

                            val arcRect = Size(rArc * 2f, rArc * 2f)
                            val arcTopLeft = Offset(center.x - rArc, center.y - rArc)
                            drawArc(
                                color = palette.accent,
                                startAngle = -90f,
                                sweepAngle = 90f,
                                useCenter = false,
                                topLeft = arcTopLeft,
                                size = arcRect,
                                style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                            )
                            drawArc(
                                color = palette.sage.copy(alpha = 0.85f),
                                startAngle = 90f,
                                sweepAngle = 90f,
                                useCenter = false,
                                topLeft = arcTopLeft,
                                size = arcRect,
                                style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }

                        // Center label ring & spindle dot
                        drawCircle(color = palette.card, radius = rCenterLabel, center = center)
                        drawCircle(
                            color = palette.accent,
                            radius = rCenterLabel,
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )
                        drawCircle(color = palette.background, radius = rSpindle, center = center)
                    }

                    // Top-Right Live 5-Bar Animated Visualizer Pill
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(14.dp)
                            .height(28.dp)
                            .clip(RoundedCornerShape(50))
                            .background(palette.pillSurface)
                            .border(1.dp, palette.outlineVariant, RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        MusicVisualizerBars(isPlaying = isPlaying, palette = palette)
                    }

                    // Bottom-Left Format Badge Pill ('FLAC • 24-BIT', 'MP3 • 320 KBPS', etc.)
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = palette.pillSurface,
                        border = BorderStroke(1.dp, palette.outlineVariant),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(palette.sage)
                            )
                            Text(
                                text = detectAudioFormatBadge(track.path),
                                color = palette.sage,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.5.sp
                            )
                        }
                    }
                }

                // Track Info + Heart Favorite Pill Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = palette.textPrimary,
                            fontSize = 18.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${track.artist} • ${track.album}",
                            color = palette.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(palette.pillSurface)
                            .border(
                                1.dp,
                                if (isFavorite) palette.accent else palette.outlineVariant,
                                CircleShape
                            )
                            .clickable {
                                MusicPlayerManager.toggleFavorite(context, track.id)
                                Toast.makeText(
                                    context,
                                    if (!isFavorite) "Added to Favorites" else "Removed from Favorites",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isFavorite) NovaIcons.Favorite else NovaIcons.FavoriteBorder,
                            contentDescription = "Favorite Track",
                            tint = if (isFavorite) palette.accent else palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Scrubber Capsule Pill + Elapsed / Total Timestamps
                val sliderFraction = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(50))
                            .background(palette.card)
                            .border(1.dp, palette.outlineVariant, RoundedCornerShape(50))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Slider(
                            value = sliderFraction,
                            onValueChange = { frac ->
                                isDragging = true
                                positionMs = (frac * durationMs).toInt()
                            },
                            onValueChangeFinished = {
                                isDragging = false
                                MusicPlayerManager.seekTo(positionMs)
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = palette.accent,
                                activeTrackColor = palette.accent,
                                inactiveTrackColor = palette.pillSurface
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(26.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatTime(positionMs.toLong()),
                            color = palette.textPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = formatTime(durationMs.toLong()),
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // 5-Button Pill Transport Bar (Shuffle | Prev | Play/Pause | Next | Repeat)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Shuffle
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (shuffle) palette.activePill else palette.pillSurface)
                            .border(
                                1.dp,
                                if (shuffle) palette.accent else palette.outlineVariant,
                                CircleShape
                            )
                            .clickable {
                                MusicPlayerManager.toggleShuffle()
                                Toast.makeText(
                                    context,
                                    if (!shuffle) "Shuffle ON" else "Shuffle OFF",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = NovaIcons.Shuffle,
                            contentDescription = "Shuffle",
                            tint = if (shuffle) palette.accent else palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Previous
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(palette.pillSurface)
                            .border(1.dp, palette.outlineVariant, CircleShape)
                            .clickable { MusicPlayerManager.playPrevious(context) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = NovaIcons.SkipPrevious,
                            contentDescription = "Previous",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    // Center 62dp Play/Pause Accent Circle
                    Box(
                        modifier = Modifier
                            .size(62.dp)
                            .clip(CircleShape)
                            .background(palette.accent)
                            .clickable { MusicPlayerManager.togglePlayPause(context) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) NovaIcons.Pause else NovaIcons.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = palette.onAccent,
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    // Next
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(palette.pillSurface)
                            .border(1.dp, palette.outlineVariant, CircleShape)
                            .clickable { MusicPlayerManager.playNext(context) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = NovaIcons.SkipNext,
                            contentDescription = "Next",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    // Repeat
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (repeatMode != RepeatMode.OFF) palette.activePill else palette.pillSurface)
                            .border(
                                1.dp,
                                if (repeatMode != RepeatMode.OFF) palette.accent else palette.outlineVariant,
                                CircleShape
                            )
                            .clickable {
                                MusicPlayerManager.cycleRepeatMode()
                                val msg = when (MusicPlayerManager.repeatMode) {
                                    RepeatMode.OFF -> "Repeat OFF"
                                    RepeatMode.ALL -> "Repeat All ON"
                                    RepeatMode.ONE -> "Repeat One ON"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (repeatMode == RepeatMode.ONE) NovaIcons.RepeatOne else NovaIcons.Repeat,
                            contentDescription = "Repeat",
                            tint = if (repeatMode != RepeatMode.OFF) palette.accent else palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Quick Utility Pills Row ('Speed 1.0x', 'Boost 100%', 'Sleep Off')
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Speed Pill
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = palette.pillSurface,
                        border = BorderStroke(1.dp, palette.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                                val nextIdx = (speeds.indexOfFirst { kotlin.math.abs(it - speed) < 0.05f } + 1) % speeds.size
                                val nextSpeed = speeds[nextIdx]
                                MusicPlayerManager.setSpeed(context, nextSpeed)
                                Toast.makeText(context, "Speed: ${nextSpeed}x", Toast.LENGTH_SHORT).show()
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(text = "Speed", color = palette.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(text = "${speed}x", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }

                    // Audio Boost Pill
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = palette.pillSurface,
                        border = BorderStroke(1.dp, palette.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                MusicPlayerManager.cycleBoostPercent()
                                Toast.makeText(context, "Audio Boost: ${MusicPlayerManager.boostPercent}%", Toast.LENGTH_SHORT).show()
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(text = "Boost", color = palette.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(text = "$boostPercent%", color = palette.sage, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }

                    // Sleep Timer Pill
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = palette.pillSurface,
                        border = BorderStroke(1.dp, palette.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                MusicPlayerManager.cycleSleepTimer(context)
                                val lbl = if (MusicPlayerManager.sleepMinutes == 0) "Off" else "${MusicPlayerManager.sleepMinutes}m"
                                Toast.makeText(context, "Sleep Timer: $lbl", Toast.LENGTH_SHORT).show()
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(text = "Sleep", color = palette.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = if (sleepMinutes == 0) "Off" else "${sleepMinutes}m",
                                    color = palette.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicVisualizerBars(
    isPlaying: Boolean,
    palette: XPlayerPalette
) {
    val transition = rememberInfiniteTransition(label = "eq_bars")
    val anim1 by transition.animateFloat(
        initialValue = 6f,
        targetValue = 17f,
        animationSpec = infiniteRepeatable(tween(460, easing = LinearEasing), AnimRepeatMode.Reverse),
        label = "b1"
    )
    val anim2 by transition.animateFloat(
        initialValue = 16f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(tween(380, easing = LinearEasing), AnimRepeatMode.Reverse),
        label = "b2"
    )
    val anim3 by transition.animateFloat(
        initialValue = 8f,
        targetValue = 18f,
        animationSpec = infiniteRepeatable(tween(520, easing = LinearEasing), AnimRepeatMode.Reverse),
        label = "b3"
    )
    val anim4 by transition.animateFloat(
        initialValue = 17f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(tween(410, easing = LinearEasing), AnimRepeatMode.Reverse),
        label = "b4"
    )
    val anim5 by transition.animateFloat(
        initialValue = 7f,
        targetValue = 15f,
        animationSpec = infiniteRepeatable(tween(490, easing = LinearEasing), AnimRepeatMode.Reverse),
        label = "b5"
    )

    val heights = if (isPlaying) {
        listOf(anim1, anim2, anim3, anim4, anim5)
    } else {
        listOf(5f, 5f, 5f, 5f, 5f)
    }

    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.height(18.dp)
    ) {
        heights.forEachIndexed { idx, h ->
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(h.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (idx % 2 == 0) palette.accent else palette.sage)
            )
        }
    }
}
