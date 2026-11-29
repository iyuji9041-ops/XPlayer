package com.Shyam.xplayer.util

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import java.io.File

data class DeleteTarget(
    val mediaStoreId: Long? = null,
    val filePath: String? = null,
    val isAudio: Boolean = false
)

/**
 * Reliable scoped-storage deletion helper for Android 8 - Android 17.
 * Uses MediaStore.createDeleteRequest on Android 11+, RecoverableSecurityException on Android 10,
 * and falls back to direct File.delete() for app-owned or non-indexed files.
 */
object MediaDeleteHelper {

    data class DeleteOutcome(
        val deletedImmediately: Boolean,
        val pendingIntentSender: IntentSender? = null,
        val deletedPaths: List<String> = emptyList()
    )

    fun resolveVideoIdsInFolder(context: Context, bucketId: String): List<DeleteTarget> {
        val targets = mutableListOf<DeleteTarget>()
        val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DATA)
        val selection = "${MediaStore.Video.Media.BUCKET_ID} = ?"
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            arrayOf(bucketId),
            null
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
            while (cursor.moveToNext()) {
                targets.add(
                    DeleteTarget(
                        mediaStoreId = cursor.getLong(idCol),
                        filePath = cursor.getString(dataCol),
                        isAudio = false
                    )
                )
            }
        }
        return targets
    }

    fun resolveUriForPath(context: Context, path: String, isAudio: Boolean = false): Uri? {
        val collection = if (isAudio) {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.DATA} = ?"
        context.contentResolver.query(collection, projection, selection, arrayOf(path), null)?.use { c ->
            if (c.moveToFirst()) {
                val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                return ContentUris.withAppendedId(collection, id)
            }
        }
        return null
    }

    fun deleteTargets(context: Context, targets: List<DeleteTarget>): DeleteOutcome {
        if (targets.isEmpty()) return DeleteOutcome(deletedImmediately = false)

        val resolver = context.contentResolver
        val deletedPaths = mutableListOf<String>()
        val pendingUris = mutableListOf<Uri>()

        for (target in targets) {
            val uri = when {
                target.mediaStoreId != null -> {
                    val base = if (target.isAudio) {
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    }
                    ContentUris.withAppendedId(base, target.mediaStoreId)
                }
                !target.filePath.isNullOrBlank() -> resolveUriForPath(context, target.filePath, target.isAudio)
                else -> null
            }

            var removed = false

            // 1. Try direct file deletion first if accessible (fastest for app-owned/Downloads files)
            if (!target.filePath.isNullOrBlank()) {
                val f = File(target.filePath)
                if (f.exists()) {
                    try {
                        if (f.delete()) {
                            removed = true
                            // Clean up MediaStore entry if present
                            if (uri != null) {
                                runCatching { resolver.delete(uri, null, null) }
                            }
                            MediaScannerConnection.scanFile(context, arrayOf(f.absolutePath), null, null)
                        }
                    } catch (_: SecurityException) {
                    }
                }
            }

            // 2. Try MediaStore delete directly (succeeds if app owns the item or < Android 10)
            if (!removed && uri != null) {
                try {
                    val rows = resolver.delete(uri, null, null)
                    if (rows > 0) {
                        removed = true
                    } else {
                        pendingUris.add(uri)
                    }
                } catch (rse: SecurityException) {
                    if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && rse is RecoverableSecurityException) {
                        return DeleteOutcome(
                            deletedImmediately = false,
                            pendingIntentSender = rse.userAction.actionIntent.intentSender,
                            deletedPaths = deletedPaths
                        )
                    }
                    pendingUris.add(uri)
                }
            }

            if (removed) {
                target.filePath?.let { path ->
                    deletedPaths.add(path)
                    PlaybackProgressStore.clearProgress(context, path)
                }
            }
        }

        if (pendingUris.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sender = MediaStore.createDeleteRequest(resolver, pendingUris).intentSender
            return DeleteOutcome(
                deletedImmediately = false,
                pendingIntentSender = sender,
                deletedPaths = deletedPaths
            )
        }

        return DeleteOutcome(
            deletedImmediately = deletedPaths.isNotEmpty(),
            pendingIntentSender = null,
            deletedPaths = deletedPaths
        )
    }

    fun launchDeletePrompt(
        launcher: ActivityResultLauncher<IntentSenderRequest>,
        intentSender: IntentSender
    ) {
        val request = IntentSenderRequest.Builder(intentSender).build()
        launcher.launch(request)
    }

    fun isResultApproved(resultCode: Int): Boolean = resultCode == Activity.RESULT_OK
}
