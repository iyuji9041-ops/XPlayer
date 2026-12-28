package com.Shyam.xplayer

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import coil.compose.AsyncImage
import com.Shyam.xplayer.bridge.DownloaderBridge
import com.Shyam.xplayer.music.MusicPlayerManager
import com.Shyam.xplayer.music.MusicTrack
import com.Shyam.xplayer.ui.FullMusicPlayerSheet
import com.Shyam.xplayer.ui.MiniMusicPlayerBar
import com.Shyam.xplayer.ui.ThemeStudioBottomSheet
import com.Shyam.xplayer.util.AppThemeMode
import com.Shyam.xplayer.util.DeleteTarget
import com.Shyam.xplayer.util.MediaDeleteHelper
import com.Shyam.xplayer.util.NovaIcons
import com.Shyam.xplayer.util.PlaybackProgressStore
import com.Shyam.xplayer.util.ThemeManager
import com.Shyam.xplayer.util.UnfinishedVideoInfo
import com.Shyam.xplayer.util.XPlayerPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs

data class VideoFolder(
    val id: String,
    val name: String,
    val folderPath: String = "",
    var videoCount: Int = 0,
    var unfinishedCount: Int = 0,
    var hasUnfinishedVideos: Boolean = false,
    var isMostRecentUnfinished: Boolean = false,
    var lastUnfinishedVideoName: String = "",
    var lastUnfinishedPositionMs: Long = 0L
)

data class DownloadedMediaItem(
    val file: File,
    val name: String,
    val sizeBytes: Long,
    val isAudio: Boolean
)

private enum class DockTabId { VIDEOS, DOWNLOADS, MUSIC }

private data class MainDockTab(
    val id: DockTabId,
    val label: String,
    val title: String,
    @param:DrawableRes val iconRes: Int
)

private val MAIN_DOCK_TABS = buildList {
    add(MainDockTab(DockTabId.VIDEOS, "Videos", "Video Folders", R.drawable.ic_nav_home))
    if (BuildConfig.HAS_DOWNLOADER) {
        add(MainDockTab(DockTabId.DOWNLOADS, "Downloads", "Downloads", R.drawable.ic_nav_download))
    }
    add(MainDockTab(DockTabId.MUSIC, "Music", "Audio Library", R.drawable.ic_music))
}

class MainActivity : ComponentActivity() {

    private val foldersState = mutableStateListOf<VideoFolder>()
    private val downloadsState = mutableStateListOf<DownloadedMediaItem>()
    private val musicState = mutableStateListOf<MusicTrack>()
    private var continueWatchingState by mutableStateOf<UnfinishedVideoInfo?>(null)

    private var isLoadingFolders by mutableStateOf(false)
    private var isLoadingDownloads by mutableStateOf(false)
    private var isLoadingMusic by mutableStateOf(false)
    private var paletteState by mutableStateOf<XPlayerPalette?>(null)
    private var showFullMusicSheet by mutableStateOf(false)
    private var showAllFilesDialog by mutableStateOf(false)
    private var allFilesPromptShown = false

    private var pendingDeleteAction: (() -> Unit)? = null

