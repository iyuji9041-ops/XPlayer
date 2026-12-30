package com.Shyam.xplayer

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.Shyam.xplayer.model.YouTubeAudioQuality
import com.Shyam.xplayer.model.YouTubeSubtitle
import com.Shyam.xplayer.model.YouTubeVideoItem
import com.Shyam.xplayer.service.DownloadJobRequest
import com.Shyam.xplayer.service.MediaDownloadService
import com.Shyam.xplayer.service.SaveFolderChoice
import com.Shyam.xplayer.util.ExtractionEngine
import com.Shyam.xplayer.util.NovaIcons
import com.Shyam.xplayer.util.ThemeManager
import com.Shyam.xplayer.util.XPlayerPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class OnlineStreamActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ThemeManager.applySystemBars(this)

        setContent {
            val palette = ThemeManager.getPalette(this)
            MaterialTheme(colorScheme = palette.colorScheme) {
                OnlineStreamScreen(
                    palette = palette,
                    onBackClick = { finish() },
                    onPlayStream = { url, title ->
                        val intent = Intent(this, PlayerActivity::class.java).apply {
                            putExtra("video_uri", url)
                            putExtra("video_title", title)
                        }
                        startActivity(intent)
                    }
                )
            }
        }
    }
}

private data class PendingDownloadRequest(
    val sourceUrl: String,
    val directStreamUrl: String,
    val title: String,
    val isAudio: Boolean,
    val targetHeight: Int,
    val audioFormat: String,
    val label: String,
    val formatId: String,
    val hasAudioInVideoFormat: Boolean,
    val selectedAudioTracks: List<YouTubeAudioQuality>,
    val selectedSubtitles: List<YouTubeSubtitle>,
    val embedThumbnail: Boolean,
    val trimEnabled: Boolean,
    val trimStartSec: Long,
    val trimEndSec: Long,
    val totalDurationSec: Long,
    val forceKeyframesAtCuts: Boolean,
    val vcodec: String = "",
    val extractorArgs: String = ""
)

private fun formatDurationLabel(totalSec: Long): String {
    val s = totalSec.coerceAtLeast(0L)
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    val rem = s % 60L
    return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, rem)
    else String.format(Locale.US, "%02d:%02d", m, rem)
}

private fun parseTimestampInput(text: String): Long? {
    val clean = text.trim()
    if (clean.isEmpty()) return null
    val parts = clean.split(":").map { it.trim().toLongOrNull() ?: return null }
    return when (parts.size) {
        1 -> parts[0].coerceAtLeast(0L)
        2 -> (parts[0] * 60L + parts[1]).coerceAtLeast(0L)
        3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]).coerceAtLeast(0L)
        else -> null
    }
}

