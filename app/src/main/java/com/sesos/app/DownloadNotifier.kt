package com.sesos.app

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** One notification per download (tag = item id) under the foreground service's group summary. */
object DownloadNotifier {
    const val SUMMARY_ID = 1001
    private const val ITEM_ID = 2
    private const val CH_PROGRESS = "sesos_downloads"
    private const val CH_DONE = "sesos_done"
    private const val GROUP = "sesos.downloads"
    private const val MIN_GAP_MS = 500L

    private class Shown(val status: Status, val signature: String, val at: Long)

    private val shown = ConcurrentHashMap<String, Shown>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    fun createChannels(ctx: Context) {
        val s = LocaleHelper.wrap(ctx)
        val nm = manager(ctx)
        nm.createNotificationChannel(
            NotificationChannel(CH_PROGRESS, s.getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_DONE, s.getString(R.string.channel_done), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun init(app: Application) {
        createChannels(app)
        // progress notifications left by a previous process are stale
        try {
            val nm = manager(app)
            nm.activeNotifications.filter { it.notification.channelId == CH_PROGRESS }.forEach { nm.cancel(it.tag, it.id) }
        } catch (t: Exception) {
            DLog.w("could not clear old notifications: ${t.javaClass.simpleName}")
        }
        scope.launch {
            DownloadCenter.items.collect { items ->
                try { sync(app, items) } catch (t: Exception) { DLog.w("notify failed: ${t.javaClass.simpleName}") }
            }
        }
    }

    fun cancel(ctx: Context, id: String) {
        manager(ctx).cancel(id, ITEM_ID)
    }

    private fun sync(app: Application, items: List<DownloadItem>) {
        val present = items.map { it.id }.toSet()
        for (id in shown.keys.toList()) {
            if (id in present) continue
            val last = shown.remove(id) ?: continue
            // failure and completion notices stay until the user clears them
            if (last.status != Status.DONE && last.status != Status.ERROR) cancel(app, id)
        }
        val enabled = NotificationManagerCompat.from(app).areNotificationsEnabled()
        val now = System.currentTimeMillis()
        for (d in items) {
            val last = shown[d.id]
            val pct = (d.progress * 100).toInt()
            val signature = when (d.status) {
                Status.RUNNING -> "R|${d.title}|$pct|${d.eta}|${d.started}|${d.resumable}|${d.phase}"
                Status.PAUSED -> "P|${d.title}|$pct"
                else -> d.status.name
            }
            if (last?.signature == signature) continue
            val changed = last?.status != d.status
            if (!changed && now - (last?.at ?: 0L) < MIN_GAP_MS) continue
            shown[d.id] = Shown(d.status, signature, now)
            // leaving the group or the channel needs a fresh notification
            if (changed) cancel(app, d.id)
            if (!enabled) continue
            val n = when (d.status) {
                Status.RUNNING, Status.PAUSED -> progress(app, d)
                Status.DONE -> done(app, d)
                Status.ERROR -> failed(app, d)
                else -> null
            } ?: continue
            manager(app).notify(d.id, ITEM_ID, n)
        }
    }

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE
    )

    private fun action(ctx: Context, id: String, action: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, 0,
        Intent(ctx, NotificationActionReceiver::class.java).setAction(action).setData(Uri.fromParts("sesos", id, null)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun summary(ctx: Context): Notification =
        NotificationCompat.Builder(ctx, CH_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Sesos")
            .setContentText(LocaleHelper.wrap(ctx).getString(R.string.notif_downloading))
            .setContentIntent(openApp(ctx))
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    private fun progress(ctx: Context, d: DownloadItem): Notification {
        val s = LocaleHelper.wrap(ctx)
        val running = d.status == Status.RUNNING
        val pct = (d.progress * 100).toInt().coerceIn(0, 100)
        val converting = running && d.phase == Phase.CONVERTING
        val text = if (!running) s.getString(R.string.paused) + " · $pct%"
        else if (converting) s.getString(R.string.phase_converting) + " · $pct%"
        else if (d.eta > 0) "$pct% · " + s.getString(R.string.eta_left, "%d:%02d".format(d.eta / 60, d.eta % 60))
        else "$pct%"
        val b = NotificationCompat.Builder(ctx, CH_PROGRESS)
            .setSmallIcon(
                if (converting) android.R.drawable.stat_notify_sync
                else if (running) android.R.drawable.stat_sys_download else android.R.drawable.ic_media_pause
            )
            .setContentTitle(d.title)
            .setContentText(text)
            .setContentIntent(openApp(ctx))
            .setProgress(100, pct, running && pct == 0)
            .setOngoing(running)
            .setOnlyAlertOnce(true)
        // a paused item stays ungrouped: removing the service summary would remove its children
        if (running) b.setGroup(GROUP)
        if (running && !converting && d.resumable && d.kind != Kind.IMAGE) {
            b.addAction(0, s.getString(R.string.pause), action(ctx, d.id, NotificationActionReceiver.PAUSE))
        }
        if (!running) b.addAction(0, s.getString(R.string.resume), action(ctx, d.id, NotificationActionReceiver.RESUME))
        b.addAction(0, s.getString(R.string.cancel), action(ctx, d.id, NotificationActionReceiver.CANCEL))
        return b.build()
    }

    private fun done(ctx: Context, d: DownloadItem): Notification {
        val s = LocaleHelper.wrap(ctx)
        val open = d.uri?.let {
            try {
                PendingIntent.getActivity(
                    ctx, d.id.hashCode(), FileAccess.viewIntent(ctx, Uri.parse(it), d.mime),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            } catch (_: Exception) { null }
        }
        val b = NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(d.title)
            .setContentText(s.getString(R.string.download_done))
            .setContentIntent(open ?: openApp(ctx))
            .setAutoCancel(true)
        if (open != null) b.addAction(0, s.getString(R.string.open), open)
        return b.build()
    }

    private fun failed(ctx: Context, d: DownloadItem): Notification =
        NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(d.title)
            .setContentText(LocaleHelper.wrap(ctx).getString(R.string.notif_failed))
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .addAction(0, LocaleHelper.wrap(ctx).getString(R.string.retry), action(ctx, d.id, NotificationActionReceiver.RETRY))
            .build()
}
