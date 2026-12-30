package com.Shyam.xplayer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.Shyam.xplayer.OnlineStreamActivity
import com.Shyam.xplayer.PlayerActivity
import com.Shyam.xplayer.model.YouTubeAudioQuality
import com.Shyam.xplayer.model.YouTubeSubtitle
import com.Shyam.xplayer.util.ExtractionEngine
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class SaveFolderChoice {
    MEDIA_XPLAYER,
    DOWNLOADS_XPLAYER,
    DOWNLOADS_ROOT,
    CUSTOM_TREE
}

data class DownloadJobRequest(
    val id: String = MediaDownloadService.nextJobId(),
    val sourceUrl: String,
    val directStreamUrl: String,
    val title: String,
    val isAudio: Boolean,
    val targetHeight: Int,
    val audioFormat: String,
    val label: String,
    val formatId: String,
    val hasAudioInVideoFormat: Boolean,
    val selectedAudioTracks: List<YouTubeAudioQuality> = emptyList(),
    val selectedSubtitles: List<YouTubeSubtitle> = emptyList(),
    val embedThumbnail: Boolean = true,
    val trimEnabled: Boolean = false,
    val trimStartSec: Long = 0L,
    val trimEndSec: Long = 0L,
    val totalDurationSec: Long = 0L,
    val forceKeyframesAtCuts: Boolean = false,
    val folderChoice: SaveFolderChoice = SaveFolderChoice.MEDIA_XPLAYER,
    val customTreeUriString: String? = null,
    val vcodec: String = "",
    val extractorArgs: String = ""
)

data class RecentDownload(
    val id: String = "",
    val title: String,
    val format: String,
    val status: String,
    val isSuccess: Boolean = false,
    val savedUriString: String? = null,
    val time: Long = System.currentTimeMillis()
)

data class DownloadServiceState(
    val isDownloading: Boolean = false,
    val activeJob: DownloadJobRequest? = null,
    val queuedCount: Int = 0,
    val progressPercent: Float = 0f,
    val progressText: String = "",
    val recentDownloads: List<RecentDownload> = emptyList()
)

class MediaDownloadService : Service() {

    companion object {
        private const val TAG = "MediaDownloadService"
        private const val ACTION_START_QUEUE = "com.Shyam.xplayer.action.START_DOWNLOAD_QUEUE"
        private const val ACTION_CANCEL_ACTIVE = "com.Shyam.xplayer.action.CANCEL_ACTIVE_DOWNLOAD"
        private const val PREFS_HISTORY = "XPlayerDownloadHistory"
        private const val KEY_RECENT = "recent_downloads_json"
        private const val MAX_HISTORY = 30

        private const val CHANNEL_PROGRESS = "xplayer_download_progress"
        private const val CHANNEL_COMPLETE = "xplayer_download_complete"
        private const val NOTIF_PROGRESS_ID = 4101
        private val completeNotifCounter = AtomicInteger(4200)
        private val uniqueIdCounter = AtomicLong(1L)

        private val pendingQueue = ConcurrentLinkedQueue<DownloadJobRequest>()
        private val _uiState = MutableStateFlow(DownloadServiceState())
        val uiState: StateFlow<DownloadServiceState> = _uiState.asStateFlow()

        @Volatile
        private var currentProcessId: String? = null
        @Volatile
        private var currentHttpCall: Call? = null
        @Volatile
        private var currentFfmpegProcess: Process? = null
        @Volatile
        private var activeJobCancel: AtomicBoolean? = null
        @Volatile
        private var historyLoaded = false

        fun nextJobId(): String = "job_${System.currentTimeMillis()}_${uniqueIdCounter.getAndIncrement()}"

        fun ensureHistoryLoaded(context: Context) {
            if (historyLoaded) return
            historyLoaded = true
            runCatching {
                val raw = context.applicationContext
                    .getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
                    .getString(KEY_RECENT, null) ?: return
                val arr = JSONArray(raw)
                val loaded = mutableListOf<RecentDownload>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val rawStatus = obj.optString("status", "")
                    val cleanedStatus = if (rawStatus == "Downloading..." || rawStatus == "Queued" || rawStatus == "Starting...") {
                        "Interrupted"
                    } else rawStatus
                    loaded.add(
                        RecentDownload(
                            id = obj.optString("id", ""),
                            title = obj.optString("title", "Download"),
                            format = obj.optString("format", ""),
                            status = cleanedStatus,
                            isSuccess = obj.optBoolean("isSuccess", false),
                            savedUriString = obj.optString("savedUriString", "").takeIf { it.isNotBlank() },
                            time = obj.optLong("time", System.currentTimeMillis())
                        )
                    )
                }
                if (loaded.isNotEmpty() && _uiState.value.recentDownloads.isEmpty()) {
                    _uiState.update { it.copy(recentDownloads = loaded.take(MAX_HISTORY)) }
                }
            }
        }

