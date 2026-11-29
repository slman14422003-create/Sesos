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
            state.value = State.Ready
        } catch (t: Throwable) {
            android.util.Log.e("Sesos", "engine init failed", t)
            val root = generateSequence(t) { it.cause }.last()
            state.value = State.Failed(
                t.javaClass.name + ": " + (t.message ?: "") +
                    (if (root !== t) " | cause: " + root.javaClass.name + ": " + (root.message ?: "") else "") +
                    " | " + (t.stackTrace.firstOrNull()?.toString() ?: "")
            )
        }
    }

    private suspend fun await() {
        val s = state.first { it !is State.Loading }
        if (s is State.Failed) throw IllegalStateException(s.msg)
        // never start a job in the middle of an engine update (files are being replaced)
        if (updating.value) withTimeoutOrNull(20_000) { updating.first { !it } }
    }

    suspend fun ready() = await()

    /** Update the bundled yt-dlp (sites change often, so this matters). Nightly = fastest fixes. */
    suspend fun updateYtDlp(ctx: Context): String = withContext(Dispatchers.IO) {
        val s = state.first { it !is State.Loading }
        if (s is State.Failed) throw IllegalStateException(s.msg)
        updateLock.withLock {
            updating.value = true
            try {
                val status = YoutubeDL.getInstance().updateYoutubeDL(ctx, YoutubeDL.UpdateChannel.STABLE)
                ctx.getSharedPreferences("sesos_prefs", Context.MODE_PRIVATE)
                    .edit().putLong("ytdlp_updated_at", System.currentTimeMillis()).apply()
                status?.name ?: "UNKNOWN"
            } finally {
                updating.value = false
            }
        }
    }

    /** Silent background refresh, at most once every 12 hours. Never throws. */
    suspend fun autoUpdate(ctx: Context) {
        try {
            val last = ctx.getSharedPreferences("sesos_prefs", Context.MODE_PRIVATE).getLong("ytdlp_updated_at", 0L)
            if (System.currentTimeMillis() - last < 12L * 3600_000L) return
            // never compete with the user's first analyze/download right after launch
            delay(90_000)
            var waited = 0
            while ((busy.get() > 0 || DownloadCenter.items.value.any { it.status == Status.RUNNING }) && waited < 20) { delay(30_000); waited++ }
            if (busy.get() > 0 || DownloadCenter.items.value.any { it.status == Status.RUNNING }) return
            updateYtDlp(ctx)
        } catch (t: Throwable) {
            android.util.Log.w("Sesos", "auto update skipped: " + t.message)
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

    /** Adds the saved session of this site (if any) + consistent user agent + throttling. */
    private suspend fun applyAuth(req: YoutubeDLRequest, url: String) {
        val site = Site.forUrl(url) ?: return
        if (!CookieStore.hasSession(site)) return
        req.addOption("--cookies", CookieStore.file(site).absolutePath)
        CookieStore.userAgent()?.let { req.addOption("--user-agent", it) }
        req.addOption("--sleep-requests", "1")
        Throttle.awaitSlot()
    }

    private fun applyAuthBlocking(req: YoutubeDLRequest, url: String) {
        val site = Site.forUrl(url) ?: return
        if (!CookieStore.hasSession(site)) return
        req.addOption("--cookies", CookieStore.file(site).absolutePath)
        CookieStore.userAgent()?.let { req.addOption("--user-agent", it) }
        req.addOption("--sleep-requests", "1")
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
    private fun freshInfoFile(url: String): File? = try {
        infoFileFor(url).takeIf { it.isFile && System.currentTimeMillis() - it.lastModified() < 15 * 60_000L }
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
            YoutubeDL.getInstance().execute(req, id) { _, _, _ -> }.out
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
    suspend fun quickInfo(url: String): MediaInfo? = withContext(Dispatchers.IO) {
        if (!isYoutube(url)) return@withContext null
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

    suspend fun analyze(url: String): MediaInfo = withContext(Dispatchers.IO) {
        synchronized(infoCache) { infoCache[url] }?.let { (t, mi) ->
            if (System.currentTimeMillis() - t < 600_000L) return@withContext mi
        }
        await()
        busy.incrementAndGet()
        try {
            val clients: List<String?> = if (isYoutube(url)) orderedClients() else listOf(null)
            var lastError: Throwable? = null
            for ((i, client) in clients.withIndex()) {
                try {
                    val req = YoutubeDLRequest(url)
                    req.addOption("--dump-json")
                    req.addOption("--no-playlist")
                    req.addOption("--no-warnings")
                    req.addOption("--socket-timeout", "10")
                    req.addOption("--retries", "2")
                    req.addOption("--extractor-retries", "1")
                    if (client != null) req.addOption("--extractor-args", "youtube:player_client=$client;skip=translated_subs")
                    applyAuth(req, url)
                    val raw = runYtdl(req, "an", if (i == 0) 45_000L else 30_000L)
                    val result = parseInfo(url, raw)
                    markClientOk(client)
                    synchronized(infoCache) { infoCache[url] = System.currentTimeMillis() to result }
                    return@withContext result
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    // another YouTube client may still work; other sites have just one attempt
                }
            }
            // yt-dlp found no video (photo posts, direct image links...) -> try the page's image.
            // The real yt-dlp error is kept, so a failure in the fallback never hides it.
            val img = if (isYoutube(url)) null else try { fallbackImage(url) } catch (_: Throwable) { null }
            img ?: throw (lastError ?: IllegalStateException("analysis failed"))
        } finally {
            busy.decrementAndGet()
        }
    }

    private fun parseInfo(url: String, raw: String): MediaInfo {
        val brace = raw.indexOf('{')
        if (brace < 0) throw IllegalStateException("empty response")
        val json = raw.substring(brace).trim()
        val jo = JSONObject(json)
        saveInfoJson(url, json)
        val fa = jo.optJSONArray("formats")
        var hasV = false; var hasA = false
        val hs = HashSet<Int>()
        if (fa != null) for (i in 0 until fa.length()) {
            val f = fa.optJSONObject(i) ?: continue
            val vc = f.optString("vcodec", "none"); val ac = f.optString("acodec", "none")
            if (vc.isNotEmpty() && vc != "none" && vc != "null") { hasV = true; val h = f.optInt("height", 0); if (h > 0) hs.add(h) }
            if (ac.isNotEmpty() && ac != "none" && ac != "null") hasA = true
        }
        val thumb = jo.optString("thumbnail", "").takeIf { it.isNotBlank() && it != "null" }
        return MediaInfo(
            pageUrl = url,
            title = jo.optString("title", "").takeIf { it.isNotBlank() && it != "null" } ?: "Sesos",
            thumbnail = thumb,
            uploader = jo.optString("uploader", "").takeIf { it.isNotBlank() && it != "null" },
            duration = jo.optDouble("duration", 0.0).toInt(),
            heights = hs.sortedDescending().take(6),
            hasVideo = hasV,
            hasAudio = hasA || hasV,
            imageUrl = if (!hasV && !hasA) thumb else null
        )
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

        val clients: List<String?> = if (isYoutube(info.pageUrl)) orderedClients() else listOf(null)
        var lastError: Throwable? = null
        var updatedOnce = false
        var attempt = 0
        var infoFile: File? = if (!all && info.pageUrl.isNotBlank()) freshInfoFile(info.pageUrl) else null
        while (attempt < clients.size) {
            if (DownloadCenter.canceled.contains(id)) throw IllegalStateException("canceled")
            Site.forUrl(info.pageUrl)?.let { if (CookieStore.hasSession(it)) Throttle.awaitSlot() }
            val req = buildRequest(info, kind, height, all, tmpDir, clients[attempt], infoFile)
            try {
                YoutubeDL.getInstance().execute(req, id) { p, eta, _ ->
                    lastEta = eta
                    if (p >= 0f) progress((p / 100f).coerceIn(0f, 1f))
                }
                lastError = null
                break
            } catch (e: Exception) {
                if (DownloadCenter.canceled.contains(id)) throw e
                // A playlist with some unavailable items still yields the rest.
                if (all && outputs(tmpDir).isNotEmpty()) { lastError = null; break }
                lastError = e
                // stale/unusable saved info: redo with a normal full extraction, same client
                if (infoFile != null) { infoFile = null; outputs(tmpDir).forEach { it.delete() }; continue }
                // first sign of a site change: pull the newest yt-dlp once, then retry the same client
                if (!updatedOnce && needsEngineUpdate(e.message ?: "")) {
                    updatedOnce = true
                    val ctx = appCtx
                    if (ctx != null && DownloadCenter.items.value.count { it.status == Status.RUNNING } <= 1) {
                        try { updateYtDlp(ctx); lastSent = -1f; continue } catch (_: Throwable) {}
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
        info: MediaInfo, kind: Kind, height: Int?, all: Boolean, tmpDir: File, ytClient: String?, infoFile: File? = null
    ): YoutubeDLRequest {
        val req = if (infoFile != null) YoutubeDLRequest(emptyList<String>()) else YoutubeDLRequest(info.pageUrl)
        if (infoFile != null) req.addOption("--load-info-json", infoFile.absolutePath)
        if (!all) req.addOption("--no-playlist")
        req.addOption("--no-mtime")
        req.addOption("--no-warnings")
        req.addOption("--retries", "5")
        req.addOption("--fragment-retries", "5")
        req.addOption("--extractor-retries", "3")
        req.addOption("--socket-timeout", "20")
        req.addOption("--concurrent-fragments", "8")
        req.addOption("--buffer-size", "256K")
        if (ytClient != null) {
            req.addOption("--extractor-args", "youtube:player_client=$ytClient;skip=translated_subs")
            // YouTube throttles long single streams: small chunks + re-extract when speed collapses
            req.addOption("--http-chunk-size", "10M")
            req.addOption("--throttled-rate", "100K")
        }
        applyAuthBlocking(req, info.pageUrl)
        val name = if (all) "%(playlist_index)s - %(title).70s [%(id)s].%(ext)s" else "%(title).70s [%(id)s].%(ext)s"
        req.addOption("-o", File(tmpDir, name).absolutePath)
        if (kind == Kind.VIDEO) {
            val h = height?.let { "[height<=$it]" } ?: ""
            val progressiveFirst = Site.forUrl(info.pageUrl) == Site.INSTAGRAM
            val sel = if (progressiveFirst) "b$h/bv*$h+ba/b" else "bv*$h[ext=mp4]+ba[ext=m4a]/bv*$h+ba/b$h/b"
            req.addOption("-f", sel)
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

    val streamAttempts: Int get() = ytClients.size

    private val streamCache = object : LinkedHashMap<String, Pair<Long, String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, String>>?) = size > 30
    }

    /**
     * Direct playable URL (progressive mp4 <=480p with audio, or HLS) for the in-app preview.
     * The resolved link is cached, and the full info is saved so a download right after the preview skips extraction.
     */
    suspend fun streamUrl(url: String, attempt: Int): String = withContext(Dispatchers.IO) {
        if (attempt == 0) synchronized(streamCache) { streamCache[url] }?.let { (t, u) ->
            if (System.currentTimeMillis() - t < 20 * 60_000L) return@withContext u
        }
        await()
        val client = if (isYoutube(url)) orderedClients()[attempt.coerceIn(0, ytClients.lastIndex)] else null
        val req = YoutubeDLRequest(url)
        req.addOption("--dump-single-json")
        req.addOption("--no-playlist")
        req.addOption("--no-warnings")
        req.addOption("--socket-timeout", "10")
        req.addOption("--extractor-retries", "1")
        req.addOption("-f", "b[ext=mp4][height<=480]/b[height<=480]/b[ext=mp4]/b")
        if (client != null) req.addOption("--extractor-args", "youtube:player_client=$client;skip=translated_subs")
        busy.incrementAndGet()
        val raw = try { runYtdl(req, "st", 40_000L) } finally { busy.decrementAndGet() }
        val brace = raw.indexOf('{')
        if (brace < 0) throw IllegalStateException("empty response")
        val json = raw.substring(brace).trim()
        val stream = JSONObject(json).optString("url", "").takeIf { it.isNotBlank() && it != "null" }
            ?: throw IllegalStateException("no stream url")
        saveInfoJson(url, json)
        markClientOk(client)
        synchronized(streamCache) { streamCache[url] = System.currentTimeMillis() to stream }
        stream
    }

    private fun outputs(dir: File): List<File> = dir.listFiles().orEmpty().filter {
        it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".temp")
    }.sortedBy { it.name }

    private fun downloadImage(info: MediaInfo, tmpDir: File, onProgress: (Float) -> Unit): File {
        val src = info.imageUrl ?: throw IllegalStateException("no image url")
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
