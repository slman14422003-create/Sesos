package com.sesos.app

import android.app.Application
import com.sesos.app.data.DownloadDb
import com.sesos.app.data.DownloadEntity
import com.sesos.app.data.DownloadPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide list of downloads (what the UI shows) mirrored into Room (what survives a restart).
 * Every mutation is an atomic compare-and-set on the flow, so parallel jobs can never overwrite each other.
 */
object DownloadCenter {
    const val STARTUP_TIMEOUT_MS = 10_000L
    const val FADE_MS = 600L
    const val UNDO_MS = 3_000L
    /** Finished rows stay in the queue list this long unless dismissed. */
    const val RECENT_DONE_MS = 30 * 60_000L
    const val ERROR_EXPIRE_MS = 60_000L
    private const val STALE_RECOVERY_MS = 7L * 24 * 3600_000L

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> get() = _items
    val canceled: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Ids whose process is being stopped on purpose (user pause, or a network rule); the partial files stay. */
    val paused: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Subset of [paused] that goes back to the queue instead of waiting for the user (e.g. Wi-Fi lost). */
    val requeue: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Ids stopped because free space ran out; they end as a STORAGE error with the partial file kept. */
    val storageHalt: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun stopRequested(id: String): Boolean = canceled.contains(id) || paused.contains(id) || storageHalt.contains(id)

    /** Emitted after a canceled download has faded out; the UI offers Undo for [UNDO_MS]. */
    val undoEvents = MutableSharedFlow<DownloadItem>(extraBufferCapacity = 8)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var app: Application? = null
    private val lastPersist = ConcurrentHashMap<String, Long>()
    private val undoPending = ConcurrentHashMap<String, DownloadItem>()
    private val recovered = AtomicBoolean(false)

    private sealed interface Op {
        class Put(val e: DownloadEntity) : Op
        class Del(val id: String) : Op
    }
    private val ops = Channel<Op>(Channel.UNLIMITED)

    fun init(application: Application) {
        if (app != null) return
        app = application
        scope.launch {
            val dao = DownloadDb.get(application).dao()
            for (op in ops) {
                try {
                    when (op) {
                        is Op.Put -> dao.upsert(op.e)
                        is Op.Del -> dao.delete(op.id)
                    }
                } catch (t: Throwable) {
                    DLog.e("db write failed", t)
                }
            }
        }
        DLog.i("DownloadCenter ready")
    }

    fun history(): Flow<List<DownloadEntity>>? = app?.let { DownloadDb.get(it).dao().history() }

    fun get(id: String): DownloadItem? = _items.value.firstOrNull { it.id == id }

    fun isActive(id: String): Boolean = get(id)?.status == Status.RUNNING || undoPending.containsKey(id)

    /** Adds the item, or returns the identical running one so the same download is never listed twice. */
    fun register(item: DownloadItem): DownloadItem {
        var result = item
        var added = false
        _items.update { cur ->
            val dup = if (item.url != null) cur.firstOrNull {
                it.id != item.id && it.status in LIVE_STATES && !it.removing && it.url == item.url &&
                    it.kind == item.kind && it.height == item.height && it.all == item.all
            } else null
            if (dup != null) {
                result = dup; added = false; cur
            } else {
                result = item; added = true
                listOf(item) + cur.filterNot { it.id == item.id }
            }
        }
        if (added) {
            DLog.i("register id=${item.id} kind=${item.kind} url=${item.url}")
            persistLatest(item.id, force = true)
            if (item.status == Status.RUNNING) watchStartup(item.id)
            if (item.status == Status.QUEUED) DownloadScheduler.pump()
        } else {
            DLog.w("register skipped, identical download already queued or running id=${result.id}")
        }
        return result
    }

    fun add(item: DownloadItem) { register(item) }

    /** Called by the service for intents whose item is missing (recovery) or failed to start earlier (late start). */
    fun ensure(item: DownloadItem): DownloadItem {
        var res = item
        _items.update { cur ->
            val ex = cur.firstOrNull { it.id == item.id }
            if (ex == null) {
                res = item
                listOf(item) + cur
            } else if (ex.status == Status.ERROR && ex.errorType in revivable) {
                val revived = ex.copy(status = Status.RUNNING, errorType = ErrorType.NONE, message = null, finishedAt = 0L, removing = false)
                res = revived
                cur.map { if (it.id == item.id) revived else it }
            } else {
                res = ex
                cur
            }
        }
        persistLatest(res.id, force = true)
        return res
    }

    private val revivable = setOf(ErrorType.STARTUP_TIMEOUT, ErrorType.SERVICE_START, ErrorType.INTERRUPTED)
    private val LIVE_STATES = setOf(Status.RUNNING, Status.QUEUED, Status.PAUSED)

