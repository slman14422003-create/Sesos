package com.sesos.app

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val active = AtomicInteger(0)
    private val lastStartId = AtomicInteger(0)
    // the queue (DownloadScheduler) enforces the user's limit; this is only an upper safety net
    private val gate = Semaphore(AppSettings.MAX_CONCURRENT)
    private val jobs = ConcurrentHashMap<String, Job>()

    private class Req(
        val id: String, val kind: Kind, val height: Int?, val all: Boolean, val info: MediaInfo, val thumb: String?
    )

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId.set(startId)
        DLog.i("onStartCommand startId=$startId flags=$flags id=${intent?.getStringExtra(EX_ID)} active=${active.get()}")
        DownloadNotifier.createChannels(this)
        // the foreground promise must be kept within seconds of startForegroundService, before any other work
        val fgError = enterForeground()
        if (fgError != null) {
            intent?.getStringExtra(EX_ID)?.let { DownloadCenter.fail(it, ErrorType.SERVICE_START, fgError.message) }
            stopIfIdle(startId)
            return START_NOT_STICKY
        }
        if (intent == null) {
            DLog.w("null intent, nothing to do")
            stopIfIdle(startId)
            return START_NOT_STICKY
        }
        val req = parse(intent)
        if (req == null) {
            DLog.e("incomplete start intent, dropping it")
            intent.getStringExtra(EX_ID)?.let { DownloadCenter.fail(it, ErrorType.SERVICE_START, "incomplete request") }
            stopIfIdle(startId)
            return START_NOT_STICKY
        }
        if (jobs.containsKey(req.id)) {
            DLog.w("duplicate start command ignored id=${req.id}")
            return START_NOT_STICKY
        }

        val item = DownloadCenter.ensure(
            DownloadItem(
                req.id, req.info.title, req.kind, url = req.info.pageUrl, thumbnail = req.thumb, height = req.height,
                all = req.all, imageUrl = req.info.imageUrl, directUrl = req.info.directUrl
            )
        )
        if (item.status != Status.RUNNING) {
            DLog.w("item id=${req.id} is ${item.status}, not starting")
            stopIfIdle(startId)
            return START_NOT_STICKY
        }
        DownloadCenter.markAcked(req.id)
        active.incrementAndGet()
        live.add(req.id)
        val job = scope.launch(start = CoroutineStart.LAZY) { run(req) }
        jobs[req.id] = job
        job.start()
        return START_NOT_STICKY
    }

    private fun parse(intent: Intent): Req? {
        val id = intent.getStringExtra(EX_ID) ?: return null
        val url = intent.getStringExtra(EX_URL) ?: return null
        val kind = try { Kind.valueOf(intent.getStringExtra(EX_KIND) ?: "VIDEO") } catch (_: Throwable) { Kind.VIDEO }
        val info = MediaInfo(
            pageUrl = url,
            title = intent.getStringExtra(EX_TITLE) ?: "Sesos",
            thumbnail = null, uploader = null, duration = 0, heights = emptyList(),
            hasVideo = false, hasAudio = false, imageUrl = intent.getStringExtra(EX_IMAGE),
            directUrl = intent.getStringExtra(EX_DIRECT)
        )
        return Req(
            id, kind, intent.getIntExtra(EX_HEIGHT, 0).takeIf { it > 0 },
            intent.getBooleanExtra(EX_ALL, false), info, intent.getStringExtra(EX_THUMB)
        )
    }

    /** Returns null on success, or the failure (ForegroundServiceStartNotAllowedException, SecurityException, ...). */
    private fun enterForeground(): Throwable? = try {
        ServiceCompat.startForeground(
            this, DownloadNotifier.SUMMARY_ID, DownloadNotifier.summary(this),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        null
    } catch (t: Throwable) {
        DLog.e("startForeground failed: ${t.javaClass.simpleName}", t)
        t
    }

    private fun stopIfIdle(startId: Int) {
        if (active.get() == 0) {
            DLog.d("idle, stopping startId=$startId")
            stopSelfResult(startId)
        }
    }

    private suspend fun run(req: Req) {
        val id = req.id
        val tmp = File(cacheDir, "dl/$id")
        var info = req.info
        var attempt = 0
        var resumable = true
        var expected = -1L
        // stops the download before the disk is full; the partial file stays so Retry resumes it
        val watcher = scope.launch {
            while (true) {
                delay(3_000)
                val cur = DownloadCenter.get(id) ?: continue
                val free = StorageGuard.freeCache(this@DownloadService)
                if (StorageGuard.mustHalt(free, cur.sizeBytes, cur.progress)) {
                    DLog.w("storage low id=$id free=$free, stopping")
                    DownloadCenter.storageHalt.add(id)
                    try { YoutubeDL.getInstance().destroyProcessById(id) } catch (_: Throwable) {}
                    break
                }
            }
        }
        val wakeLock = getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "sesos:download")
        try {
            wakeLock.acquire(3 * 60 * 60_000L)
            if (!req.all && req.kind != Kind.IMAGE && info.directUrl == null && Site.forUrl(info.pageUrl) == Site.FACEBOOK) {
                try {
                    val page = Engine.analyze(info.pageUrl)
                    info = info.copy(pageUrl = page.pageUrl, directUrl = page.directUrl, title = page.title)
                    DownloadCenter.update(id) { it.copy(title = page.title) }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    DLog.w("facebook pre-analysis failed id=$id ${t.javaClass.simpleName}")
                }
                checkNotCanceled(id)
            }
            if (ExpiringUrl.isExpired(info.directUrl)) {
                DLog.w("direct url already expired id=$id, extracting again")
                info = info.copy(directUrl = null)
                Engine.invalidate(info.pageUrl)
            }
            info.directUrl?.let { direct ->
                val probe = RangeProbe.probe(direct)
                resumable = probe.resumable
                expected = probe.totalBytes
                DownloadCenter.update(id) {
                    it.copy(
                        resumable = probe.resumable,
                        sizeBytes = if (it.sizeBytes <= 0L && probe.totalBytes > 0L) probe.totalBytes else it.sizeBytes,
                        sizeExact = if (it.sizeBytes <= 0L && probe.totalBytes > 0L) true else it.sizeExact
                    )
                }
                if (!probe.resumable && probe.known && tmp.exists()) {
                    DLog.i("server has no range support, dropping partial id=$id")
                    tmp.deleteRecursively()
                }
            }

            var output: List<File>? = null
            var compatRetried = false
            while (output == null) {
                var files: List<File>? = null
                while (files == null) {
                    checkNotCanceled(id)
                    try {
                        files = gate.withPermit {
                            checkNotCanceled(id)
                            DLog.i("engine start id=$id attempt=${attempt + 1} kind=${req.kind} direct=${info.directUrl != null}")
                            var eta = -1L
                            Engine.download(id, info, req.kind, req.height, req.all, tmp, onEta = { eta = it }) { p ->
                                DownloadCenter.update(id) { it.copy(progress = p, eta = eta) }
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        currentCoroutineContext().ensureActive()
                        if (DownloadCenter.stopRequested(id)) throw t
                        val type = ErrorClassifier.classify(t)
                        if (type == ErrorType.CODEC_UNSUPPORTED || type == ErrorType.CONVERT_FAILED) {
                            // retry once with H.264 + AAC only, from scratch (the earlier parts are another format)
                            CodecPolicy.forceCompat(id)
                            if (tmp.exists()) tmp.deleteRecursively()
                        }
                        if (type == ErrorType.NETWORK && !NetworkMonitor.current().online) {
                            DLog.i("offline, waiting for the network id=$id")
                            var waited = 0L
                            while (!NetworkMonitor.current().online && waited < OFFLINE_WAIT_MS) {
                                waitUnlessCanceled(id, 2_000L)
                                waited += 2_000L
                            }
                            if (NetworkMonitor.current().online) continue
                        }
                        attempt++
                        val msg = Engine.friendly(t)
                        DLog.w("attempt $attempt failed id=$id type=$type msg=$msg", t)
                        if (!RetryPolicy.shouldRetry(type, attempt)) throw DownloadFailure(type, msg, t)
                        if (type == ErrorType.EXPIRED_URL || type == ErrorType.HTTP_403) {
                            info = info.copy(directUrl = null)
                            Engine.invalidate(info.pageUrl)
                        }
                        if (!resumable && tmp.exists()) tmp.deleteRecursively()
                        val wait = RetryPolicy.delayMs(attempt - 1)
                        DLog.i("retry #$attempt in ${wait}ms id=$id type=$type")
                        DownloadCenter.update(id) { it.copy(attempt = attempt, errorType = type, message = null, eta = -1L) }
                        waitUnlessCanceled(id, wait)
                    }
                }

                val done = files!!
                Integrity.verify(done, req.kind, info.directUrl, expected)
                // a video the device cannot decode (AV1/VP9, Opus in mp4) is converted before it reaches the gallery
                try {
                    var lastSent = -1f
                    val converted = if (req.kind == Kind.VIDEO) {
                        done.map { f ->
                            Transcoder.ensurePlayable(
                                this@DownloadService, f, { DownloadCenter.stopRequested(id) },
                                onStart = { lastSent = -1f; DownloadCenter.beginConverting(id) },
                                allowConvert = AppSettings.autoConvert.value
                            ) { p ->
                                if (p >= 1f || p - lastSent >= 0.01f) { lastSent = p; DownloadCenter.update(id) { it.copy(progress = p) } }
                            }
                        }
                    } else done
                    output = converted
                } catch (f: DownloadFailure) {
                    // already in compatibility mode (or ffmpeg cannot run): downloading the same file again only wastes time
                    if (compatRetried || info.directUrl != null || CodecPolicy.useCompat(id) || Transcoder.ffmpegBroken) throw f
                    compatRetried = true
                    DLog.w("conversion failed, retrying in compatibility mode id=$id")
                    CodecPolicy.forceCompat(id)
                    tmp.deleteRecursively()
                    DownloadCenter.update(id) { it.copy(progress = 0f, message = "Retrying in compatibility mode") }
                }
            }
            val ready = output!!
            if (req.info.title == android.net.Uri.parse(req.info.pageUrl).host) {
                val real = ready.first().nameWithoutExtension.substringBeforeLast(" [")
                DownloadCenter.update(id) { it.copy(title = real) }
            }
            var last: Pair<android.net.Uri, String>? = null
            for (f in ready) last = MediaSaver.save(this@DownloadService, f, req.kind)
            DownloadCenter.done(id, last?.first?.toString(), last?.second)
            DLog.i("done id=$id files=${ready.size}")
            tmp.deleteRecursively()
        } catch (ce: CancellationException) {
            if (DownloadCenter.canceled.contains(id)) DownloadCenter.onCanceled(id)
            else if (DownloadCenter.paused.contains(id)) DownloadCenter.onPaused(id)
            else {
                DLog.w("job cancelled by service shutdown id=$id, partial file kept")
                DownloadCenter.markInterrupted(id)
            }
            throw ce
        } catch (t: Throwable) {
            if (DownloadCenter.canceled.contains(id)) {
                DownloadCenter.onCanceled(id)
            } else if (DownloadCenter.storageHalt.contains(id)) {
                DownloadCenter.fail(id, ErrorType.STORAGE, "Stopped because free space ran out. Free some space, then tap Retry to continue.")
            } else if (DownloadCenter.paused.contains(id)) {
                DownloadCenter.onPaused(id)
            } else {
                val type = ErrorClassifier.classify(t)
                val msg = (t as? DownloadFailure)?.userMessage ?: Engine.friendly(t)
                DLog.e("failed id=$id type=$type msg=$msg", t)
                ErrorReport.record(id, type, t, info.pageUrl)
                DownloadCenter.fail(id, type, msg)
                if (RetryPolicy.clearsPartial(type) && !DownloadCenter.isActive(id)) tmp.deleteRecursively()
            }
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
            watcher.cancel()
            jobs.remove(id)
            live.remove(id)
            finishOne()
        }
    }

    private fun checkNotCanceled(id: String) {
        if (DownloadCenter.stopRequested(id)) throw IllegalStateException("stopped")
    }

    private suspend fun waitUnlessCanceled(id: String, ms: Long) {
        var left = ms
        while (left > 0) {
            checkNotCanceled(id)
            val step = minOf(250L, left)
            delay(step)
            left -= step
        }
    }

    private fun finishOne() {
        if (active.decrementAndGet() <= 0) {
            active.set(0)
            // stopSelfResult refuses when a newer start command is already queued, so a new download is never killed
            val stopped = stopSelfResult(lastStartId.get())
            DLog.d("last job finished, stopSelfResult=$stopped")
            if (stopped) {
                try { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
            }
        }
    }

    override fun onDestroy() {
        DLog.i("onDestroy, live=${jobs.keys}")
        for (id in jobs.keys) {
            try { YoutubeDL.getInstance().destroyProcessById(id) } catch (_: Throwable) {}
        }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val EX_ID = "id"
        const val EX_URL = "url"
        const val EX_TITLE = "title"
        const val EX_KIND = "kind"
        const val EX_HEIGHT = "height"
        const val EX_ALL = "all"
        const val EX_IMAGE = "image"
        const val EX_THUMB = "thumb"
        const val EX_DIRECT = "direct"

        private val live = ConcurrentHashMap.newKeySet<String>()
        private val seq = java.util.concurrent.atomic.AtomicLong(0)

        private const val OFFLINE_WAIT_MS = 15 * 60_000L

        fun isLive(id: String): Boolean = live.contains(id)

        /**
         * Adds the request to the persistent queue (it starts when a slot is free and the network rules allow it).
         * Returns the id of the item that represents this request: an identical queued, paused or running one when it exists.
         */
        fun start(
            ctx: Context, info: MediaInfo, kind: Kind, height: Int?, all: Boolean,
            sizeBytes: Long = 0L, sizeExact: Boolean = false, netPolicy: Int = 0
        ): String {
            val id = System.currentTimeMillis().toString() + "-" + seq.incrementAndGet() + "-" + kind.name
            val item = DownloadItem(
                id, info.title, kind, status = Status.QUEUED, url = info.pageUrl, thumbnail = info.thumbnail, height = height,
                all = all, imageUrl = info.imageUrl, directUrl = info.directUrl,
                sizeBytes = sizeBytes, sizeExact = sizeExact, netPolicy = netPolicy
            )
            return DownloadCenter.register(item).id
        }

        /** Puts a failed item back in the queue under the same id, so the partial file in cacheDir/dl/<id> is reused. */
        fun retry(ctx: Context, item: DownloadItem) {
            DLog.i("retry requested id=${item.id}")
            if (DownloadCenter.prepareRetry(item.id) == null) {
                DownloadCenter.register(item.copy(status = Status.QUEUED, errorType = ErrorType.NONE, message = null, attempt = 0, started = false))
            }
        }

        /** Stops the process but keeps the partial files; [requeue] sends the item back to the queue instead of PAUSED. */
        fun pause(id: String, requeue: Boolean = false) {
            DLog.i("pause requested id=$id requeue=$requeue live=${live.contains(id)}")
            DownloadCenter.paused.add(id)
            if (requeue) DownloadCenter.requeue.add(id)
            try { YoutubeDL.getInstance().destroyProcessById(id) } catch (_: Throwable) {}
            if (!live.contains(id)) DownloadCenter.onPaused(id)
        }

        fun resume(id: String) {
            DLog.i("resume requested id=$id")
            DownloadCenter.prepareResume(id)
        }

        internal fun intentFor(ctx: Context, item: DownloadItem): Intent =
            Intent(ctx, DownloadService::class.java)
                .putExtra(EX_ID, item.id)
                .putExtra(EX_URL, item.url ?: "")
                .putExtra(EX_TITLE, item.title)
                .putExtra(EX_KIND, item.kind.name)
                .putExtra(EX_HEIGHT, item.height ?: 0)
                .putExtra(EX_ALL, item.all)
                .putExtra(EX_IMAGE, item.imageUrl)
                .putExtra(EX_THUMB, item.thumbnail)
                .putExtra(EX_DIRECT, item.directUrl)

        internal fun dispatch(ctx: Context, item: DownloadItem) {
            val i = intentFor(ctx, item)
            try {
                ContextCompat.startForegroundService(ctx, i)
                DLog.i("startForegroundService ok id=${item.id}")
                return
            } catch (t: Throwable) {
                val barred = Build.VERSION.SDK_INT >= 31 && t is android.app.ForegroundServiceStartNotAllowedException
                DLog.e("startForegroundService failed id=${item.id} notAllowed=$barred ${t.javaClass.simpleName}: ${t.message}", t)
                try {
                    ctx.startService(i)
                    DLog.w("fell back to startService id=${item.id}")
                    return
                } catch (t2: Throwable) {
                    DLog.e("startService failed id=${item.id}", t2)
                    DownloadCenter.fail(item.id, ErrorType.SERVICE_START, t2.message ?: t.message)
                }
            }
        }

        fun cancel(id: String) {
            DLog.i("cancel requested id=$id live=${live.contains(id)}")
            DownloadCenter.canceled.add(id)
            try { YoutubeDL.getInstance().destroyProcessById(id) } catch (_: Throwable) {}
            if (!live.contains(id)) DownloadCenter.onCanceled(id)
        }
    }
}
