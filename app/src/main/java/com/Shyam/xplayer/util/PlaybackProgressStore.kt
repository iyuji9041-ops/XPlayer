package com.Shyam.xplayer.util

import android.content.Context
import java.io.File
import java.util.Locale

data class UnfinishedVideoInfo(
    val path: String,
    val fileName: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastWatchedAt: Long,
    val isMostRecent: Boolean
)

object PlaybackProgressStore {
    private const val PREFS_NAME = "VideoProgress"
    private const val KEY_LAST_PATH = "__last_unfinished_path"
    private const val KEY_LAST_FOLDER_PATH = "__last_unfinished_folder_path"
    private const val KEY_LAST_TIME_AT = "__last_watched_at"
    private const val MIN_WATCHED_MS = 2000L
    private const val COMPLETION_MARGIN_MS = 5000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveProgress(context: Context, path: String?, positionMs: Long, totalDurationMs: Long) {
        if (path.isNullOrBlank() || positionMs <= 0L) return

        val isFinished = totalDurationMs > MIN_WATCHED_MS + COMPLETION_MARGIN_MS &&
            positionMs >= totalDurationMs - COMPLETION_MARGIN_MS

        if (isFinished) {
            clearProgress(context, path)
            return
        }

        if (positionMs >= MIN_WATCHED_MS) {
            val now = System.currentTimeMillis()
            val folderPath = runCatching { File(path).parentFile?.absolutePath }.getOrNull().orEmpty()
            val editor = prefs(context).edit()
            editor.putLong(path, positionMs)
            if (totalDurationMs > 0L) {
                editor.putLong("${path}_total", totalDurationMs)
            }
            editor.putLong("${path}_ts", now)
            editor.putString(KEY_LAST_PATH, path)
            if (folderPath.isNotEmpty()) {
                editor.putString(KEY_LAST_FOLDER_PATH, folderPath)
            }
            editor.putLong(KEY_LAST_TIME_AT, now)
            editor.apply()
        }
    }

    fun clearProgress(context: Context, path: String?) {
        if (path.isNullOrBlank()) return
        val sp = prefs(context)
        val editor = sp.edit()
            .remove(path)
            .remove("${path}_total")
            .remove("${path}_ts")
        if (sp.getString(KEY_LAST_PATH, null) == path) {
            editor.remove(KEY_LAST_PATH)
            editor.remove(KEY_LAST_FOLDER_PATH)
            editor.remove(KEY_LAST_TIME_AT)
        }
        editor.apply()
    }

    fun clearAll(context: Context) {
        prefs(context).edit().clear().apply()
    }

    fun getSavedPosition(context: Context, path: String?): Long {
        if (path.isNullOrBlank()) return 0L
        return prefs(context).getLong(path, 0L)
    }

    fun getUnfinishedInfo(context: Context, path: String?, fallbackDurationMs: Long = 0L): UnfinishedVideoInfo? {
        if (path.isNullOrBlank()) return null
        val sp = prefs(context)
        val pos = sp.getLong(path, 0L)
        if (pos < MIN_WATCHED_MS) return null

        val savedTotal = sp.getLong("${path}_total", 0L)
        val duration = if (savedTotal > 0L) savedTotal else fallbackDurationMs
        if (duration > MIN_WATCHED_MS + COMPLETION_MARGIN_MS && pos >= duration - COMPLETION_MARGIN_MS) {
            return null
        }

        val lastWatched = sp.getLong("${path}_ts", 0L)
        val isMostRecent = sp.getString(KEY_LAST_PATH, null) == path
        return UnfinishedVideoInfo(
            path = path,
            fileName = File(path).name,
            positionMs = pos,
            durationMs = duration,
            lastWatchedAt = lastWatched,
            isMostRecent = isMostRecent
        )
    }

    fun getLastUnfinishedPath(context: Context): String? =
        prefs(context).getString(KEY_LAST_PATH, null)

    fun getLastUnfinishedFolderPath(context: Context): String? =
        prefs(context).getString(KEY_LAST_FOLDER_PATH, null)

    fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "00:00"
        val totalSec = ms / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(Locale.US, "%02d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
    }
}