    /** True when a request with this key is already queued, paused or running. */
    fun isDuplicate(url: String, kind: Kind, height: Int?, all: Boolean): Boolean =
        _items.value.any {
            it.status in LIVE_STATES && !it.removing && it.url == url && it.kind == kind && it.height == height && it.all == all
        }

    /** QUEUED -> RUNNING, atomically; null when the item is gone or was already taken. */
    fun markStarting(id: String): DownloadItem? {
        var res: DownloadItem? = null
        _items.update { cur ->
            res = null
            cur.map {
                if (it.id == id && it.status == Status.QUEUED && !it.removing) {
                    val n = it.copy(
                        status = Status.RUNNING, started = false, waitingWifi = false,
                        errorType = ErrorType.NONE, message = null, finishedAt = 0L, phase = Phase.DOWNLOADING
                    )
                    res = n
                    n
                } else it
            }
        }
        val r = res ?: return null
        persistLatest(id, force = true)
        watchStartup(id)
        return r
    }

    fun setWaitingWifi(id: String, waiting: Boolean) {
        val cur = get(id) ?: return
        if (cur.waitingWifi == waiting) return
        update(id) { it.copy(waitingWifi = waiting) }
    }

    /** The process behind [id] ended because of pause/requeue: keep the partial files and wait in the right state. */
    fun onPaused(id: String) {
        val rq = requeue.remove(id)
        paused.remove(id)
        update(id) {
            if (it.status == Status.DONE || it.status == Status.CANCELED) it
            else it.copy(
                status = if (rq) Status.QUEUED else Status.PAUSED, started = false, eta = -1L,
                waitingWifi = rq, errorType = ErrorType.NONE, message = null, phase = Phase.DOWNLOADING
            )
        }
        DLog.i("paused id=$id requeue=$rq")
        DownloadScheduler.pump()
    }

    /** PAUSED -> QUEUED; the queue starts it as soon as a slot is free and resumes from the partial file. */
    fun prepareResume(id: String) {
        update(id) { if (it.status == Status.PAUSED) it.copy(status = Status.QUEUED, waitingWifi = false) else it }
        DownloadScheduler.pump()
    }

    fun update(id: String, f: (DownloadItem) -> DownloadItem) {
        var before: DownloadItem? = null
        var after: DownloadItem? = null
        _items.update { cur ->
            cur.map {
                if (it.id == id) { before = it; val n = f(it); after = n; n } else it
            }
        }
        val b = before
        val a = after ?: return
        val force = b == null || b.status != a.status || b.errorType != a.errorType || b.uri != a.uri ||
            b.hidden != a.hidden || b.attempt != a.attempt
        persistLatest(id, force)
    }

    fun remove(id: String) {
        _items.update { cur -> cur.filterNot { it.id == id } }
    }

    fun hide(id: String) {
        update(id) { it.copy(hidden = true) }
    }

    /** DONE is only hidden; ERROR loses its row, DB entry and temp folder. Saved media is never touched. */
    fun dismiss(id: String) {
        val item = get(id) ?: return
        app?.let { DownloadNotifier.cancel(it, id) }
        when (item.status) {
            Status.DONE -> hide(id)
            Status.ERROR -> {
                remove(id)
                lastPersist.remove(id)
                ops.trySend(Op.Del(id))
                val a = app ?: return
                scope.launch {
                    if (!DownloadService.isLive(id) && get(id) == null) File(a.cacheDir, "dl/$id").deleteRecursively()
                }
            }
            else -> {}
        }
    }

    fun pauseAll() {
        // queued first, so the scheduler cannot start them while running ones are being paused
        _items.value.filter { it.status == Status.QUEUED && !it.removing }.forEach { DownloadService.pause(it.id) }
        _items.value.filter { it.status == Status.RUNNING && !it.removing && it.resumable && it.kind != Kind.IMAGE }
            .forEach { DownloadService.pause(it.id) }
    }

    fun resumeAll() {
        _items.value.filter { it.status == Status.PAUSED }.forEach { DownloadService.resume(it.id) }
    }

    /** The file is downloaded and is now being re-encoded: the bar restarts from zero, labelled as a different phase. */
    fun beginConverting(id: String) {
        update(id) { if (it.status == Status.RUNNING) it.copy(phase = Phase.CONVERTING, progress = 0f, eta = -1L) else it }
    }

    /** Emitted when a row was swiped away; the UI offers Undo for [UNDO_MS] ([undoDismiss] brings the row back). */
    val dismissEvents = MutableSharedFlow<DownloadItem>(extraBufferCapacity = 8)

