package com.Shyam.xplayer.util

import android.content.Context
import android.util.Log
import com.Shyam.xplayer.model.YouTubeAudioQuality
import com.Shyam.xplayer.model.YouTubeChapter
import com.Shyam.xplayer.model.YouTubeSubtitle
import com.Shyam.xplayer.model.YouTubeVideoItem
import com.Shyam.xplayer.model.YouTubeVideoQuality
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object ExtractionEngine {

    private const val TAG = "ExtractionEngine"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val extractionCache = ConcurrentHashMap<String, YouTubeVideoItem>()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Volatile
    private var enginesInitialized = false

    @Synchronized
    fun ensureInitialized(context: Context) {
        val appCtx = context.applicationContext
        val ytdlOk = runCatching { YoutubeDL.getInstance().init(appCtx) }
            .onFailure { Log.e(TAG, "YoutubeDL init failed: ${it.message}", it) }
            .isSuccess
        val ffmpegOk = runCatching { FFmpeg.getInstance().init(appCtx) }
            .onFailure { Log.e(TAG, "FFmpeg init failed: ${it.message}", it) }
            .isSuccess
        enginesInitialized = ytdlOk && ffmpegOk
    }

    fun resolveFfmpegExecutable(context: Context): File? {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val candidates = listOf(
            File(appCtx.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(appCtx.noBackupFilesDir, "youtubedl-android/ffmpeg/usr/bin/ffmpeg"),
            File(appCtx.noBackupFilesDir, "youtubedl-android/bin/ffmpeg"),
            File(appCtx.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        )
        return candidates.firstOrNull { it.exists() && it.length() > 0L && it.canExecute() }
            ?: candidates.firstOrNull { it.exists() && it.length() > 0L }
    }

    fun getInstalledVersion(context: Context): String {
        ensureInitialized(context)
        return runCatching { YoutubeDL.getInstance().version(context.applicationContext) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "Built-in"
    }

    fun getCached(url: String): YouTubeVideoItem? {
        val clean = sanitizeUrl(url)
        return extractionCache[clean] ?: extractionCache[url]
    }

    fun sanitizeUrl(input: String): String {
        val s = input.trim().trim('\'', '"', '<', '>', '`', ' ', '\t', '\n')

        if (s.contains("http://") || s.contains("https://")) {
            val url = if (s.startsWith("http")) s else "https://" + s.substringAfter("://")
            if (url.contains("youtu.be/")) {
                val id = url.substringAfter("youtu.be/").substringBefore("?").substringBefore("&").substringBefore("/")
                return "https://www.youtube.com/watch?v=$id"
            }
            if (url.contains("youtube.com/shorts/")) {
                val id = url.substringAfter("youtube.com/shorts/").substringBefore("?").substringBefore("&").substringBefore("/")
                return "https://www.youtube.com/watch?v=$id"
            }
            return url
        }

        if (s.contains("youtu.be/")) {
            val id = s.substringAfter("youtu.be/").substringBefore("?").substringBefore("&")
            return "https://www.youtube.com/watch?v=$id"
        }
        if (s.contains("shorts/")) {
            val id = s.substringAfter("shorts/").substringBefore("?").substringBefore("&")
            return "https://www.youtube.com/watch?v=$id"
        }

        val idCandidate = s.substringBefore("?").substringBefore("&").trim('-', '_', '\'')
        if (idCandidate.length in 10..12 && idCandidate.matches(Regex("[a-zA-Z0-9_-]+"))) {
            return "https://www.youtube.com/watch?v=$idCandidate"
        }

        if (s.startsWith("www.") || s.contains(".com") || s.contains(".org") || s.contains(".net")) {
            return "https://$s"
        }

        return s
    }

    suspend fun extract(context: Context, rawUrl: String): YouTubeVideoItem = extractMediaInfo(context, rawUrl)

    private fun fetchContentLength(url: String, headers: Map<String, String> = emptyMap()): Long {
        if (!url.startsWith("http") || url.contains(".m3u8") || url.contains(".mpd")) return 0L
        return try {
            val builder = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", headers["User-Agent"] ?: USER_AGENT)
            headers["Referer"]?.let { builder.header("Referer", it) }
            httpClient.newCall(builder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L } ?: 0L
                } else 0L
            }
        } catch (_: Throwable) {
            0L
        }
    }

    private fun languageDisplayNameShort(code: String): String {
        val base = code.substringBefore('-').substringBefore('_')
        val loc = Locale.forLanguageTag(base)
        val name = loc.getDisplayLanguage(Locale.ENGLISH)
        return if (name.isNotBlank() && !name.equals(base, ignoreCase = true)) {
            name.replaceFirstChar { it.uppercase() }
        } else {
            code.uppercase()
        }
    }

    private fun languageDisplayName(code: String): String {
        val shortName = languageDisplayNameShort(code)
        return if (!shortName.equals(code, ignoreCase = true)) {
            "$shortName ($code)"
        } else {
            code.uppercase()
        }
    }

    private fun parseSubtitlesFromJson(json: JSONObject): List<YouTubeSubtitle> {
        val subs = mutableListOf<YouTubeSubtitle>()
        val seenCodes = HashSet<String>()

        fun collectMap(obj: JSONObject?, isAuto: Boolean) {
            if (obj == null) return
            val keys = obj.keys()
            while (keys.hasNext()) {
                val langCode = keys.next()
                if (langCode.equals("live_chat", ignoreCase = true)) continue
                if (!seenCodes.add(langCode)) continue
                val arr = obj.optJSONArray(langCode) ?: continue
                var bestUrl = ""
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val ext = item.optString("ext", "")
                    val url = item.optString("url", "")
                    if (url.isNotBlank()) {
                        if (ext == "srt" || ext == "vtt") {
                            bestUrl = url
                            break
                        } else if (bestUrl.isEmpty()) {
                            bestUrl = url
                        }
                    }
                }
                if (bestUrl.isNotBlank()) {
                    val baseLabel = languageDisplayName(langCode)
                    val label = if (isAuto) "$baseLabel • Auto CC" else "$baseLabel • CC"
                    subs.add(
                        YouTubeSubtitle(
                            language = label,
                            languageCode = langCode,
                            subtitleUrl = bestUrl,
                            isAutoGenerated = isAuto
                        )
                    )
                }
            }
        }

        // Manual captions first, then auto-generated captions
        collectMap(json.optJSONObject("subtitles"), isAuto = false)
        collectMap(json.optJSONObject("automatic_captions"), isAuto = true)

        val priority = listOf("en", "en-US", "en-GB", "hi", "es", "fr", "de", "ja", "ko", "pt", "ar")
        return subs.sortedWith(
            compareBy<YouTubeSubtitle> { it.isAutoGenerated }
                .thenBy { sub ->
                    val idx = priority.indexOfFirst { sub.languageCode.equals(it, ignoreCase = true) || sub.languageCode.startsWith("$it-") }
                    if (idx == -1) 999 else idx
                }
                .thenBy { it.language }
        ).take(15)
    }

    private fun runYtDlpJsonDump(cleanUrl: String, extraExtractorArgs: String? = null): JSONObject {
        val request = YoutubeDLRequest(cleanUrl).apply {
            addOption("--dump-single-json")
            addOption("--no-mtime")
            addOption("--no-playlist")
            addOption("--socket-timeout", "20")
            addOption("--user-agent", USER_AGENT)
            addOption("--no-check-certificates")
            addOption("--no-warnings")
            addOption("--geo-bypass")
            if (!extraExtractorArgs.isNullOrBlank()) {
                addOption("--extractor-args", extraExtractorArgs)
            }
        }
        val response = YoutubeDL.getInstance().execute(request, null, null)
        val rawOut = response.out.trim()
        val jsonLine = rawOut.lineSequence().lastOrNull { it.trimStart().startsWith("{") } ?: rawOut
        return JSONObject(jsonLine)
    }

    suspend fun extractMediaInfo(context: Context, rawUrl: String): YouTubeVideoItem = withContext(Dispatchers.IO) {
        val cleanUrl = sanitizeUrl(rawUrl)
        val cached = extractionCache[cleanUrl] ?: extractionCache[rawUrl]
        if (cached != null) return@withContext cached

        val ytId = when {
            cleanUrl.contains("v=") -> cleanUrl.substringAfter("v=").substringBefore("&")
            cleanUrl.contains("youtu.be/") -> cleanUrl.substringAfter("youtu.be/").substringBefore("?").substringBefore("&")
            cleanUrl.contains("shorts/") -> cleanUrl.substringAfter("shorts/").substringBefore("?").substringBefore("&")
            else -> null
        }
        val defaultThumbnail = if (ytId != null) "https://img.youtube.com/vi/$ytId/hqdefault.jpg" else ""

        var lastException: Throwable? = null
        ensureInitialized(context)

        // 1. Primary extraction via yt-dlp --dump-single-json
        try {
            val json = try {
                runYtDlpJsonDump(cleanUrl)
            } catch (firstErr: Throwable) {
                if (ytId != null) {
                    runYtDlpJsonDump(cleanUrl, "youtube:player_client=android,ios,web")
                } else {
                    throw firstErr
                }
            }

            val durationSecDouble = json.optDouble("duration", 0.0).takeIf { !it.isNaN() && it > 0 } ?: 0.0
            val durationMs = (durationSecDouble * 1000.0).toLong()
            val durationSec = durationSecDouble.toLong().coerceAtLeast(1L)
            val title = json.optString("title", "").takeIf { it.isNotBlank() }
                ?: if (ytId != null) "YouTube Video ($ytId)" else "Online Media Video"
            val uploader = json.optString("uploader", "").ifBlank {
                json.optString("channel", "").ifBlank {
                    json.optString("extractor_key", "Online Media")
                }
            }
            val thumbnail = json.optString("thumbnail", "").takeIf { it.isNotBlank() } ?: defaultThumbnail

            val formatsArr = json.optJSONArray("formats")
            data class RawFmt(
                val formatId: String,
                val url: String,
                val height: Int,
                val ext: String,
                val vcodec: String,
                val acodec: String,
                val tbr: Double,
                val abr: Double,
                val fileSizeExact: Long,
                val fileSizeApprox: Long,
                val protocol: String,
                val hasVideo: Boolean,
                val hasAudio: Boolean,
                val languageCode: String,
                val isOriginal: Boolean,
                val formatNote: String,
                val headers: Map<String, String>
            )

            val rawFormats = mutableListOf<RawFmt>()
            if (formatsArr != null) {
                for (i in 0 until formatsArr.length()) {
                    val f = formatsArr.optJSONObject(i) ?: continue
                    val fUrl = f.optString("url", "")
                    if (fUrl.isBlank()) continue
                    val ext = f.optString("ext", "mp4").lowercase()
                    val formatNote = f.optString("format_note", "")
                    val isStoryboard = ext == "mhtml" ||
                        formatNote.contains("storyboard", true) ||
                        fUrl.contains("storyboard")
                    if (isStoryboard) continue

                    val vcodec = f.optString("vcodec", "none")
                    val acodec = f.optString("acodec", "none")
                    val height = f.optInt("height", 0)
                    val protocol = f.optString("protocol", "")
                    val hasVideo = vcodec.isNotBlank() && vcodec != "none" && height >= 144
                    val hasAudio = (acodec.isNotBlank() && acodec != "none") ||
                        (!hasVideo && (ext == "m4a" || ext == "mp3" || ext == "opus" || ext == "webm" || ext == "aac"))
                    val rawLang = f.optString("language", "")
                        .takeIf { it.isNotBlank() && !it.equals("none", true) && !it.equals("und", true) && !it.equals("null", true) }
                        ?: ""
                    val langPref = f.optInt("language_preference", Int.MIN_VALUE)
                    val isOrig = langPref >= 0 ||
                        formatNote.contains("original", true) ||
                        formatNote.contains("default", true)

                    val hdrs = mutableMapOf<String, String>()
                    f.optJSONObject("http_headers")?.let { hObj ->
                        val hKeys = hObj.keys()
                        while (hKeys.hasNext()) {
                            val k = hKeys.next()
                            hdrs[k] = hObj.optString(k)
                        }
                    }

                    rawFormats.add(
                        RawFmt(
                            formatId = f.optString("format_id", ""),
                            url = fUrl,
                            height = height,
                            ext = ext,
                            vcodec = vcodec,
                            acodec = acodec,
                            tbr = f.optDouble("tbr", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                            abr = f.optDouble("abr", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                            fileSizeExact = f.optLong("filesize", 0L).coerceAtLeast(0L),
                            fileSizeApprox = f.optLong("filesize_approx", 0L).coerceAtLeast(0L),
                            protocol = protocol,
                            hasVideo = hasVideo,
                            hasAudio = hasAudio,
                            languageCode = rawLang,
                            isOriginal = isOrig,
                            formatNote = formatNote,
                            headers = hdrs
                        )
                    )
                }
            }

            // Build Audio Qualities (preserving distinct dubbed audio languages!)
            val audioCandidates = rawFormats.filter { !it.hasVideo && it.hasAudio }
            val distinctLangCodes = audioCandidates.map { it.languageCode.lowercase() }.filter { it.isNotBlank() }.distinct()
            val hasMultipleLanguages = distinctLangCodes.size > 1

            val audioQualities = audioCandidates.map { af ->
                val rawAbr = if (af.abr > 0) af.abr.toInt() else if (af.tbr > 0) af.tbr.toInt() else 128
                val formatName = when {
                    af.ext.contains("m4a") || af.acodec.contains("mp4a") -> "M4A"
                    af.ext.contains("opus") || af.acodec.contains("opus") -> "OPUS"
                    af.ext.contains("mp3") -> "MP3"
                    else -> af.ext.uppercase()
                }
                var exact = false
                var size = af.fileSizeExact
                if (size > 0L) {
                    exact = true
                } else if (af.fileSizeApprox > 0L) {
                    size = af.fileSizeApprox
                } else {
                    val headLen = fetchContentLength(af.url, af.headers)
                    if (headLen > 0L) {
                        size = headLen
                        exact = true
                    } else if (durationSec > 0L) {
                        size = (rawAbr.toLong() * 1000L / 8L) * durationSec
                    }
                }
                val langFriendly = if (af.languageCode.isNotBlank()) {
                    val baseName = languageDisplayNameShort(af.languageCode)
                    if (af.isOriginal && hasMultipleLanguages) "$baseName (Original)" else baseName
                } else ""
                val qLabel = if (langFriendly.isNotBlank()) {
                    "$rawAbr kbps $formatName • $langFriendly"
                } else {
                    "$rawAbr kbps $formatName"
                }
                YouTubeAudioQuality(
                    qualityLabel = qLabel,
                    bitrateKbps = rawAbr,
                    format = formatName,
                    approximateSizeBytes = size,
                    streamUrl = af.url,
                    formatId = af.formatId,
                    isExactSize = exact,
                    acodec = af.acodec,
                    languageCode = af.languageCode,
                    languageLabel = langFriendly,
                    isOriginal = af.isOriginal,
                    formatNote = af.formatNote
                )
            }.sortedWith(
                compareByDescending<YouTubeAudioQuality> { it.isOriginal }
                    .thenByDescending { it.isExactSize }
                    .thenByDescending { it.format == "M4A" }
                    .thenByDescending { it.bitrateKbps }
            ).distinctBy { "${it.languageCode.lowercase()}_${it.bitrateKbps}_${it.format}" }
                .sortedWith(
                    compareByDescending<YouTubeAudioQuality> { it.isOriginal }
                        .thenBy { it.languageLabel }
                        .thenByDescending { it.bitrateKbps }
                )

            // Pick best quality track per dubbed language (preferring M4A for MP4 muxing)
            val dubbedAudioTracks = audioQualities
                .filter { it.languageCode.isNotBlank() }
                .groupBy { it.languageCode.lowercase() }
                .values
                .mapNotNull { tracksForLang ->
                    tracksForLang.maxWithOrNull(
                        compareBy<YouTubeAudioQuality>(
                            { it.format == "M4A" },
                            { it.isExactSize },
                            { it.bitrateKbps }
                        )
                    )
                }
                .sortedWith(
                    compareByDescending<YouTubeAudioQuality> { it.isOriginal }
                        .thenBy { it.languageLabel }
                )

            val bestAudioForMerge = audioQualities.firstOrNull { it.isOriginal && it.format == "M4A" }
                ?: audioQualities.firstOrNull { it.format == "M4A" }
                ?: audioQualities.firstOrNull()
            val bestAudioSizeBytes = bestAudioForMerge?.approximateSizeBytes ?: 0L

            // Build Video Qualities (pick best format per resolution, preferring MP4/H264 & exact sizes)
            val videoCandidates = rawFormats.filter { it.hasVideo }
            val groupedByHeight = videoCandidates.groupBy { it.height }
            val videoQualities = groupedByHeight.entries
                .sortedByDescending { it.key }
                .mapNotNull { (height, candidates) ->
                    val best = candidates.maxWithOrNull(
                        compareBy<RawFmt>(
                            { it.ext == "mp4" },
                            { it.fileSizeExact > 0L },
                            { it.fileSizeApprox > 0L },
                            { it.vcodec.startsWith("avc1") },
                            { it.hasAudio },
                            { it.tbr }
                        )
                    ) ?: return@mapNotNull null

                    var exact = false
                    var videoOnlyOrCombinedSize = best.fileSizeExact
                    if (videoOnlyOrCombinedSize > 0L) {
                        exact = true
                    } else if (best.fileSizeApprox > 0L) {
                        videoOnlyOrCombinedSize = best.fileSizeApprox
                    } else {
                        val headLen = fetchContentLength(best.url, best.headers)
                        if (headLen > 0L) {
                            videoOnlyOrCombinedSize = headLen
                            exact = true
                        } else if (best.tbr > 0.0 && durationSec > 0L) {
                            videoOnlyOrCombinedSize = ((best.tbr * 1000.0 / 8.0) * durationSec).toLong()
                        } else if (durationSec > 0L) {
                            val fallbackKbps = when {
                                height >= 2160 -> 16000.0
                                height >= 1440 -> 8500.0
                                height >= 1080 -> 3800.0
                                height >= 720 -> 2000.0
                                height >= 480 -> 1000.0
                                height >= 360 -> 600.0
                                else -> 320.0
                            }
                            videoOnlyOrCombinedSize = ((fallbackKbps * 1000.0 / 8.0) * durationSec).toLong()
                        }
                    }

                    // For adaptive video-only streams, include the merged audio track size so user sees true MP4 size
                    val totalSize = if (!best.hasAudio && videoOnlyOrCombinedSize > 0L && bestAudioSizeBytes > 0L) {
                        videoOnlyOrCombinedSize + bestAudioSizeBytes
                    } else {
                        videoOnlyOrCombinedSize
                    }

                    val tierTag = when {
                        height >= 2160 -> "4K UHD"
                        height >= 1440 -> "2K QHD"
                        height >= 1080 -> "Full HD"
                        height >= 720 -> "HD"
                        else -> "SD"
                    }
                    val containerTag = if (best.hasAudio) best.ext.uppercase() else "MP4"
                    YouTubeVideoQuality(
                        qualityLabel = "${height}p $tierTag",
                        height = height,
                        format = containerTag,
                        approximateSizeBytes = totalSize,
                        streamUrl = best.url,
                        formatId = best.formatId,
                        hasAudio = best.hasAudio,
                        isExactSize = exact && (best.hasAudio || bestAudioForMerge?.isExactSize == true),
                        vcodec = best.vcodec
                    )
                }

            val progressiveStream = videoCandidates.firstOrNull { it.hasAudio }?.url
            val directStream = progressiveStream ?: videoQualities.firstOrNull()?.streamUrl ?: json.optString("url", cleanUrl)

            val finalAudioQualities = if (audioQualities.isNotEmpty()) {
                audioQualities
            } else {
                val m4aSize = if (durationSec > 0L) (160L * 1000L / 8L) * durationSec else 0L
                val mp3Size = if (durationSec > 0L) (192L * 1000L / 8L) * durationSec else 0L
                listOf(
                    YouTubeAudioQuality(
                        qualityLabel = "Original Audio (M4A)",
                        bitrateKbps = 160,
                        format = "M4A",
                        approximateSizeBytes = m4aSize,
                        streamUrl = directStream,
                        formatId = "",
                        isExactSize = false
                    ),
                    YouTubeAudioQuality(
                        qualityLabel = "High Quality Audio (MP3)",
                        bitrateKbps = 192,
                        format = "MP3",
                        approximateSizeBytes = mp3Size,
                        streamUrl = directStream,
                        formatId = "",
                        isExactSize = false
                    )
                )
            }

            val extractedSubtitles = parseSubtitlesFromJson(json)
            val chaptersList = mutableListOf<YouTubeChapter>()
            json.optJSONArray("chapters")?.let { chArr ->
                for (i in 0 until chArr.length()) {
                    val ch = chArr.optJSONObject(i) ?: continue
                    val chTitle = ch.optString("title", "").trim().ifBlank { "Chapter ${i + 1}" }
                    val startSec = kotlin.math.round(ch.optDouble("start_time", -1.0)).toLong()
                    val endSec = kotlin.math.round(ch.optDouble("end_time", -1.0)).toLong()
                    if (startSec >= 0L && endSec > startSec) {
                        chaptersList.add(YouTubeChapter(title = chTitle, startSec = startSec, endSec = endSec))
                    }
                }
            }

            if (videoQualities.isNotEmpty() || directStream.startsWith("http")) {
                val resultItem = YouTubeVideoItem(
                    id = "ytdlp_${System.currentTimeMillis()}",
                    title = title,
                    author = uploader,
                    durationMs = durationMs,
                    viewsCount = json.optString("extractor_key", "Direct Stream"),
                    thumbnailUrl = thumbnail,
                    streamUrl = directStream,
                    videoQualities = videoQualities,
                    audioQualities = finalAudioQualities,
                    dubbedAudioTracks = dubbedAudioTracks,
                    subtitles = extractedSubtitles,
                    chapters = chaptersList,
                    hasMultiAudio = dubbedAudioTracks.size > 1,
                    sourceUrl = cleanUrl
                )
                extractionCache[cleanUrl] = resultItem
                extractionCache[rawUrl] = resultItem
                return@withContext resultItem
            }
        } catch (e: Throwable) {
            Log.w(TAG, "yt-dlp extraction error: ${e.message}", e)
            lastException = e
        }

        // 2. Direct media URL fallback (.mp4, .m3u8, .webm, .mp3, .m4a)
        val isDirectFile = cleanUrl.endsWith(".mp4", true) || cleanUrl.endsWith(".m3u8", true) ||
            cleanUrl.endsWith(".webm", true) || cleanUrl.endsWith(".mp3", true) ||
            cleanUrl.endsWith(".m4a", true) || cleanUrl.contains(".mp4?") ||
            cleanUrl.contains(".m3u8?")
        if (isDirectFile) {
            val fallbackTitle = cleanUrl.substringAfterLast('/').substringBefore('?')
                .takeIf { it.isNotBlank() } ?: "Direct Media Stream"
            val isAudioFile = cleanUrl.endsWith(".mp3", true) || cleanUrl.endsWith(".m4a", true)
            val exactBytes = fetchContentLength(cleanUrl)
            val fallbackItem = YouTubeVideoItem(
                id = "stream_${System.currentTimeMillis()}",
                title = fallbackTitle,
                author = "Direct Link",
                durationMs = 0L,
                viewsCount = "Direct Stream",
                thumbnailUrl = defaultThumbnail,
                streamUrl = cleanUrl,
                videoQualities = if (!isAudioFile) listOf(
                    YouTubeVideoQuality(
                        qualityLabel = "Original Direct Stream",
                        height = 720,
                        format = "MP4",
                        approximateSizeBytes = exactBytes,
                        streamUrl = cleanUrl,
                        hasAudio = true,
                        isExactSize = exactBytes > 0L
                    )
                ) else emptyList(),
                audioQualities = if (isAudioFile) listOf(
                    YouTubeAudioQuality(
                        qualityLabel = "Original Audio Stream",
                        bitrateKbps = 192,
                        format = if (cleanUrl.endsWith(".mp3", true)) "MP3" else "M4A",
                        approximateSizeBytes = exactBytes,
                        streamUrl = cleanUrl,
                        isExactSize = exactBytes > 0L
                    )
                ) else emptyList(),
                subtitles = emptyList(),
                sourceUrl = cleanUrl
            )
            extractionCache[cleanUrl] = fallbackItem
            extractionCache[rawUrl] = fallbackItem
            return@withContext fallbackItem
        }

        val errMsg = lastException?.localizedMessage ?: lastException?.message
            ?: "Could not extract stream. Please check link or tap OTA Update."
        throw IllegalStateException(errMsg)
    }

    /**
     * Updates yt-dlp binary OTA with automatic initialization and reliable fallback.
     */
    suspend fun updateEngine(context: Context): String = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)

        return@withContext try {
            val status = YoutubeDL.getInstance().updateYoutubeDL(appCtx, YoutubeDL.UpdateChannel.STABLE)
            val ver = getInstalledVersion(appCtx)
            when (status) {
                YoutubeDL.UpdateStatus.DONE -> "yt-dlp updated to $ver successfully!"
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp is up to date ($ver)"
                else -> "yt-dlp status: $status ($ver)"
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Primary OTA error, attempting resilient fallback: ${e.message}")
            try {
                val fallbackVer = manualGitHubOtaUpdate(appCtx)
                "yt-dlp updated to $fallbackVer successfully!"
            } catch (fallbackErr: Throwable) {
                Log.w(TAG, "OTA update failed: ${fallbackErr.message}")
                "OTA update error: ${fallbackErr.localizedMessage ?: fallbackErr.message ?: "Network error"}"
            }
        }
    }

    private fun manualGitHubOtaUpdate(appCtx: Context): String {
        val apiReq = Request.Builder()
            .url("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest")
            .header("User-Agent", "XPlayer-Android")
            .build()
        val apiJson = httpClient.newCall(apiReq).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("GitHub API HTTP ${resp.code}")
            JSONObject(resp.body?.string() ?: throw IllegalStateException("Empty API response"))
        }

        val tagName = apiJson.optString("tag_name", "")
        val assets = apiJson.optJSONArray("assets") ?: throw IllegalStateException("No release assets")
        var downloadUrl = ""
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name") == "yt-dlp") {
                downloadUrl = asset.optString("browser_download_url")
                break
            }
        }
        if (downloadUrl.isBlank()) throw IllegalStateException("yt-dlp binary asset not found")

        val ytdlpDir = File(File(appCtx.noBackupFilesDir, "youtubedl-android"), "yt-dlp")
        if (!ytdlpDir.exists()) ytdlpDir.mkdirs()
        val targetBin = File(ytdlpDir, "yt-dlp")
        val tempFile = File.createTempFile("ytdlp_ota_", ".bin", appCtx.cacheDir)

        try {
            val binReq = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", "XPlayer-Android")
                .build()
            httpClient.newCall(binReq).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) {
                    throw IllegalStateException("Download HTTP ${resp.code}")
                }
                resp.body!!.byteStream().use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
            if (tempFile.length() < 100_000L) throw IllegalStateException("Downloaded binary incomplete")
            tempFile.copyTo(targetBin, overwrite = true)
            targetBin.setExecutable(true, false)

            // Sync version marker used by youtubedl-android
            appCtx.getSharedPreferences("youtubedl-android", Context.MODE_PRIVATE)
                .edit()
                .putString("dlpVersion", tagName)
                .putString("dlpVersionName", apiJson.optString("name", tagName))
                .apply()

            return tagName.ifBlank { "latest" }
        } finally {
            tempFile.delete()
        }
    }
}
