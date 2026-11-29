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
        req.addOption("--cookies", CookieStore.file(site).absolutePath)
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

    private fun cookieHeader(site: Site): String? {
        val f = CookieStore.file(site)
        if (!f.exists()) return null
        val parts = f.readLines().filter { !it.startsWith("#") || it.startsWith("#HttpOnly_") }.mapNotNull { l ->
            val c = l.removePrefix("#HttpOnly_").split('\t')
            if (c.size >= 7) c[5] + "=" + c[6] else null
        }
        return parts.joinToString("; ").ifBlank { null }
    }

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    /** Last resort for Facebook: read the direct video address straight out of the page the signed-in user sees. */
    private fun fbScrape(url: String): MediaInfo? {
        return try {
            val page = fbNormalize(url)
            val conn = (URL(page).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", DESKTOP_UA)
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                cookieHeader(Site.FACEBOOK)?.let { setRequestProperty("Cookie", it) }
                connectTimeout = 10_000; readTimeout = 12_000
                instanceFollowRedirects = true
            }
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

    /** Video height that matches the screen (and what the connection can carry), so the player never wastes data on pixels it cannot show. */
    fun targetHeight(): Int {
        val ctx = appCtx ?: return 480
        val dm = ctx.resources.displayMetrics
        val playerH = minOf(dm.widthPixels, dm.heightPixels) * 9 / 16
        val byScreen = intArrayOf(240, 360, 480, 720, 1080).firstOrNull { it >= playerH } ?: 1080
        val kbps = try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            cm.getNetworkCapabilities(cm.activeNetwork)?.linkDownstreamBandwidthKbps ?: 0
        } catch (_: Throwable) { 0 }
        val cap = when {
            kbps <= 0 -> 720
            kbps < 2_500 -> 240
            kbps < 5_000 -> 360
            kbps < 10_000 -> 480
            else -> 720
        }
        return minOf(byScreen, cap).coerceAtLeast(240)
    }

    /** Playback failed with this link: forget it and start the next analysis with another YouTube client. */
    fun invalidate(url: String) {
        synchronized(infoCache) { infoCache.remove(url) }
        clearInfo(url)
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

    suspend fun analyze(url: String): MediaInfo = withContext(Dispatchers.IO) {
        synchronized(infoCache) { infoCache[url] }?.let { (t, mi) ->
            if (System.currentTimeMillis() - t < 600_000L) return@withContext mi
        }
        // a saved analysis of this link (made minutes ago) answers instantly
        freshInfoFile(url)?.let { f ->
            try {
                val mi = parseInfo(url, f.readText(), false)
                synchronized(infoCache) { infoCache[url] = System.currentTimeMillis() to mi }
                return@withContext mi
            } catch (_: Throwable) {}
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
            imageUrl = if (!hasV && !hasA) thumb else null,
            stream = if (hasV) pickStream(jo, targetHeight()) else null
        )
    }

    private class Fmt(
        val url: String, val h: Int, val v: Boolean, val a: Boolean, val proto: String,
        val ext: String, val vc: String, val manifest: String?, val tbr: Double
    )

    /** Chooses what the in-page player streams: muxed mp4 at the screen height, else HLS (adaptive), else video+audio merged. */
    private fun pickStream(jo: JSONObject, target: Int): StreamSource? {
        val fa = jo.optJSONArray("formats")
        if (fa == null) {
            val u = jo.optString("url", "").takeIf { it.isNotBlank() && it != "null" } ?: return null
            return StreamSource(u)
        }
        val all = ArrayList<Fmt>()
        for (i in 0 until fa.length()) {
            val f = fa.optJSONObject(i) ?: continue
            val url = f.optString("url", "")
            if (url.isBlank() || url == "null") continue
            val vc = f.optString("vcodec", "none"); val ac = f.optString("acodec", "none")
            val v = vc.isNotEmpty() && vc != "none" && vc != "null"
            val a = ac.isNotEmpty() && ac != "none" && ac != "null"
            if (!v && !a) continue
            all.add(
                Fmt(
                    url, f.optInt("height", 0), v, a, f.optString("protocol", ""), f.optString("ext", ""), vc,
                    f.optString("manifest_url", "").takeIf { it.isNotBlank() && it != "null" },
                    f.optDouble("tbr", 0.0).let { if (it.isNaN()) 0.0 else it }
                )
            )
        }
        fun plain(f: Fmt) = f.proto == "https" || f.proto == "http"
        val prog = all.filter { it.v && it.a && plain(it) }
        val cmp = compareBy<Fmt>({ it.h }, { if (it.ext == "mp4") 1 else 0 }, { it.tbr })
        val under = prog.filter { it.h in 1..target }.maxWithOrNull(cmp)
        val any = under ?: prog.filter { it.h > target }.minByOrNull { it.h } ?: prog.firstOrNull()
        if (under != null && under.h >= target) return StreamSource(under.url)

        val hls = all.firstOrNull { it.proto.startsWith("m3u8") && it.v && it.a }?.let { it.manifest ?: it.url }
        if (hls != null) return StreamSource(hls, null, true)

        val vo = all.filter { it.v && !it.a && plain(it) && it.h in 1..target }
            .maxWithOrNull(compareBy<Fmt>({ it.h }, { if (it.vc.startsWith("avc1")) 1 else 0 }, { it.tbr }))
        val audios = all.filter { it.a && !it.v && plain(it) }
        val ao = audios.filter { it.tbr <= 200.0 }.ifEmpty { audios }
            .maxWithOrNull(compareBy<Fmt>({ if (it.ext == "m4a") 1 else 0 }, { it.tbr }))
        if (vo != null && ao != null && vo.h > (any?.h ?: 0)) return StreamSource(vo.url, ao.url)
        return any?.let { StreamSource(it.url) }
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
        val req = when {
            infoFile != null -> YoutubeDLRequest(emptyList<String>())
            info.directUrl != null -> YoutubeDLRequest(info.directUrl)
            else -> YoutubeDLRequest(info.pageUrl)
        }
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
        if (info.directUrl == null) applyAuthWith(req, info.pageUrl, authFor(info.pageUrl), true)
        val name = if (all) "%(playlist_index)s - %(title).70s [%(id)s].%(ext)s" else "%(title).70s [%(id)s].%(ext)s"
        req.addOption("-o", File(tmpDir, name).absolutePath)
        if (kind == Kind.VIDEO) {
            val h = height?.let { "[height<=$it]" } ?: ""
            val progressiveFirst = Site.forUrl(info.pageUrl) == Site.INSTAGRAM
            val sel = if (info.directUrl != null) "b/best" else if (progressiveFirst) "b$h/bv*$h+ba/b" else "bv*$h[ext=mp4]+ba[ext=m4a]/bv*$h+ba/b$h/b"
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
