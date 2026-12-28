package com.sesos.app

import android.widget.Toast
import android.net.Uri
import android.app.Application
import com.sesos.app.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class MainViewModel(app: Application) : AndroidViewModel(app) {
    var url by mutableStateOf("")
    var loading by mutableStateOf(false)
    var info by mutableStateOf<MediaInfo?>(null)
    var error by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var downloadAll by mutableStateOf(false)
    var popupStartedAt by mutableStateOf(0L)
    /** Id of the download this popup/screen is following; null until the user starts one for the current video. */
    var currentDownloadId by mutableStateOf<String?>(null)
    var playerFailed by mutableStateOf(false)
    var playerGen by mutableStateOf(0)
    private var playRetries = 0

    private fun str(id: Int, vararg args: Any): String = LocaleHelper.wrap(getApplication<Application>()).getString(id, *args)

    /** Forgets everything tied to the previous video so a stale id, popup state or timestamp can never leak into the next one. */
    fun resetForNewVideo() {
        DLog.d("vm reset: downloadId=$currentDownloadId popupStartedAt=$popupStartedAt")
        currentDownloadId = null
        popupStartedAt = 0L
        message = null
        error = null
        downloadAll = false
        playerFailed = false
        playRetries = 0
        autoStart = false
    }

    /** Set for a freshly shared link: the download starts as soon as the link has been read. */
    private var autoStart = false

    private fun autoDownload(i: MediaInfo) {
        autoStart = false
        if (UrlUtils.isPlaylistUrl(i.pageUrl)) return
        // an image answer for a video link is only its cover: never download that by itself
        val videoLink = Regex("/(reel|reels|videos|watch|shorts)([/?]|$)|fb\\.watch").containsMatchIn(i.pageUrl)
        when {
            i.hasVideo -> download(Kind.VIDEO, i.heights.filter { it <= 720 }.maxOrNull() ?: i.heights.minOrNull() ?: 720)
            i.imageUrl != null -> if (!videoLink) download(Kind.IMAGE)
            i.hasAudio -> download(Kind.AUDIO)
        }
    }

    fun onSharedUrl(shared: String, auto: Boolean = false) {
        DLog.i("vm onSharedUrl url=$shared")
        resetForNewVideo()
        url = shared
        autoStart = auto
        analyze()
    }

    var clipSuggestion by mutableStateOf<String?>(null)

    fun onWindowFocused(currentText: String) {
        val found = ClipboardSuggester.peek(getApplication()) ?: return
        if (found == url || found == UrlUtils.extract(currentText)) return
        val queued = DownloadCenter.items.value.any {
            it.url == found && !it.removing && it.status != Status.ERROR && it.status != Status.CANCELED
        }
        if (queued) return
        ClipboardSuggester.markSurfaced(getApplication(), found)
        clipSuggestion = found
    }

    fun onKeyReset() {
        if (!CookieStore.keyReset.compareAndSet(expect = true, update = false)) return
        message = str(R.string.session_key_reset)
    }

    fun notificationsDenied() { message = str(R.string.notif_denied_hint) }

    var refining by mutableStateOf(false)
    private var seq = 0

    fun analyze() {
        val u = UrlUtils.extract(url) ?: run { error = str(R.string.invalid_url); return }
        url = u
        val my = ++seq
        if (currentDownloadId != null || popupStartedAt != 0L) resetForNewVideo()
        loading = true; refining = false; error = null; info = null
        playerFailed = false; playRetries = 0
        viewModelScope.launch {
            // full yt-dlp analysis runs in parallel; the quick YouTube info (title, thumbnail, usual qualities) shows at once
            var done = false
            val full = async { try { Result.success(Engine.analyze(u)) } catch (t: Throwable) { Result.failure(t) } }
            launch {
                val quick = Engine.quickInfo(u)
                if (my == seq && !done && quick != null && info == null) {
                    info = quick; loading = false; refining = true
                }
            }
            val r = full.await()
            done = true
            if (my != seq) return@launch
            r.onSuccess {
                info = it
                if (autoStart) autoDownload(it)
            }
            r.onFailure { t ->
                if (t !is CancellationException) ErrorReport.record(ErrorReport.ANALYZE_KEY, ErrorClassifier.classify(t), t, u)
                // with the quick info on screen the download still works (it extracts again by itself)
                if (info == null) {
                    val m = Engine.friendly(t)
                    val needLogin = Regex("login|cookies|rate-limit|sign in", RegexOption.IGNORE_CASE).containsMatchIn(m)
                    error = str(R.string.analyze_failed, m.take(200)) +
                        if (needLogin) "\n\n" + str(R.string.need_login_hint) else ""
                }
            }
            loading = false; refining = false
        }
    }

    fun onPlayerError() {
        val i = info ?: return
        if (playRetries >= 2) { playerFailed = true; return }
        playRetries++
        val my = seq
        FastYoutube.skip(url)
        Engine.invalidate(url)
        Engine.invalidate(i.pageUrl)
        Engine.rotateClient()
        refining = true
        viewModelScope.launch {
            try {
                val r = Engine.analyze(url)
                if (my == seq) { info = r; playerGen++ }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (my == seq) playerFailed = true
            }
            if (my == seq) refining = false
        }
    }

    fun retryPlayer() {
        playRetries = 0
        playerFailed = false
        onPlayerError()
    }

    /** What the mobile-data dialog is asking about; [action] receives the network policy the user picked (1 = allow mobile data, 2 = wait for Wi-Fi). */
    class PendingDownload(val count: Int, val sizeBytes: Long, val sizeExact: Boolean, val action: (Int) -> Unit)

    var pendingMobile by mutableStateOf<PendingDownload?>(null)

    /**
     * Runs [action] at once, or first asks the user when the connection is costly and the download is large (known size only)
     * or a big batch. When the global Wi-Fi-only switch is on nothing is asked: the queue itself waits for Wi-Fi.
     */
    fun guardMobile(count: Int, sizeBytes: Long, sizeExact: Boolean, action: (Int) -> Unit) {
        val costly = NetworkMonitor.current().costly
        val warn = !AppSettings.wifiOnly.value && (
            DataPolicy.needsMobileWarning(costly, sizeBytes, AppSettings.LARGE_MOBILE_BYTES) ||
                DataPolicy.needsBatchWarning(costly, count)
            )
        if (warn) pendingMobile = PendingDownload(count, sizeBytes, sizeExact, action) else action(0)
    }

    fun confirmMobile(policy: Int) {
        val p = pendingMobile ?: return
        pendingMobile = null
        p.action(policy)
    }

    fun dismissMobile() { pendingMobile = null }

    fun download(kind: Kind, height: Int? = null) {
        val i = info ?: return
        val all = downloadAll
        // the size shown beside the quality is the one the queue and the storage check work with; unknown stays 0
        val opt = if (kind == Kind.VIDEO && !all) i.options.firstOrNull { it.height == height } else null
        val size = opt?.sizeBytes ?: 0L
        val exact = opt?.sizeExact == true
        if (DownloadCenter.items.value.any { it.url == i.pageUrl && it.kind == kind && it.height == height && it.status == Status.DONE }) {
            Toast.makeText(getApplication(), R.string.tool_duplicate, Toast.LENGTH_LONG).show()
        }
        guardMobile(1, size, exact) { policy ->
            // the item is registered inside start(), before the service exists, so the popup always finds it by id
            val id = DownloadService.start(getApplication(), i, kind, height, all, size, exact, policy)
            currentDownloadId = id
            popupStartedAt = System.currentTimeMillis()
            DLog.i("vm download kind=$kind height=$height id=$id size=$size exact=$exact policy=$policy")
            message = str(R.string.download_started)
        }
    }

    fun quickDownload(shared: String) {
        resetForNewVideo()
        val u = UrlUtils.extract(shared) ?: run { error = str(R.string.invalid_url); return }
        url = u
        val stub = MediaInfo(u, info?.takeIf { it.pageUrl == u }?.title ?: Uri.parse(u).host ?: u, null, null, 0, emptyList(), true, true, null)
        guardMobile(1, 0L, false) { policy ->
            val id = DownloadService.start(getApplication(), stub, Kind.VIDEO, 720, false, netPolicy = policy)
            CodecPolicy.forceCompat(id)
            currentDownloadId = id
            popupStartedAt = System.currentTimeMillis()
        }
    }

    fun retryCurrent() {
        val d = currentDownloadId?.let { DownloadCenter.get(it) } ?: return
        DownloadService.retry(getApplication(), d)
    }

    private fun describe(r: YtDlpUpdater.Result): String = when (r.outcome) {
        YtDlpUpdater.Outcome.UPDATED -> str(R.string.engine_updated_to, r.version ?: "")
        YtDlpUpdater.Outcome.UP_TO_DATE -> str(R.string.engine_up_to_date)
        YtDlpUpdater.Outcome.BUSY -> str(R.string.engine_busy)
        YtDlpUpdater.Outcome.OFFLINE -> str(R.string.engine_offline)
        YtDlpUpdater.Outcome.VERIFY_FAILED -> str(R.string.engine_verify_failed) + (r.detail?.takeIf { it.isNotBlank() }?.let { " [" + it.take(300) + "]" } ?: "")
        YtDlpUpdater.Outcome.ROLLED_BACK_AFTER_FAILURE -> str(R.string.engine_rolled_back_after_failure)
        YtDlpUpdater.Outcome.UNSUPPORTED_LAYOUT -> str(R.string.engine_unsupported) + (r.detail?.takeIf { it.isNotBlank() }?.let { " [" + it.take(700) + "]" } ?: "")
        YtDlpUpdater.Outcome.RESTORED_PREVIOUS -> str(R.string.engine_restored, r.version ?: "")
        YtDlpUpdater.Outcome.NO_PREVIOUS -> str(R.string.engine_no_previous)
        YtDlpUpdater.Outcome.ERROR -> str(R.string.update_failed, (r.detail ?: "").take(120))
    }

    fun updateEngine() {
        if (YtDlpUpdater.running.value) return
        message = str(R.string.updating_engine)
        viewModelScope.launch {
            message = try {
                describe(Engine.updateYtDlp(getApplication()))
            } catch (t: Throwable) {
                str(R.string.update_failed, (t.message ?: "").take(120))
            }
        }
    }

    fun rollbackEngine() {
        if (YtDlpUpdater.running.value) return
        viewModelScope.launch {
            message = try {
                describe(Engine.rollbackYtDlp(getApplication()))
            } catch (t: Throwable) {
                str(R.string.update_failed, (t.message ?: "").take(120))
            }
        }
    }
}