    private val deleteConfirmLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (MediaDeleteHelper.isResultApproved(result.resultCode)) {
            pendingDeleteAction?.invoke()
            Toast.makeText(this, "Deleted successfully", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Delete cancelled", Toast.LENGTH_SHORT).show()
        }
        pendingDeleteAction = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        paletteState = ThemeManager.getPalette(this)
        ThemeManager.applySystemBars(this)

        if (intent.getBooleanExtra("open_music_controls", false) && MusicPlayerManager.getCurrentTrack() != null) {
            showFullMusicSheet = true
        }

        setContent {
            val palette = paletteState ?: ThemeManager.getPalette(this)
            MaterialTheme(colorScheme = palette.colorScheme) {
                XPlayerMainScreen(
                    palette = palette,
                    folders = foldersState,
                    downloads = downloadsState,
                    musicTracks = musicState,
                    continueWatching = continueWatchingState,
                    isLoadingFolders = isLoadingFolders,
                    isLoadingDownloads = isLoadingDownloads,
                    isLoadingMusic = isLoadingMusic,
                    showFullMusicSheet = showFullMusicSheet,
                    onShowFullMusicSheet = { showFullMusicSheet = it },
                    onResumeVideo = { info ->
                        startActivity(
                            Intent(this, PlayerActivity::class.java).apply {
                                putExtra("video_uri", info.path)
                                putExtra("video_title", info.fileName)
                            }
                        )
                    },
                    onOpenFolder = { folder ->
                        startActivity(
                            Intent(this, VideosListActivity::class.java).apply {
                                putExtra("folder_id", folder.id)
                                putExtra("folder_name", folder.name)
                            }
                        )
                    },
                    onExcludeFolder = { folder -> excludeFolder(folder) },
                    onDeleteFolder = { folder -> requestDeleteFolder(folder) },
                    onPlayDownload = { item ->
                        if (item.isAudio) {
                            val track = MusicTrack(
                                id = item.file.absolutePath.hashCode().toLong(),
                                title = item.name.substringBeforeLast('.'),
                                artist = "Downloaded Audio",
                                album = "XPlayer Downloads",
                                durationMs = 0L,
                                path = item.file.absolutePath,
                                uri = Uri.fromFile(item.file)
                            )
                            MusicPlayerManager.playTrack(this, listOf(track), 0)
                            showFullMusicSheet = true
                        } else {
                            startActivity(
                                Intent(this, PlayerActivity::class.java).apply {
                                    putExtra("video_uri", item.file.absolutePath)
                                    putExtra("video_title", item.name)
                                }
                            )
                        }
                    },
                    onDeleteDownload = { item -> requestDeleteDownload(item) },
                    onPlayMusic = { tracks, index ->
                        MusicPlayerManager.playTrack(this, tracks, index)
                        showFullMusicSheet = true
                    },
                    onOpenDownloader = {
                        if (BuildConfig.HAS_DOWNLOADER) {
                            DownloaderBridge.openDownloader(this)
                        }
                    },
                    onOpenSettings = {
                        startActivity(Intent(this, SettingsActivity::class.java))
                    },
                    onSelectTheme = { chosenMode ->
                        ThemeManager.setThemeMode(this, chosenMode)
                        paletteState = ThemeManager.getPaletteForMode(chosenMode)
                        ThemeManager.applySystemBars(this)
                    },
                    onRefreshTab = { tabIndex ->
                        when (MAIN_DOCK_TABS.getOrNull(tabIndex)?.id) {
                            DockTabId.VIDEOS -> loadFolders()
                            DockTabId.DOWNLOADS -> if (BuildConfig.HAS_DOWNLOADER) loadDownloads()
                            DockTabId.MUSIC -> loadMusic()
                            null -> Unit
                        }
                    }
                )

                if (showAllFilesDialog) {
                    AlertDialog(
                        onDismissRequest = { showAllFilesDialog = false },
                        containerColor = palette.surface,
                        shape = RoundedCornerShape(28.dp),
                        title = { Text("All Files Access", color = palette.textPrimary, fontWeight = FontWeight.Bold) },
                        text = {
                            Text(
                                "Allow X Player to access all files on storage so you can delete videos/folders directly, load external subtitles, and save downloads to any folder.",
                                color = palette.textSecondary
                            )
                        },
                        confirmButton = {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = palette.accent,
                                modifier = Modifier.clickable {
                                    showAllFilesDialog = false
                                    openAllFilesAccessSettings()
                                }
                            ) {
                                Text(
                                    "Allow Access",
                                    color = palette.onAccent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                                )
                            }
                        },
                        dismissButton = {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = palette.surfaceContainerHigh,
                                modifier = Modifier.clickable { showAllFilesDialog = false }
                            ) {
                                Text(
                                    "Later",
                                    color = palette.textSecondary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                                )
                            }
                        }
                    )
                }
            }
        }

        if (checkPermissions()) {
            loadAllTabs()
            checkAllFilesAccess()
        } else {
            if (hasVideoPermission()) {
                loadFolders()
                if (BuildConfig.HAS_DOWNLOADER) loadDownloads()
            }
            if (hasAudioPermission()) {
                loadMusic()
            }
            requestPermissions()
        }
    }

    private fun checkAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            !Environment.isExternalStorageManager() &&
            !allFilesPromptShown
        ) {
            allFilesPromptShown = true
            showAllFilesDialog = true
        }
    }

    private fun openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Exception) {
                runCatching {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("open_music_controls", false) && MusicPlayerManager.getCurrentTrack() != null) {
            showFullMusicSheet = true
        }
    }

    override fun onResume() {
        super.onResume()
        val updatedPalette = ThemeManager.getPalette(this)
        if (paletteState?.mode != updatedPalette.mode) {
            paletteState = updatedPalette
            ThemeManager.applySystemBars(this)
        }
        if (hasVideoPermission()) {
            loadFolders()
            if (BuildConfig.HAS_DOWNLOADER) {
                loadDownloads()
            }
        }
        if (hasAudioPermission() && musicState.isEmpty()) {
            loadMusic()
        }
    }

    private fun loadAllTabs() {
        loadFolders()
        if (BuildConfig.HAS_DOWNLOADER) {
            loadDownloads()
        }
        loadMusic()
    }

    private fun loadFolders() {
        isLoadingFolders = foldersState.isEmpty()
        lifecycleScope.launch(Dispatchers.IO) {
            val excludedFolders = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
                .getStringSet("excluded_folders", emptySet()) ?: emptySet()
            val lastUnfinishedPath = PlaybackProgressStore.getLastUnfinishedPath(this@MainActivity)
            var latestResumeInfo: UnfinishedVideoInfo? = null

            val projection = arrayOf(
                MediaStore.Video.Media.BUCKET_ID,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.DURATION
            )
            val folderMap = LinkedHashMap<String, VideoFolder>()

            contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                MediaStore.Video.Media.DATE_ADDED + " DESC"
            )?.use { cursor ->
                val bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_ID)
                val bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
                val durCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)

                while (cursor.moveToNext()) {
                    val bucketId = cursor.getString(bucketIdCol) ?: continue
                    val bucketName = cursor.getString(bucketNameCol) ?: "Unknown"
                    val path = cursor.getString(dataCol) ?: ""
                    val durationMs = if (durCol != -1) cursor.getLong(durCol) else 0L

                    if (excludedFolders.contains(bucketName) || excludedFolders.contains(bucketId)) {
                        continue
                    }
                    if (path.isNotEmpty() && !File(path).exists()) {
                        continue
                    }

                    val parentPath = File(path).parentFile?.absolutePath ?: ""
                    val folder = folderMap.getOrPut(bucketId) {
                        VideoFolder(id = bucketId, name = bucketName, folderPath = parentPath)
                    }
                    folder.videoCount++

                    if (path.isNotEmpty()) {
                        val unfinished = PlaybackProgressStore.getUnfinishedInfo(
                            this@MainActivity,
                            path,
                            durationMs
                        )
                        if (unfinished != null) {
                            folder.hasUnfinishedVideos = true
                            folder.unfinishedCount++
                            if (path == lastUnfinishedPath || folder.lastUnfinishedVideoName.isEmpty()) {
                                folder.lastUnfinishedVideoName = unfinished.fileName
                                folder.lastUnfinishedPositionMs = unfinished.positionMs
                            }
                            if (path == lastUnfinishedPath) {
                                folder.isMostRecentUnfinished = true
                                latestResumeInfo = unfinished
                            } else if (latestResumeInfo == null) {
                                latestResumeInfo = unfinished
                            }
                        }
                    }
                }
            }

            val sortedFolders = folderMap.values.sortedWith(
                compareByDescending<VideoFolder> { it.isMostRecentUnfinished }
                    .thenByDescending { it.hasUnfinishedVideos }
            )

            withContext(Dispatchers.Main) {
                continueWatchingState = latestResumeInfo
                foldersState.clear()
                foldersState.addAll(sortedFolders)
                isLoadingFolders = false
            }
        }
    }

    private fun excludeFolder(folder: VideoFolder) {
        val prefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
        val current = HashSet(prefs.getStringSet("excluded_folders", emptySet()) ?: emptySet())
        current.add(folder.name)
        prefs.edit().putStringSet("excluded_folders", current).apply()
        foldersState.remove(folder)
        Toast.makeText(this, "'${folder.name}' hidden from Videos tab. Restore from Settings.", Toast.LENGTH_SHORT).show()
    }

    private fun requestDeleteFolder(folder: VideoFolder) {
        isLoadingFolders = true
        lifecycleScope.launch(Dispatchers.IO) {
            val targets = MediaDeleteHelper.resolveVideoIdsInFolder(this@MainActivity, folder.id)
            val outcome = MediaDeleteHelper.deleteTargets(this@MainActivity, targets)

            withContext(Dispatchers.Main) {
                isLoadingFolders = false
                when {
                    outcome.pendingIntentSender != null -> {
                        pendingDeleteAction = {
                            loadFolders()
                            if (BuildConfig.HAS_DOWNLOADER) loadDownloads()
                        }
                        MediaDeleteHelper.launchDeletePrompt(deleteConfirmLauncher, outcome.pendingIntentSender)
                    }
                    outcome.deletedImmediately -> {
                        foldersState.remove(folder)
                        Toast.makeText(
                            this@MainActivity,
                            "Deleted '${folder.name}' (${outcome.deletedPaths.size} videos removed)",
                            Toast.LENGTH_SHORT
                        ).show()
                        loadFolders()
                    }
                    else -> {
                        Toast.makeText(this@MainActivity, "Could not delete folder videos", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun loadDownloads() {
        isLoadingDownloads = downloadsState.isEmpty()
        lifecycleScope.launch(Dispatchers.IO) {
            val prefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
            val customPath = prefs.getString("custom_download_path", null)
            val customPaths = prefs.getStringSet("custom_download_paths", emptySet()) ?: emptySet()
            val candidateDirs = buildList {
                if (!customPath.isNullOrBlank()) add(File(customPath))
                for (p in customPaths) {
                    if (p.isNotBlank()) add(File(p))
                }
                add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
                add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "XPlayer"))
                add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "XPlayer"))
                add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "XPlayer"))
                add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "NovaGet"))
                add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "NovaGet"))
            }
            val videoExtensions = setOf("mp4", "mkv", "webm", "avi", "mov")
            val audioExtensions = setOf("mp3", "m4a", "opus", "aac", "wav")
            val seenPaths = HashSet<String>()
            val found = ArrayList<DownloadedMediaItem>()

            for (dir in candidateDirs) {
                if (dir.exists() && dir.isDirectory) {
                    val files = dir.listFiles { f ->
                        val ext = f.extension.lowercase()
                        f.isFile && (videoExtensions.contains(ext) || audioExtensions.contains(ext))
                    } ?: continue

                    for (f in files) {
                        val canonical = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                        if (seenPaths.add(canonical)) {
                            val isAudio = audioExtensions.contains(f.extension.lowercase())
                            found.add(DownloadedMediaItem(f, f.name, f.length(), isAudio))
                        }
                    }
                }
            }
            found.sortByDescending { it.file.lastModified() }

            withContext(Dispatchers.Main) {
                downloadsState.clear()
                downloadsState.addAll(found)
                isLoadingDownloads = false
            }
        }
    }

    private fun requestDeleteDownload(item: DownloadedMediaItem) {
        lifecycleScope.launch(Dispatchers.IO) {
            val outcome = MediaDeleteHelper.deleteTargets(
                this@MainActivity,
                listOf(DeleteTarget(filePath = item.file.absolutePath, isAudio = item.isAudio))
            )
            withContext(Dispatchers.Main) {
                when {
                    outcome.pendingIntentSender != null -> {
                        pendingDeleteAction = { loadDownloads() }
                        MediaDeleteHelper.launchDeletePrompt(deleteConfirmLauncher, outcome.pendingIntentSender)
                    }
                    outcome.deletedImmediately -> {
                        downloadsState.remove(item)
                        Toast.makeText(this@MainActivity, "File deleted", Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        Toast.makeText(this@MainActivity, "Could not delete file", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun loadMusic() {
        isLoadingMusic = musicState.isEmpty()
        lifecycleScope.launch(Dispatchers.IO) {
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA
            )
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
            val tracks = ArrayList<MusicTrack>()

            contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                MediaStore.Audio.Media.TITLE + " ASC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol) ?: "Audio"
                    val artist = cursor.getString(artistCol) ?: "Unknown Artist"
                    val album = cursor.getString(albumCol) ?: "Unknown Album"
                    val dur = cursor.getLong(durCol)
                    val path = cursor.getString(dataCol) ?: ""
                    val trackUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    tracks.add(MusicTrack(id, title, artist, album, dur, path, trackUri))
                }
            }

            withContext(Dispatchers.Main) {
                musicState.clear()
                musicState.addAll(tracks)
                isLoadingMusic = false
            }
        }
    }

    private fun hasVideoPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasAudioPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun checkPermissions(): Boolean = hasVideoPermission() && hasAudioPermission()

    private fun requestPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!hasVideoPermission()) perms.add(Manifest.permission.READ_MEDIA_VIDEO)
            if (!hasAudioPermission()) perms.add(Manifest.permission.READ_MEDIA_AUDIO)
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            if (!hasVideoPermission()) perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (perms.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), 100)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 100) return
        val resultsByPerm = permissions.zip(grantResults.toTypedArray()).toMap()
        val videoGranted = hasVideoPermission() ||
            resultsByPerm[Manifest.permission.READ_MEDIA_VIDEO] == PackageManager.PERMISSION_GRANTED ||
            resultsByPerm[Manifest.permission.READ_EXTERNAL_STORAGE] == PackageManager.PERMISSION_GRANTED
        val audioGranted = hasAudioPermission() ||
            resultsByPerm[Manifest.permission.READ_MEDIA_AUDIO] == PackageManager.PERMISSION_GRANTED ||
            resultsByPerm[Manifest.permission.READ_EXTERNAL_STORAGE] == PackageManager.PERMISSION_GRANTED

        if (videoGranted) {
            loadFolders()
            if (BuildConfig.HAS_DOWNLOADER) loadDownloads()
            checkAllFilesAccess()
        }
        if (audioGranted) {
            loadMusic()
        }
    }
}

