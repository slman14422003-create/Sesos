package com.sesos.app

import android.app.Application
import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter

object Engine {
    sealed interface State {
        data object Loading : State
        data object Ready : State
        data class Failed(val msg: String) : State
    }

    val state = MutableStateFlow<State>(State.Loading)
    private val updating = MutableStateFlow(false)
    private val updateLock = Mutex()
    private var appCtx: Application? = null
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /** YouTube clients, best first. android_vr/android_sdkless are rejected with 403 since Aug 2026. */
    private val ytClients = listOf(
        "default,-android_vr,-android_sdkless",
        "tv,web_safari,mweb",
        "ios,web_safari"
    )

    // the YouTube client that worked last goes first next time, so a failing default is not retried on every request
    @Volatile private var preferredClient = -1

    private fun orderedClients(): List<String> {
        if (preferredClient < 0) {
            preferredClient = appCtx?.getSharedPreferences("sesos_prefs", Context.MODE_PRIVATE)?.getInt("yt_client_ok", 0) ?: 0
        }
        val i = preferredClient.coerceIn(0, ytClients.lastIndex)
        return listOf(ytClients[i]) + ytClients.filterIndexed { k, _ -> k != i }
    }

    private fun markClientOk(client: String?) {
        val i = ytClients.indexOf(client)
        if (i < 0 || i == preferredClient) return
        preferredClient = i
        appCtx?.getSharedPreferences("sesos_prefs", Context.MODE_PRIVATE)?.edit()?.putInt("yt_client_ok", i)?.apply()
    }

    fun init(app: Application) {
        appCtx = app
        try {
            YoutubeDL.getInstance().init(app)
            FFmpeg.getInstance().init(app)
            YtDlpUpdater.refreshVersions(app)
            state.value = State.Ready
        } catch (t: Throwable) {
            DLog.e("engine init failed", t)
            val root = generateSequence(t) { it.cause }.last()
            val detail =
                t.javaClass.name + ": " + (t.message ?: "") +
                    (if (root !== t) " | cause: " + root.javaClass.name + ": " + (root.message ?: "") else "") +
                    " | " + (t.stackTrace.firstOrNull()?.toString() ?: "")
            state.value = State.Failed(LogRedactor.sanitize(detail, 600))
        }
    }

    private suspend fun await() {
        val s = state.first { it !is State.Loading }
        if (s is State.Failed) throw IllegalStateException(s.msg)
        // never start a job in the middle of an engine update (files are being replaced)
        if (updating.value) withTimeoutOrNull(20_000) { updating.first { !it } }
    }

    suspend fun ready() = await()

    // yt-dlp processes running right now (analysis, flat listing, downloads); the updater never swaps files while one runs
    private val ytActive = AtomicInteger(0)

    fun ytBusy(): Boolean = ytActive.get() > 0

    internal suspend fun <T> tracked(block: suspend () -> T): T {
        ytActive.incrementAndGet()
        try { return block() } finally { ytActive.decrementAndGet() }
    }

    private suspend fun versionViaProcess(): String {
        val req = YoutubeDLRequest(emptyList<String>())
        req.addOption("--version")
        return runYtdl(req, "ver", 30_000L).trim()
    }

    /** Runs [block] with exclusive use of the yt-dlp files: refuses (BUSY) when any extraction or download process is active. */
    private suspend fun exclusive(block: suspend () -> YtDlpUpdater.Result): YtDlpUpdater.Result = withContext(Dispatchers.IO) {
        val s = state.first { it !is State.Loading }
        if (s is State.Failed) throw IllegalStateException(s.msg)
        val r = updateLock.withLock {
            updating.value = true
            YtDlpUpdater.running.value = true
            try {
                if (ytActive.get() > 0 || busy.get() > 0) YtDlpUpdater.Result(YtDlpUpdater.Outcome.BUSY) else block()
            } finally {
                updating.value = false
                YtDlpUpdater.running.value = false
            }
        }
        YtDlpUpdater.setLast(r)
        r
    }

    /** Safe yt-dlp update: checksum + package verification, previous version kept, rolled back when the new one does not start. */
    suspend fun updateYtDlp(ctx: Context): YtDlpUpdater.Result = exclusive {
        YtDlpUpdater.update(ctx) { versionViaProcess() }
    }.also {
        if (it.outcome == YtDlpUpdater.Outcome.UPDATED || it.outcome == YtDlpUpdater.Outcome.UP_TO_DATE) {
            ctx.getSharedPreferences("sesos_prefs", Context.MODE_PRIVATE)
                .edit().putLong("ytdlp_updated_at", System.currentTimeMillis()).apply()
        }
    }

    suspend fun rollbackYtDlp(ctx: Context): YtDlpUpdater.Result = exclusive {
        YtDlpUpdater.rollback(ctx) { versionViaProcess() }
    }

