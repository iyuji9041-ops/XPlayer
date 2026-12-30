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
import java.util.concurrent.atomic.AtomicInteger

object ExtractionEngine {

    private const val TAG = "ExtractionEngine"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val CACHE_TTL_MS = 25L * 60L * 1000L // 25 min before signed stream URLs go stale
    private const val MAX_CACHE_ENTRIES = 30
    private const val MAX_HEAD_PROBES = 4

    private data class CacheEntry(val item: YouTubeVideoItem, val cachedAtMs: Long)

    private val extractionCache = ConcurrentHashMap<String, CacheEntry>()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val headClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val urlRegex = Regex("""https?://[^\s"'<>`]+""", RegexOption.IGNORE_CASE)

    @Volatile
    private var enginesInitialized = false

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (enginesInitialized) return
        val appCtx = context.applicationContext
        val ytdlOk = runCatching { YoutubeDL.getInstance().init(appCtx) }
            .onFailure { Log.e(TAG, "YoutubeDL init failed: ${it.message}", it) }
            .isSuccess
        val ffmpegOk = runCatching { FFmpeg.getInstance().init(appCtx) }
            .onFailure { Log.e(TAG, "FFmpeg init failed: ${it.message}", it) }
            .isSuccess
        enginesInitialized = ytdlOk && ffmpegOk
    }

    fun clearCache() {
        extractionCache.clear()
    }

    private fun getValidCached(key: String): YouTubeVideoItem? {
        val entry = extractionCache[key] ?: return null
        return if (System.currentTimeMillis() - entry.cachedAtMs <= CACHE_TTL_MS) {
            entry.item
        } else {
            extractionCache.remove(key)
            null
        }
    }

    private fun putCached(cleanUrl: String, rawUrl: String, item: YouTubeVideoItem) {
        val now = System.currentTimeMillis()
        if (extractionCache.size >= MAX_CACHE_ENTRIES) {
            extractionCache.entries.removeIf { now - it.value.cachedAtMs > CACHE_TTL_MS }
            if (extractionCache.size >= MAX_CACHE_ENTRIES) {
                val oldestKey = extractionCache.entries.minByOrNull { it.value.cachedAtMs }?.key
                if (oldestKey != null) extractionCache.remove(oldestKey)
            }
        }
        val entry = CacheEntry(item, now)
        extractionCache[cleanUrl] = entry
        extractionCache[rawUrl] = entry
    }

    fun isPinterestUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("pinterest.") || lower.contains("pin.it/") || lower.contains("pinimg.com/")
    }

    fun resolveFfmpegExecutable(context: Context): File? {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        // Android 10+ (API 29+) only allows executing binaries inside nativeLibraryDir (W^X / SELinux)
        val candidates = listOf(
            File(appCtx.applicationInfo.nativeLibraryDir, "libffmpeg.so"),
            File(appCtx.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(appCtx.noBackupFilesDir, "youtubedl-android/ffmpeg/usr/bin/ffmpeg"),
            File(appCtx.noBackupFilesDir, "youtubedl-android/bin/ffmpeg")
        )
        return candidates.firstOrNull { it.exists() && it.length() > 0L && it.canExecute() }
            ?: candidates.firstOrNull { it.exists() && it.length() > 0L }
    }

    fun buildFfmpegEnvironment(context: Context): Map<String, String> {
        val appCtx = context.applicationContext
        val packagesDir = File(File(appCtx.noBackupFilesDir, "youtubedl-android"), "packages")
        val ldPaths = listOf(
            File(packagesDir, "python/usr/lib").absolutePath,
            File(packagesDir, "ffmpeg/usr/lib").absolutePath,
            File(packagesDir, "aria2c/usr/lib").absolutePath
        ).joinToString(":")
        return mapOf(
            "LD_LIBRARY_PATH" to ldPaths,
            "TMPDIR" to appCtx.cacheDir.absolutePath
        )
    }

    fun getInstalledVersion(context: Context): String {
        ensureInitialized(context)
        return runCatching { YoutubeDL.getInstance().version(context.applicationContext) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "Built-in"
    }

    fun getCached(url: String): YouTubeVideoItem? {
        val clean = sanitizeUrl(url)
        return getValidCached(clean) ?: getValidCached(url)
    }

    fun sanitizeUrl(input: String): String {
        val s = input.trim().trim('\'', '"', '<', '>', '`', ' ', '\t', '\n')

        val matchedUrl = urlRegex.find(s)?.value
            ?.trimEnd('.', ',', ';', ')', ']', '!', '?')
        if (!matchedUrl.isNullOrBlank()) {
            if (matchedUrl.contains("youtu.be/", ignoreCase = true)) {
                val id = matchedUrl.substringAfter("youtu.be/").substringBefore("?").substringBefore("&").substringBefore("/")
                if (id.isNotBlank()) return "https://www.youtube.com/watch?v=$id"
            }
            if (matchedUrl.contains("youtube.com/shorts/", ignoreCase = true)) {
                val id = matchedUrl.substringAfter("youtube.com/shorts/").substringBefore("?").substringBefore("&").substringBefore("/")
                if (id.isNotBlank()) return "https://www.youtube.com/watch?v=$id"
            }
            return matchedUrl
        }

        if (s.contains("youtu.be/", ignoreCase = true)) {
            val id = s.substringAfter("youtu.be/").substringBefore("?").substringBefore("&").substringBefore("/")
            if (id.isNotBlank()) return "https://www.youtube.com/watch?v=$id"
        }
        if (s.contains("shorts/", ignoreCase = true)) {
            val id = s.substringAfter("shorts/").substringBefore("?").substringBefore("&").substringBefore("/")
            if (id.isNotBlank()) return "https://www.youtube.com/watch?v=$id"
        }
        if (s.contains("pin.it/", ignoreCase = true)) {
            val code = s.substringAfter("pin.it/").substringBefore(" ").substringBefore("?").substringBefore("/")
            if (code.isNotBlank()) return "https://pin.it/$code"
        }

        val idCandidate = s.substringBefore("?").substringBefore("&").trim('-', '_', '\'')
        if (idCandidate.length in 10..12 && idCandidate.matches(Regex("[a-zA-Z0-9_-]+"))) {
            return "https://www.youtube.com/watch?v=$idCandidate"
        }

        if (!s.contains(" ") && (s.startsWith("www.", true) || s.contains(".com", true) ||
                s.contains(".org", true) || s.contains(".net", true) || s.contains("pinterest.", true))
        ) {
            return "https://$s"
        }

        return s
    }

    private fun resolveRedirectUrl(url: String): String {
        if (!url.startsWith("http", ignoreCase = true)) return url
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", USER_AGENT)
                .build()
            headClient.newCall(req).execute().use { resp ->
                resp.request.url.toString().ifBlank { url }
            }
        } catch (_: Throwable) {
            url
        }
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
            headClient.newCall(builder.build()).execute().use { resp ->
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
            addOption("--no-warnings")
            addOption("--geo-bypass")
            if (isPinterestUrl(cleanUrl)) {
                addOption("--referer", "https://www.pinterest.com/")
            }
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
        val sanitized = sanitizeUrl(rawUrl)
        val isPinterestInput = isPinterestUrl(sanitized)
        val cachedInitial = getValidCached(sanitized) ?: getValidCached(rawUrl)
        if (cachedInitial != null) return@withContext cachedInitial

        // Resolve pin.it short links to canonical pinterest.com/pin/<id>/ URL for reliable extraction
        val cleanUrl = if (sanitized.contains("pin.it/", ignoreCase = true)) {
            resolveRedirectUrl(sanitized)
        } else {
            sanitized
        }
        val cachedResolved = getValidCached(cleanUrl)
        if (cachedResolved != null) return@withContext cachedResolved

        val ytId = when {
            cleanUrl.contains("v=") && cleanUrl.contains("youtube", ignoreCase = true) ->
                cleanUrl.substringAfter("v=").substringBefore("&")
            cleanUrl.contains("youtu.be/", ignoreCase = true) ->
                cleanUrl.substringAfter("youtu.be/").substringBefore("?").substringBefore("&").substringBefore("/")
            cleanUrl.contains("shorts/", ignoreCase = true) ->
                cleanUrl.substringAfter("shorts/").substringBefore("?").substringBefore("&").substringBefore("/")
            else -> null
        }
        val defaultThumbnail = if (ytId != null) "https://img.youtube.com/vi/$ytId/hqdefault.jpg" else ""

        var lastException: Throwable? = null
        ensureInitialized(context)

        // 1. Primary extraction via yt-dlp --dump-single-json
        try {
            var usedExtractorArgs = ""
            val json = try {
                runYtDlpJsonDump(cleanUrl)
            } catch (firstErr: Throwable) {
                if (ytId != null) {
                    usedExtractorArgs = "youtube:player_client=android,ios,web"
                    runYtDlpJsonDump(cleanUrl, usedExtractorArgs)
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
                    val isKnownVideoCodec = vcodec.isNotBlank() && vcodec != "none"
                    val hasVideo = isKnownVideoCodec && (height >= 144 || (height == 0 && (acodec.isBlank() || acodec == "none")))
                    val hasAudio = (acodec.isNotBlank() && acodec != "none") ||
                        (!isKnownVideoCodec && (ext == "m4a" || ext == "mp3" || ext == "opus" || ext == "aac"))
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

            val headProbesUsed = AtomicInteger(0)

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
                    val headLen = if (headProbesUsed.incrementAndGet() <= MAX_HEAD_PROBES) {
                        fetchContentLength(af.url, af.headers)
                    } else 0L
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
                            { it.vcodec.startsWith("avc1") },
                            { it.fileSizeExact > 0L },
                            { it.fileSizeApprox > 0L },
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
                        val headLen = if (headProbesUsed.incrementAndGet() <= MAX_HEAD_PROBES) {
                            fetchContentLength(best.url, best.headers)
                        } else 0L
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

                    val qualityText = when {
                        height >= 2160 -> "${height}p 4K UHD"
                        height >= 1440 -> "${height}p 2K QHD"
                        height >= 1080 -> "${height}p Full HD"
                        height >= 720 -> "${height}p HD"
                        height > 0 -> "${height}p SD"
                        else -> "Original Quality"
                    }
                    val needsMkv = !best.hasAudio && (
                        best.vcodec.startsWith("vp", true) ||
                            best.vcodec.startsWith("av01", true) ||
                            best.ext.equals("webm", true) ||
                            bestAudioForMerge?.format.equals("OPUS", true) ||
                            bestAudioForMerge?.format.equals("WEBM", true)
                        )
                    val containerTag = when {
                        best.hasAudio -> best.ext.uppercase()
                        needsMkv -> "MKV"
                        else -> "MP4"
                    }
                    YouTubeVideoQuality(
                        qualityLabel = qualityText,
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

            if (videoQualities.isNotEmpty() || (!isPinterestInput && directStream.startsWith("http"))) {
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
                    sourceUrl = cleanUrl,
                    extractorArgs = usedExtractorArgs
                )
                putCached(cleanUrl, rawUrl, resultItem)
                putCached(sanitized, rawUrl, resultItem)
                return@withContext resultItem
            }
        } catch (e: Throwable) {
            Log.w(TAG, "yt-dlp extraction error: ${e.message}", e)
            lastException = e
        }

        // 2. Dedicated Pinterest fallback extractor (handles pin.it, pinterest.*, v1.pinimg.com MP4 & HLS)
        if (isPinterestInput || isPinterestUrl(cleanUrl)) {
            val pinterestItem = runCatching { extractPinterestFallback(cleanUrl) }
                .onFailure { Log.w(TAG, "Pinterest fallback error: ${it.message}", it) }
                .getOrNull()
            if (pinterestItem != null) {
                putCached(cleanUrl, rawUrl, pinterestItem)
                putCached(sanitized, rawUrl, pinterestItem)
                return@withContext pinterestItem
            }
        }

        // 3. Direct media URL fallback (.mp4, .m3u8, .webm, .mp3, .m4a)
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
                        format = if (cleanUrl.contains(".m3u8", true)) "HLS" else "MP4",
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
            putCached(cleanUrl, rawUrl, fallbackItem)
            putCached(sanitized, rawUrl, fallbackItem)
            return@withContext fallbackItem
        }

        val errMsg = lastException?.localizedMessage ?: lastException?.message
            ?: if (isPinterestInput || isPinterestUrl(cleanUrl)) {
                "Could not find a downloadable video in this Pinterest pin. Make sure it's a public video pin."
            } else {
                "Could not extract stream. Please check link or tap OTA Update."
            }
        throw IllegalStateException(errMsg)
    }

    /**
     * Parses public Pinterest pin HTML/JSON to locate MP4 or HLS video streams
     * when yt-dlp fails (e.g. mobile share links or updated Pinterest markup).
     */
    private fun extractPinterestFallback(pinUrl: String): YouTubeVideoItem? {
        val targetUrl = if (pinUrl.contains("pin.it/", ignoreCase = true)) resolveRedirectUrl(pinUrl) else pinUrl
        val req = Request.Builder()
            .url(targetUrl)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Referer", "https://www.pinterest.com/")
            .build()

        val html = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string() ?: return null
        }

        val unescaped = html
            .replace("\\u002F", "/")
            .replace("\\/", "/")
            .replace("&amp;", "&")

        val mp4Regex = Regex("""https://v\d*\.pinimg\.com/videos/[^\s"'<>\\]+\.mp4(?:\?[^\s"'<>\\]*)?""", RegexOption.IGNORE_CASE)
        val m3u8Regex = Regex("""https://v\d*\.pinimg\.com/videos/[^\s"'<>\\]+\.m3u8(?:\?[^\s"'<>\\]*)?""", RegexOption.IGNORE_CASE)

        val mp4Urls = mp4Regex.findAll(unescaped).map { it.value }.distinct().toList()
        val m3u8Urls = m3u8Regex.findAll(unescaped).map { it.value }.distinct().toList()

        if (mp4Urls.isEmpty() && m3u8Urls.isEmpty()) return null

        val pinId = Regex("""/pin/(\d+)""").find(targetUrl)?.groupValues?.getOrNull(1)
            ?: System.currentTimeMillis().toString()

        val title = Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
            ?: Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
            ?: "Pinterest Video $pinId"
        val cleanTitle = title.replace(" | Pinterest", "", ignoreCase = true)
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
            .trim()
            .ifBlank { "Pinterest Video $pinId" }

        val thumbnail = Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
            ?.replace("&amp;", "&")
            ?: Regex("""https://i\.pinimg\.com/[^\s"'<>\\]+\.(?:jpg|jpeg|png|webp)""", RegexOption.IGNORE_CASE)
                .find(unescaped)?.value
            ?: ""

        val durationMs = Regex(""""duration"\s*:\s*(\d{3,8})""").find(unescaped)
            ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L

        fun inferHeight(u: String): Int {
            val lower = u.lowercase(Locale.US)
            return when {
                lower.contains("1080p") -> 1080
                lower.contains("720p") || lower.contains("v_720p") -> 720
                lower.contains("480p") -> 480
                lower.contains("360p") -> 360
                lower.contains("240p") -> 240
                else -> 720
            }
        }

        val qualities = mutableListOf<YouTubeVideoQuality>()
        val headers = mapOf("User-Agent" to USER_AGENT, "Referer" to "https://www.pinterest.com/")
        val seenHeights = HashSet<Int>()

        // Prefer direct progressive MP4 streams (audio + video in one file)
        val sortedMp4 = mp4Urls.sortedByDescending { u ->
            inferHeight(u) * 10 + (if (u.contains("/mc/", ignoreCase = true)) 5 else 0)
        }
        var probes = 0
        for (url in sortedMp4) {
            val h = inferHeight(url)
            if (!seenHeights.add(h) && qualities.isNotEmpty()) continue
            val size = if (probes++ < MAX_HEAD_PROBES) fetchContentLength(url, headers) else 0L
            val tier = when {
                h >= 1080 -> "Full HD"
                h >= 720 -> "HD"
                else -> "SD"
            }
            qualities.add(
                YouTubeVideoQuality(
                    qualityLabel = "${h}p $tier (MP4)",
                    height = h,
                    format = "MP4",
                    approximateSizeBytes = size,
                    streamUrl = url,
                    hasAudio = true,
                    isExactSize = size > 0L
                )
            )
        }

        // Include HLS fallback if no MP4 was found
        if (qualities.isEmpty() && m3u8Urls.isNotEmpty()) {
            val hlsUrl = m3u8Urls.first()
            qualities.add(
                YouTubeVideoQuality(
                    qualityLabel = "Original Quality (HLS)",
                    height = 720,
                    format = "HLS",
                    approximateSizeBytes = 0L,
                    streamUrl = hlsUrl,
                    hasAudio = true,
                    isExactSize = false
                )
            )
        }

        val bestUrl = qualities.firstOrNull()?.streamUrl ?: return null
        val audioDurationSec = (durationMs / 1000L).coerceAtLeast(0L)
        val approxM4a = if (audioDurationSec > 0L) (128L * 1000L / 8L) * audioDurationSec else 0L
        return YouTubeVideoItem(
            id = "pin_$pinId",
            title = cleanTitle,
            author = "Pinterest",
            durationMs = durationMs,
            viewsCount = "Pinterest",
            thumbnailUrl = thumbnail,
            streamUrl = bestUrl,
            videoQualities = qualities.sortedByDescending { it.height },
            audioQualities = listOf(
                YouTubeAudioQuality(
                    qualityLabel = "Pinterest Audio (M4A)",
                    bitrateKbps = 128,
                    format = "M4A",
                    approximateSizeBytes = approxM4a,
                    streamUrl = bestUrl,
                    isExactSize = false
                )
            ),
            sourceUrl = if (bestUrl.endsWith(".mp4", true) || bestUrl.contains(".mp4?", true)) bestUrl else targetUrl
        )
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
                YoutubeDL.UpdateStatus.DONE -> {
                    clearCache()
                    "yt-dlp updated to $ver successfully!"
                }
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp is up to date ($ver)"
                else -> "OTA update error: unexpected status $status ($ver)"
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Primary OTA error, attempting resilient fallback: ${e.message}")
            try {
                val fallbackVer = manualGitHubOtaUpdate(appCtx)
                clearCache()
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

        val tagName = apiJson.optString("tag_name", "").trim()
        if (tagName.isBlank()) throw IllegalStateException("Missing release tag")
        val assets = apiJson.optJSONArray("assets") ?: throw IllegalStateException("No release assets")
        var downloadUrl = ""
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name") == "yt-dlp") {
                downloadUrl = asset.optString("browser_download_url")
                break
            }
        }
        if (downloadUrl.isBlank() || !downloadUrl.startsWith("https://", ignoreCase = true)) {
            throw IllegalStateException("Valid HTTPS yt-dlp binary asset not found")
        }

        val ytdlpDir = File(File(appCtx.noBackupFilesDir, "youtubedl-android"), "yt-dlp")
        if (!ytdlpDir.exists()) ytdlpDir.mkdirs()
        val targetBin = File(ytdlpDir, "yt-dlp")
        val tempFile = File.createTempFile("ytdlp_ota_", ".bin", ytdlpDir)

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
            tempFile.setExecutable(true, false)
            if (!tempFile.renameTo(targetBin)) {
                tempFile.copyTo(targetBin, overwrite = true)
                targetBin.setExecutable(true, false)
            }

            // Sync version marker used by youtubedl-android
            appCtx.getSharedPreferences("youtubedl-android", Context.MODE_PRIVATE)
                .edit()
                .putString("dlpVersion", tagName)
                .putString("dlpVersionName", apiJson.optString("name", tagName))
                .apply()

            return tagName
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }
}
