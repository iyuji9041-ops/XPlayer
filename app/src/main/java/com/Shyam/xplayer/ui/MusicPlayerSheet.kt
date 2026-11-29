package com.Shyam.xplayer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
        shape = RoundedCornerShape(20.dp),
        color = palette.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, palette.outlineVariant.copy(alpha = 0.7f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable { onOpenFullPlayer() }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(palette.accent.copy(alpha = 0.28f), palette.primaryContainer)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_music),
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${track.artist} • Tap for full controls",
                        color = palette.textSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(onClick = onPrev, modifier = Modifier.size(34.dp)) {
                    Icon(
                        painter = painterResource(android.R.drawable.ic_media_previous),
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
                        painter = painterResource(
                            if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
                        ),
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                    Icon(
                        painter = painterResource(android.R.drawable.ic_media_next),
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
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp),
                color = palette.accent,
                trackColor = palette.outlineVariant.copy(alpha = 0.4f)
            )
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
    val playlist by MusicPlayerManager.playlistFlow.collectAsState()

    val track = currentTrack ?: return

    var positionMs by remember(track.id) { mutableIntStateOf(MusicPlayerManager.getCurrentPosition()) }
    var durationMs by remember(track.id) {
        mutableIntStateOf(MusicPlayerManager.getDuration().coerceAtLeast(track.durationMs.toInt()))
    }
    var isDragging by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }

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
        dragHandle = { BottomSheetDefaults.DragHandle(color = palette.outlineVariant) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: Now Playing label + Queue toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (showQueue) "UP NEXT (${playlist.size})" else "NOW PLAYING",
                    color = palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Speed chip (useful for music & podcasts)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.primaryContainer,
                        modifier = Modifier.clickable {
                            val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                            val nextIdx = (speeds.indexOfFirst { kotlin.math.abs(it - speed) < 0.05f } + 1) % speeds.size
                            MusicPlayerManager.setSpeed(context, speeds[nextIdx])
                        }
                    ) {
                        Text(
                            text = "${speed}x",
                            color = palette.onPrimaryContainer,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (showQueue) palette.accent else palette.surfaceContainerHigh,
                        modifier = Modifier.clickable { showQueue = !showQueue }
                    ) {
                        Text(
                            text = if (showQueue) "Controls" else "Queue",
                            color = if (showQueue) Color.White else palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            if (showQueue) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp, max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(playlist) { index, item ->
                        val active = item.id == track.id && index == MusicPlayerManager.currentIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) palette.cardHighlight else palette.card)
                                .border(
                                    1.dp,
                                    if (active) palette.accent else palette.outlineVariant.copy(alpha = 0.35f),
                                    RoundedCornerShape(14.dp)
                                )
                                .clickable { MusicPlayerManager.playTrack(context, playlist, index) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (active && isPlaying) android.R.drawable.ic_media_pause else R.drawable.ic_music
                                ),
                                contentDescription = null,
                                tint = if (active) palette.accent else palette.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    color = if (active) palette.accent else palette.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.artist,
                                    color = palette.textSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = formatTime(item.durationMs),
                                color = palette.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            } else {
                // Artwork disc card
                Box(
                    modifier = Modifier
                        .size(164.dp)
                        .clip(RoundedCornerShape(32.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    palette.accent.copy(alpha = 0.35f),
                                    palette.primaryContainer
                                )
                            )
                        )
                        .border(1.5.dp, palette.accent.copy(alpha = 0.5f), RoundedCornerShape(32.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_music),
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(64.dp)
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = track.title,
                    color = palette.textPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${track.artist} • ${track.album}",
                    color = palette.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Seekbar + timestamps
                val sliderFraction = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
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
                        inactiveTrackColor = palette.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatTime(positionMs.toLong()),
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                    Text(
                        text = formatTime(durationMs.toLong()),
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Primary transport controls: Shuffle, Prev, -15s, Play/Pause, +15s, Next, Repeat
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { MusicPlayerManager.toggleShuffle() }) {
                        Text(
                            text = if (shuffle) "SHUF ON" else "SHUF",
                            color = if (shuffle) palette.accent else palette.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    IconButton(onClick = { MusicPlayerManager.playPrevious(context) }) {
                        Icon(
                            painter = painterResource(android.R.drawable.ic_media_previous),
                            contentDescription = "Previous",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    IconButton(onClick = { MusicPlayerManager.skipBy(context, -15_000) }) {
                        Text(
                            text = "-15s",
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(palette.accent)
                            .clickable { MusicPlayerManager.togglePlayPause(context) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(
                                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
                            ),
                            contentDescription = "Play/Pause",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }

                    IconButton(onClick = { MusicPlayerManager.skipBy(context, 15_000) }) {
                        Text(
                            text = "+15s",
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    IconButton(onClick = { MusicPlayerManager.playNext(context) }) {
                        Icon(
                            painter = painterResource(android.R.drawable.ic_media_next),
                            contentDescription = "Next",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    TextButton(onClick = { MusicPlayerManager.cycleRepeatMode() }) {
                        val label = when (repeatMode) {
                            RepeatMode.OFF -> "RPT"
                            RepeatMode.ALL -> "ALL"
                            RepeatMode.ONE -> "1"
                        }
                        Text(
                            text = label,
                            color = if (repeatMode != RepeatMode.OFF) palette.accent else palette.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