    /** Silent background refresh, at most once every 12 hours. Never throws. */
    suspend fun autoUpdate(ctx: Context) {
        try {
            if (!AppSettings.autoUpdateYtDlp.value) return
            val last = ctx.getSharedPreferences("sesos_prefs", Context.MODE_PRIVATE).getLong("ytdlp_updated_at", 0L)
            if (System.currentTimeMillis() - last < 12L * 3600_000L) return
            // never compete with the user's first analyze/download right after launch
            delay(90_000)
            var waited = 0
            while ((busy.get() > 0 || ytActive.get() > 0) && waited < 20) { delay(30_000); waited++ }
            if (busy.get() > 0 || ytActive.get() > 0) return
            if (AppSettings.dataSaver.value && NetworkMonitor.current().costly) return
            updateYtDlp(ctx)
        } catch (t: Throwable) {
            DLog.w("auto update skipped: " + t.message)
        }
    }

    /** Boils a yt-dlp traceback down to the one line that matters. */
    fun friendly(t: Throwable): String {
        val raw = t.message ?: t.javaClass.simpleName
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val noise = listOf("File \"", "^", "~", "return ", "Traceback", "[debug]", "raise ", "self.", "yield ")
        val pick = lines.lastOrNull { it.startsWith("ERROR:") }
            ?: lines.lastOrNull { l -> noise.none { l.startsWith(it) } }
            ?: raw
        return pick.removePrefix("ERROR:").trim()
            .replace(Regex("^\\[[A-Za-z:_]+\\]\\s*[\\w-]+:\\s*"), "")
            .let { if (it.length > 220) it.take(220) + "…" else it }
    }

    private fun isYoutube(url: String) = Regex("(youtube\\.com|youtu\\.be|music\\.youtube)", RegexOption.IGNORE_CASE).containsMatchIn(url)

    private fun needsEngineUpdate(msg: String) =
        Regex("403|forbidden|sign in|confirm you.re not a bot|unable to extract|nsig|player", RegexOption.IGNORE_CASE).containsMatchIn(msg)

    private data class Auth(val cookies: Boolean, val ua: Boolean)
    private data class Attempt(val url: String, val client: String?, val auth: Auth)

    private val defaultAuth = Auth(true, true)
    // Facebook: the phone user agent of the login session makes the page layout differ from what yt-dlp parses
    private val fbModes = listOf(Auth(true, false), Auth(true, true), Auth(false, false))
    @Volatile private var fbMode = -1

    private fun fbModeOrder(): List<Auth> {
        if (fbMode < 0) fbMode = appCtx?.getSharedPreferences("sesos_prefs", Context.MODE_PRIVATE)?.getInt("fb_mode_ok", 0) ?: 0
        val i = fbMode.coerceIn(0, fbModes.lastIndex)
        return listOf(fbModes[i]) + fbModes.filterIndexed { k, _ -> k != i }
    }

    private fun markFbOk(a: Auth) {
        val i = fbModes.indexOf(a)
        if (i < 0 || i == fbMode) return
        fbMode = i
        appCtx?.getSharedPreferences("sesos_prefs", Context.MODE_PRIVATE)?.edit()?.putInt("fb_mode_ok", i)?.apply()
    }

    private fun authFor(url: String): Auth =
        if (Site.forUrl(url) == Site.FACEBOOK) fbModeOrder().first() else defaultAuth

    private fun applyAuthWith(req: YoutubeDLRequest, url: String, auth: Auth, sleep: Boolean) {
        val site = Site.forUrl(url) ?: return
        if (!auth.cookies || !CookieStore.hasSession(site)) return
        val cookies = CookieStore.cookiePath(site) ?: return
        req.addOption("--cookies", cookies)
        if (auth.ua) CookieStore.userAgent()?.let { req.addOption("--user-agent", it) }
        if (sleep) req.addOption("--sleep-requests", "1")
    }

    private fun isFacebook(url: String) = Site.forUrl(url) == Site.FACEBOOK

    private fun fbNormalize(url: String): String {
        if (!isFacebook(url)) return url
        val host = try { android.net.Uri.parse(url).host?.lowercase() } catch (_: Exception) { null } ?: return url
        if (host == "fb.watch" || host.endsWith(".fb.watch")) return url
        var u = url.replace(Regex("^https?://[^/]+", RegexOption.IGNORE_CASE), "https://www.facebook.com")
        val q = u.substringAfter('?', "").substringBefore('#')
        if (q.isNotEmpty()) {
            val keep = setOf("v", "story_fbid", "id", "fbid", "set", "video_id")
            val kept = q.split('&').filter { it.substringBefore('=') in keep }
            u = u.substringBefore('?') + if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
        }
        return u.substringBefore('#')
    }

