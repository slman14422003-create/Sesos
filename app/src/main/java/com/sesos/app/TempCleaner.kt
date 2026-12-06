package com.sesos.app

import android.content.Context
import com.sesos.app.data.DownloadDb
import com.sesos.app.data.DownloadPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Removes leftovers in cacheDir/dl and cacheDir/info without ever touching a live download or a resumable partial file. */
object TempCleaner {
    private const val MIN_INTERVAL_MS = 10 * 60_000L
    private const val ORPHAN_AGE_MS = 60 * 60_000L
    private const val RESUME_MAX_AGE_MS = 7L * 24 * 3600_000L
    private const val INFO_MAX_AGE_MS = 30 * 60_000L
    private const val HISTORY_MAX_AGE_MS = 30L * 24 * 3600_000L

    enum class Action { KEEP, DELETE }

    /** Pure decision, kept separate so it can be unit tested. */
    fun decide(
        live: Boolean, rowStatus: String?, rowError: String?, ageMs: Long
    ): Action {
        if (live) return Action.KEEP
        if (rowStatus == null) return if (ageMs > ORPHAN_AGE_MS) Action.DELETE else Action.KEEP
        return when (rowStatus) {
            Status.DONE.name, Status.CANCELED.name -> Action.DELETE
            Status.ERROR.name -> when (rowError) {
                ErrorType.AUTH.name, ErrorType.UNSUPPORTED.name, ErrorType.CODEC_UNSUPPORTED.name, ErrorType.CONVERT_FAILED.name -> Action.DELETE
                else -> if (ageMs > RESUME_MAX_AGE_MS) Action.DELETE else Action.KEEP
            }
            else -> if (ageMs > RESUME_MAX_AGE_MS) Action.DELETE else Action.KEEP
        }
    }

    suspend fun run(ctx: Context, force: Boolean = false) = withContext(Dispatchers.IO) {
        try {
            val now = System.currentTimeMillis()
            if (!force && now - DownloadPrefs.lastCleanup(ctx) < MIN_INTERVAL_MS) return@withContext
            DownloadPrefs.markCleanup(ctx, now)
            val dao = DownloadDb.get(ctx).dao()
            val rows = dao.all().associateBy { it.id }
            var removed = 0
            File(ctx.cacheDir, "dl").listFiles()?.forEach { entry ->
                val id = entry.name
                val age = now - newest(entry)
                val live = DownloadCenter.isActive(id) || DownloadService.isLive(id)
                val row = rows[id]
                val act = if (!entry.isDirectory) {
                    if (age > ORPHAN_AGE_MS) Action.DELETE else Action.KEEP
                } else decide(live, row?.status, row?.errorType, age)
                if (act == Action.DELETE) {
                    if (entry.deleteRecursively()) removed++
                    DLog.d("cleanup removed dl/$id (row=${row?.status} age=${age / 1000}s)")
                }
            }
            File(ctx.cacheDir, "info").listFiles()?.forEach {
                if (now - it.lastModified() > INFO_MAX_AGE_MS) it.delete()
            }
            val pruned = dao.pruneOlderThan(now - HISTORY_MAX_AGE_MS)
            DLog.i("cleanup finished: removed=$removed prunedRows=$pruned")
        } catch (t: Throwable) {
            DLog.w("cleanup skipped: ${t.message}")
        }
    }

    private fun newest(f: File): Long {
        var m = f.lastModified()
        f.listFiles()?.forEach { c -> if (c.lastModified() > m) m = c.lastModified() }
        return m
    }
}