    /**
     * Swipe-to-remove for finished and failed rows: the row disappears at once and the real removal (for ERROR: row, database
     * entry and temp folder) waits for the Undo window. Saved media is never touched either way.
     */
    fun dismissWithUndo(id: String) {
        val item = get(id) ?: return
        if (item.status != Status.DONE && item.status != Status.ERROR) return
        hide(id)
        dismissEvents.tryEmit(item)
        scope.launch {
            delay(UNDO_MS + 200L)
            val cur = get(id) ?: return@launch
            if (cur.hidden && (cur.status == Status.DONE || cur.status == Status.ERROR)) dismiss(id)
        }
    }

    fun undoDismiss(id: String) {
        update(id) { if (it.hidden) it.copy(hidden = false) else it }
    }

    fun markAcked(id: String) {
        update(id) { if (it.started) it else it.copy(started = true) }
    }

    fun done(id: String, uri: String?, mime: String?) {
        paused.remove(id); requeue.remove(id); storageHalt.remove(id)
        update(id) {
            it.copy(
                status = Status.DONE, progress = 1f, uri = uri, mime = mime, started = true,
                errorType = ErrorType.NONE, message = null, finishedAt = System.currentTimeMillis()
            )
        }
        val a = app
        if (a != null) scope.launch { try { DownloadPrefs.clearRecovery(a, id) } catch (_: Throwable) {} }
        DownloadScheduler.pump()
    }

    fun fail(id: String, type: ErrorType, message: String?, pump: Boolean = true) {
        val clean = message?.let { LogRedactor.sanitize(it, 600) }
        DLog.w("fail id=$id type=$type msg=${clean?.take(160)}")
        paused.remove(id); requeue.remove(id); storageHalt.remove(id)
        val now = System.currentTimeMillis()
        update(id) {
            if (it.status == Status.DONE || it.status == Status.CANCELED) it
            else it.copy(status = Status.ERROR, errorType = type, message = clean ?: it.message, finishedAt = now, phase = Phase.DOWNLOADING)
        }
        scope.launch {
            delay(ERROR_EXPIRE_MS)
            val cur = get(id) ?: return@launch
            if (cur.status == Status.ERROR && cur.finishedAt == now) {
                update(id) { it.copy(removing = true) }
                delay(FADE_MS)
                remove(id)
            }
        }
        if (pump) DownloadScheduler.pump()
    }

    fun markInterrupted(id: String) = fail(id, ErrorType.INTERRUPTED, null)

    /** User canceled: fade out, drop from the list, keep the partial file for the Undo window, then purge. */
    fun onCanceled(id: String) {
        canceled.remove(id); paused.remove(id); requeue.remove(id); storageHalt.remove(id)
        var snap: DownloadItem? = null
        update(id) { snap = it; it.copy(status = Status.CANCELED, removing = true, finishedAt = System.currentTimeMillis()) }
        val item = snap ?: run { DLog.w("onCanceled: unknown id=$id"); return }
        DLog.i("canceled id=$id")
        scope.launch {
            delay(FADE_MS)
            remove(id)
            undoPending[id] = item
            undoEvents.tryEmit(item)
            delay(UNDO_MS + 200L)
            if (undoPending.remove(id) != null) purge(id)
        }
        DownloadScheduler.pump()
    }

    /** Restarts a canceled download from its partial file. Returns false when the Undo window already closed. */
    fun undo(id: String): Boolean {
        val snap = undoPending.remove(id) ?: return false
        val a = app ?: return false
        DLog.i("undo cancel id=$id")
        canceled.remove(id)
        val item = snap.copy(
            status = Status.QUEUED, removing = false, started = false, errorType = ErrorType.NONE,
            message = null, finishedAt = 0L, hidden = false, waitingWifi = false
        )
        _items.update { cur -> listOf(item) + cur.filterNot { it.id == id } }
        persistLatest(id, force = true)
        DownloadScheduler.pump()
        return true
    }

    /** Moves a failed item back to RUNNING with the same id so the partial file is resumed. */
    fun prepareRetry(id: String): DownloadItem? {
        var res: DownloadItem? = null
        update(id) {
            val n = it.copy(
                status = Status.QUEUED, errorType = ErrorType.NONE, message = null, attempt = 0, started = false,
                finishedAt = 0L, hidden = false, removing = false, waitingWifi = false, phase = Phase.DOWNLOADING
            )
            res = n; n
        }
        val r = res ?: return null
        DownloadScheduler.pump()
        return r
    }

    private fun purge(id: String) {
        val a = app
        if (a != null && !isActive(id)) {
            try { File(a.cacheDir, "dl/$id").deleteRecursively() } catch (_: Throwable) {}
        }
        ops.trySend(Op.Del(id))
        lastPersist.remove(id)
        DLog.d("purged canceled id=$id")
    }

    private fun watchStartup(id: String) {
        scope.launch {
            delay(STARTUP_TIMEOUT_MS)
            val cur = get(id) ?: return@launch
            if (cur.status == Status.RUNNING && !cur.started) {
                DLog.e("startup timeout id=$id after ${STARTUP_TIMEOUT_MS}ms")
                fail(id, ErrorType.STARTUP_TIMEOUT, null)
            }
        }
    }

