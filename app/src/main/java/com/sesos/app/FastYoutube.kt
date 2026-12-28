package com.sesos.app

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream

object FastYoutube {
    // a playback failure turns the fast path off for a short while only, not until the app restarts
    private val skipped = ConcurrentHashMap<String, Long>()
    private const val SKIP_MS = 2 * 60_000L

    private object Http : Downloader() {
        override fun execute(request: Request): Response {
            val c = URL(request.url()).openConnection() as HttpURLConnection
            c.connectTimeout = 6000
            c.readTimeout = 6000
            c.requestMethod = request.httpMethod()
            request.headers().forEach { (name, values) -> values.forEach { c.addRequestProperty(name, it) } }
            request.dataToSend()?.let { data ->
                c.doOutput = true
                c.outputStream.use { it.write(data) }
            }
            val code = c.responseCode
            val body = (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() }
            val headers = c.headerFields.entries.filter { it.key != null }.associate { it.key to it.value }
            return Response(code, c.responseMessage, headers, body.orEmpty(), c.url.toString())
        }
    }

    private val ready by lazy { NewPipe.init(Http) }

    fun skip(url: String) {
        skipped[url] = System.currentTimeMillis()
    }

    fun info(url: String, compat: Boolean): MediaInfo? {
        if (System.currentTimeMillis() - (skipped[url] ?: 0L) < SKIP_MS) return null
        return runCatching { load(url, compat) }
            .onFailure { DLog.w("fast youtube failed: ${it.javaClass.simpleName}") }
            .getOrNull()
    }

    private const val CACHE_MS = 10 * 60_000L

    private val cache = object : LinkedHashMap<String, Pair<Long, StreamInfo>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, StreamInfo>>?) = size > 20
    }

    fun canonical(url: String): String =
        videoId.find(url)?.let { "https://www.youtube.com/watch?v=${it.groupValues[1]}" } ?: url

    fun forget(url: String) {
        synchronized(cache) { cache.remove(canonical(url)) }
    }

    private fun extract(url: String): StreamInfo {
        val key = canonical(url)
        synchronized(cache) {
            cache[key]?.let { (at, info) -> if (System.currentTimeMillis() - at < CACHE_MS) return info }
        }
        ready
        val info = runCatching { StreamInfo.getInfo(ServiceList.YouTube, key) }
            .getOrElse { if (it is java.io.IOException) StreamInfo.getInfo(ServiceList.YouTube, key) else throw it }
        synchronized(cache) { cache[key] = System.currentTimeMillis() to info }
        return info
    }

    fun streams(url: String): StreamInfo? = attempt { extract(url) }

    private val videoId = Regex("(?:[?&]v=|youtu\\.be/|/shorts/|/live/|/embed/)([A-Za-z0-9_-]{11})")

    private fun <T> attempt(block: () -> T): T? = runCatching {
        ready
        block()
    }.onFailure { DLog.w("fast youtube failed: ${it.javaClass.simpleName}") }.getOrNull()

    private fun track(item: StreamInfoItem): Yt.Track? {
        val id = videoId.find(item.url)?.groupValues?.get(1) ?: return null
        return Yt.Track(id, item.name, item.uploaderName, item.duration.coerceAtLeast(0L).toInt())
    }

    private fun search(query: String, filter: String) =
        ServiceList.YouTube.getSearchExtractor(query, listOf(filter), "").let {
            it.fetchPage()
            it.initialPage.items
        }

    fun songs(query: String): List<Yt.Track>? = attempt {
        search(query, "videos").filterIsInstance<StreamInfoItem>().mapNotNull(::track).distinctBy { it.id }
    }?.takeIf { it.isNotEmpty() }

    fun playlists(query: String): List<Yt.Playlist>? = attempt {
        search(query, "playlists").filterIsInstance<PlaylistInfoItem>().mapNotNull { p ->
            val id = p.url.substringAfter("list=", "").substringBefore('&')
            if (id.length < 10) null
            else Yt.Playlist(
                id, p.name, p.uploaderName, p.streamCount.coerceAtLeast(0L).toInt(),
                p.thumbnails.maxByOrNull { it.height }?.url
            )
        }.distinctBy { it.id }
    }?.takeIf { it.isNotEmpty() }

    private fun items(url: String, max: Int): Pair<String, List<StreamInfoItem>> {
        val info = PlaylistInfo.getInfo(ServiceList.YouTube, url)
        val all = ArrayList(info.relatedItems)
        var next = info.nextPage
        while (all.size < max && next != null) {
            val page = PlaylistInfo.getMoreItems(ServiceList.YouTube, url, next)
            all.addAll(page.items)
            next = page.nextPage
        }
        return info.name to all.take(max)
    }

    fun tracks(url: String, max: Int): List<Yt.Track>? = attempt {
        items(url, max).second.mapNotNull(::track).distinctBy { it.id }
    }?.takeIf { it.isNotEmpty() }

    fun playlist(url: String, max: Int): Yt.PlaylistData? {
        if ("youtube.com" !in url || "list=" !in url) return null
        return attempt {
            val (title, list) = items(url, max)
            Yt.PlaylistData(title, list.map {
                Yt.Entry(
                    it.url, it.name, it.duration.coerceAtLeast(0L).toInt(),
                    it.thumbnails.maxByOrNull { image -> image.height }?.url, it.uploaderName
                )
            })
        }?.takeIf { it.entries.isNotEmpty() }
    }

    private fun load(url: String, compat: Boolean): MediaInfo? {
        val s = extract(url)
        val audio = s.audioStreams.filter { it.isUrl && it.codec.orEmpty().startsWith("mp4a") }
            .maxByOrNull { it.averageBitrate }
        val muxed = s.videoStreams.filter { it.isUrl }
        val videoOnly = s.videoOnlyStreams.filter { it.isUrl }
        fun usable(v: VideoStream): Boolean {
            val mime = CodecPolicy.videoMime(v.codec.orEmpty()) ?: return true
            return if (compat) mime == "video/avc" else CodecPolicy.deviceDecodes(mime)
        }

        val previews = ArrayList<PreviewCandidate>()
        muxed.filter(::usable).forEach {
            previews.add(PreviewCandidate(it.height, StreamSource(it.content), false))
        }
        if (audio != null) {
            videoOnly.filter { usable(it) && it.height <= 1080 }.forEach {
                previews.add(PreviewCandidate(it.height, StreamSource(it.content, audio.content), false))
            }
        }
        val first = PreviewSelector.choose(previews, PreviewPolicy.DEFAULT_HEIGHT) ?: return null

        val audioBytes = audio?.itagItem?.contentLength?.takeIf { it > 0 } ?: 0L
        val options = (videoOnly + muxed).filter { !compat || usable(it) }
            .groupBy { it.height }
            .map { (height, list) ->
                val v = list.firstOrNull(::usable) ?: list.first()
                val bytes = v.itagItem?.contentLength?.takeIf { it > 0 }
                VideoOption(
                    height, v.width, bytes?.plus(if (v.isVideoOnly) audioBytes else 0L),
                    bytes != null, v.codec, !usable(v)
                )
            }
            .sortedByDescending { it.height }

        return MediaInfo(
            pageUrl = url,
            title = s.name,
            thumbnail = s.thumbnails.maxByOrNull { it.height }?.url,
            uploader = s.uploaderName,
            duration = s.duration.toInt(),
            heights = options.map { it.height },
            hasVideo = true,
            hasAudio = audio != null || muxed.isNotEmpty(),
            imageUrl = null,
            stream = first.stream,
            options = options,
            previews = previews.distinctBy { it.height }.sortedBy { it.height }
        )
    }
}