        private fun persistHistory(context: Context, list: List<RecentDownload>) {
            runCatching {
                val arr = JSONArray()
                list.take(MAX_HISTORY).forEach { item ->
                    arr.put(
                        JSONObject().apply {
                            put("id", item.id)
                            put("title", item.title)
                            put("format", item.format)
                            put("status", item.status)
                            put("isSuccess", item.isSuccess)
                            put("savedUriString", item.savedUriString.orEmpty())
                            put("time", item.time)
                        }
                    )
                }
                context.applicationContext
                    .getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_RECENT, arr.toString())
                    .apply()
            }
        }

        fun enqueue(context: Context, request: DownloadJobRequest) {
            val appCtx = context.applicationContext
            ensureHistoryLoaded(appCtx)
            pendingQueue.add(request)
            _uiState.update { state ->
                val badge = buildFeatureBadge(request)
                val entry = RecentDownload(
                    id = request.id,
                    title = request.title,
                    format = badge,
                    status = if (state.isDownloading) "Queued" else "Starting..."
                )
                val updatedList = (listOf(entry) + state.recentDownloads).take(MAX_HISTORY)
                persistHistory(appCtx, updatedList)
                state.copy(
                    queuedCount = pendingQueue.size,
                    recentDownloads = updatedList
                )
            }

            val intent = Intent(appCtx, MediaDownloadService::class.java).apply {
                action = ACTION_START_QUEUE
            }
            ContextCompat.startForegroundService(appCtx, intent)
        }

        fun cancelActive(context: Context) {
            activeJobCancel?.set(true)
            currentProcessId?.let { pid ->
                runCatching { YoutubeDL.getInstance().destroyProcessById(pid) }
            }
            currentHttpCall?.let { call ->
                runCatching { call.cancel() }
            }
            currentFfmpegProcess?.let { proc ->
                runCatching { proc.destroy() }
            }
            val intent = Intent(context.applicationContext, MediaDownloadService::class.java).apply {
                action = ACTION_CANCEL_ACTIVE
            }
            runCatching { context.applicationContext.startService(intent) }
        }

        fun buildFeatureBadge(req: DownloadJobRequest): String {
            val parts = mutableListOf(req.label)
            if (!req.isAudio && req.selectedAudioTracks.size > 1) {
                parts.add("${req.selectedAudioTracks.size} Audio")
            } else if (!req.isAudio && req.selectedAudioTracks.size == 1 && req.selectedAudioTracks.first().languageLabel.isNotBlank()) {
                parts.add(req.selectedAudioTracks.first().languageLabel.substringBefore(" ("))
            }
            if (!req.isAudio && req.selectedSubtitles.isNotEmpty()) {
                parts.add(if (req.selectedSubtitles.size > 1) "${req.selectedSubtitles.size} CC" else "CC")
            }
            if (req.trimEnabled && (req.trimStartSec > 0L || (req.totalDurationSec > 0L && req.trimEndSec < req.totalDurationSec))) {
                parts.add("Trim")
            }
            if (req.embedThumbnail) {
                parts.add("Cover")
            }
            return parts.joinToString(" • ")
        }

        fun formatHms(totalSec: Long): String {
            val s = totalSec.coerceAtLeast(0L)
            val h = s / 3600L
            val m = (s % 3600L) / 60L
            val rem = s % 60L
            return String.format(Locale.US, "%02d:%02d:%02d", h, m, rem)
        }

        fun formatCompactTime(totalSec: Long): String {
            val s = totalSec.coerceAtLeast(0L)
            val h = s / 3600L
            val m = (s % 3600L) / 60L
            val rem = s % 60L
            return if (h > 0L) String.format(Locale.US, "%dh%02dm%02ds", h, m, rem)
            else String.format(Locale.US, "%02dm%02ds", m, rem)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workerRunning = AtomicBoolean(false)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastNotifUpdateAt = 0L
    private var lastNotifPercent = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureHistoryLoaded(this)
        ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_ACTIVE -> {
                activeJobCancel?.set(true)
                currentProcessId?.let { pid ->
                    runCatching { YoutubeDL.getInstance().destroyProcessById(pid) }
                }
                currentHttpCall?.let { call ->
                    runCatching { call.cancel() }
                }
                currentFfmpegProcess?.let { proc ->
                    runCatching { proc.destroy() }
                }
                updateHistoryStatus(_uiState.value.activeJob?.id, "Cancelling...", isSuccess = false)
                return START_NOT_STICKY
            }

            ACTION_START_QUEUE, null -> {
                val activeOrNext = _uiState.value.activeJob ?: pendingQueue.peek()
                val title = activeOrNext?.title ?: "Preparing download..."
                startForegroundCompat(
                    buildProgressNotification(
                        title = title,
                        subtitle = _uiState.value.progressText.ifBlank { "Starting background download..." },
                        percent = (_uiState.value.progressPercent * 100f).toInt(),
                        indeterminate = _uiState.value.progressPercent <= 0f
                    )
                )
                if (workerRunning.compareAndSet(false, true)) {
                    serviceScope.launch { processQueueLoop() }
                }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIF_PROGRESS_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_PROGRESS_ID, notification)
        }
    }

    private fun ensureChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS,
                "Media Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows background video & audio download progress"
                setShowBadge(false)
            }
            val completeChannel = NotificationChannel(
                CHANNEL_COMPLETE,
                "Download Completed",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when a download finishes or fails"
            }
            nm.createNotificationChannel(progressChannel)
            nm.createNotificationChannel(completeChannel)
        }
    }

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "XPlayer:DownloadWakeLock")?.apply {
                setReferenceCounted(false)
                acquire(60 * 60 * 1000L) // max 1h safety timeout
            }
        }
        if (wifiLock?.isHeld != true) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "XPlayer:DownloadWifiLock")?.apply {
                setReferenceCounted(false)
                runCatching { acquire() }
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private suspend fun processQueueLoop() {
        acquireLocks()
        try {
            while (true) {
                val job = pendingQueue.poll() ?: break
                val jobCancel = AtomicBoolean(false)
                activeJobCancel = jobCancel
                lastNotifUpdateAt = 0L
                lastNotifPercent = -1

                _uiState.update {
                    it.copy(
                        isDownloading = true,
                        activeJob = job,
                        queuedCount = pendingQueue.size,
                        progressPercent = 0f,
                        progressText = "Preparing..."
                    )
                }
                updateHistoryStatus(job.id, "Downloading...", isSuccess = false)
                executeJob(job, jobCancel)
                if (activeJobCancel === jobCancel) activeJobCancel = null
            }
        } finally {
            activeJobCancel = null
            workerRunning.set(false)
            _uiState.update {
                it.copy(
                    isDownloading = false,
                    activeJob = null,
                    queuedCount = 0,
                    progressPercent = 0f,
                    progressText = ""
                )
            }
            releaseLocks()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun updateHistoryStatus(jobId: String?, status: String, isSuccess: Boolean, savedUri: String? = null) {
        if (jobId == null) return
        _uiState.update { state ->
            val updated = state.recentDownloads.map { item ->
                if (item.id == jobId) {
                    item.copy(status = status, isSuccess = isSuccess, savedUriString = savedUri ?: item.savedUriString)
                } else {
                    item
                }
            }
            persistHistory(applicationContext, updated)
            state.copy(recentDownloads = updated)
        }
    }

    private fun postThrottledProgressNotification(req: DownloadJobRequest, percent: Int, statusText: String, indeterminate: Boolean) {
        val now = System.currentTimeMillis()
        if (now - lastNotifUpdateAt < 450L && percent == lastNotifPercent) return
        lastNotifUpdateAt = now
        lastNotifPercent = percent

        val queueSuffix = if (pendingQueue.isNotEmpty()) " (+${pendingQueue.size} queued)" else ""
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(
            NOTIF_PROGRESS_ID,
            buildProgressNotification(
                title = "${req.title}$queueSuffix",
                subtitle = statusText,
                percent = percent,
                indeterminate = indeterminate
            )
        )
    }

    private fun buildProgressNotification(
        title: String,
        subtitle: String,
        percent: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = Intent(this, OnlineStreamActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = Intent(this, MediaDownloadService::class.java).apply {
            action = ACTION_CANCEL_ACTIVE
        }
        val cancelPending = PendingIntent.getService(
            this,
            101,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openPending)
            .setProgress(100, percent.coerceIn(0, 100), indeterminate)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
            .build()
    }

    private fun postCompletionNotification(
        title: String,
        message: String,
        isSuccess: Boolean,
        playableUri: String?,
        mediaTitle: String
    ) {
        val targetIntent = if (isSuccess && !playableUri.isNullOrBlank()) {
            Intent(this, PlayerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("video_uri", playableUri)
                putExtra("video_title", mediaTitle)
            }
        } else {
            Intent(this, OnlineStreamActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        }
        val tapPending = PendingIntent.getActivity(
            this,
            completeNotifCounter.incrementAndGet(),
            targetIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CHANNEL_COMPLETE)
            .setSmallIcon(if (isSuccess) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(tapPending)
            .build()
        nm.notify(completeNotifCounter.incrementAndGet(), notif)
    }

    private fun buildAudioTrackSelector(track: YouTubeAudioQuality, preferLangFilter: Boolean): String {
        val fid = track.formatId.trim()
        val lang = track.languageCode.trim().replace(Regex("[^a-zA-Z0-9_-]"), "")
        return when {
            // yt-dlp evaluates format_id~= with Python re; end-of-string must be '$' (not Java '\z').
            preferLangFilter && fid.contains("-") && lang.isNotBlank() -> {
                val base = Regex.escape(fid.substringBefore("-"))
                "ba[format_id~='^($base)(-|$)'][language^=$lang]"
            }
            fid.isNotBlank() -> fid
            lang.isNotBlank() -> "ba[language^=$lang]"
            else -> "ba"
        }
    }

    private fun clearDirectoryContents(dir: File) {
        dir.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
    }

    private fun executeJob(req: DownloadJobRequest, jobCancel: AtomicBoolean) {
        val sanitizedBase = req.title
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .take(50)
            .ifBlank { "XPlayer_${System.currentTimeMillis()}" }

        val isTrimmed = req.trimEnabled &&
            (req.trimStartSec > 0L || (req.totalDurationSec > 0L && req.trimEndSec < req.totalDurationSec)) &&
            req.trimEndSec > req.trimStartSec
        val trimSuffix = if (isTrimmed) {
            " [${formatCompactTime(req.trimStartSec)}-${formatCompactTime(req.trimEndSec)}]"
        } else ""

        val usesOpusOrWebm = req.selectedAudioTracks.any {
            it.format.equals("OPUS", true) || it.format.equals("WEBM", true) || it.acodec.contains("opus", true)
        }
        val usesNonMp4Video = req.vcodec.startsWith("vp", true) || req.vcodec.startsWith("av01", true)
        val baseUsesMkv = !req.isAudio && (usesOpusOrWebm || usesNonMp4Video)
        val preferredVideoContainer = if (baseUsesMkv) "mkv" else "mp4"
        val defaultExt = if (req.isAudio) {
            if (req.audioFormat.contains("mp3", true)) "mp3" else "m4a"
        } else {
            preferredVideoContainer
        }

        val tempRoot = File(cacheDir, "xplayer_downloads").apply { if (!exists()) mkdirs() }
        val jobDir = File(tempRoot, "${req.id}_${uniqueIdCounter.getAndIncrement()}").apply { mkdirs() }
        val audioRescueDir = File(tempRoot, "${req.id}_audio_${uniqueIdCounter.getAndIncrement()}").apply { mkdirs() }
        val stashDir = File(tempRoot, "${req.id}_stash_${uniqueIdCounter.getAndIncrement()}").apply { mkdirs() }
        var lastErrorMsg = ""

        try {
            ExtractionEngine.ensureInitialized(applicationContext)

            val targetUrl = req.sourceUrl.ifBlank { req.directStreamUrl }
            val isPinterest = ExtractionEngine.isPinterestUrl(targetUrl) || ExtractionEngine.isPinterestUrl(req.directStreamUrl)
            val isYouTube = targetUrl.contains("youtube.", ignoreCase = true) || targetUrl.contains("youtu.be/", ignoreCase = true)
            var downloadedMediaFile: File? = null
            var downloadedSubFile: File? = null
            var stashedVideoOnly: File? = null
            var savedWithoutAudio = false
            var audioRescueAttempted = false

            fun createRequest(
                withThumbnail: Boolean,
                includeSubtitles: Boolean = true,
                useRigidFormat: Boolean = true,
                forceMkv: Boolean = baseUsesMkv,
                overrideExtractorArgs: String = req.extractorArgs
            ): YoutubeDLRequest {
                return YoutubeDLRequest(targetUrl).apply {
                    addOption("-o", "${jobDir.absolutePath}/media.%(ext)s")
                    addOption("--no-mtime")
                    addOption("--no-playlist")
                    addOption("--socket-timeout", "30")
                    addOption("--retries", "5")
                    addOption("--fragment-retries", "5")
                    addOption("--user-agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                    addOption("--geo-bypass")
                    if (isPinterest) {
                        addOption("--referer", "https://www.pinterest.com/")
                    }
                    if (overrideExtractorArgs.isNotBlank()) {
                        addOption("--extractor-args", overrideExtractorArgs)
                    }
                    // Note: YoutubeDL.getInstance().execute() automatically injects
                    // --ffmpeg-location <nativeLibraryDir>/libffmpeg.so and matching LD_LIBRARY_PATH.

                    if (isTrimmed) {
                        addOption("--download-sections", "*${formatHms(req.trimStartSec)}-${formatHms(req.trimEndSec)}")
                        if (req.forceKeyframesAtCuts) {
                            addOption("--force-keyframes-at-cuts")
                        }
                    }

                    if (withThumbnail) {
                        addOption("--embed-thumbnail")
                        addOption("--convert-thumbnails", "jpg")
                        addOption("--embed-metadata")
                    }

                    if (req.isAudio) {
                        addOption("-x")
                        val targetAudioExt = if (req.audioFormat.contains("mp3", true)) "mp3" else "m4a"
                        addOption("--audio-format", targetAudioExt)
                        addOption("--audio-quality", "0")
                        val pickedTrack = req.selectedAudioTracks.firstOrNull()
                        val audioExpr = when {
                            useRigidFormat && req.formatId.isNotBlank() && !req.formatId.equals("mp3", true) && !req.formatId.equals("m4a", true) ->
                                "${req.formatId}/bestaudio[ext=m4a]/bestaudio/best"
                            pickedTrack != null -> {
                                val sel1 = buildAudioTrackSelector(pickedTrack, preferLangFilter = true)
                                val sel2 = buildAudioTrackSelector(pickedTrack, preferLangFilter = false)
                                "$sel1/$sel2/bestaudio[ext=m4a]/bestaudio/best"
                            }
                            else -> "bestaudio[ext=m4a]/bestaudio/best"
                        }
                        addOption("-f", audioExpr)
                    } else {
                        val tracks = req.selectedAudioTracks
                        if (tracks.size >= 2) {
                            addOption("--audio-multistreams")
                        }

                        val heightClause = if (req.targetHeight > 0) "[height<=${req.targetHeight}]" else ""
                        val container = if (forceMkv) "mkv" else "mp4"
                        val formatExpr = if (!useRigidFormat) {
                            // Flexible retry: strongly prefer H.264+M4A (MP4) or any video+audio pair (MKV), never video-only.
                            if (forceMkv) {
                                "bestvideo$heightClause+bestaudio[ext=m4a]/bestvideo$heightClause+bestaudio/best$heightClause/best"
                            } else {
                                "bestvideo$heightClause[ext=mp4]+bestaudio[ext=m4a]/bestvideo$heightClause+bestaudio[ext=m4a]/bestvideo$heightClause+bestaudio/best$heightClause/best"
                            }
                        } else {
                            val vAtom = when {
                                tracks.isNotEmpty() && !req.hasAudioInVideoFormat && req.formatId.isNotBlank() -> req.formatId
                                tracks.isNotEmpty() && req.targetHeight > 0 -> "bestvideo$heightClause"
                                tracks.isNotEmpty() -> "bestvideo"
                                req.formatId.isNotBlank() -> req.formatId
                                req.targetHeight > 0 -> "bestvideo$heightClause[ext=mp4]"
                                else -> "bestvideo[ext=mp4]"
                            }
                            when {
                                tracks.isNotEmpty() && !req.hasAudioInVideoFormat -> {
                                    val filterAudioChain = tracks.joinToString("+") { buildAudioTrackSelector(it, preferLangFilter = true) }
                                    val idAudioChain = tracks.joinToString("+") { buildAudioTrackSelector(it, preferLangFilter = false) }
                                    val fallback = "bestvideo$heightClause[ext=mp4]+bestaudio[ext=m4a]/bestvideo$heightClause+bestaudio/best$heightClause/best"
                                    "$vAtom+$filterAudioChain/$vAtom+$idAudioChain/$vAtom+bestaudio[ext=m4a]/$vAtom+bestaudio/$fallback"
                                }
                                tracks.size > 1 && req.hasAudioInVideoFormat -> {
                                    val filterAudioChain = tracks.joinToString("+") { buildAudioTrackSelector(it, preferLangFilter = true) }
                                    val idAudioChain = tracks.joinToString("+") { buildAudioTrackSelector(it, preferLangFilter = false) }
                                    "$vAtom+$filterAudioChain/$vAtom+$idAudioChain/bestvideo$heightClause+bestaudio/best$heightClause/best"
                                }
                                req.formatId.isNotBlank() && req.hasAudioInVideoFormat ->
                                    "${req.formatId}/bestvideo$heightClause+bestaudio[ext=m4a]/bestvideo$heightClause+bestaudio/best$heightClause/best"
                                req.formatId.isNotBlank() && !req.hasAudioInVideoFormat ->
                                    "${req.formatId}+bestaudio[ext=m4a]/${req.formatId}+bestaudio/bestvideo$heightClause[ext=mp4]+bestaudio[ext=m4a]/bestvideo$heightClause+bestaudio/best$heightClause/best"
                                req.targetHeight > 0 ->
                                    "bestvideo$heightClause[ext=mp4]+bestaudio[ext=m4a]/bestvideo$heightClause+bestaudio/best$heightClause/best"
                                else ->
                                    "bestvideo[ext=mp4]+bestaudio[ext=m4a]/bestvideo+bestaudio/best"
                            }
                        }

                        addOption("-f", formatExpr)
                        addOption("--merge-output-format", container)

                        if (includeSubtitles && req.selectedSubtitles.isNotEmpty()) {
                            val subLangs = req.selectedSubtitles.joinToString(",") { it.languageCode }
                            addOption("--write-subs")
                            addOption("--write-auto-subs")
                            addOption("--sub-langs", subLangs)
                            addOption("--convert-subs", "srt")
                            addOption("--embed-subs")
                        }
                    }
                }
            }

            fun runYtDlpAttempt(
                withThumbnail: Boolean,
                includeSubtitles: Boolean = true,
                useRigidFormat: Boolean = true,
                forceMkv: Boolean = baseUsesMkv,
                overrideExtractorArgs: String = req.extractorArgs
            ) {
                if (jobCancel.get()) return
                val processId = "dl_${System.currentTimeMillis()}_${uniqueIdCounter.getAndIncrement()}"
                currentProcessId = processId
                try {
                    val request = createRequest(
                        withThumbnail = withThumbnail,
                        includeSubtitles = includeSubtitles,
                        useRigidFormat = useRigidFormat,
                        forceMkv = forceMkv,
                        overrideExtractorArgs = overrideExtractorArgs
                    )
                    YoutubeDL.getInstance().execute(request, processId) { progress, _, line ->
                        if (jobCancel.get()) return@execute
                        if (!line.isNullOrBlank() && line.contains("ERROR:", ignoreCase = true)) {
                            lastErrorMsg = line.substringAfter("ERROR:").trim()
                        }
                        val pctFloat = if (progress >= 0f) (progress / 100f).coerceIn(0f, 1f) else _uiState.value.progressPercent
                        val speedPart = if (!line.isNullOrBlank() && line.contains(" at ")) {
                            " • " + line.substringAfter(" at ").substringBefore("ETA").trim()
                        } else ""
                        val etaPart = if (!line.isNullOrBlank() && line.contains("ETA ")) {
                            " • ETA " + line.substringAfter("ETA ").trim().substringBefore(" ")
                        } else ""
                        val statusLine = if (progress >= 0f) {
                            "${progress.toInt()}%$speedPart$etaPart"
                        } else {
                            when {
                                isTrimmed -> "Trimming & processing with FFmpeg..."
                                req.selectedAudioTracks.size >= 2 -> "Muxing multiple audio tracks..."
                                else -> "Merging video & audio..."
                            }
                        }

                        _uiState.update {
                            it.copy(
                                progressPercent = pctFloat,
                                progressText = statusLine
                            )
                        }
                        postThrottledProgressNotification(
                            req = req,
                            percent = (pctFloat * 100f).toInt(),
                            statusText = statusLine,
                            indeterminate = progress < 0f
                        )
                    }
                } catch (ytdlError: Throwable) {
                    Log.w(TAG, "yt-dlp download note: ${ytdlError.message}")
                    if (lastErrorMsg.isBlank()) {
                        lastErrorMsg = ytdlError.message ?: "yt-dlp failed"
                    }
                } finally {
                    if (currentProcessId == processId) currentProcessId = null
                }
            }

            fun downloadBestAudioOnly(overrideExtractorArgs: String = ""): File? {
                if (jobCancel.get()) return null
                clearDirectoryContents(audioRescueDir)
                val processId = "dl_aud_${System.currentTimeMillis()}_${uniqueIdCounter.getAndIncrement()}"
                currentProcessId = processId
                return try {
                    _uiState.update { it.copy(progressText = "Fetching audio track...") }
                    postThrottledProgressNotification(req, 0, "Fetching audio track...", true)

                    val pickedTrack = req.selectedAudioTracks.firstOrNull()
                    val audioFormatExpr = when {
                        pickedTrack != null -> {
                            val sel1 = buildAudioTrackSelector(pickedTrack, preferLangFilter = true)
                            val sel2 = buildAudioTrackSelector(pickedTrack, preferLangFilter = false)
                            "$sel1/$sel2/bestaudio[ext=m4a]/bestaudio/ba"
                        }
                        else -> "bestaudio[ext=m4a]/bestaudio/ba"
                    }

                    val audioReq = YoutubeDLRequest(targetUrl).apply {
                        addOption("-o", "${audioRescueDir.absolutePath}/audio.%(ext)s")
                        addOption("--no-mtime")
                        addOption("--no-playlist")
                        addOption("--socket-timeout", "30")
                        addOption("--retries", "5")
                        addOption("--fragment-retries", "5")
                        addOption("--user-agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                        addOption("--geo-bypass")
                        if (isPinterest) {
                            addOption("--referer", "https://www.pinterest.com/")
                        }
                        if (overrideExtractorArgs.isNotBlank()) {
                            addOption("--extractor-args", overrideExtractorArgs)
                        }
                        if (isTrimmed) {
                            addOption("--download-sections", "*${formatHms(req.trimStartSec)}-${formatHms(req.trimEndSec)}")
                        }
                        addOption("-f", audioFormatExpr)
                    }

                    YoutubeDL.getInstance().execute(audioReq, processId) { progress, _, _ ->
                        if (jobCancel.get()) return@execute
                        if (progress >= 0f) {
                            val pct = (progress / 100f).coerceIn(0f, 1f)
                            val text = "Fetching audio: ${progress.toInt()}%"
                            _uiState.update { it.copy(progressPercent = pct, progressText = text) }
                            postThrottledProgressNotification(req, progress.toInt(), text, false)
                        }
                    }

                    val audioExts = setOf("m4a", "opus", "webm", "mp3", "aac", "ogg", "mp4")
                    audioRescueDir.listFiles()?.toList().orEmpty()
                        .filter { it.isFile && it.length() > 0L && it.extension.lowercase() in audioExts }
                        .firstOrNull { inspectMediaTracks(it).hasAudio }
                } catch (e: Throwable) {
                    Log.w(TAG, "Audio rescue download failed: ${e.message}")
                    null
                } finally {
                    if (currentProcessId == processId) currentProcessId = null
                }
            }

            fun tryMergeVideoAndAudio(videoPart: File, audioParts: List<File>, preferMkv: Boolean): File? {
                if (audioParts.isEmpty() || !videoPart.exists() || videoPart.length() <= 0L) return null
                _uiState.update { it.copy(progressText = "Muxing video & audio...") }
                postThrottledProgressNotification(req, 0, "Muxing video & audio...", true)

                val vExt = videoPart.extension.lowercase()
                val anyOpusOrWebmAudio = audioParts.any { it.extension.lowercase() in setOf("opus", "webm", "ogg") }
                val outExt = if (preferMkv || vExt in setOf("webm", "mkv")) "mkv" else "mp4"
                val muxOutFfmpeg = File(jobDir, "media_muxed_ff.$outExt")

                // 1. Primary: direct libffmpeg.so mux (stream-copy first; if MP4 + incompatible audio, transcode audio to AAC)
                val needsAacTranscode = outExt == "mp4" && anyOpusOrWebmAudio
                if (muxTracksWithFfmpeg(videoPart, audioParts, muxOutFfmpeg, transcodeAudioToAac = needsAacTranscode, jobCancel = jobCancel) &&
                    muxOutFfmpeg.exists() && muxOutFfmpeg.length() > 0L &&
                    inspectMediaTracks(muxOutFfmpeg).hasAudio
                ) {
                    return muxOutFfmpeg
                }

                // 1b. If MP4 stream-copy failed, retry MKV stream-copy via libffmpeg.so
                if (outExt != "mkv" && !jobCancel.get()) {
                    val muxOutMkv = File(jobDir, "media_muxed_ff.mkv")
                    if (muxTracksWithFfmpeg(videoPart, audioParts, muxOutMkv, transcodeAudioToAac = false, jobCancel = jobCancel) &&
                        muxOutMkv.exists() && muxOutMkv.length() > 0L &&
                        inspectMediaTracks(muxOutMkv).hasAudio
                    ) {
                        return muxOutMkv
                    }
                }

                // 1c. If copy failed due to bitstream quirk, transcode audio to AAC into MP4
                if (!needsAacTranscode && !jobCancel.get()) {
                    val muxOutAac = File(jobDir, "media_muxed_aac.mp4")
                    if (muxTracksWithFfmpeg(videoPart, audioParts, muxOutAac, transcodeAudioToAac = true, jobCancel = jobCancel) &&
                        muxOutAac.exists() && muxOutAac.length() > 0L &&
                        inspectMediaTracks(muxOutAac).hasAudio
                    ) {
                        return muxOutAac
                    }
                }

                // 2. Backup: Android MediaMuxer (supports both MP4 H.264/HEVC+AAC and WebM VP8/VP9+Opus/Vorbis)
                if (!jobCancel.get()) {
                    val muxOutNativeMp4 = File(jobDir, "media_muxed_mm.mp4")
                    if (muxTracksWithMediaMuxer(videoPart, audioParts, muxOutNativeMp4, isWebm = false, jobCancel = jobCancel) &&
                        muxOutNativeMp4.exists() && muxOutNativeMp4.length() > 0L &&
                        inspectMediaTracks(muxOutNativeMp4).hasAudio
                    ) {
                        return muxOutNativeMp4
                    }
                    val muxOutNativeWebm = File(jobDir, "media_muxed_mm.webm")
                    if (muxTracksWithMediaMuxer(videoPart, audioParts, muxOutNativeWebm, isWebm = true, jobCancel = jobCancel) &&
                        muxOutNativeWebm.exists() && muxOutNativeWebm.length() > 0L &&
                        inspectMediaTracks(muxOutNativeWebm).hasAudio
                    ) {
                        return muxOutNativeWebm
                    }
                }

                return null
            }

            fun resolveJobOutputFiles(): Pair<File?, File?> {
                val mediaExts = setOf("mp4", "mkv", "webm", "m4a", "mp3", "opus", "aac", "ogg")
                val produced = jobDir.listFiles()?.toList().orEmpty()
                    .filter { it.isFile && it.length() > 0L && it.extension.lowercase() in mediaExts }
                if (produced.isEmpty()) return null to null

                if (req.isAudio) {
                    val fragmentRegex = Regex(".*\\.f\\d+.*", RegexOption.IGNORE_CASE)
                    val merged = produced.firstOrNull { !fragmentRegex.matches(it.nameWithoutExtension) } ?: produced.firstOrNull()
                    return merged to null
                }

                val fragmentRegex = Regex(".*\\.f\\d+.*", RegexOption.IGNORE_CASE)
                val inspected = produced.map { it to inspectMediaTracks(it) }
                // 1. Prefer any already-merged file that genuinely has both video AND audio (verified via MediaExtractor + FFmpeg).
                val completeWithAudio = inspected.firstOrNull { (f, info) ->
                    !fragmentRegex.matches(f.nameWithoutExtension) && info.hasVideo && info.hasAudio
                }?.first ?: inspected.firstOrNull { (_, info) ->
                    info.hasVideo && info.hasAudio
                }?.first
                if (completeWithAudio != null) {
                    return completeWithAudio to null
                }

                // 2. Separate video-only + audio-only files left in jobDir -> mux them ourselves!
                val videoPart = inspected.firstOrNull { (_, info) -> info.hasVideo && !info.hasAudio }?.first
                    ?: produced.firstOrNull { it.extension.lowercase() in setOf("mp4", "mkv", "webm") && fragmentRegex.matches(it.nameWithoutExtension) }
                val audioParts = inspected.filter { (_, info) -> info.hasAudio && !info.hasVideo }.map { it.first }
                    .ifEmpty { produced.filter { it.extension.lowercase() in setOf("m4a", "opus", "mp3", "aac", "ogg") } }

                if (videoPart != null && audioParts.isNotEmpty()) {
                    val merged = tryMergeVideoAndAudio(videoPart, audioParts, preferMkv = baseUsesMkv)
                    if (merged != null) return merged to null
                }

                // 3. Do NOT accept a video-only file as complete! Return it as second element for Audio-Rescue.
                val silentVideoOnly = inspected.firstOrNull { (_, info) -> info.hasVideo && !info.hasAudio }?.first
                return null to silentVideoOnly
            }

            fun stashSilentVideoIfBetter(candidate: File?) {
                if (candidate == null || !candidate.exists() || candidate.length() <= 0L) return
                val currentSize = stashedVideoOnly?.length() ?: 0L
                if (candidate.length() > currentSize) {
                    val dest = File(stashDir, "video_only.${candidate.extension.ifBlank { "mp4" }}")
                    runCatching {
                        candidate.copyTo(dest, overwrite = true)
                        stashedVideoOnly = dest
                    }
                }
            }

            // --- Attempt 1: requested format & container ---
            runYtDlpAttempt(
                withThumbnail = req.embedThumbnail,
                includeSubtitles = true,
                useRigidFormat = true,
                forceMkv = baseUsesMkv,
                overrideExtractorArgs = req.extractorArgs
            )

            if (jobCancel.get()) {
                updateHistoryStatus(req.id, "Cancelled", isSuccess = false)
                postCompletionNotification(
                    title = "Download Cancelled",
                    message = req.title,
                    isSuccess = false,
                    playableUri = null,
                    mediaTitle = req.title
                )
                return
            }

            val (attempt1Ok, attempt1Silent) = resolveJobOutputFiles()
            downloadedMediaFile = attempt1Ok
            stashSilentVideoIfBetter(attempt1Silent)

            // Capture any downloaded subtitles before cleanup
            val producedAfterAttempt1 = jobDir.listFiles()?.toList().orEmpty()
            downloadedSubFile = producedAfterAttempt1.firstOrNull { f ->
                f.isFile && f.length() > 0L && f.extension.lowercase() in setOf("srt", "vtt")
            }

            // --- Audio Rescue on Attempt 1's video-only file ---
            if (downloadedMediaFile == null && !req.isAudio && stashedVideoOnly != null && !jobCancel.get()) {
                audioRescueAttempted = true
                val rescuedAudio = downloadBestAudioOnly(req.extractorArgs)
                    ?: if (isYouTube && !jobCancel.get()) downloadBestAudioOnly("youtube:player_client=android,ios,web") else null
                if (rescuedAudio != null) {
                    downloadedMediaFile = tryMergeVideoAndAudio(stashedVideoOnly!!, listOf(rescuedAudio), preferMkv = baseUsesMkv)
                }
            }

            // --- Attempt 2: clean flexible retry in MKV (no thumbnail/sub embed, no rigid formatId) ---
            if (downloadedMediaFile == null && !jobCancel.get()) {
                lastErrorMsg = ""
                clearDirectoryContents(jobDir)
                _uiState.update { it.copy(progressText = "Retrying with best compatible video & audio...") }
                postThrottledProgressNotification(req, 0, "Retrying with compatible audio...", true)
                runYtDlpAttempt(
                    withThumbnail = false,
                    includeSubtitles = false,
                    useRigidFormat = false,
                    forceMkv = !req.isAudio,
                    overrideExtractorArgs = ""
                )
                val (attempt2Ok, attempt2Silent) = resolveJobOutputFiles()
                downloadedMediaFile = attempt2Ok
                stashSilentVideoIfBetter(attempt2Silent)

                if (downloadedMediaFile == null && !req.isAudio && stashedVideoOnly != null && !jobCancel.get() && !audioRescueAttempted) {
                    audioRescueAttempted = true
                    val rescuedAudio = downloadBestAudioOnly("")
                    if (rescuedAudio != null) {
                        downloadedMediaFile = tryMergeVideoAndAudio(stashedVideoOnly!!, listOf(rescuedAudio), preferMkv = true)
                    }
                }
            }

            // --- Attempt 3 (YouTube): alternate client (android,web) in MKV ---
            if (downloadedMediaFile == null && !req.isAudio && isYouTube && !jobCancel.get()) {
                lastErrorMsg = ""
                clearDirectoryContents(jobDir)
                _uiState.update { it.copy(progressText = "Trying alternate YouTube client...") }
                postThrottledProgressNotification(req, 0, "Trying alternate YouTube client...", true)
                runYtDlpAttempt(
                    withThumbnail = false,
                    includeSubtitles = false,
                    useRigidFormat = false,
                    forceMkv = true,
                    overrideExtractorArgs = "youtube:player_client=android,web"
                )
                val (attempt3Ok, attempt3Silent) = resolveJobOutputFiles()
                downloadedMediaFile = attempt3Ok
                stashSilentVideoIfBetter(attempt3Silent)

                if (downloadedMediaFile == null && stashedVideoOnly != null && !jobCancel.get()) {
                    val rescuedAudio = downloadBestAudioOnly("youtube:player_client=android,web")
                        ?: downloadBestAudioOnly("youtube:player_client=ios")
                    if (rescuedAudio != null) {
                        downloadedMediaFile = tryMergeVideoAndAudio(stashedVideoOnly!!, listOf(rescuedAudio), preferMkv = true)
                    }
                }
            }

            // Direct progressive HTTP stream fallback (includes direct Pinterest v1.pinimg.com MP4 links)
            val isDirectMp4OrAudio = req.directStreamUrl.startsWith("http", ignoreCase = true) &&
                !req.directStreamUrl.contains(".m3u8", ignoreCase = true) &&
                !req.directStreamUrl.contains(".mpd", ignoreCase = true)
            if (downloadedMediaFile == null &&
                !jobCancel.get() &&
                !isTrimmed &&
                req.selectedAudioTracks.size <= 1 &&
                isDirectMp4OrAudio &&
                (req.isAudio || req.hasAudioInVideoFormat || isPinterest)
            ) {
                _uiState.update { it.copy(progressText = "Downloading direct stream...") }
                postThrottledProgressNotification(req, 0, "Downloading direct stream...", true)

                val fallbackFile = File(jobDir, "media.$defaultExt")
                val client = OkHttpClient.Builder()
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(60, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build()
                val reqBuilder = Request.Builder()
                    .url(req.directStreamUrl)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                if (isPinterest) {
                    reqBuilder.header("Referer", "https://www.pinterest.com/")
                }
                val call = client.newCall(reqBuilder.build())
                currentHttpCall = call
                try {
                    call.execute().use { resp ->
                        if (resp.isSuccessful && resp.body != null) {
                            val body = resp.body!!
                            val totalBytes = body.contentLength()
                            var bytesCopied = 0L
                            body.byteStream().use { input ->
                                fallbackFile.outputStream().use { output ->
                                    val buffer = ByteArray(32 * 1024)
                                    var read = input.read(buffer)
                                    while (read != -1 && !jobCancel.get()) {
                                        output.write(buffer, 0, read)
                                        bytesCopied += read
                                        if (totalBytes > 0L) {
                                            val p = (bytesCopied.toFloat() / totalBytes).coerceIn(0f, 1f)
                                            val text = "${(p * 100).toInt()}% (${bytesCopied / (1024 * 1024)} MB)"
                                            _uiState.update { it.copy(progressPercent = p, progressText = text) }
                                            postThrottledProgressNotification(req, (p * 100).toInt(), text, false)
                                        }
                                        read = input.read(buffer)
                                    }
                                }
                            }
                            if (!jobCancel.get() && fallbackFile.exists() && fallbackFile.length() > 0L) {
                                downloadedMediaFile = fallbackFile
                            }
                        } else {
                            lastErrorMsg = "HTTP ${resp.code}"
                        }
                    }
                } catch (httpErr: Throwable) {
                    if (lastErrorMsg.isBlank()) lastErrorMsg = httpErr.message ?: "Stream error"
                } finally {
                    if (currentHttpCall === call) currentHttpCall = null
                }
            }

            // For non-YouTube sources (e.g. silent Pinterest GIF/clip), allow saving the video-only file with clear label.
            // For YouTube, never silently report "Download Complete" for a mute video!
            if (downloadedMediaFile == null && !req.isAudio && !isYouTube && stashedVideoOnly != null && !jobCancel.get()) {
                downloadedMediaFile = stashedVideoOnly
                savedWithoutAudio = true
            }

            if (jobCancel.get()) {
                updateHistoryStatus(req.id, "Cancelled", isSuccess = false)
                postCompletionNotification(
                    title = "Download Cancelled",
                    message = req.title,
                    isSuccess = false,
                    playableUri = null,
                    mediaTitle = req.title
                )
                return
            }

            val mediaFile = downloadedMediaFile
            val subFile = downloadedSubFile
            if (mediaFile != null && mediaFile.exists() && mediaFile.length() > 0L) {
                val actualExt = mediaFile.extension.ifBlank { defaultExt }
                val finalName = "$sanitizedBase$trimSuffix.$actualExt"
                val customUri = req.customTreeUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
                val saveResult = saveFileToChosenFolder(
                    srcFile = mediaFile,
                    displayName = finalName,
                    isAudio = req.isAudio,
                    folderChoice = req.folderChoice,
                    customTreeUri = customUri,
                    subtitleFile = subFile
                )

                if (saveResult != null) {
                    val (savedLocation, playableUri, subSaved) = saveResult
                    val subNote = if (subSaved) " (with CC)" else ""
                    val audioNote = if (savedWithoutAudio) " (no audio)" else ""
                    updateHistoryStatus(
                        jobId = req.id,
                        status = "Saved to $savedLocation$subNote$audioNote",
                        isSuccess = true,
                        savedUri = playableUri
                    )
                    postCompletionNotification(
                        title = "Download Complete",
                        message = "$finalName saved to $savedLocation$audioNote",
                        isSuccess = true,
                        playableUri = playableUri,
                        mediaTitle = req.title
                    )
                } else {
                    updateHistoryStatus(req.id, "Failed saving to storage", isSuccess = false)
                    postCompletionNotification(
                        title = "Save Failed",
                        message = "Could not save $finalName to storage",
                        isSuccess = false,
                        playableUri = null,
                        mediaTitle = req.title
                    )
                }
            } else {
                val reason = when {
                    isYouTube && stashedVideoOnly != null ->
                        "Could not merge audio track for this quality. Try OTA Update or a different resolution."
                    lastErrorMsg.isNotBlank() -> lastErrorMsg
                    else -> "Network or extraction error. Try OTA Update."
                }
                updateHistoryStatus(req.id, "Failed: $reason", isSuccess = false)
                postCompletionNotification(
                    title = "Download Failed",
                    message = "${req.title}: $reason",
                    isSuccess = false,
                    playableUri = null,
                    mediaTitle = req.title
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Job error: ${e.message}", e)
            val msg = e.message ?: "Unknown error"
            updateHistoryStatus(req.id, "Error: $msg", isSuccess = false)
            postCompletionNotification(
                title = "Download Failed",
                message = "${req.title}: $msg",
                isSuccess = false,
                playableUri = null,
                mediaTitle = req.title
            )
        } finally {
            jobDir.deleteRecursively()
            audioRescueDir.deleteRecursively()
            stashDir.deleteRecursively()
        }
    }

    private data class TrackInspection(val hasVideo: Boolean, val hasAudio: Boolean)

    private fun probeTracksWithFfmpeg(file: File): TrackInspection? {
        val ffmpegBin = ExtractionEngine.resolveFfmpegExecutable(applicationContext) ?: return null
        if (!ffmpegBin.exists() || !ffmpegBin.canExecute()) return null
        return try {
            val pb = ProcessBuilder(ffmpegBin.absolutePath, "-hide_banner", "-i", file.absolutePath)
                .redirectErrorStream(true)
            pb.environment().putAll(ExtractionEngine.buildFfmpegEnvironment(applicationContext))
            val proc = pb.start()
            val output = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor(10, TimeUnit.SECONDS)
            runCatching { proc.destroy() }
            val hasVideo = Regex("""Stream #\d+:\d+.*:\s*Video:""").containsMatchIn(output)
            val hasAudio = Regex("""Stream #\d+:\d+.*:\s*Audio:""").containsMatchIn(output)
            TrackInspection(hasVideo = hasVideo, hasAudio = hasAudio)
        } catch (e: Throwable) {
            Log.w(TAG, "FFmpeg probe failed for ${file.name}: ${e.message}")
            null
        }
    }

    private fun inspectMediaTracks(file: File): TrackInspection {
        var hasVideo = false
        var hasAudio = false
        var extractorFailed = false
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) hasVideo = true
                if (mime.startsWith("audio/")) hasAudio = true
            }
        } catch (e: Throwable) {
            extractorFailed = true
            Log.w(TAG, "Track inspect failed for ${file.name}: ${e.message}")
        } finally {
            runCatching { extractor.release() }
        }
        // Double-check with libffmpeg.so whenever MediaExtractor failed or reported no audio
        // (MediaExtractor often misses Opus/AV1/MKV audio tracks on Android).
        if (extractorFailed || !hasAudio) {
            val ffProbe = probeTracksWithFfmpeg(file)
            if (ffProbe != null) {
                hasVideo = hasVideo || ffProbe.hasVideo
                hasAudio = hasAudio || ffProbe.hasAudio
            }
        }
        return TrackInspection(hasVideo = hasVideo, hasAudio = hasAudio)
    }

    private fun muxTracksWithFfmpeg(
        videoFile: File,
        audioFiles: List<File>,
        outputFile: File,
        transcodeAudioToAac: Boolean,
        jobCancel: AtomicBoolean
    ): Boolean {
        if (jobCancel.get()) return false
        val ffmpegBin = ExtractionEngine.resolveFfmpegExecutable(applicationContext) ?: return false
        if (!ffmpegBin.exists() || !ffmpegBin.canExecute()) return false
        runCatching { if (outputFile.exists()) outputFile.delete() }

        val cmd = mutableListOf(
            ffmpegBin.absolutePath,
            "-y",
            "-hide_banner",
            "-loglevel", "error",
            "-i", videoFile.absolutePath
        )
        audioFiles.forEach { af ->
            cmd.add("-i")
            cmd.add(af.absolutePath)
        }
        cmd.add("-map")
        cmd.add("0:v:0")
        for (idx in audioFiles.indices) {
            cmd.add("-map")
            cmd.add("${idx + 1}:a:0")
        }
        cmd.add("-c:v")
        cmd.add("copy")
        if (transcodeAudioToAac) {
            cmd.add("-c:a")
            cmd.add("aac")
            cmd.add("-b:a")
            cmd.add("192k")
        } else {
            cmd.add("-c:a")
            cmd.add("copy")
        }
        if (outputFile.extension.equals("mp4", ignoreCase = true)) {
            cmd.add("-movflags")
            cmd.add("+faststart")
        }
        cmd.add(outputFile.absolutePath)

        var proc: Process? = null
        return try {
            val pb = ProcessBuilder(cmd).redirectErrorStream(true)
            pb.environment().putAll(ExtractionEngine.buildFfmpegEnvironment(applicationContext))
            proc = pb.start()
            currentFfmpegProcess = proc
            // Drain output so ffmpeg never blocks on a full pipe buffer
            val errOut = proc.inputStream.bufferedReader().use { it.readText() }
            val exitCode = proc.waitFor()
            if (exitCode != 0 || jobCancel.get()) {
                Log.w(TAG, "FFmpeg mux exited $exitCode: ${errOut.take(300)}")
                runCatching { outputFile.delete() }
                false
            } else {
                outputFile.exists() && outputFile.length() > 0L
            }
        } catch (e: Throwable) {
            Log.w(TAG, "FFmpeg mux error: ${e.message}")
            runCatching { outputFile.delete() }
            false
        } finally {
            if (currentFfmpegProcess === proc) currentFfmpegProcess = null
            runCatching { proc?.destroy() }
        }
    }

    private fun isMuxerCompatibleMime(mime: String, isWebm: Boolean): Boolean {
        return if (isWebm) {
            mime == "video/x-vnd.on2.vp8" ||
                mime == "video/x-vnd.on2.vp9" ||
                mime == "audio/opus" ||
                mime == "audio/vorbis"
        } else {
            mime == "video/avc" ||
                mime == "video/hevc" ||
                mime == "video/mp4v-es" ||
                mime == "video/3gpp" ||
                mime == "audio/mp4a-latm" ||
                mime == "audio/3gpp" ||
                mime == "audio/amr-wb"
        }
    }

    private fun muxTracksWithMediaMuxer(
        videoFile: File,
        audioFiles: List<File>,
        outputFile: File,
        isWebm: Boolean = false,
        jobCancel: AtomicBoolean
    ): Boolean {
        runCatching { if (outputFile.exists()) outputFile.delete() }
        val muxerFormat = if (isWebm) {
            MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
        } else {
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        }
        val muxer = try {
            MediaMuxer(outputFile.absolutePath, muxerFormat)
        } catch (e: Throwable) {
            Log.w(TAG, "MediaMuxer init failed (webm=$isWebm): ${e.message}")
            return false
        }

        val extractors = mutableListOf<Pair<MediaExtractor, Int>>()
        var started = false
        return try {
            val videoExtractor = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
            var videoTrackAdded = false
            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && isMuxerCompatibleMime(mime, isWebm)) {
                    videoExtractor.selectTrack(i)
                    val outTrackIdx = muxer.addTrack(fmt)
                    extractors.add(videoExtractor to outTrackIdx)
                    videoTrackAdded = true
                    break
                }
            }
            if (!videoTrackAdded) {
                runCatching { videoExtractor.release() }
                return false
            }

            var audioTracksAdded = 0
            for (audioFile in audioFiles) {
                val audioExtractor = MediaExtractor()
                try {
                    audioExtractor.setDataSource(audioFile.absolutePath)
                    var added = false
                    for (i in 0 until audioExtractor.trackCount) {
                        val fmt = audioExtractor.getTrackFormat(i)
                        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("audio/") && isMuxerCompatibleMime(mime, isWebm)) {
                            audioExtractor.selectTrack(i)
                            val outTrackIdx = muxer.addTrack(fmt)
                            extractors.add(audioExtractor to outTrackIdx)
                            added = true
                            audioTracksAdded++
                            break
                        }
                    }
                    if (!added) runCatching { audioExtractor.release() }
                } catch (e: Throwable) {
                    Log.w(TAG, "Audio extractor failed for ${audioFile.name}: ${e.message}")
                    runCatching { audioExtractor.release() }
                }
            }

            if (audioTracksAdded == 0) {
                return false
            }

            muxer.start()
            started = true

            var buffer = ByteBuffer.allocate(1024 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()
            for ((extractor, outTrackIdx) in extractors) {
                var lastPtsUs = Long.MIN_VALUE
                while (!jobCancel.get()) {
                    var sampleSize = try {
                        extractor.readSampleData(buffer, 0)
                    } catch (_: IllegalArgumentException) {
                        val bigger = buffer.capacity() * 2
                        if (bigger > 16 * 1024 * 1024) break
                        buffer = ByteBuffer.allocate(bigger)
                        extractor.readSampleData(buffer, 0)
                    }
                    if (sampleSize < 0) break
                    val rawPts = extractor.sampleTime
                    if (rawPts < 0L) {
                        extractor.advance()
                        continue
                    }
                    val safePts = if (lastPtsUs != Long.MIN_VALUE && rawPts < lastPtsUs) lastPtsUs else rawPts
                    lastPtsUs = safePts

                    val extFlags = extractor.sampleFlags
                    var codecFlags = 0
                    if ((extFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    }
                    bufferInfo.offset = 0
                    bufferInfo.size = sampleSize
                    bufferInfo.presentationTimeUs = safePts
                    bufferInfo.flags = codecFlags
                    muxer.writeSampleData(outTrackIdx, buffer, bufferInfo)
                    extractor.advance()
                }
            }
            !jobCancel.get()
        } catch (e: Throwable) {
            Log.w(TAG, "MediaMuxer merge error (webm=$isWebm): ${e.message}", e)
            runCatching { outputFile.delete() }
            false
        } finally {
            for ((ext, _) in extractors) {
                runCatching { ext.release() }
            }
            if (started) {
                runCatching { muxer.stop() }
            }
            runCatching { muxer.release() }
        }
    }

    private fun resolvePrimaryTreePath(treeUri: Uri): File? {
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

    private fun mimeForFileName(displayName: String, isAudio: Boolean): String {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus", "ogg" -> "audio/ogg"
            "mkv" -> "video/x-matroska"
            "webm" -> if (isAudio) "audio/webm" else "video/webm"
            else -> if (isAudio) "audio/mp4" else "video/mp4"
        }
    }

    private fun subtitleMime(subFile: File): String {
        return when (subFile.extension.lowercase()) {
            "vtt" -> "text/vtt"
            else -> "application/x-subrip"
        }
    }

    private fun recordCustomDownloadPath(path: String) {
        val prefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
        val updatedSet = HashSet(prefs.getStringSet("custom_download_paths", emptySet()) ?: emptySet())
        updatedSet.add(path)
        prefs.edit()
            .putString("custom_download_path", path)
            .putStringSet("custom_download_paths", updatedSet)
            .apply()
    }

    private fun saveFileToChosenFolder(
        srcFile: File,
        displayName: String,
        isAudio: Boolean,
        folderChoice: SaveFolderChoice,
        customTreeUri: Uri? = null,
        subtitleFile: File? = null
    ): Triple<String, String?, Boolean>? {
        val mime = mimeForFileName(displayName, isAudio)

        if (folderChoice == SaveFolderChoice.CUSTOM_TREE && customTreeUri != null) {
            val resolvedDir = resolvePrimaryTreePath(customTreeUri)
            if (resolvedDir != null) {
                val directResult = runCatching {
                    if ((resolvedDir.exists() || resolvedDir.mkdirs()) && resolvedDir.canWrite()) {
                        val dest = File(resolvedDir, displayName)
                        srcFile.copyTo(dest, overwrite = true)
                        var subSaved = false
                        if (subtitleFile != null && subtitleFile.exists()) {
                            subSaved = runCatching {
                                val subName = displayName.substringBeforeLast('.') + "." + subtitleFile.extension
                                subtitleFile.copyTo(File(resolvedDir, subName), overwrite = true)
                                true
                            }.getOrDefault(false)
                        }
                        recordCustomDownloadPath(resolvedDir.absolutePath)
                        MediaScannerConnection.scanFile(this, arrayOf(dest.absolutePath), null, null)
                        Triple(resolvedDir.name.ifBlank { "Custom Folder" }, dest.absolutePath, subSaved)
                    } else null
                }.onFailure {
                    Log.w(TAG, "Direct custom folder copy failed, falling back to SAF: ${it.message}")
                }.getOrNull()
                if (directResult != null) return directResult
            }

            var createdUri: Uri? = null
            return try {
                val parentDocId = DocumentsContract.getTreeDocumentId(customTreeUri)
                val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(customTreeUri, parentDocId)
                createdUri = DocumentsContract.createDocument(contentResolver, parentDocUri, mime, displayName)
                if (createdUri != null) {
                    val outStream = contentResolver.openOutputStream(createdUri)
                        ?: throw IllegalStateException("Cannot open SAF output stream")
                    outStream.use { out ->
                        srcFile.inputStream().use { inp -> inp.copyTo(out) }
                    }
                    var subSaved = false
                    if (subtitleFile != null && subtitleFile.exists()) {
                        subSaved = runCatching {
                            val subName = displayName.substringBeforeLast('.') + "." + subtitleFile.extension
                            val subUri = DocumentsContract.createDocument(
                                contentResolver,
                                parentDocUri,
                                subtitleMime(subtitleFile),
                                subName
                            )
                            if (subUri != null) {
                                contentResolver.openOutputStream(subUri)?.use { out ->
                                    subtitleFile.inputStream().use { inp -> inp.copyTo(out) }
                                }
                                true
                            } else false
                        }.getOrDefault(false)
                    }
                    Triple("Custom Folder", createdUri.toString(), subSaved)
                } else null
            } catch (e: Exception) {
                createdUri?.let { runCatching { DocumentsContract.deleteDocument(contentResolver, it) } }
                Log.w(TAG, "SAF save error: ${e.message}")
                null
            }
        }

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
                val uri = contentResolver.insert(collection, values)
                if (uri != null) {
                    try {
                        val outStream = contentResolver.openOutputStream(uri)
                            ?: throw IllegalStateException("Cannot open MediaStore output stream")
                        outStream.use { out ->
                            srcFile.inputStream().use { inp -> inp.copyTo(out) }
                        }
                        values.clear()
                        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                        contentResolver.update(uri, values, null, null)
                    } catch (writeErr: Throwable) {
                        runCatching { contentResolver.delete(uri, null, null) }
                        throw writeErr
                    }

                    // Save external subtitle separately so subtitle issues never fail an already-saved video
                    var subSaved = false
                    if (subtitleFile != null && subtitleFile.exists()) {
                        subSaved = runCatching {
                            val subName = displayName.substringBeforeLast('.') + "." + subtitleFile.extension
                            // MediaStore.Downloads ONLY accepts Download/* as RELATIVE_PATH on Android 11+
                            val subRelPath = if (relPath.startsWith("Download")) relPath else "Download/XPlayer"
                            val subValues = ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, subName)
                                put(MediaStore.MediaColumns.MIME_TYPE, subtitleMime(subtitleFile))
                                put(MediaStore.MediaColumns.RELATIVE_PATH, subRelPath)
                            }
                            val subUri = contentResolver.insert(
                                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                                subValues
                            ) ?: return@runCatching false
                            try {
                                val subOut = contentResolver.openOutputStream(subUri)
                                    ?: throw IllegalStateException("Cannot open subtitle stream")
                                subOut.use { out ->
                                    subtitleFile.inputStream().use { inp -> inp.copyTo(out) }
                                }
                                true
                            } catch (subErr: Throwable) {
                                runCatching { contentResolver.delete(subUri, null, null) }
                                false
                            }
                        }.getOrDefault(false)
                    }
                    return Triple(relPath, uri.toString(), subSaved)
                }
            }

            if (!targetDir.exists()) targetDir.mkdirs()
            val dest = File(targetDir, displayName)
            srcFile.copyTo(dest, overwrite = true)
            var subSaved = false
            if (subtitleFile != null && subtitleFile.exists()) {
                subSaved = runCatching {
                    val subName = displayName.substringBeforeLast('.') + "." + subtitleFile.extension
                    subtitleFile.copyTo(File(targetDir, subName), overwrite = true)
                    true
                }.getOrDefault(false)
            }
            MediaScannerConnection.scanFile(this, arrayOf(dest.absolutePath), null, null)
            Triple(relPath, dest.absolutePath, subSaved)
        } catch (e: Exception) {
            Log.w(TAG, "Saving media error: ${e.message}")
            null
        }
    }
}