    private fun persistLatest(id: String, force: Boolean) {
        if (app == null) return
        val now = System.currentTimeMillis()
        if (!force && now - (lastPersist[id] ?: 0L) < 1_500L) return
        val cur = get(id) ?: return
        lastPersist[id] = now
        ops.trySend(Op.Put(cur.toEntity(now)))
    }

    /**
     * Restores the queue after a restart: downloads that were running or waiting go back to the queue
     * (partial files are resumed), paused ones stay paused until the user resumes them.
     */
    fun recoverInterrupted() {
        val a = app ?: return
        if (!recovered.compareAndSet(false, true)) return
        scope.launch {
            try {
                val rows = DownloadDb.get(a).dao().recoverable()
                DLog.i("recovery: ${rows.size} candidate(s)")
                val now = System.currentTimeMillis()
                for (r in rows) {
                    if (_items.value.any { it.id == r.id && it.status in LIVE_STATES }) continue
                    if (now - r.updatedAt > STALE_RECOVERY_MS) {
                        DLog.w("recovery: dropping stale id=${r.id}")
                        ops.trySend(Op.Del(r.id))
                        try { File(a.cacheDir, "dl/${r.id}").deleteRecursively() } catch (_: Throwable) {}
                        continue
                    }
                    val base = r.toItem()
                    val ranBefore = r.status == Status.RUNNING.name || r.status == Status.ERROR.name
                    val tries = if (ranBefore) DownloadPrefs.bumpRecovery(a, r.id) else 0
                    val restored = when {
                        r.status == Status.PAUSED.name -> base.copy(status = Status.PAUSED)
                        ranBefore && tries > DownloadPrefs.MAX_RECOVERIES -> {
                            DLog.w("recovery: giving up id=${r.id} tries=$tries")
                            base.copy(status = Status.ERROR, errorType = ErrorType.INTERRUPTED)
                        }
                        else -> base.copy(status = Status.QUEUED)
                    }.copy(
                        started = false, attempt = 0, hidden = false, removing = false, waitingWifi = false,
                        message = if (r.status == Status.ERROR.name) base.message else null, finishedAt = 0L
                    )
                    insertOrRequeue(restored)
                    persistLatest(restored.id, force = true)
                }
                DownloadScheduler.pump()
            } catch (t: Throwable) {
                DLog.e("recovery failed", t)
            }
        }
    }

    /** Brings back a failed row that already left the list, so its notification can still retry it. */
    suspend fun restore(id: String): DownloadItem? {
        get(id)?.let { return it }
        val a = app ?: return null
        val row = withContext(Dispatchers.IO) { DownloadDb.get(a).dao().all().firstOrNull { it.id == id } } ?: return null
        if (row.status != Status.ERROR.name) return null
        insertOrRequeue(row.toItem())
        return get(id)
    }

    private fun insertOrRequeue(item: DownloadItem) {
        _items.update { cur ->
            val ex = cur.firstOrNull { it.id == item.id }
            when {
                ex == null -> listOf(item) + cur
                ex.status == Status.ERROR && ex.errorType in revivable -> cur.map { if (it.id == item.id) item else it }
                else -> cur
            }
        }
    }

    private fun DownloadItem.toEntity(now: Long) = DownloadEntity(
        id = id, title = title, kind = kind.name, url = url, thumbnail = thumbnail, height = height ?: 0, all = all,
        imageUrl = imageUrl, directUrl = directUrl, status = status.name, progress = progress, message = message,
        errorType = errorType.name, uri = uri, mime = mime, attempt = attempt, resumable = resumable,
        createdAt = createdAt, updatedAt = now, finishedAt = finishedAt, hidden = hidden,
        sizeBytes = sizeBytes, sizeExact = sizeExact, netPolicy = netPolicy
    )

    private fun DownloadEntity.toItem() = DownloadItem(
        id = id, title = title, kind = runCatching { Kind.valueOf(kind) }.getOrDefault(Kind.VIDEO),
        progress = progress, status = runCatching { Status.valueOf(status) }.getOrDefault(Status.ERROR),
        message = message, uri = uri, mime = mime, url = url, thumbnail = thumbnail,
        height = height.takeIf { it > 0 }, all = all, imageUrl = imageUrl, directUrl = directUrl,
        errorType = runCatching { ErrorType.valueOf(errorType) }.getOrDefault(ErrorType.UNKNOWN),
        attempt = attempt, resumable = resumable, createdAt = createdAt, finishedAt = finishedAt, hidden = hidden,
        sizeBytes = sizeBytes, sizeExact = sizeExact, netPolicy = netPolicy
    )
}
