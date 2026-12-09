package com.sesos.app

import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

data class SavedFile(
    val uri: Uri,
    val name: String,
    val kind: Kind,
    val mime: String,
    val size: Long,
    val added: Long,
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0
) {
    val title: String
        get() = name.substringBeforeLast('.').replace(Regex("\\s*\\[[A-Za-z0-9_-]{6,}\\]$"), "")
}

sealed interface DeleteResult {
    data object Deleted : DeleteResult
    /** [retryAfter]: the approval only grants access (API 29), so delete must run again. */
    data class NeedsApproval(val sender: IntentSender, val retryAfter: Boolean) : DeleteResult
    data object Failed : DeleteResult
}

object Library {
    private const val DURATION = "duration"
    fun load(ctx: Context): List<SavedFile> {
        val out = ArrayList<SavedFile>()
        val sources = listOf(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Kind.AUDIO,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Kind.VIDEO,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Kind.IMAGE
        )
        for ((base, kind) in sources) {
            try { query(ctx, base, kind, out) } catch (_: Throwable) {}
        }
        return out.sortedByDescending { it.added }
    }

    @Suppress("DEPRECATION")
    private fun query(ctx: Context, base: Uri, kind: Kind, out: MutableList<SavedFile>) {
        val proj = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED
        ) + when (kind) {
            Kind.AUDIO -> arrayOf(DURATION)
            Kind.VIDEO -> arrayOf(DURATION, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT)
            Kind.IMAGE -> arrayOf(MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT)
        }
        val column = if (Build.VERSION.SDK_INT >= 29) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
        ctx.contentResolver.query(
            base, proj, "$column LIKE ?", arrayOf("%/Sesos/%"), MediaStore.MediaColumns.DATE_ADDED + " DESC"
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val iAdded = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val iDuration = c.getColumnIndex(DURATION)
            val iWidth = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
            val iHeight = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
            while (c.moveToNext()) {
                out.add(
                    SavedFile(
                        uri = ContentUris.withAppendedId(base, c.getLong(iId)),
                        name = c.getString(iName) ?: "",
                        kind = kind,
                        mime = c.getString(iMime) ?: "*/*",
                        size = c.getLong(iSize),
                        added = c.getLong(iAdded),
                        durationMs = if (iDuration >= 0) c.getLong(iDuration) else 0L,
                        width = if (iWidth >= 0) c.getInt(iWidth) else 0,
                        height = if (iHeight >= 0) c.getInt(iHeight) else 0
                    )
                )
            }
        }
    }

    fun delete(ctx: Context, f: SavedFile): DeleteResult =
        try {
            if (ctx.contentResolver.delete(f.uri, null, null) > 0) DeleteResult.Deleted else DeleteResult.Failed
        } catch (e: SecurityException) {
            approvalFor(ctx, f, e)
        } catch (e: Exception) {
            DLog.w("delete failed: ${e.javaClass.simpleName}")
            DeleteResult.Failed
        }

    private fun approvalFor(ctx: Context, f: SavedFile, e: SecurityException): DeleteResult = try {
        when {
            Build.VERSION.SDK_INT >= 30 -> DeleteResult.NeedsApproval(
                MediaStore.createDeleteRequest(ctx.contentResolver, listOf(f.uri)).intentSender, false
            )
            Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException ->
                DeleteResult.NeedsApproval(e.userAction.actionIntent.intentSender, true)
            else -> DeleteResult.Failed
        }
    } catch (_: Exception) {
        DeleteResult.Failed
    }
}
