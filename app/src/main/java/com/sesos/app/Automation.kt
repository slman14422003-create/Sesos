package com.sesos.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import kotlinx.coroutines.*

object Automation {
    private const val WATCH_GAP = 6L * 3600 * 1000

    fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("tools", Context.MODE_PRIVATE)

    fun set(ctx: Context, key: String): Set<String> = prefs(ctx).getStringSet(key, emptySet()).orEmpty()

    fun queue(ctx: Context, url: String): Boolean {
        val done = DownloadCenter.items.value.any {
            it.url == url && it.kind == Kind.VIDEO && it.status != Status.ERROR && it.status != Status.CANCELED
        }
        if (done) return false
        val info = MediaInfo(url, Uri.parse(url).host ?: url, null, null, 0, emptyList(), true, true, null)
        CodecPolicy.forceCompat(DownloadService.start(ctx, info, Kind.VIDEO, 720, false))
        return true
    }

    private fun alarm(ctx: Context, at: Long, data: String) {
        val intent = Intent(ctx, AlarmReceiver::class.java).setData(Uri.parse(data))
        val pending = PendingIntent.getBroadcast(
            ctx, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val manager = ctx.getSystemService(AlarmManager::class.java)
        try {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        } catch (_: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    fun schedule(ctx: Context, at: Long, url: String) {
        val entry = "$at|$url"
        prefs(ctx).edit().putStringSet("scheduled", set(ctx, "scheduled") + entry).apply()
        alarm(ctx, at, "sesos://at/" + Uri.encode(entry))
    }

    fun restore(ctx: Context) {
        set(ctx, "scheduled").forEach {
            alarm(ctx, it.substringBefore('|').toLong(), "sesos://at/" + Uri.encode(it))
        }
        if (set(ctx, "watched").isNotEmpty()) alarm(ctx, System.currentTimeMillis() + WATCH_GAP, "sesos://watch")
    }

    fun runScheduled(ctx: Context, entry: String) {
        if (entry !in set(ctx, "scheduled")) return
        prefs(ctx).edit().putStringSet("scheduled", set(ctx, "scheduled") - entry).apply()
        queue(ctx, entry.substringAfter('|'))
    }

    suspend fun watch(ctx: Context, url: String) {
        val links = Yt.playlistFromUrl(url, 30).entries.map { it.url }
        val seen = set(ctx, "seen:$url")
        prefs(ctx).edit().putStringSet("watched", set(ctx, "watched") + url)
            .putStringSet("seen:$url", seen + links).apply()
        if (seen.isNotEmpty()) withContext(Dispatchers.Main) {
            BatchLinks.fresh(links, seen).forEach { queue(ctx, it) }
        }
        restore(ctx)
    }

    fun unwatch(ctx: Context, url: String) {
        prefs(ctx).edit().putStringSet("watched", set(ctx, "watched") - url).remove("seen:$url").apply()
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        val data = intent.data
        when {
            data == null -> Automation.restore(app)
            data.host == "at" -> Automation.runScheduled(app, data.path.orEmpty().removePrefix("/"))
            data.host == "watch" -> {
                Automation.restore(app)
                val result = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    withTimeoutOrNull(50_000) {
                        Automation.set(app, "watched").forEach { runCatching { Automation.watch(app, it) } }
                    }
                    result.finish()
                }
            }
        }
    }
}