    private fun fbCandidates(url: String): List<String> {
        val n = fbNormalize(url)
        val out = LinkedHashSet<String>()
        out.add(n)
        val id = Regex("(?:/reel/|/videos/(?:[^/]+/)?|[?&]v=)(\\d{6,})").find(n)?.groupValues?.get(1)
        if (id != null) {
            out.add("https://www.facebook.com/watch/?v=$id")
            out.add("https://www.facebook.com/reel/$id")
        }
        return out.toList()
    }

    private fun attemptsFor(url: String): List<Attempt> {
        if (isYoutube(url)) return orderedClients().map { Attempt(url, it, defaultAuth) }
        if (isFacebook(url)) {
            val cands = fbCandidates(url)
            val modes = if (CookieStore.hasSession(Site.FACEBOOK)) fbModeOrder() else listOf(Auth(false, false))
            val out = ArrayList<Attempt>()
            for (m in modes) out.add(Attempt(cands[0], null, m))
            for (c in cands.drop(1)) out.add(Attempt(c, null, modes[0]))
            return out
        }
        return listOf(Attempt(url, null, defaultAuth))
    }

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    private fun openFacebook(start: String): HttpURLConnection? {
        var next = URL(start)
        repeat(5) {
            if (next.protocol != "https" || Site.forUrl(next.toString()) != Site.FACEBOOK) return null
            val c = (next.openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", DESKTOP_UA)
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                CookieStore.cookieHeader(Site.FACEBOOK)?.let { setRequestProperty("Cookie", it) }
                connectTimeout = 10_000; readTimeout = 12_000
                instanceFollowRedirects = false
            }
            if (c.responseCode !in 300..399) return c
            val location = c.getHeaderField("Location") ?: return null
            c.disconnect()
            next = URL(next, location)
        }
        return null
    }

    /** Last resort for Facebook: read the direct video address straight out of the page the signed-in user sees. */
    private fun fbScrape(url: String): MediaInfo? {
        return try {
            val page = fbNormalize(url)
            val conn = openFacebook(page) ?: return null
            val html = conn.inputStream.use { readCapped(it, 3_000_000) }
            fun grab(key: String): String? {
                val m = Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(html) ?: return null
                return try { JSONObject("{\"u\":\"" + m.groupValues[1] + "\"}").getString("u") } catch (_: Throwable) { null }
            }
            val direct = grab("browser_native_hd_url") ?: grab("playable_url_quality_hd")
                ?: grab("browser_native_sd_url") ?: grab("playable_url")
                ?: metaContent(html, "og:video:secure_url") ?: metaContent(html, "og:video")
                ?: return null
            if (!direct.startsWith("http")) return null
            val title = metaContent(html, "og:title")?.let { unescapeHtml(it) } ?: "Facebook"
            MediaInfo(
                pageUrl = page, title = title, thumbnail = metaContent(html, "og:image"), uploader = null,
                duration = 0, heights = emptyList(), hasVideo = true, hasAudio = true, imageUrl = null,
                stream = StreamSource(direct), directUrl = direct
            )
        } catch (_: Throwable) { null }
    }

    private fun unescapeHtml(s: String): String =
        try { android.text.Html.fromHtml(s, android.text.Html.FROM_HTML_MODE_LEGACY).toString() } catch (_: Throwable) { s }

    /** Highest preview height the screen, the connection type and Data Saver allow, before any speed measurement. */
    fun policyCap(): Int {
        val ctx = appCtx ?: return 480
        val dm = ctx.resources.displayMetrics
        val byScreen = PreviewPolicy.screenCap(minOf(dm.widthPixels, dm.heightPixels) * 9 / 16)
        val small = ctx.resources.configuration.smallestScreenWidthDp < PreviewPolicy.SMALL_SCREEN_DP
        val mobile = NetworkMonitor.current().type == NetworkMonitor.Type.MOBILE
        return PreviewPolicy.policyCap(byScreen, small, AppSettings.dataSaver.value, mobile)
    }

    /** [policyCap] further limited by what the connection can carry: measured speed first, the link speed Android reports as fallback. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun targetHeight(): Int {
        val ctx = appCtx ?: return 480
        val policy = policyCap()
        val measured = try {
            PreviewPolicy.bandwidthCap(DefaultBandwidthMeter.getSingletonInstance(ctx).bitrateEstimate)
        } catch (_: Throwable) { null }
        val link = NetworkMonitor.current().downKbps.takeIf { it > 0 }?.let { PreviewPolicy.bandwidthCap(it * 1000L) }
        val limit = listOfNotNull(measured, link).minOrNull() ?: policy
        return minOf(policy, limit).coerceAtLeast(PreviewPolicy.LADDER.first())
    }

    /** Playback failed with this link: forget it and start the next analysis with another YouTube client. */
    fun invalidate(url: String) {
        synchronized(infoCache) { infoCache.remove(url) }
        extractions.invalidate(url)
        clearInfo(url)
        FastYoutube.forget(url)
    }

