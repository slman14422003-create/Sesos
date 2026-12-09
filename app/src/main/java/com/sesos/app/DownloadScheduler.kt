package com.sesos.app

import android.app.Application

/**
 * Starts queued downloads while respecting the concurrency limit, the Wi-Fi rules and the free space.
 * It never runs a yt-dlp process itself: it only moves an item QUEUED -> RUNNING and hands it to [DownloadService].
 */
object DownloadScheduler {
    private val lock = Any()
    @Volatile private var app: Application? = null

    fun init(a: Application) { app = a }

    /** Pure rule: how many more downloads may start now. */
    fun freeSlots(limit: Int, running: Int): Int = (limit - running).coerceAtLeast(0)

    fun pump() {
        val a = app ?: return
        synchronized(lock) {
            val items = DownloadCenter.items.value
            var slots = freeSlots(AppSettings.maxConcurrent.value, items.count { it.status == Status.RUNNING && !it.removing })
            if (slots <= 0) return
            val queued = items.filter { it.status == Status.QUEUED && !it.removing }.sortedBy { it.createdAt }
            if (queued.isEmpty()) return
            val net = NetworkMonitor.current()
            for (q in queued) {
                if (slots <= 0) break
                if (!net.online) break
                if (DataPolicy.waitsForWifi(q.netPolicy, AppSettings.wifiOnly.value) && net.costly) {
                    DownloadCenter.setWaitingWifi(q.id, true)
                    continue
                }
                val verdict = StorageGuard.check(a, q.kind, q.all, q.sizeBytes)
                if (!verdict.ok) {
                    DLog.w("storage check failed id=${q.id} need=${verdict.needBytes} free=${verdict.freeBytes}")
                    DownloadCenter.fail(
                        q.id, ErrorType.STORAGE,
                        "Not enough free space: about ${SizeText.bytes(verdict.needBytes)} needed, ${SizeText.bytes(verdict.freeBytes)} available",
                        pump = false
                    )
                    continue
                }
                val started = DownloadCenter.markStarting(q.id) ?: continue
                DownloadService.dispatch(a, started)
                slots--
            }
        }
    }

    /** A connection change can free waiting items (Wi-Fi back) or must stop running ones (Wi-Fi lost). */
    fun onNetworkChanged() {
        val net = NetworkMonitor.current()
        if (net.costly) {
            for (d in DownloadCenter.items.value) {
                if (d.status == Status.RUNNING && !d.removing && DataPolicy.waitsForWifi(d.netPolicy, AppSettings.wifiOnly.value)) {
                    DLog.i("network is costly, putting back in the queue id=${d.id}")
                    DownloadService.pause(d.id, requeue = true)
                }
            }
        }
        pump()
    }

    fun onPolicyChanged() = onNetworkChanged()
}