@Composable
private fun XPlayerMainScreen(
    palette: XPlayerPalette,
    folders: List<VideoFolder>,
    downloads: List<DownloadedMediaItem>,
    musicTracks: List<MusicTrack>,
    continueWatching: UnfinishedVideoInfo?,
    isLoadingFolders: Boolean,
    isLoadingDownloads: Boolean,
    isLoadingMusic: Boolean,
    showFullMusicSheet: Boolean,
    onShowFullMusicSheet: (Boolean) -> Unit,
    onResumeVideo: (UnfinishedVideoInfo) -> Unit,
    onOpenFolder: (VideoFolder) -> Unit,
    onExcludeFolder: (VideoFolder) -> Unit,
    onDeleteFolder: (VideoFolder) -> Unit,
    onPlayDownload: (DownloadedMediaItem) -> Unit,
    onDeleteDownload: (DownloadedMediaItem) -> Unit,
    onPlayMusic: (List<MusicTrack>, Int) -> Unit,
    onOpenDownloader: () -> Unit,
    onOpenSettings: () -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onRefreshTab: (Int) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { MAIN_DOCK_TABS.size })

    var isSearchVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showThemeStudioSheet by remember { mutableStateOf(false) }

    val currentTrack by MusicPlayerManager.currentTrackFlow.collectAsState()
    val isMusicPlaying by MusicPlayerManager.isPlayingFlow.collectAsState()

    var pendingFolderDeleteConfirm by remember { mutableStateOf<VideoFolder?>(null) }
    var pendingDownloadDeleteConfirm by remember { mutableStateOf<DownloadedMediaItem?>(null) }

    fun switchToTab(targetPage: Int) {
        if (targetPage == pagerState.currentPage) return
        scope.launch {
            if (abs(targetPage - pagerState.currentPage) > 1) {
                pagerState.scrollToPage(targetPage)
            } else {
                pagerState.animateScrollToPage(targetPage, animationSpec = tween(220))
            }
        }
    }

    val activeTab = MAIN_DOCK_TABS[pagerState.currentPage]
    val totalVideosCount = remember(folders.size, folders.toList()) { folders.sumOf { it.videoCount } }
    val headerBadgeText = when (activeTab.id) {
        DockTabId.VIDEOS -> if (totalVideosCount == 1) "1 video" else "$totalVideosCount videos"
        DockTabId.DOWNLOADS -> if (downloads.size == 1) "1 file" else "${downloads.size} files"
        DockTabId.MUSIC -> if (musicTracks.size == 1) "1 track" else "${musicTracks.size} tracks"
    }
    val bottomDockReservedPadding = if (currentTrack != null) 172.dp else 98.dp

    Scaffold(
        containerColor = palette.background,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Header matching Material 3 Pill Prototype
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = activeTab.title,
                            color = palette.textPrimary,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = palette.surfaceContainerHigh,
                            border = BorderStroke(1.dp, palette.outlineVariant)
                        ) {
                            Text(
                                text = headerBadgeText,
                                color = palette.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    HeaderCircleButton(
                        palette = palette,
                        highlighted = isSearchVisible,
                        onClick = {
                            isSearchVisible = !isSearchVisible
                            if (!isSearchVisible) searchQuery = ""
                        }
                    ) {
                        Icon(
                            imageVector = NovaIcons.Search,
                            contentDescription = "Search",
                            tint = if (isSearchVisible) palette.onAccent else palette.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    if (BuildConfig.HAS_DOWNLOADER) {
                        Spacer(modifier = Modifier.width(6.dp))

                        HeaderCircleButton(palette = palette, onClick = onOpenDownloader) {
                            Icon(
                                painter = painterResource(R.drawable.ic_link),
                                contentDescription = "Stream & Download",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    HeaderCircleButton(palette = palette, onClick = { showThemeStudioSheet = true }) {
                        Icon(
                            imageVector = NovaIcons.Palette,
                            contentDescription = "Themes",
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    HeaderCircleButton(palette = palette, onClick = onOpenSettings) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings_gear),
                            contentDescription = "Settings",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Expandable Full-Pill Search Bar
                AnimatedVisibility(
                    visible = isSearchVisible,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .height(44.dp)
                            .clip(RoundedCornerShape(50))
                            .background(palette.card)
                            .border(1.dp, palette.borderStrong, RoundedCornerShape(50))
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = NovaIcons.Search,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search ${activeTab.label.lowercase()}...",
                                    color = palette.textSecondary,
                                    fontSize = 13.sp
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = palette.textPrimary, fontSize = 13.sp),
                                cursorBrush = SolidColor(palette.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(palette.activePill)
                                    .clickable { searchQuery = "" },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = NovaIcons.Close,
                                    contentDescription = "Clear",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }

                // Fast HorizontalPager across tabs
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = MAIN_DOCK_TABS.size,
                    modifier = Modifier.weight(1f)
                ) { page ->
                    val q = searchQuery.trim().lowercase()
                    when (MAIN_DOCK_TABS[page].id) {
                        DockTabId.VIDEOS -> {
                            val filtered = remember(folders.size, folders.toList(), q) {
                                if (q.isEmpty()) folders else folders.filter { it.name.lowercase().contains(q) }
                            }
                            FoldersTabContent(
                                palette = palette,
                                folders = filtered,
                                continueWatching = if (q.isEmpty()) continueWatching else null,
                                isLoading = isLoadingFolders,
                                bottomPadding = bottomDockReservedPadding,
                                onResumeVideo = onResumeVideo,
                                onOpenFolder = onOpenFolder,
                                onExcludeFolder = onExcludeFolder,
                                onRequestDeleteFolder = { pendingFolderDeleteConfirm = it },
                                onRefresh = { onRefreshTab(page) }
                            )
                        }
                        DockTabId.DOWNLOADS -> {
                            val filtered = remember(downloads.size, downloads.toList(), q) {
                                if (q.isEmpty()) downloads else downloads.filter { it.name.lowercase().contains(q) }
                            }
                            DownloadsTabContent(
                                palette = palette,
                                downloads = filtered,
                                isLoading = isLoadingDownloads,
                                bottomPadding = bottomDockReservedPadding,
                                onPlayDownload = onPlayDownload,
                                onRequestDeleteDownload = { pendingDownloadDeleteConfirm = it },
                                onOpenDownloader = onOpenDownloader
                            )
                        }
                        DockTabId.MUSIC -> {
                            val filtered = remember(musicTracks.size, musicTracks.toList(), q) {
                                if (q.isEmpty()) musicTracks else musicTracks.filter {
                                    it.title.lowercase().contains(q) || it.artist.lowercase().contains(q)
                                }
                            }
                            MusicTabContent(
                                palette = palette,
                                tracks = filtered,
                                currentTrack = currentTrack,
                                isPlaying = isMusicPlaying,
                                isLoading = isLoadingMusic,
                                bottomPadding = bottomDockReservedPadding,
                                onPlayTrack = { idx -> onPlayMusic(filtered, idx) }
                            )
                        }
                    }
                }
            }

            // Bottom area: Mini Music Player + Prototype FloatingBottomDock
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                currentTrack?.let { track ->
                    MiniMusicPlayerBar(
                        track = track,
                        isPlaying = isMusicPlaying,
                        palette = palette,
                        onOpenFullPlayer = { onShowFullMusicSheet(true) },
                        onPrev = { MusicPlayerManager.playPrevious(context) },
                        onPlayPause = { MusicPlayerManager.togglePlayPause(context) },
                        onNext = { MusicPlayerManager.playNext(context) },
                        onClose = { MusicPlayerManager.stop(context) }
                    )
                }

                FloatingBottomDock(
                    selectedIndex = pagerState.currentPage,
                    palette = palette,
                    onSelect = { switchToTab(it) }
                )
            }
        }
    }

    if (showFullMusicSheet && currentTrack != null) {
        FullMusicPlayerSheet(
            palette = palette,
            onDismiss = { onShowFullMusicSheet(false) }
        )
    }

    if (showThemeStudioSheet) {
        ThemeStudioBottomSheet(
            palette = palette,
            activeMode = palette.mode,
            onSelectTheme = { chosen ->
                onSelectTheme(chosen)
                Toast.makeText(context, "Theme: ${chosen.label}", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showThemeStudioSheet = false }
        )
    }

    pendingFolderDeleteConfirm?.let { folder ->
        AlertDialog(
            onDismissRequest = { pendingFolderDeleteConfirm = null },
            containerColor = palette.surface,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Delete Folder '${folder.name}'?", color = palette.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "This will delete all ${folder.videoCount} videos in this folder from your device storage.",
                    color = palette.textSecondary
                )
            },
            confirmButton = {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.coral,
                    modifier = Modifier.clickable {
                        val target = folder
                        pendingFolderDeleteConfirm = null
                        onDeleteFolder(target)
                    }
                ) {
                    Text(
                        "Delete",
                        color = Color(0xFF1A0B0D),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            },
            dismissButton = {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.surfaceContainerHigh,
                    modifier = Modifier.clickable { pendingFolderDeleteConfirm = null }
                ) {
                    Text(
                        "Cancel",
                        color = palette.textSecondary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            }
        )
    }

    pendingDownloadDeleteConfirm?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDownloadDeleteConfirm = null },
            containerColor = palette.surface,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Delete File?", color = palette.textPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("Delete '${item.name}' from device storage?", color = palette.textSecondary) },
            confirmButton = {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.coral,
                    modifier = Modifier.clickable {
                        val target = item
                        pendingDownloadDeleteConfirm = null
                        onDeleteDownload(target)
                    }
                ) {
                    Text(
                        "Delete",
                        color = Color(0xFF1A0B0D),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            },
            dismissButton = {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.surfaceContainerHigh,
                    modifier = Modifier.clickable { pendingDownloadDeleteConfirm = null }
                ) {
                    Text(
                        "Cancel",
                        color = palette.textSecondary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            }
        )
    }
}

@Composable
private fun HeaderCircleButton(
    palette: XPlayerPalette,
    highlighted: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (highlighted) palette.accent else palette.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (highlighted) palette.accent else palette.outlineVariant),
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable { onClick() }
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun FloatingBottomDock(
    selectedIndex: Int,
    palette: XPlayerPalette,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = palette.surfaceContainerHigh.copy(alpha = 0.96f),
        tonalElevation = 8.dp,
        shadowElevation = 14.dp,
        border = BorderStroke(
            width = 1.dp,
            color = palette.borderStrong
        ),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MAIN_DOCK_TABS.forEachIndexed { index, tab ->
                val selected = selectedIndex == index
                val pillColor = if (selected) palette.activePill else Color.Transparent
                val contentColor = if (selected) palette.accent else palette.textSecondary

                Surface(
                    shape = RoundedCornerShape(50),
                    color = pillColor,
                    border = if (selected) BorderStroke(1.dp, palette.borderStrong) else null,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { onSelect(index) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            painter = painterResource(tab.iconRes),
                            contentDescription = tab.label,
                            tint = contentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tab.label,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueWatchingCapsule(
    palette: XPlayerPalette,
    info: UnfinishedVideoInfo,
    onClick: () -> Unit
) {
    val fraction = if (info.durationMs > 0L) {
        (info.positionMs.toFloat() / info.durationMs.toFloat()).coerceIn(0.04f, 0.98f)
    } else {
        0.35f
    }
    val timeLabel = if (info.durationMs > 0L) {
        "${PlaybackProgressStore.formatDuration(info.positionMs)} / ${PlaybackProgressStore.formatDuration(info.durationMs)}"
    } else {
        PlaybackProgressStore.formatDuration(info.positionMs)
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = palette.cardHighlight,
        border = BorderStroke(1.dp, palette.borderStrong),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(palette.activePill)
                    .border(1.dp, palette.borderStrong, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_nav_home),
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(17.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "CONTINUE WATCHING",
                        color = palette.accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp
                    )
                    Text(
                        text = timeLabel,
                        color = palette.textSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = info.fileName,
                    color = palette.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 5.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(palette.activePill)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction)
                            .clip(RoundedCornerShape(50))
                            .background(palette.accent)
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(palette.accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = NovaIcons.PlayArrow,
                    contentDescription = "Resume",
                    tint = palette.onAccent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun FoldersTabContent(
    palette: XPlayerPalette,
    folders: List<VideoFolder>,
    continueWatching: UnfinishedVideoInfo?,
    isLoading: Boolean,
    bottomPadding: androidx.compose.ui.unit.Dp,
    onResumeVideo: (UnfinishedVideoInfo) -> Unit,
    onOpenFolder: (VideoFolder) -> Unit,
    onExcludeFolder: (VideoFolder) -> Unit,
    onRequestDeleteFolder: (VideoFolder) -> Unit,
    onRefresh: () -> Unit
) {
    if (isLoading && folders.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = palette.accent)
        }
        return
    }

    if (folders.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No video folders found on device", color = palette.textSecondary, fontSize = 15.sp)
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(onClick = onRefresh) {
                    Text("Rescan Storage")
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (continueWatching != null) {
            item(key = "continue_watching_capsule") {
                ContinueWatchingCapsule(
                    palette = palette,
                    info = continueWatching,
                    onClick = { onResumeVideo(continueWatching) }
                )
            }
        }

        items(folders, key = { it.id }) { folder ->
            FolderCard(
                palette = palette,
                folder = folder,
                onClick = { onOpenFolder(folder) },
                onExclude = { onExcludeFolder(folder) },
                onDelete = { onRequestDeleteFolder(folder) }
            )
        }
    }
}

@Composable
private fun FolderCard(
    palette: XPlayerPalette,
    folder: VideoFolder,
    onClick: () -> Unit,
    onExclude: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val highlighted = folder.hasUnfinishedVideos

    Surface(
        shape = RoundedCornerShape(50),
        color = if (highlighted) palette.cardHighlight else palette.card,
        border = BorderStroke(
            width = 1.dp,
            color = if (highlighted) palette.accent.copy(alpha = 0.65f) else palette.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(40.dp)) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (highlighted) palette.activePill else palette.surfaceContainerHigh
                        )
                        .border(
                            1.dp,
                            if (highlighted) palette.accent.copy(alpha = 0.5f) else palette.borderStrong.copy(alpha = 0.7f),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_flat_folder),
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (highlighted) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(palette.accent)
                            .border(1.5.dp, palette.cardHighlight, CircleShape)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.name,
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Text(
                        text = if (folder.videoCount == 1) "1 video" else "${folder.videoCount} videos",
                        color = palette.textSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (highlighted) {
                        val badgeLabel = when {
                            folder.isMostRecentUnfinished -> "Continue"
                            folder.unfinishedCount > 1 -> "${folder.unfinishedCount} Unfinished"
                            else -> "Unfinished"
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = palette.activePill,
                            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = badgeLabel,
                                color = palette.accent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }

            Box {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(palette.surfaceContainerHigh)
                        .clickable { menuExpanded = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = NovaIcons.MoreVert,
                        contentDescription = "Folder Options",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = palette.surface
                ) {
                    DropdownMenuItem(
                        text = { Text("Open Folder", color = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onClick()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Exclude Folder", color = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onExclude()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete Folder", color = palette.coral) },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadsTabContent(
    palette: XPlayerPalette,
    downloads: List<DownloadedMediaItem>,
    isLoading: Boolean,
    bottomPadding: androidx.compose.ui.unit.Dp,
    onPlayDownload: (DownloadedMediaItem) -> Unit,
    onRequestDeleteDownload: (DownloadedMediaItem) -> Unit,
    onOpenDownloader: () -> Unit
) {
    if (isLoading && downloads.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = palette.accent)
        }
        return
    }

    if (downloads.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "No downloaded videos or audio found.\nPaste a link to download with yt-dlp & FFmpeg.",
                    color = palette.textSecondary,
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.accent,
                    modifier = Modifier.clickable { onOpenDownloader() }
                ) {
                    Text(
                        text = "Open Stream & Downloader",
                        color = palette.onAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(downloads, key = { it.file.absolutePath }) { item ->
            var menuExpanded by remember { mutableStateOf(false) }
            val mb = item.sizeBytes / (1024f * 1024f)
            val ext = item.file.extension.uppercase()

            Surface(
                shape = RoundedCornerShape(50),
                color = palette.card,
                border = BorderStroke(1.dp, palette.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .clickable { onPlayDownload(item) }
            ) {
                Row(
                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(palette.surfaceContainerHigh)
                            .border(1.dp, palette.borderStrong.copy(alpha = 0.6f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (item.isAudio) {
                            Icon(
                                painter = painterResource(R.drawable.ic_music),
                                contentDescription = null,
                                tint = palette.sage,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            AsyncImage(
                                model = item.file,
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            color = palette.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            Text(
                                text = String.format(Locale.US, "%.1f MB", mb),
                                color = palette.textSecondary,
                                fontSize = 11.sp
                            )
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = palette.activePill
                            ) {
                                Text(
                                    text = ext,
                                    color = palette.sage,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }

                    Box {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(palette.surfaceContainerHigh)
                                .clickable { menuExpanded = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = NovaIcons.MoreVert,
                                contentDescription = "Options",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = palette.surface
                        ) {
                            DropdownMenuItem(
                                text = { Text("Play", color = palette.textPrimary) },
                                onClick = {
                                    menuExpanded = false
                                    onPlayDownload(item)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete", color = palette.coral) },
                                onClick = {
                                    menuExpanded = false
                                    onRequestDeleteDownload(item)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicTabContent(
    palette: XPlayerPalette,
    tracks: List<MusicTrack>,
    currentTrack: MusicTrack?,
    isPlaying: Boolean,
    isLoading: Boolean,
    bottomPadding: androidx.compose.ui.unit.Dp,
    onPlayTrack: (Int) -> Unit
) {
    if (isLoading && tracks.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = palette.accent)
        }
        return
    }

    if (tracks.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No audio files found on device", color = palette.textSecondary, fontSize = 15.sp)
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
            val isCurrent = currentTrack?.id == track.id
            Surface(
                shape = RoundedCornerShape(50),
                color = if (isCurrent) palette.cardHighlight else palette.card,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isCurrent) palette.accent.copy(alpha = 0.65f) else palette.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .clickable { onPlayTrack(index) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                if (isCurrent) palette.accent else palette.surfaceContainerHigh
                            )
                            .border(
                                1.dp,
                                if (isCurrent) palette.accent else palette.borderStrong.copy(alpha = 0.6f),
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(
                                if (isCurrent && isPlaying) android.R.drawable.ic_media_pause else R.drawable.ic_music
                            ),
                            contentDescription = null,
                            tint = if (isCurrent) palette.onAccent else palette.sage,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = if (isCurrent) palette.accent else palette.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${track.artist} • ${formatTime(track.durationMs)}",
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (isCurrent) palette.activePill else palette.surfaceContainerHigh,
                        border = BorderStroke(1.dp, palette.outlineVariant)
                    ) {
                        Text(
                            text = if (isCurrent) "Playing" else "Play",
                            color = if (isCurrent) palette.sage else palette.textSecondary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}