    fun rotateClient() {
        val next = (preferredClient.coerceAtLeast(0) + 1) % ytClients.size
        preferredClient = next
    }

    private fun infoFileFor(url: String): File {
        val d = File(appCtx!!.cacheDir, "info").apply { mkdirs() }
        val h = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        return File(d, "$h.json")
    }

    private fun saveInfoJson(url: String, json: String) {
        try { infoFileFor(url).writeText(json) } catch (_: Throwable) {}
    }

    /** The analysed info of this link (valid ~15 min) lets the download skip a second full extraction. */
    private fun freshInfoFile(url: String, maxAgeMs: Long = 15 * 60_000L): File? = try {
        infoFileFor(url).takeIf { it.isFile && System.currentTimeMillis() - it.lastModified() < maxAgeMs }
    } catch (_: Throwable) { null }

    fun clearInfo(url: String) { try { infoFileFor(url).delete() } catch (_: Throwable) {} }

    private val infoCache = object : LinkedHashMap<String, Pair<Long, MediaInfo>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, MediaInfo>>?) = size > 20
    }

    // number of analyses/previews in flight: the silent engine update waits for them
    private val busy = AtomicInteger(0)

    /** Android < 13 has no InputStream.readNBytes(int) (Java 11 API) -> NoSuchMethodError; read manually. */
    private fun readCapped(input: InputStream, max: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - total))
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toString("UTF-8")
    }

    /** Runs one yt-dlp command and kills it when it takes longer than [timeoutMs] (so nothing hangs for minutes). */
    private suspend fun runYtdl(req: YoutubeDLRequest, tag: String, timeoutMs: Long): String = coroutineScope {
        val id = tag + "-" + System.nanoTime()
        val timedOut = AtomicBoolean(false)
        val dog = launch {
            delay(timeoutMs)
            timedOut.set(true)
            try { YoutubeDL.getInstance().destroyProcessById(id) } catch (_: Throwable) {}
        }
        try {
            tracked { YoutubeDL.getInstance().execute(req, id) { _, _, _ -> }.out }
        } catch (e: Exception) {
            if (timedOut.get()) throw IllegalStateException("timeout: the site took too long to answer", e)
            throw e
        } finally {
            dog.cancel()
        }
    }

    private val ytId = Regex("(?:youtu\\.be/|[?&]v=|/shorts/|/embed/|/live/)([A-Za-z0-9_-]{11})")

    /**
     * Instant (<1s) title + thumbnail + usual qualities for a YouTube link, via the public oEmbed endpoint,
     * so the options appear at once while the full yt-dlp analysis refines them in the background.
     */
    private fun quickPage(url: String): MediaInfo? {
        return try {
            val page = fbNormalize(url)
            val conn = (URL(page).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", DESKTOP_UA)
                connectTimeout = 5_000; readTimeout = 5_000
                instanceFollowRedirects = true
            }
            val html = conn.inputStream.use { readCapped(it, 400_000) }
            val video = metaContent(html, "og:video") != null || metaContent(html, "og:video:url") != null ||
                metaContent(html, "og:type")?.contains("video", ignoreCase = true) == true
            if (!video) return null
            val title = metaContent(html, "og:title")?.let { unescapeHtml(it) }?.takeIf { it.isNotBlank() } ?: return null
            MediaInfo(
                pageUrl = page, title = title, thumbnail = metaContent(html, "og:image"), uploader = null,
                duration = 0, heights = emptyList(), hasVideo = true, hasAudio = true, imageUrl = null
            )
        } catch (_: Throwable) { null }
    }

    suspend fun quickInfo(url: String): MediaInfo? = withContext(Dispatchers.IO) {
        if (!isYoutube(url)) return@withContext quickPage(url)
        val id = ytId.find(url)?.groupValues?.get(1) ?: return@withContext null
        try {
            val api = "https://www.youtube.com/oembed?format=json&url=" +
                URLEncoder.encode("https://www.youtube.com/watch?v=$id", "UTF-8")
            val conn = (URL(api).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", UA)
                connectTimeout = 6000; readTimeout = 6000
            }
            val jo = JSONObject(conn.inputStream.use { readCapped(it, 200_000) })
            val title = jo.optString("title", "").takeIf { it.isNotBlank() && it != "null" } ?: return@withContext null
            MediaInfo(
                pageUrl = url,
                title = title,
                thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
                uploader = jo.optString("author_name", "").takeIf { it.isNotBlank() && it != "null" },
                duration = 0,
                heights = listOf(1080, 720, 480, 360),
                hasVideo = true,
                hasAudio = true,
                imageUrl = null
            )
        } catch (_: Throwable) { null }
    }

    /** Same URL within 5 minutes reuses the result; concurrent calls for one URL share a single extraction. */
    private val extractions = ExtractionCache<MediaInfo>(ttlMs = 5 * 60_000L)

    suspend fun analyze(url: String): MediaInfo = extractions.get(url) { analyzeUncached(url) }

    private suspend fun analyzeUncached(url: String): MediaInfo = withContext(Dispatchers.IO) {
        // a saved analysis of this link (made minutes ago) answers instantly
        freshInfoFile(url, 5 * 60_000L)?.let { f ->
            try {
                val mi = parseInfo(url, f.readText(), false)
                synchronized(infoCache) { infoCache[url] = System.currentTimeMillis() to mi }
                return@withContext mi
            } catch (_: Throwable) {}
        }
        if (isYoutube(url)) {
            FastYoutube.info(url, AppSettings.compatMode.value)?.let { fast ->
                synchronized(infoCache) { infoCache[url] = System.currentTimeMillis() to fast }
                return@withContext fast
            }
        }
        await()
        busy.incrementAndGet()
        try {
            val t0 = System.currentTimeMillis()
            var lastError: Throwable? = null
            for ((i, a) in attemptsFor(url).withIndex()) {
                val left = 50_000L - (System.currentTimeMillis() - t0)
                if (left < 4_000L) break
                try {
                    val req = YoutubeDLRequest(a.url)
                    req.addOption("--dump-json")
                    req.addOption("--no-playlist")
                    req.addOption("--no-warnings")
                    req.addOption("--socket-timeout", "8")
                    req.addOption("--retries", "1")
                    req.addOption("--extractor-retries", "1")
                    if (a.client != null) req.addOption("--extractor-args", "youtube:player_client=${a.client};skip=dash,translated_subs")
                    applyAuthWith(req, a.url, a.auth, false)
                    val raw = runYtdl(req, "an", minOf(if (i == 0) 30_000L else 22_000L, left))
                    val result = parseInfo(a.url, raw)
                    if (a.client != null) markClientOk(a.client)
                    if (isFacebook(a.url)) markFbOk(a.auth)
                    synchronized(infoCache) {
                        val now = System.currentTimeMillis()
                        infoCache[url] = now to result
                        infoCache[a.url] = now to result
                    }
                    return@withContext result
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }
            val fallback = when {
                isYoutube(url) -> null
                isFacebook(url) -> fbScrape(url) ?: try { fallbackImage(url) } catch (_: Throwable) { null }
                else -> try { fallbackImage(url) } catch (_: Throwable) { null }
            }
            fallback ?: throw (lastError ?: IllegalStateException("analysis failed"))
        } finally {
            busy.decrementAndGet()
        }
    }

    private fun parseInfo(url: String, raw: String, save: Boolean = true): MediaInfo {
        val brace = raw.indexOf('{')
        if (brace < 0) throw IllegalStateException("empty response")
        val json = raw.substring(brace).trim()
        val jo = JSONObject(json)
        if (save) saveInfoJson(url, json)
        val fa = jo.optJSONArray("formats")
        var hasV = false; var hasA = false
        val hs = HashSet<Int>()
        val hsAll = HashSet<Int>()
        val compat = AppSettings.compatMode.value
        if (fa != null) for (i in 0 until fa.length()) {
            val f = fa.optJSONObject(i) ?: continue
            val vc = f.optString("vcodec", "none"); val ac = f.optString("acodec", "none")
            if (vc.isNotEmpty() && vc != "none" && vc != "null") {
                hasV = true
                val h = f.optInt("height", 0)
                if (h > 0) { hsAll.add(h); if (CodecPolicy.acceptsVideo(vc, compat)) hs.add(h) }
            }
            if (ac.isNotEmpty() && ac != "none" && ac != "null") hasA = true
        }
        val thumb = jo.optString("thumbnail", "").takeIf { it.isNotBlank() && it != "null" }
        val duration = jo.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it }
        // high compatibility hides every quality without an H.264 variant (unless that would leave nothing);
        // otherwise all qualities are listed and the ones this device cannot decode carry a "may need conversion" flag
        val shown = if (compat) (if (hs.isNotEmpty()) hs else hsAll) else hsAll
        val heights = shown.sortedDescending().take(6)
        val compatHidden = compat && hs.isNotEmpty() && hsAll.any { it !in hs }
        val previews = if (hasV) previewCandidates(jo) else emptyList()
        return MediaInfo(
            pageUrl = url,
            title = jo.optString("title", "").takeIf { it.isNotBlank() && it != "null" } ?: "Sesos",
            thumbnail = thumb,
            uploader = jo.optString("uploader", "").takeIf { it.isNotBlank() && it != "null" },
            duration = duration.toInt(),
            heights = heights,
            hasVideo = hasV,
            hasAudio = hasA || hasV,
            imageUrl = if (!hasV && !hasA) thumb else null,
            stream = if (hasV) PreviewSelector.choose(previews, PreviewPolicy.DEFAULT_HEIGHT)?.stream else null,
            options = if (hasV) buildOptions(jo, heights, duration) else emptyList(),
            previews = previews,
            compatHidden = compatHidden
        )
    }

    private class SzFmt(
        val h: Int, val w: Int, val v: Boolean, val a: Boolean, val ext: String, val tbr: Double,
        val bytes: Long?, val exact: Boolean, val playable: Boolean = true, val vcodec: String = ""
    )

    /** Size from what the site reports: a byte count (exact), an approximate count, or bitrate x duration (both estimates). */
    private fun reportedSize(f: JSONObject, durationSec: Double): Pair<Long, Boolean>? {
        val exact = f.optLong("filesize", 0L)
        if (exact > 0L) return exact to true
        val approx = f.optLong("filesize_approx", 0L)
        if (approx > 0L) return approx to false
        val tbr = f.optDouble("tbr", 0.0)
        if (!tbr.isNaN() && tbr > 0.0 && durationSec > 0.0) return (tbr * 1000.0 / 8.0 * durationSec).toLong() to false
        return null
    }

    private fun buildOptions(jo: JSONObject, heights: List<Int>, durationSec: Double): List<VideoOption> {
        val fa = jo.optJSONArray("formats") ?: return heights.map { VideoOption(it, 0, null, false) }
        val vids = ArrayList<SzFmt>()
        val auds = ArrayList<SzFmt>()
        for (i in 0 until fa.length()) {
            val f = fa.optJSONObject(i) ?: continue
            val vc = f.optString("vcodec", "none"); val ac = f.optString("acodec", "none")
            val v = vc.isNotEmpty() && vc != "none" && vc != "null"
            val a = ac.isNotEmpty() && ac != "none" && ac != "null"
            if (!v && !a) continue
            val sz = reportedSize(f, durationSec)
            val tbr = f.optDouble("tbr", 0.0).let { if (it.isNaN()) 0.0 else it }
            val item = SzFmt(
                f.optInt("height", 0), f.optInt("width", 0), v, a, f.optString("ext", ""), tbr, sz?.first, sz?.second ?: false,
                playable = !v || CodecPolicy.acceptsVideo(vc, AppSettings.compatMode.value),
                vcodec = vc
            )
            if (v) vids.add(item) else auds.add(item)
        }
        val audio = auds.maxWithOrNull(compareBy<SzFmt>({ if (it.ext == "m4a") 1 else 0 }, { it.tbr }))
        val audioBytes = audio?.bytes
        return heights.map { h ->
            // per row: prefer a variant this device plays; only when a height has none is a convertible one used
            val atH = vids.filter { it.h == h }
            val best = (atH.filter { it.playable }.ifEmpty { atH })
                .maxWithOrNull(compareBy<SzFmt>({ if (it.ext == "mp4") 1 else 0 }, { it.tbr }))
            val vb = best?.bytes
            var size: Long? = null
            var exact = false
            if (best != null && vb != null) {
                if (best.a) {
                    size = vb; exact = best.exact
                } else if (audioBytes != null && audio != null) {
                    size = vb + audioBytes; exact = best.exact && audio.exact
                }
            }
            val mime = best?.vcodec?.let { CodecPolicy.videoMime(it) }
            val undecodable = mime != null && !CodecPolicy.deviceDecodes(mime)
            VideoOption(h, best?.w ?: 0, size, exact, best?.vcodec?.takeIf { it.isNotBlank() && it != "none" }, undecodable)
        }
    }

    private fun previewCandidates(jo: JSONObject): List<PreviewCandidate> {
        val fa = jo.optJSONArray("formats")
        if (fa == null) {
            val u = jo.optString("url", "").takeIf { it.isNotBlank() && it != "null" } ?: return emptyList()
            return listOf(PreviewCandidate(jo.optInt("height", 0), StreamSource(u), adaptive = false))
        }
        val all = ArrayList<PFmt>()
        for (i in 0 until fa.length()) {
            val f = fa.optJSONObject(i) ?: continue
            val url = f.optString("url", "")
            if (url.isBlank() || url == "null") continue
            val vc = f.optString("vcodec", "none"); val ac = f.optString("acodec", "none")
            val v = vc.isNotEmpty() && vc != "none" && vc != "null"
            val a = ac.isNotEmpty() && ac != "none" && ac != "null"
            if (!v && !a) continue
            all.add(
                PFmt(
                    url, f.optInt("height", 0), v, a, f.optString("protocol", ""), f.optString("ext", ""), vc,
                    f.optString("manifest_url", "").takeIf { it.isNotBlank() && it != "null" },
                    f.optDouble("tbr", 0.0).let { if (it.isNaN()) 0.0 else it }
                )
            )
        }
        // the preview player must not get a codec this device cannot decode
        val compat = AppSettings.compatMode.value
        val playable = all.filter { !it.hasVideo || CodecPolicy.acceptsVideo(it.vcodec, compat) }
        return PreviewSelector.candidates(if (playable.any { it.hasVideo }) playable else all)
    }

    private fun fallbackImage(url: String): MediaInfo? {
        val imageExt = Regex("\\.(jpe?g|png|webp|gif)(\\?.*)?$", RegexOption.IGNORE_CASE)
        if (imageExt.containsMatchIn(url)) {
            return MediaInfo(url, url.substringAfterLast('/').substringBefore('?'), url, null, 0,
                emptyList(), false, false, url)
        }
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", UA)
                connectTimeout = 15000; readTimeout = 15000
            }
            val html = conn.inputStream.use { readCapped(it, 1_000_000) }
            val img = metaContent(html, "og:image") ?: return null
            val title = metaContent(html, "og:title") ?: "Sesos"
            MediaInfo(url, title, img, null, 0, emptyList(), false, false, img)
        } catch (e: Exception) {
            null
        }
    }

    private fun metaContent(html: String, prop: String): String? {
        val a = Regex("<meta[^>]+property=[\"']$prop[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        val b = Regex("<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+property=[\"']$prop[\"']", RegexOption.IGNORE_CASE)
        val v = a.find(html)?.groupValues?.get(1) ?: b.find(html)?.groupValues?.get(1)
        return v?.replace("&amp;", "&")
    }

    /** Downloads into tmpDir and returns the finished files. Retries with other YouTube clients. */
    suspend fun download(
        id: String, info: MediaInfo, kind: Kind, height: Int?, all: Boolean, tmpDir: File,
        onEta: (Long) -> Unit = {},
        onProgress: (Float) -> Unit
    ): List<File> = withContext(Dispatchers.IO) {
        await()
        tmpDir.mkdirs()
        if (kind == Kind.IMAGE) {
            return@withContext listOf(downloadImage(info, tmpDir, onProgress))
        }

        // forward progress only when it moves by >=1% so the UI isn't flooded with updates
        var lastSent = -1f
        var lastEta = -1L
        val progress: (Float) -> Unit = { p ->
            if (p >= 1f || p - lastSent >= 0.01f) { lastSent = p; onEta(lastEta); onProgress(p) }
        }

        val tools = Automation.prefs(appCtx!!)
        val extras = tools.getBoolean("metadata", false) ||
            (kind == Kind.VIDEO && (tools.getBoolean("subtitles", false) || tools.getBoolean("sponsor", false)))
        if (!all && !extras && isYoutube(info.pageUrl)) {
            FastDownload.run(id, info, kind, height, tmpDir, { lastEta = it }, progress)?.let { return@withContext it }
        }

        val clients: List<String?> = if (isYoutube(info.pageUrl)) orderedClients() else listOf(null)
        var lastError: Throwable? = null
        var updatedOnce = false
        var attempt = 0
        var infoFile: File? = if (!all && info.pageUrl.isNotBlank()) freshInfoFile(info.pageUrl) else null
        while (attempt < clients.size) {
            if (DownloadCenter.stopRequested(id)) throw IllegalStateException("stopped")
            Site.forUrl(info.pageUrl)?.let { if (CookieStore.hasSession(it)) Throttle.awaitSlot() }
            val req = buildRequest(info, kind, height, all, tmpDir, clients[attempt], infoFile, CodecPolicy.useCompat(id))
            DLog.d("yt-dlp execute id=$id client=${clients[attempt]} savedInfo=${infoFile != null} resumeParts=${tmpDir.listFiles()?.count { it.name.contains(".part") } ?: 0}")
            try {
                tracked {
                    YoutubeDL.getInstance().execute(req, id) { p, eta, _ ->
                        lastEta = eta
                        if (p >= 0f) progress((p / 100f).coerceIn(0f, 1f))
                    }
                }
                lastError = null
                break
            } catch (e: Exception) {
                if (DownloadCenter.stopRequested(id)) throw e
                // A playlist with some unavailable items still yields the rest.
                if (all && outputs(tmpDir).isNotEmpty()) { lastError = null; break }
                lastError = e
                // stale/unusable saved info: redo with a normal full extraction, same client
                if (infoFile != null) { infoFile = null; DLog.w("download: saved info unusable, extracting again id=$id"); continue }
                // first sign of a site change: pull the newest yt-dlp once, then retry the same client
                if (!updatedOnce && needsEngineUpdate(e.message ?: "")) {
                    updatedOnce = true
                    val ctx = appCtx
                    if (ctx != null) {
                        val r = try { updateYtDlp(ctx) } catch (_: Throwable) { null }
                        if (r?.outcome == YtDlpUpdater.Outcome.UPDATED) { lastSent = -1f; continue }
                    }
                }
                attempt++
            }
        }
        clearInfo(info.pageUrl)
        lastError?.let { throw it }
        if (isYoutube(info.pageUrl)) markClientOk(clients.getOrNull(attempt))
        val files = outputs(tmpDir)
        if (files.isEmpty()) throw IllegalStateException("no output file")
        files
    }

    private fun buildRequest(
        info: MediaInfo, kind: Kind, height: Int?, all: Boolean, tmpDir: File, ytClient: String?, infoFile: File? = null,
        compat: Boolean = false
    ): YoutubeDLRequest {
        val req = when {
            infoFile != null -> YoutubeDLRequest(emptyList<String>())
            info.directUrl != null -> YoutubeDLRequest(info.directUrl)
            else -> YoutubeDLRequest(info.pageUrl)
        }
        if (infoFile != null) req.addOption("--load-info-json", infoFile.absolutePath)
        if (!all) req.addOption("--no-playlist")
        req.addOption("--no-mtime")
        req.addOption("--no-warnings")
        // resume a partial <name>.part left by an interrupted attempt (yt-dlp sends a Range header and restarts if the server refuses)
        req.addOption("--continue")
        req.addOption("--retries", "5")
        req.addOption("--fragment-retries", "5")
        req.addOption("--extractor-retries", "3")
        req.addOption("--socket-timeout", "20")
        val tools = Automation.prefs(appCtx!!)
        req.addOption("--concurrent-fragments", tools.getInt("fragments", 4).toString())
        if (kind == Kind.VIDEO) {
            if (tools.getBoolean("subtitles", false)) {
                req.addOption("--embed-subs")
                req.addOption("--sub-langs", "ar,en")
            }
            if (tools.getBoolean("sponsor", false)) req.addOption("--sponsorblock-remove", "sponsor")
        }
        if (tools.getBoolean("metadata", false)) req.addOption("--embed-metadata")
        req.addOption("--buffer-size", "256K")
        if (ytClient != null) {
            req.addOption("--extractor-args", "youtube:player_client=$ytClient;skip=translated_subs")
            // YouTube throttles long single streams: small chunks + re-extract when speed collapses
            req.addOption("--http-chunk-size", "10M")
            req.addOption("--throttled-rate", "100K")
        }
        if (info.directUrl == null) applyAuthWith(req, info.pageUrl, authFor(info.pageUrl), true)
        val name = if (all) "%(playlist_index)s - %(title).70s [%(id)s].%(ext)s" else "%(title).70s [%(id)s].%(ext)s"
        req.addOption("-o", File(tmpDir, name).absolutePath)
        if (kind == Kind.VIDEO) {
            val progressiveFirst = Site.forUrl(info.pageUrl) == Site.INSTAGRAM
            // a row the UI flagged "may need conversion" has only codecs this device cannot decode: let it pick them, the Transcoder fixes the file
            val flagged = info.options.firstOrNull { it.height == height }?.needsConversion == true
            val avoidAv1 = !CodecPolicy.deviceDecodes("video/av01") && !flagged
            val sel = CodecPolicy.videoSelector(height, info.directUrl != null, progressiveFirst, compat, avoidAv1)
            req.addOption("-f", sel)
            // prefer H.264 / AAC among equal matches: plays everywhere, including old 32-bit phones
            if (compat && info.directUrl == null) req.addOption("-S", "vcodec:h264,res,acodec:m4a")
            req.addOption("--merge-output-format", "mp4")
        } else {
            req.addOption("-f", "bestaudio/best")
            req.addOption("-x")
            req.addOption("--audio-format", "mp3")
            req.addOption("--audio-quality", "0")
            req.addOption("--embed-metadata")
        }
        return req
    }

    private fun outputs(dir: File): List<File> = dir.listFiles().orEmpty().filter {
        it.isFile && !it.name.contains(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".temp") && it.length() > 0L
    }.sortedBy { it.name }

    private fun downloadImage(info: MediaInfo, tmpDir: File, onProgress: (Float) -> Unit): File {
        val src = info.imageUrl?.takeIf { UrlUtils.isSafe(it) } ?: throw IllegalStateException("no image url")
        val conn = (URL(src).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", UA)
            connectTimeout = 15000; readTimeout = 30000
        }
        val ext = when {
            conn.contentType?.contains("png") == true -> "png"
            conn.contentType?.contains("webp") == true -> "webp"
            conn.contentType?.contains("gif") == true -> "gif"
            else -> "jpg"
        }
        val out = File(tmpDir, UrlUtils.safeName(info.title) + "." + ext)
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(32 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    done += n
                    if (total > 0) onProgress(done.toFloat() / total)
                }
            }
        }
        return out
    }
}
