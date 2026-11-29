package com.Shyam.xplayer

import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import coil.compose.AsyncImage
import com.Shyam.xplayer.model.YouTubeSubtitle
import com.Shyam.xplayer.model.YouTubeVideoItem
import com.Shyam.xplayer.util.ExtractionEngine
import com.Shyam.xplayer.util.NovaIcons
import com.Shyam.xplayer.util.ThemeManager
import com.Shyam.xplayer.util.XPlayerPalette
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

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

data class RecentDownload(
    val title: String,
    val format: String,
    val status: String,
    val isSuccess: Boolean = false,
    val time: Long = System.currentTimeMillis()
)

private enum class SaveFolderChoice {
    MEDIA_XPLAYER,
    DOWNLOADS_XPLAYER,
    DOWNLOADS_ROOT,
    CUSTOM_TREE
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
    val subtitleToDownload: YouTubeSubtitle?
)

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

    // Download state
    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgressText by remember { mutableStateOf("") }
    var downloadPercent by remember { mutableFloatStateOf(0f) }
    var downloadingTitle by remember { mutableStateOf("") }

    // CC / Subtitle download state
    var downloadWithCc by remember { mutableStateOf(false) }
    var selectedSubtitle by remember { mutableStateOf<YouTubeSubtitle?>(null) }

    // OTA Update state
    var isUpdatingEngine by remember { mutableStateOf(false) }
    var otaButtonLabel by remember { mutableStateOf("OTA Update") }
    var engineVersionText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val ver = ExtractionEngine.getInstalledVersion(context)
            withContext(Dispatchers.Main) {
                engineVersionText = ver
            }
        }
    }

    var selectedCategory by remember { mutableStateOf("ALL") }
    val recentDownloads = remember { mutableStateListOf<RecentDownload>() }
    var pendingDownload by remember { mutableStateOf<PendingDownloadRequest?>(null) }

    fun resolvePrimaryTreePath(treeUri: Uri): File? {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            if (docId.startsWith("primary:")) {
                val rel = docId.removePrefix("primary:").trimStart('/')
                if (rel.isEmpty()) Environment.getExternalStorageDirectory()
                else File(Environment.getExternalStorageDirectory(), rel)
            } else null
        } catch (_: Exception) {
            null
        }
    }

    fun saveFileToChosenFolder(
        srcFile: File,
        displayName: String,
        isAudio: Boolean,
        folderChoice: SaveFolderChoice,
        customTreeUri: Uri? = null,
        subtitleFile: File? = null
    ): String? {
        val mime = if (isAudio) {
            if (displayName.endsWith(".mp3", true)) "audio/mpeg" else "audio/mp4"
        } else {
            "video/mp4"
        }

        // Handle Custom SAF Folder
        if (folderChoice == SaveFolderChoice.CUSTOM_TREE && customTreeUri != null) {
            val resolvedDir = resolvePrimaryTreePath(customTreeUri)
            if (resolvedDir != null && (resolvedDir.exists() || resolvedDir.mkdirs()) && resolvedDir.canWrite()) {
                val dest = File(resolvedDir, displayName)
                srcFile.copyTo(dest, overwrite = true)
                if (subtitleFile != null && subtitleFile.exists()) {
                    val subName = displayName.substringBeforeLast('.') + "." + subtitleFile.extension
                    subtitleFile.copyTo(File(resolvedDir, subName), overwrite = true)
                }
                context.getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
                    .edit().putString("custom_download_path", resolvedDir.absolutePath).apply()
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), null, null)
                return resolvedDir.name.ifBlank { "Custom Folder" }
            }

            // Fallback to SAF DocumentsContract write
            return try {
                val parentDocId = DocumentsContract.getTreeDocumentId(customTreeUri)
                val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(customTreeUri, parentDocId)
                val createdUri = DocumentsContract.createDocument(context.contentResolver, parentDocUri, mime, displayName)
                if (createdUri != null) {
                    context.contentResolver.openOutputStream(createdUri)?.use { out ->
                        srcFile.inputStream().use { inp -> inp.copyTo(out) }
                    }
                    if (subtitleFile != null && subtitleFile.exists()) {
                        val subName = displayName.substringBeforeLast('.') + "." + subtitleFile.extension
                        val subUri = DocumentsContract.createDocument(context.contentResolver, parentDocUri, "application/x-subrip", subName)
                        if (subUri != null) {
                            context.contentResolver.openOutputStream(subUri)?.use { out ->
                                subtitleFile.inputStream().use { inp -> inp.copyTo(out) }
                            }
                        }
                    }
                    "Custom Folder"
                } else null
            } catch (e: Exception) {
                Log.w("OnlineStream", "SAF save error: ${e.message}")
                null
            }
        }

        // Single preset folder — NEVER duplicate to a second folder!
        val relPath = when (folderChoice) {
            SaveFolderChoice.MEDIA_XPLAYER -> if (isAudio) "Music/XPlayer" else "Movies/XPlayer"
            SaveFolderChoice.DOWNLOADS_XPLAYER -> "Download/XPlayer"
            SaveFolderChoice.DOWNLOADS_ROOT -> "Download"
            SaveFolderChoice.CUSTOM_TREE -> "Download/XPlayer"
        }

        return try {
            val targetDir = when (folderChoice) {
                SaveFolderChoice.MEDIA_XPLAYER -> File(
                    Environment.getExternalStoragePublicDirectory(
                        if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
                    ),
                    "XPlayer"
                )
                SaveFolderChoice.DOWNLOADS_XPLAYER -> File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "XPlayer"
                )
                SaveFolderChoice.DOWNLOADS_ROOT -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                SaveFolderChoice.CUSTOM_TREE -> File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "XPlayer"
                )
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager())
            ) {
                val collection = when (folderChoice) {
                    SaveFolderChoice.DOWNLOADS_XPLAYER, SaveFolderChoice.DOWNLOADS_ROOT ->
                        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    else -> if (isAudio) {
                        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    } else {
                        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    }
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(collection, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        srcFile.inputStream().use { inp -> inp.copyTo(out) }
                    }
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)

                    if (subtitleFile != null && subtitleFile.exists()) {
                        val subName = displayName.substringBeforeLast('.') + "." + subtitleFile.extension
                        val subValues = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, subName)
                            put(MediaStore.MediaColumns.MIME_TYPE, "application/x-subrip")
                            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                        }
                        context.contentResolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), subValues)?.let { subUri ->
                            context.contentResolver.openOutputStream(subUri)?.use { out ->
                                subtitleFile.inputStream().use { inp -> inp.copyTo(out) }
                            }
                        }
                    }
                    return relPath
                }
            }

            if (!targetDir.exists()) targetDir.mkdirs()
            val dest = File(targetDir, displayName)
            srcFile.copyTo(dest, overwrite = true)
            if (subtitleFile != null && subtitleFile.exists()) {
                val subName = displayName.substringBeforeLast('.') + "." + subtitleFile.extension
                subtitleFile.copyTo(File(targetDir, subName), overwrite = true)
            }
            MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), null, null)
            relPath
        } catch (e: Exception) {
            Log.w("OnlineStream", "Saving media error: ${e.message}")
            null
        }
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
        selectedSubtitle = null

        coroutineScope.launch(Dispatchers.IO) {
            try {
                val item = ExtractionEngine.extract(context, targetUrl)
                withContext(Dispatchers.Main) {
                    isAnalyzing = false
                    analyzedItem = item
                    if (item.subtitles.isNotEmpty()) {
                        selectedSubtitle = item.subtitles.first()
                    }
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
                otaButtonLabel = if (result.contains("error", true)) "Retry OTA" else "Up to date"
                Toast.makeText(context, result, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun startDownload(
        reqInfo: PendingDownloadRequest,
        folderChoice: SaveFolderChoice,
        customTreeUri: Uri? = null
    ) {
        val sourceUrl = reqInfo.sourceUrl
        val directStreamUrl = reqInfo.directStreamUrl
        val title = reqInfo.title
        val isAudio = reqInfo.isAudio
        val targetHeight = reqInfo.targetHeight
        val audioFormat = reqInfo.audioFormat
        val label = reqInfo.label
        val formatId = reqInfo.formatId
        val hasAudioInVideoFormat = reqInfo.hasAudioInVideoFormat
        val subtitleToDownload = reqInfo.subtitleToDownload

        if (isDownloading) {
            Toast.makeText(context, "A download is already running. Please wait.", Toast.LENGTH_SHORT).show()
            return
        }

        val sanitizedBase = title
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .take(55)
            .ifBlank { "XPlayer_${System.currentTimeMillis()}" }
        val ext = if (isAudio) (if (audioFormat.contains("mp3", true)) "mp3" else "m4a") else "mp4"
        val fileName = "$sanitizedBase.$ext"

        isDownloading = true
        downloadPercent = 0f
        downloadProgressText = "Preparing..."
        downloadingTitle = if (subtitleToDownload != null && !isAudio) {
            "$title ($label + CC)"
        } else {
            "$title ($label)"
        }

        recentDownloads.add(0, RecentDownload(title = title, format = label, status = "Downloading..."))
        Toast.makeText(context, "Download started: $fileName", Toast.LENGTH_SHORT).show()

        coroutineScope.launch(Dispatchers.IO) {
            val tempRoot = File(context.cacheDir, "xplayer_downloads").apply { if (!exists()) mkdirs() }
            val jobDir = File(tempRoot, "job_${System.currentTimeMillis()}").apply { mkdirs() }
            var lastErrorMsg = ""

            try {
                ExtractionEngine.ensureInitialized(context)

                val targetUrl = sourceUrl.ifBlank { directStreamUrl }
                var downloadedMediaFile: File? = null
                var downloadedSubFile: File? = null

                // 1. Primary native yt-dlp + FFmpeg execution inside isolated jobDir
                try {
                    val request = YoutubeDLRequest(targetUrl).apply {
                        addOption("-o", "${jobDir.absolutePath}/media.%(ext)s")
                        addOption("--no-mtime")
                        addOption("--no-playlist")
                        addOption("--socket-timeout", "30")
                        addOption("--retries", "3")
                        addOption("--fragment-retries", "3")
                        addOption("--user-agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                        addOption("--no-check-certificates")
                        addOption("--geo-bypass")

                        if (isAudio) {
                            addOption("-x")
                            val targetAudioExt = if (audioFormat.contains("mp3", true)) "mp3" else "m4a"
                            addOption("--audio-format", targetAudioExt)
                            addOption("--audio-quality", "0")
                            if (formatId.isNotBlank() && !formatId.equals("mp3", true) && !formatId.equals("m4a", true)) {
                                addOption("-f", "$formatId/bestaudio/best")
                            } else {
                                addOption("-f", "bestaudio/best")
                            }
                        } else {
                            val formatExpr = when {
                                formatId.isNotBlank() && hasAudioInVideoFormat ->
                                    "$formatId/best[height<=$targetHeight]/best"
                                formatId.isNotBlank() && !hasAudioInVideoFormat ->
                                    "$formatId+bestaudio[ext=m4a]/$formatId+bestaudio/bestvideo[height<=$targetHeight]+bestaudio/best[height<=$targetHeight]/best"
                                targetHeight > 0 ->
                                    "bestvideo[height<=$targetHeight][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=$targetHeight]+bestaudio/best[height<=$targetHeight]/best"
                                else ->
                                    "bestvideo[ext=mp4]+bestaudio[ext=m4a]/bestvideo+bestaudio/best"
                            }
                            addOption("-f", formatExpr)
                            addOption("--merge-output-format", "mp4")

                            if (subtitleToDownload != null) {
                                addOption("--write-subs")
                                addOption("--write-auto-subs")
                                addOption("--sub-langs", subtitleToDownload.languageCode)
                                addOption("--convert-subs", "srt")
                                addOption("--embed-subs")
                            }
                        }
                    }

                    YoutubeDL.getInstance().execute(request, "dl_${System.currentTimeMillis()}") { progress, _, line ->
                        if (!line.isNullOrBlank() && line.contains("ERROR:", ignoreCase = true)) {
                            lastErrorMsg = line.substringAfter("ERROR:").trim()
                        }
                        coroutineScope.launch(Dispatchers.Main) {
                            if (progress >= 0f) {
                                downloadPercent = (progress / 100f).coerceIn(0f, 1f)
                            }
                            val speedPart = if (!line.isNullOrBlank() && line.contains("at")) {
                                " at " + line.substringAfter("at").substringBefore("ETA").trim()
                            } else ""
                            downloadProgressText = if (progress >= 0f) {
                                "${progress.toInt()}%$speedPart"
                            } else {
                                "Processing with FFmpeg..."
                            }
                        }
                    }

                    val produced = jobDir.listFiles()?.toList().orEmpty()
                    downloadedMediaFile = produced.firstOrNull { f ->
                        f.isFile && f.length() > 0L && f.extension.lowercase() in setOf("mp4", "mkv", "webm", "m4a", "mp3", "opus")
                    }
                    downloadedSubFile = produced.firstOrNull { f ->
                        f.isFile && f.length() > 0L && f.extension.lowercase() in setOf("srt", "vtt")
                    }
                } catch (ytdlError: Throwable) {
                    Log.w("OnlineStream", "yt-dlp download note: ${ytdlError.message}")
                    if (lastErrorMsg.isBlank()) {
                        lastErrorMsg = ytdlError.message ?: "yt-dlp failed"
                    }

                    // 2. Direct progressive HTTP stream fallback (never try to save .m3u8/.mpd playlists as .mp4)
                    val isDirectProgressive = directStreamUrl.startsWith("http") &&
                        !directStreamUrl.contains(".m3u8") &&
                        !directStreamUrl.contains(".mpd") &&
                        (isAudio || hasAudioInVideoFormat)

                    if (isDirectProgressive) {
                        withContext(Dispatchers.Main) {
                            downloadProgressText = "Downloading direct stream..."
                        }
                        val fallbackFile = File(jobDir, "media.$ext")
                        val client = OkHttpClient.Builder()
                            .connectTimeout(20, TimeUnit.SECONDS)
                            .readTimeout(60, TimeUnit.SECONDS)
                            .followRedirects(true)
                            .build()
                        val req = Request.Builder()
                            .url(directStreamUrl)
                            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful && resp.body != null) {
                                val body = resp.body!!
                                val totalBytes = body.contentLength()
                                var bytesCopied = 0L
                                body.byteStream().use { input ->
                                    fallbackFile.outputStream().use { output ->
                                        val buffer = ByteArray(32 * 1024)
                                        var read = input.read(buffer)
                                        while (read != -1) {
                                            output.write(buffer, 0, read)
                                            bytesCopied += read
                                            if (totalBytes > 0L) {
                                                val p = bytesCopied.toFloat() / totalBytes
                                                withContext(Dispatchers.Main) {
                                                    downloadPercent = p.coerceIn(0f, 1f)
                                                    downloadProgressText = "${(p * 100).toInt()}% (${bytesCopied / (1024 * 1024)} MB)"
                                                }
                                            }
                                            read = input.read(buffer)
                                        }
                                    }
                                }
                                if (fallbackFile.exists() && fallbackFile.length() > 0L) {
                                    downloadedMediaFile = fallbackFile
                                }
                            } else {
                                lastErrorMsg = "HTTP ${resp.code}"
                            }
                        }
                    }
                }

                val mediaFile = downloadedMediaFile
                val subFile = downloadedSubFile
                if (mediaFile != null && mediaFile.exists() && mediaFile.length() > 0L) {
                    val actualExt = mediaFile.extension.ifBlank { ext }
                    val finalName = "$sanitizedBase.$actualExt"
                    val savedLocation = saveFileToChosenFolder(
                        srcFile = mediaFile,
                        displayName = finalName,
                        isAudio = isAudio,
                        folderChoice = folderChoice,
                        customTreeUri = customTreeUri,
                        subtitleFile = subFile
                    )
                    withContext(Dispatchers.Main) {
                        isDownloading = false
                        downloadPercent = 1f
                        if (savedLocation != null) {
                            val subNote = if (subFile != null || (subtitleToDownload != null && !isAudio)) " (with CC)" else ""
                            if (recentDownloads.isNotEmpty()) {
                                recentDownloads[0] = recentDownloads[0].copy(
                                    status = "Saved to $savedLocation$subNote",
                                    isSuccess = true
                                )
                            }
                            Toast.makeText(context, "Saved to $savedLocation: $finalName", Toast.LENGTH_LONG).show()
                        } else {
                            if (recentDownloads.isNotEmpty()) {
                                recentDownloads[0] = recentDownloads[0].copy(status = "Failed saving to storage")
                            }
                            Toast.makeText(context, "Could not save file to public storage", Toast.LENGTH_LONG).show()
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        isDownloading = false
                        val reason = lastErrorMsg.ifBlank { "Network or extraction error. Try OTA Update." }
                        if (recentDownloads.isNotEmpty()) {
                            recentDownloads[0] = recentDownloads[0].copy(status = "Failed: $reason")
                        }
                        Toast.makeText(context, "Download failed: $reason", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isDownloading = false
                    if (recentDownloads.isNotEmpty()) {
                        recentDownloads[0] = recentDownloads[0].copy(status = "Error: ${e.message}")
                    }
                    Toast.makeText(context, "Download error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                jobDir.deleteRecursively()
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
            startDownload(req, SaveFolderChoice.CUSTOM_TREE, treeUri)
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
                                    startDownload(req, choice)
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
                        text = "yt-dlp ($engineVersionText) + FFmpeg • Exact sizes & CC subtitle support",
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
                                    text = "Paste link (YouTube, Instagram, TikTok, X...)",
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

            // Active Download Card
            if (isDownloading) {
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
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = palette.accent,
                                        strokeWidth = 2.dp
                                    )
                                    Text(
                                        text = "Downloading...",
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(
                                    text = downloadProgressText,
                                    color = palette.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            LinearProgressIndicator(
                                progress = { downloadPercent },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = palette.accent,
                                trackColor = palette.outlineVariant
                            )
                            Text(
                                text = downloadingTitle,
                                color = palette.textSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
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
                                text = "Extracting formats, sizes & captions...",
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
                                        if (item.durationMs > 0L) {
                                            val m = item.durationMs / 1000 / 60
                                            val s = (item.durationMs / 1000) % 60
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(8.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color(0xCC000000))
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = String.format("%02d:%02d", m, s),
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

                                // Closed Captions (CC) Download Option when subtitles exist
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
                                                    text = "Embeds CC in MP4 & saves .srt file",
                                                    color = palette.textSecondary,
                                                    fontSize = 11.sp
                                                )
                                            }
                                            Switch(
                                                checked = downloadWithCc,
                                                onCheckedChange = { downloadWithCc = it }
                                            )
                                        }

                                        if (downloadWithCc) {
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                items(item.subtitles) { sub ->
                                                    val isSel = selectedSubtitle?.languageCode == sub.languageCode
                                                    Surface(
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = if (isSel) palette.primaryContainer else palette.card,
                                                        border = androidx.compose.foundation.BorderStroke(
                                                            1.dp,
                                                            if (isSel) palette.accent else palette.outlineVariant
                                                        ),
                                                        modifier = Modifier.clickable { selectedSubtitle = sub }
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

                                // Stream Filter Tabs
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(
                                        "ALL" to "All Streams",
                                        "VIDEO" to "Video Only",
                                        "AUDIO" to "Audio Only"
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
                                            StreamOptionRow(
                                                palette = palette,
                                                label = vq.qualityLabel,
                                                format = vq.format,
                                                sizeBytes = vq.approximateSizeBytes,
                                                isExactSize = vq.isExactSize,
                                                isAudio = false,
                                                onPlay = { onPlayStream(vq.streamUrl, item.title) },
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
                                                        subtitleToDownload = if (downloadWithCc) selectedSubtitle else null
                                                    )
                                                }
                                            )
                                        }
                                    }

                                    if (selectedCategory == "ALL" || selectedCategory == "AUDIO") {
                                        item.audioQualities.forEach { aq ->
                                            val ext = if (aq.format.contains("mp3", true)) "mp3" else "m4a"
                                            StreamOptionRow(
                                                palette = palette,
                                                label = aq.qualityLabel,
                                                format = aq.format,
                                                sizeBytes = aq.approximateSizeBytes,
                                                isExactSize = aq.isExactSize,
                                                isAudio = true,
                                                onPlay = { onPlayStream(aq.streamUrl, "${item.title} (Audio)") },
                                                onDownload = {
                                                    pendingDownload = PendingDownloadRequest(
                                                        sourceUrl = item.sourceUrl,
                                                        directStreamUrl = aq.streamUrl,
                                                        title = item.title,
                                                        isAudio = true,
                                                        targetHeight = 0,
                                                        audioFormat = ext,
                                                        label = aq.qualityLabel,
                                                        formatId = aq.formatId,
                                                        hasAudioInVideoFormat = true,
                                                        subtitleToDownload = null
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
            if (recentDownloads.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "RECENT DOWNLOADS",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textSecondary,
                            letterSpacing = 0.8.sp
                        )
                        recentDownloads.forEach { rd ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(palette.card)
                                    .border(1.dp, palette.outlineVariant, RoundedCornerShape(14.dp))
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
                                        imageVector = if (rd.isSuccess) NovaIcons.DownloadDone else NovaIcons.Download,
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
        isExactSize -> String.format("%.1f MB (Exact)", sizeBytes / (1024.0 * 1024.0))
        else -> String.format("~%.1f MB", sizeBytes / (1024.0 * 1024.0))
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
                        fontWeight = FontWeight.SemiBold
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