@Composable
fun OnlineStreamScreen(
    palette: XPlayerPalette,
    onBackClick: () -> Unit,
    onPlayStream: (url: String, title: String) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var urlInput by remember { mutableStateOf("") }
    var isAnalyzing by remember { mutableStateOf(false) }
    var analyzedItem by remember { mutableStateOf<YouTubeVideoItem?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Live background download service state
    val serviceState by MediaDownloadService.uiState.collectAsState()

    // Multi-Audio (Dubbed) selection state
    var selectedAudioTracks by remember { mutableStateOf<List<YouTubeAudioQuality>>(emptyList()) }

    // CC / Multiple Subtitles state
    var downloadWithCc by remember { mutableStateOf(false) }
    var selectedSubtitles by remember { mutableStateOf<List<YouTubeSubtitle>>(emptyList()) }

    // Trim / Cut state
    var trimEnabled by remember { mutableStateOf(false) }
    var trimStartSec by remember { mutableLongStateOf(0L) }
    var trimEndSec by remember { mutableLongStateOf(0L) }
    var startTimeField by remember { mutableStateOf("00:00") }
    var endTimeField by remember { mutableStateOf("00:00") }
    var forceKeyframesAtCuts by remember { mutableStateOf(false) }

    // Thumbnail embedding state
    var embedThumbnail by remember { mutableStateOf(true) }

    // OTA Update state
    var isUpdatingEngine by remember { mutableStateOf(false) }
    var otaButtonLabel by remember { mutableStateOf("OTA Update") }
    var engineVersionText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        MediaDownloadService.ensureHistoryLoaded(context)
        withContext(Dispatchers.IO) {
            val ver = ExtractionEngine.getInstalledVersion(context)
            withContext(Dispatchers.Main) {
                engineVersionText = ver
            }
        }
    }

    var selectedCategory by remember { mutableStateOf("ALL") }
    var pendingDownload by remember { mutableStateOf<PendingDownloadRequest?>(null) }
    val queuedAfterNotifPerm = remember { mutableStateListOf<DownloadJobRequest>() }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        val pendingJobs = queuedAfterNotifPerm.toList()
        queuedAfterNotifPerm.clear()
        pendingJobs.forEach { pendingJob ->
            MediaDownloadService.enqueue(context, pendingJob)
        }
        if (pendingJobs.isNotEmpty()) {
            val msg = if (pendingJobs.size == 1) {
                "Background download started: ${pendingJobs.first().title}"
            } else {
                "${pendingJobs.size} background downloads started"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun enqueueBackgroundDownload(
        reqInfo: PendingDownloadRequest,
        folderChoice: SaveFolderChoice,
        customTreeUri: Uri? = null
    ) {
        val job = DownloadJobRequest(
            id = MediaDownloadService.nextJobId(),
            sourceUrl = reqInfo.sourceUrl,
            directStreamUrl = reqInfo.directStreamUrl,
            title = reqInfo.title,
            isAudio = reqInfo.isAudio,
            targetHeight = reqInfo.targetHeight,
            audioFormat = reqInfo.audioFormat,
            label = reqInfo.label,
            formatId = reqInfo.formatId,
            hasAudioInVideoFormat = reqInfo.hasAudioInVideoFormat,
            selectedAudioTracks = reqInfo.selectedAudioTracks,
            selectedSubtitles = reqInfo.selectedSubtitles,
            embedThumbnail = reqInfo.embedThumbnail,
            trimEnabled = reqInfo.trimEnabled,
            trimStartSec = reqInfo.trimStartSec,
            trimEndSec = reqInfo.trimEndSec,
            totalDurationSec = reqInfo.totalDurationSec,
            forceKeyframesAtCuts = reqInfo.forceKeyframesAtCuts,
            folderChoice = folderChoice,
            customTreeUriString = customTreeUri?.toString(),
            vcodec = reqInfo.vcodec,
            extractorArgs = reqInfo.extractorArgs
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            queuedAfterNotifPerm.add(job)
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        MediaDownloadService.enqueue(context, job)
        Toast.makeText(context, "Downloading in background (check notification bar)", Toast.LENGTH_SHORT).show()
    }

    fun pasteFromClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        if (clip != null && clip.itemCount > 0) {
            val text = clip.getItemAt(0).text?.toString()?.trim() ?: ""
            if (text.isNotEmpty()) {
                urlInput = text
                Toast.makeText(context, "Link pasted from clipboard", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
        }
    }

    fun analyzeUrl() {
        val targetUrl = urlInput.trim()
        if (targetUrl.isEmpty()) {
            Toast.makeText(context, "Please paste or enter a URL first", Toast.LENGTH_SHORT).show()
            return
        }

        isAnalyzing = true
        errorMessage = null
        analyzedItem = null
        downloadWithCc = false
        selectedSubtitles = emptyList()
        selectedAudioTracks = emptyList()
        trimEnabled = false
        forceKeyframesAtCuts = false
        embedThumbnail = true

        coroutineScope.launch(Dispatchers.IO) {
            try {
                val item = ExtractionEngine.extract(context, targetUrl)
                withContext(Dispatchers.Main) {
                    isAnalyzing = false
                    analyzedItem = item
                    if (item.subtitles.isNotEmpty()) {
                        selectedSubtitles = listOf(item.subtitles.first())
                    }
                    if (item.dubbedAudioTracks.isNotEmpty()) {
                        val defaultTrack = item.dubbedAudioTracks.firstOrNull { it.isOriginal }
                            ?: item.dubbedAudioTracks.first()
                        selectedAudioTracks = listOf(defaultTrack)
                    }
                    val totalSec = (item.durationMs / 1000L).coerceAtLeast(0L)
                    trimStartSec = 0L
                    trimEndSec = totalSec
                    startTimeField = formatDurationLabel(0L)
                    endTimeField = formatDurationLabel(totalSec)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isAnalyzing = false
                    errorMessage = "Analysis error: ${e.localizedMessage ?: "Could not extract stream. Please check link."}"
                }
            }
        }
    }

    fun triggerOtaUpdate() {
        if (isUpdatingEngine) return
        isUpdatingEngine = true
        otaButtonLabel = "Updating..."
        coroutineScope.launch(Dispatchers.IO) {
            val result = ExtractionEngine.updateEngine(context)
            val ver = ExtractionEngine.getInstalledVersion(context)
            withContext(Dispatchers.Main) {
                isUpdatingEngine = false
                engineVersionText = ver
                val isSuccess = result.contains("successfully", true) || result.contains("up to date", true)
                otaButtonLabel = if (isSuccess) "Up to date" else "Retry OTA"
                Toast.makeText(context, result, Toast.LENGTH_LONG).show()
            }
        }
    }

    val customFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val req = pendingDownload
        pendingDownload = null
        if (treeUri != null && req != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            enqueueBackgroundDownload(req, SaveFolderChoice.CUSTOM_TREE, treeUri)
        }
    }

    pendingDownload?.let { req ->
        AlertDialog(
            onDismissRequest = { pendingDownload = null },
            title = { Text("Choose Download Folder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Where do you want to save '${req.title}'?",
                        fontSize = 13.sp,
                        color = palette.textSecondary
                    )
                    val choices = listOf(
                        SaveFolderChoice.MEDIA_XPLAYER to (if (req.isAudio) "Music / XPlayer" else "Movies / XPlayer"),
                        SaveFolderChoice.DOWNLOADS_XPLAYER to "Download / XPlayer",
                        SaveFolderChoice.DOWNLOADS_ROOT to "Download (Root Folder)"
                    )
                    choices.forEach { (choice, labelText) ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    pendingDownload = null
                                    enqueueBackgroundDownload(req, choice)
                                }
                        ) {
                            Text(
                                text = labelText,
                                color = palette.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.primaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                customFolderPicker.launch(null)
                            }
                    ) {
                        Text(
                            text = "Choose Custom Folder...",
                            color = palette.onPrimaryContainer,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { pendingDownload = null }) { Text("Cancel") }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header Bar
            item {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(palette.surfaceContainerHigh)
                                .border(1.dp, palette.outlineVariant, CircleShape)
                                .clickable { onBackClick() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = NovaIcons.ArrowBack,
                                contentDescription = "Back",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(palette.surfaceContainerHigh)
                                .border(1.dp, palette.outlineVariant, RoundedCornerShape(18.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = NovaIcons.ElectricBolt,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "XPlayer Stream",
                                    color = palette.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    val isUpdated = otaButtonLabel.contains("Up to date")
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (isUpdated) Color(0x2810B981) else palette.surfaceContainerHigh)
                            .border(
                                1.dp,
                                if (isUpdated) Color(0xFF10B981) else palette.outlineVariant,
                                RoundedCornerShape(18.dp)
                            )
                            .clickable(enabled = !isUpdatingEngine) { triggerOtaUpdate() }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isUpdatingEngine) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    color = palette.accent,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = if (isUpdated) NovaIcons.Check else NovaIcons.Refresh,
                                    contentDescription = "OTA Update",
                                    tint = if (isUpdated) Color(0xFF10B981) else palette.accent,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = otaButtonLabel,
                                color = if (isUpdated) Color(0xFF10B981) else palette.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Title & Engine Version
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Stream & Video Downloader",
                        fontSize = 20.sp,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "yt-dlp ($engineVersionText) + FFmpeg • Multi-audio, Trim, CC & Cover Art",
                        fontSize = 12.sp,
                        color = palette.textSecondary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }

            // Link Paste & Analyze Bar
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .clip(RoundedCornerShape(32.dp))
                        .background(palette.surfaceContainerHigh)
                        .border(1.2.dp, palette.outlineVariant, RoundedCornerShape(32.dp))
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable { pasteFromClipboard() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = NovaIcons.ContentPaste,
                                contentDescription = "Paste",
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp)
                        ) {
                            if (urlInput.isEmpty()) {
                                Text(
                                    text = "Paste link (YouTube, Pinterest, Instagram, TikTok...)",
                                    color = palette.textSecondary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = urlInput,
                                onValueChange = { urlInput = it },
                                singleLine = true,
                                textStyle = TextStyle(color = palette.textPrimary, fontSize = 13.5.sp),
                                cursorBrush = SolidColor(palette.accent),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Search
                                ),
                                keyboardActions = KeyboardActions(onSearch = { analyzeUrl() }),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (urlInput.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable { urlInput = "" },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = NovaIcons.Close,
                                    contentDescription = "Clear",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .height(40.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(
                                    Brush.horizontalGradient(listOf(Color(0xFF6366F1), Color(0xFF9333EA)))
                                )
                                .clickable(enabled = !isAnalyzing) { analyzeUrl() }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isAnalyzing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = NovaIcons.Search,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "Analyze",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Supported Platforms
            item {
                val platforms = listOf(
                    "YouTube" to Color(0xFFEF4444),
                    "Pinterest" to Color(0xFFE60023),
                    "Instagram" to Color(0xFFEC4899),
                    "Facebook" to Color(0xFF3B82F6),
                    "TikTok" to Color(0xFFA855F7),
                    "Twitter / X" to Color(0xFFF59E0B),
                    "Direct Link" to Color(0xFF10B981)
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(platforms) { (name, color) ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.card)
                                .border(1.dp, palette.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(text = name, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            // Active Background Download Card
            if (serviceState.isDownloading && serviceState.activeJob != null) {
                val activeJob = serviceState.activeJob!!
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(palette.cardHighlight)
                            .border(1.dp, palette.accent, RoundedCornerShape(18.dp))
                            .padding(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = palette.accent,
                                        strokeWidth = 2.dp
                                    )
                                    Text(
                                        text = if (serviceState.queuedCount > 0) {
                                            "Downloading (+${serviceState.queuedCount} queued)"
                                        } else {
                                            "Downloading in background"
                                        },
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0x28F43F5E),
                                    border = BorderStroke(1.dp, Color(0x66F43F5E)),
                                    modifier = Modifier.clickable { MediaDownloadService.cancelActive(context) }
                                ) {
                                    Text(
                                        text = "Cancel",
                                        color = Color(0xFFF43F5E),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = { serviceState.progressPercent },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = palette.accent,
                                trackColor = palette.outlineVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${activeJob.title} (${MediaDownloadService.buildFeatureBadge(activeJob)})",
                                    color = palette.textSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = serviceState.progressText,
                                    color = palette.accent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            // Analyzing Card
            item {
                AnimatedVisibility(visible = isAnalyzing) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(palette.card)
                            .border(1.dp, palette.outlineVariant, RoundedCornerShape(20.dp))
                            .padding(16.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "Extracting streams, dubbed audio, chapters & captions...",
                                color = palette.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = palette.accent,
                                trackColor = palette.outlineVariant
                            )
                        }
                    }
                }
            }

            // Error Card
            item {
                AnimatedVisibility(visible = errorMessage != null && !isAnalyzing) {
                    errorMessage?.let { err ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0x28F43F5E))
                                .border(1.dp, Color(0x66F43F5E), RoundedCornerShape(16.dp))
                                .padding(14.dp)
                        ) {
                            Text(text = err, color = palette.textPrimary, fontSize = 13.sp)
                        }
                    }
                }
            }

            // Analyzed Video Result Card
            item {
                AnimatedVisibility(visible = analyzedItem != null && !isAnalyzing) {
                    analyzedItem?.let { item ->
                        val totalDurationSec = (item.durationMs / 1000L).coerceAtLeast(0L)
                        val defaultMergeAudio = item.audioQualities.firstOrNull { it.isOriginal && it.format == "M4A" }
                            ?: item.audioQualities.firstOrNull { it.format == "M4A" }
                            ?: item.audioQualities.firstOrNull()
                        val defaultAudioSize = defaultMergeAudio?.approximateSizeBytes ?: 0L
                        val selectedAudioSize = selectedAudioTracks.sumOf { it.approximateSizeBytes }
                        val trimRatio = if (trimEnabled && totalDurationSec > 0L && trimEndSec > trimStartSec) {
                            (trimEndSec - trimStartSec).toDouble() / totalDurationSec.toDouble()
                        } else 1.0

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(palette.card)
                                .border(1.dp, palette.outlineVariant, RoundedCornerShape(22.dp))
                                .padding(16.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                if (item.thumbnailUrl.isNotBlank()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(190.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color(0xFF0C0D12))
                                    ) {
                                        AsyncImage(
                                            model = item.thumbnailUrl,
                                            contentDescription = "Video Thumbnail",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        if (item.hasMultiAudio) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .padding(8.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color(0xCC6366F1))
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            ) {
                                                Text(
                                                    text = "${item.dubbedAudioTracks.size} Audio Languages",
                                                    color = Color.White,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                        if (item.durationMs > 0L) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(8.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color(0xCC000000))
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = formatDurationLabel(totalDurationSec),
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }

                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = item.author.ifEmpty { "STREAM LINK" }.uppercase(),
                                        color = palette.accent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = item.title,
                                        color = palette.textPrimary,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                // 1. Dubbed / Multi-Audio Track Picker
                                if (item.dubbedAudioTracks.isNotEmpty()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(palette.surfaceContainerHigh)
                                            .border(
                                                1.dp,
                                                if (selectedAudioTracks.size > 1) palette.accent else palette.outlineVariant,
                                                RoundedCornerShape(14.dp)
                                            )
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(
                                                    imageVector = NovaIcons.Language,
                                                    contentDescription = null,
                                                    tint = palette.accent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Column {
                                                    Text(
                                                        text = if (item.hasMultiAudio) {
                                                            "Audio Languages (${selectedAudioTracks.size}/${item.dubbedAudioTracks.size})"
                                                        } else {
                                                            "Audio Language"
                                                        },
                                                        color = palette.textPrimary,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                    Text(
                                                        text = if (item.hasMultiAudio) {
                                                            "Pick 1 or multiple dubs • Switch track while playing"
                                                        } else {
                                                            "Audio track language included in video"
                                                        },
                                                        color = palette.textSecondary,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                            }
                                            if (item.dubbedAudioTracks.size > 1) {
                                                val allSelected = selectedAudioTracks.size == item.dubbedAudioTracks.size
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = if (allSelected) palette.primaryContainer else palette.card,
                                                    border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.6f)),
                                                    modifier = Modifier.clickable {
                                                        selectedAudioTracks = if (allSelected) {
                                                            listOf(
                                                                item.dubbedAudioTracks.firstOrNull { it.isOriginal }
                                                                    ?: item.dubbedAudioTracks.first()
                                                            )
                                                        } else {
                                                            item.dubbedAudioTracks
                                                        }
                                                    }
                                                ) {
                                                    Text(
                                                        text = if (allSelected) "Original Only" else "Select All",
                                                        color = palette.accent,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }

                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(item.dubbedAudioTracks) { track ->
                                                val isSel = selectedAudioTracks.any {
                                                    it.languageCode.equals(track.languageCode, ignoreCase = true)
                                                }
                                                val mb = if (track.approximateSizeBytes > 0L) {
                                                    String.format(Locale.US, " (%.1f MB)", track.approximateSizeBytes / (1024.0 * 1024.0))
                                                } else ""
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (isSel) palette.primaryContainer else palette.card,
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (isSel) palette.accent else palette.outlineVariant
                                                    ),
                                                    modifier = Modifier.clickable {
                                                        selectedAudioTracks = if (isSel) {
                                                            val remaining = selectedAudioTracks.filterNot {
                                                                it.languageCode.equals(track.languageCode, ignoreCase = true)
                                                            }
                                                            remaining.ifEmpty { listOf(track) }
                                                        } else {
                                                            selectedAudioTracks + track
                                                        }
                                                    }
                                                ) {
                                                    Text(
                                                        text = "${track.languageLabel}$mb",
                                                        color = if (isSel) palette.onPrimaryContainer else palette.textSecondary,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // 2. Closed Captions (CC) Multi-Language Selector
                                if (item.subtitles.isNotEmpty()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(palette.surfaceContainerHigh)
                                            .border(
                                                1.dp,
                                                if (downloadWithCc) palette.accent else palette.outlineVariant,
                                                RoundedCornerShape(14.dp)
                                            )
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Download with Subtitles (CC)",
                                                    color = palette.textPrimary,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    text = "Select 1 or more CC languages • Embedded in video",
                                                    color = palette.textSecondary,
                                                    fontSize = 11.sp
                                                )
                                            }
                                            Switch(
                                                checked = downloadWithCc,
                                                onCheckedChange = {
                                                    downloadWithCc = it
                                                    if (it && selectedSubtitles.isEmpty() && item.subtitles.isNotEmpty()) {
                                                        selectedSubtitles = listOf(item.subtitles.first())
                                                    }
                                                }
                                            )
                                        }

                                        if (downloadWithCc) {
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                items(item.subtitles) { sub ->
                                                    val isSel = selectedSubtitles.any { it.languageCode == sub.languageCode }
                                                    Surface(
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = if (isSel) palette.primaryContainer else palette.card,
                                                        border = BorderStroke(
                                                            1.dp,
                                                            if (isSel) palette.accent else palette.outlineVariant
                                                        ),
                                                        modifier = Modifier.clickable {
                                                            selectedSubtitles = if (isSel) {
                                                                val remaining = selectedSubtitles.filterNot { it.languageCode == sub.languageCode }
                                                                remaining.ifEmpty { listOf(sub) }
                                                            } else {
                                                                selectedSubtitles + sub
                                                            }
                                                        }
                                                    ) {
                                                        Text(
                                                            text = sub.language,
                                                            color = if (isSel) palette.onPrimaryContainer else palette.textSecondary,
                                                            fontSize = 11.5.sp,
                                                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // 3. Trim / Cut Favorite Segment Option
                                if (totalDurationSec >= 2L) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(palette.surfaceContainerHigh)
                                            .border(
                                                1.dp,
                                                if (trimEnabled) palette.accent else palette.outlineVariant,
                                                RoundedCornerShape(14.dp)
                                            )
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(
                                                    imageVector = NovaIcons.ContentCut,
                                                    contentDescription = null,
                                                    tint = palette.accent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Column {
                                                    Text(
                                                        text = "Trim / Cut Favorite Part",
                                                        color = palette.textPrimary,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                    Text(
                                                        text = if (trimEnabled) {
                                                            val clipSec = (trimEndSec - trimStartSec).coerceAtLeast(1L)
                                                            "Clip: ${formatDurationLabel(trimStartSec)} → ${formatDurationLabel(trimEndSec)} (${formatDurationLabel(clipSec)})"
                                                        } else {
                                                            "Download full video or cut a specific clip"
                                                        },
                                                        color = if (trimEnabled) palette.accent else palette.textSecondary,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                            }
                                            Switch(
                                                checked = trimEnabled,
                                                onCheckedChange = { enabled ->
                                                    trimEnabled = enabled
                                                    if (enabled && trimEndSec <= trimStartSec) {
                                                        trimStartSec = 0L
                                                        trimEndSec = totalDurationSec
                                                        startTimeField = formatDurationLabel(0L)
                                                        endTimeField = formatDurationLabel(totalDurationSec)
                                                    }
                                                }
                                            )
                                        }

                                        if (trimEnabled) {
                                            RangeSlider(
                                                value = trimStartSec.toFloat()..trimEndSec.toFloat(),
                                                onValueChange = { range ->
                                                    val s = range.start.toLong().coerceIn(0L, (totalDurationSec - 1L).coerceAtLeast(0L))
                                                    val e = range.endInclusive.toLong().coerceIn((s + 1L).coerceAtMost(totalDurationSec), totalDurationSec)
                                                    trimStartSec = s
                                                    trimEndSec = e
                                                    startTimeField = formatDurationLabel(s)
                                                    endTimeField = formatDurationLabel(e)
                                                },
                                                valueRange = 0f..totalDurationSec.toFloat(),
                                                colors = SliderDefaults.colors(
                                                    thumbColor = palette.accent,
                                                    activeTrackColor = palette.accent,
                                                    inactiveTrackColor = palette.outlineVariant
                                                )
                                            )

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                val startParsed = parseTimestampInput(startTimeField)
                                                val startInvalid = startParsed == null || startParsed !in 0L until trimEndSec
                                                OutlinedTextField(
                                                    value = startTimeField,
                                                    onValueChange = { txt ->
                                                        startTimeField = txt
                                                        parseTimestampInput(txt)?.let { sec ->
                                                            if (sec in 0L until trimEndSec) {
                                                                trimStartSec = sec
                                                            }
                                                        }
                                                    },
                                                    isError = startInvalid,
                                                    label = { Text(if (startInvalid) "Invalid start" else "Start (MM:SS)", fontSize = 10.sp) },
                                                    singleLine = true,
                                                    modifier = Modifier.weight(1f),
                                                    textStyle = TextStyle(fontSize = 13.sp, color = palette.textPrimary)
                                                )
                                                val endParsed = parseTimestampInput(endTimeField)
                                                val endInvalid = endParsed == null || endParsed !in (trimStartSec + 1L)..totalDurationSec
                                                OutlinedTextField(
                                                    value = endTimeField,
                                                    onValueChange = { txt ->
                                                        endTimeField = txt
                                                        parseTimestampInput(txt)?.let { sec ->
                                                            if (sec in (trimStartSec + 1L)..totalDurationSec) {
                                                                trimEndSec = sec
                                                            }
                                                        }
                                                    },
                                                    isError = endInvalid,
                                                    label = { Text(if (endInvalid) "Invalid end" else "End (MM:SS)", fontSize = 10.sp) },
                                                    singleLine = true,
                                                    modifier = Modifier.weight(1f),
                                                    textStyle = TextStyle(fontSize = 13.sp, color = palette.textPrimary)
                                                )
                                            }

                                            if (item.chapters.isNotEmpty()) {
                                                Text(
                                                    text = "Quick Chapters",
                                                    color = palette.textSecondary,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    items(item.chapters) { ch ->
                                                        val chSelected = trimStartSec == ch.startSec && trimEndSec == ch.endSec.coerceAtMost(totalDurationSec)
                                                        Surface(
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = if (chSelected) palette.primaryContainer else palette.card,
                                                            border = BorderStroke(
                                                                1.dp,
                                                                if (chSelected) palette.accent else palette.outlineVariant
                                                            ),
                                                            modifier = Modifier.clickable {
                                                                val s = ch.startSec.coerceIn(0L, (totalDurationSec - 1L).coerceAtLeast(0L))
                                                                val e = ch.endSec.coerceIn((s + 1L).coerceAtMost(totalDurationSec), totalDurationSec)
                                                                trimStartSec = s
                                                                trimEndSec = e
                                                                startTimeField = formatDurationLabel(s)
                                                                endTimeField = formatDurationLabel(e)
                                                            }
                                                        ) {
                                                            Text(
                                                                text = "${ch.title} (${formatDurationLabel(ch.startSec)})",
                                                                color = if (chSelected) palette.onPrimaryContainer else palette.textSecondary,
                                                                fontSize = 11.sp,
                                                                maxLines = 1,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "Frame-accurate cut",
                                                        color = palette.textPrimary,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    Text(
                                                        text = "Exact start/end timestamp (takes longer)",
                                                        color = palette.textSecondary,
                                                        fontSize = 10.5.sp
                                                    )
                                                }
                                                Checkbox(
                                                    checked = forceKeyframesAtCuts,
                                                    onCheckedChange = { forceKeyframesAtCuts = it }
                                                )
                                            }
                                        }
                                    }
                                }

                                // 4. Embed Video Thumbnail Option
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(palette.surfaceContainerHigh)
                                        .border(
                                            1.dp,
                                            if (embedThumbnail) palette.accent.copy(alpha = 0.5f) else palette.outlineVariant,
                                            RoundedCornerShape(14.dp)
                                        )
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = NovaIcons.Image,
                                            contentDescription = null,
                                            tint = palette.accent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column {
                                            Text(
                                                text = "Download with Thumbnail Cover",
                                                color = palette.textPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = "Embeds thumbnail art directly in MP4/M4A/MP3",
                                                color = palette.textSecondary,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                    Switch(
                                        checked = embedThumbnail,
                                        onCheckedChange = { embedThumbnail = it }
                                    )
                                }

                                // Stream Filter Tabs
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(
                                        "ALL" to "All Streams",
                                        "VIDEO" to "Video Only",
                                        "AUDIO" to "Audio / Dubs"
                                    ).forEach { (catId, catLabel) ->
                                        val isSelected = selectedCategory == catId
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (isSelected) palette.primaryContainer else palette.surfaceContainerHigh)
                                                .border(
                                                    1.dp,
                                                    if (isSelected) palette.accent else palette.outlineVariant,
                                                    RoundedCornerShape(12.dp)
                                                )
                                                .clickable { selectedCategory = catId }
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = catLabel,
                                                fontSize = 12.sp,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                color = if (isSelected) palette.onPrimaryContainer else palette.textSecondary
                                            )
                                        }
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (selectedCategory == "ALL" || selectedCategory == "VIDEO") {
                                        item.videoQualities.forEach { vq ->
                                            val rawAdjustedBytes = when {
                                                selectedAudioTracks.isNotEmpty() && !vq.hasAudio && vq.approximateSizeBytes > 0L ->
                                                    (vq.approximateSizeBytes - defaultAudioSize + selectedAudioSize).coerceAtLeast(selectedAudioSize)
                                                selectedAudioTracks.size > 1 && vq.approximateSizeBytes > 0L ->
                                                    vq.approximateSizeBytes + selectedAudioSize
                                                else -> vq.approximateSizeBytes
                                            }
                                            val displayedBytes = if (trimEnabled && rawAdjustedBytes > 0L && trimRatio < 1.0) {
                                                (rawAdjustedBytes * trimRatio).toLong().coerceAtLeast(100_000L)
                                            } else rawAdjustedBytes

                                            val usesOpusAudio = selectedAudioTracks.any {
                                                it.format.equals("OPUS", true) || it.format.equals("WEBM", true) || it.acodec.contains("opus", true)
                                            }
                                            val usesNonMp4Video = vq.vcodec.startsWith("vp", true) || vq.vcodec.startsWith("av01", true)
                                            val containerBadge = if (!vq.hasAudio && (usesOpusAudio || usesNonMp4Video)) "MKV" else vq.format

                                            StreamOptionRow(
                                                palette = palette,
                                                label = vq.qualityLabel,
                                                format = containerBadge,
                                                sizeBytes = displayedBytes,
                                                isExactSize = vq.isExactSize && !trimEnabled && selectedAudioTracks.size <= 1,
                                                isAudio = false,
                                                onPlay = {
                                                    if (!vq.hasAudio && item.streamUrl.isNotBlank() && item.streamUrl != vq.streamUrl) {
                                                        Toast.makeText(
                                                            context,
                                                            "Playing preview with audio (download merges full ${vq.qualityLabel})",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                        onPlayStream(item.streamUrl, item.title)
                                                    } else {
                                                        onPlayStream(vq.streamUrl, item.title)
                                                    }
                                                },
                                                onDownload = {
                                                    pendingDownload = PendingDownloadRequest(
                                                        sourceUrl = item.sourceUrl,
                                                        directStreamUrl = vq.streamUrl,
                                                        title = item.title,
                                                        isAudio = false,
                                                        targetHeight = vq.height,
                                                        audioFormat = "",
                                                        label = vq.qualityLabel,
                                                        formatId = vq.formatId,
                                                        hasAudioInVideoFormat = vq.hasAudio,
                                                        selectedAudioTracks = selectedAudioTracks,
                                                        selectedSubtitles = if (downloadWithCc) selectedSubtitles else emptyList(),
                                                        embedThumbnail = embedThumbnail,
                                                        trimEnabled = trimEnabled,
                                                        trimStartSec = trimStartSec,
                                                        trimEndSec = trimEndSec,
                                                        totalDurationSec = totalDurationSec,
                                                        forceKeyframesAtCuts = forceKeyframesAtCuts,
                                                        vcodec = vq.vcodec,
                                                        extractorArgs = item.extractorArgs
                                                    )
                                                }
                                            )
                                        }
                                    }

                                    if (selectedCategory == "ALL" || selectedCategory == "AUDIO") {
                                        item.audioQualities.forEach { aq ->
                                            val ext = if (aq.format.contains("mp3", true)) "mp3" else "m4a"
                                            val displayedBytes = if (trimEnabled && aq.approximateSizeBytes > 0L && trimRatio < 1.0) {
                                                (aq.approximateSizeBytes * trimRatio).toLong().coerceAtLeast(50_000L)
                                            } else aq.approximateSizeBytes

                                            StreamOptionRow(
                                                palette = palette,
                                                label = aq.qualityLabel,
                                                format = aq.format,
                                                sizeBytes = displayedBytes,
                                                isExactSize = aq.isExactSize && !trimEnabled,
                                                isAudio = true,
                                                onPlay = { onPlayStream(aq.streamUrl, "${item.title} (${aq.languageLabel.ifBlank { "Audio" }})") },
                                                onDownload = {
                                                    pendingDownload = PendingDownloadRequest(
                                                        sourceUrl = item.sourceUrl,
                                                        directStreamUrl = aq.streamUrl,
                                                        title = if (aq.languageLabel.isNotBlank() && item.hasMultiAudio) {
                                                            "${item.title} [${aq.languageLabel.substringBefore(" (")}]"
                                                        } else item.title,
                                                        isAudio = true,
                                                        targetHeight = 0,
                                                        audioFormat = ext,
                                                        label = aq.qualityLabel,
                                                        formatId = aq.formatId,
                                                        hasAudioInVideoFormat = true,
                                                        selectedAudioTracks = listOf(aq),
                                                        selectedSubtitles = emptyList(),
                                                        embedThumbnail = embedThumbnail,
                                                        trimEnabled = trimEnabled,
                                                        trimStartSec = trimStartSec,
                                                        trimEndSec = trimEndSec,
                                                        totalDurationSec = totalDurationSec,
                                                        forceKeyframesAtCuts = forceKeyframesAtCuts,
                                                        extractorArgs = item.extractorArgs
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Recent Downloads Card
            if (serviceState.recentDownloads.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "RECENT DOWNLOADS",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textSecondary,
                            letterSpacing = 0.8.sp
                        )
                        serviceState.recentDownloads.forEach { rd ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(palette.card)
                                    .border(1.dp, palette.outlineVariant, RoundedCornerShape(14.dp))
                                    .clickable(enabled = rd.isSuccess && !rd.savedUriString.isNullOrBlank()) {
                                        rd.savedUriString?.let { onPlayStream(it, rd.title) }
                                    }
                                    .padding(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = rd.title,
                                            color = palette.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${rd.format} • ${rd.status}",
                                            color = if (rd.isSuccess) Color(0xFF10B981) else palette.accent,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Icon(
                                        imageVector = if (rd.isSuccess) NovaIcons.PlayArrow else NovaIcons.Download,
                                        contentDescription = null,
                                        tint = if (rd.isSuccess) Color(0xFF10B981) else palette.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }
}

@Composable
fun StreamOptionRow(
    palette: XPlayerPalette,
    label: String,
    format: String,
    sizeBytes: Long,
    isExactSize: Boolean,
    isAudio: Boolean,
    onPlay: () -> Unit,
    onDownload: () -> Unit
) {
    val sizeText = when {
        sizeBytes <= 0L -> "Stream Size Unknown"
        isExactSize -> String.format(Locale.US, "%.1f MB (Exact)", sizeBytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "~%.1f MB", sizeBytes / (1024.0 * 1024.0))
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surfaceContainerHigh)
            .border(1.dp, palette.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = label,
                        color = palette.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isAudio) Color(0x2806B6D4) else Color(0x28A855F7))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = format,
                            color = if (isAudio) Color(0xFF06B6D4) else Color(0xFFA855F7),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = sizeText,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(17.dp))
                        .background(Color(0x256366F1))
                        .border(1.dp, Color(0x666366F1), RoundedCornerShape(17.dp))
                        .clickable { onPlay() }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = NovaIcons.PlayArrow,
                            contentDescription = "Play",
                            tint = Color(0xFF818CF8),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Play",
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(17.dp))
                        .background(Color(0x2510B981))
                        .border(1.dp, Color(0x6610B981), RoundedCornerShape(17.dp))
                        .clickable { onDownload() }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = NovaIcons.Download,
                            contentDescription = "Download",
                            tint = Color(0xFF10B981),
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Download",
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
