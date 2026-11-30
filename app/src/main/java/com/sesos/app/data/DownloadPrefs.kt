package com.sesos.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.downloadStore by preferencesDataStore(name = "sesos_download_state")

/** Small process-independent flags that do not belong in the download table. */
object DownloadPrefs {
    private val LAST_CLEANUP = longPreferencesKey("last_cleanup_at")
    private val RECOVERY_TRIES = stringSetPreferencesKey("recovery_tries")
    const val MAX_RECOVERIES = 3

    suspend fun lastCleanup(ctx: Context): Long =
        ctx.applicationContext.downloadStore.data.first()[LAST_CLEANUP] ?: 0L

    suspend fun markCleanup(ctx: Context, at: Long) {
        ctx.applicationContext.downloadStore.edit { it[LAST_CLEANUP] = at }
    }

    private fun parse(p: Preferences): Map<String, Int> =
        (p[RECOVERY_TRIES] ?: emptySet()).mapNotNull {
            val i = it.lastIndexOf('=')
            if (i <= 0) null else it.substring(0, i) to (it.substring(i + 1).toIntOrNull() ?: 0)
        }.toMap()

    suspend fun recoveryTries(ctx: Context, id: String): Int =
        parse(ctx.applicationContext.downloadStore.data.first())[id] ?: 0

    /** Counts automatic restarts of one download so a crashing job cannot loop forever. */
    suspend fun bumpRecovery(ctx: Context, id: String): Int {
        var n = 0
        ctx.applicationContext.downloadStore.edit { p ->
            val m = parse(p).toMutableMap()
            n = (m[id] ?: 0) + 1
            m[id] = n
            p[RECOVERY_TRIES] = m.map { "${it.key}=${it.value}" }.toSet()
        }
        return n
    }

    suspend fun clearRecovery(ctx: Context, id: String) {
        ctx.applicationContext.downloadStore.edit { p ->
            val m = parse(p).toMutableMap()
            if (m.remove(id) != null) p[RECOVERY_TRIES] = m.map { "${it.key}=${it.value}" }.toSet()
        }
    }
}
