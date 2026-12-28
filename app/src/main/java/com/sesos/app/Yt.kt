package com.sesos.app

import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

object Yt {
    data class Track(val id: String, val title: String, val channel: String?, val duration: Int) {
        val url: String get() = "https://www.youtube.com/watch?v=$id"
        val thumb: String get() = "https://i.ytimg.com/vi/$id/mqdefault.jpg"
    }

    data class Playlist(val id: String, val title: String, val channel: String?, val count: Int, val thumb: String?) {
        val url: String get() = "https://www.youtube.com/playlist?list=$id"
    }

    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" }

    // searches get their own small pool so they never queue behind downloads
    @OptIn(ExperimentalCoroutinesApi::class)
    private val searchPool = Dispatchers.IO.limitedParallelism(3)

    // repeated searches/categories open instantly for 10 minutes
    private val cache = object : LinkedHashMap<String, Pair<Long, JSONArray>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, JSONArray>>?) = size > 24
    }

    private suspend fun flat(target: String, end: Int): JSONArray = withContext(searchPool) {
        val key = "$end|$target"
        synchronized(cache) { cache[key] }?.let { (t, arr) ->
            if (System.currentTimeMillis() - t < 600_000L) return@withContext arr
        }
        Engine.ready()
        val req = YoutubeDLRequest(target)
        req.addOption("--flat-playlist")
        req.addOption("--dump-single-json")
        req.addOption("--no-warnings")
        req.addOption("--socket-timeout", "10")
        req.addOption("--extractor-retries", "1")
        req.addOption("--playlist-end", end.toString())
        // counted as active so the yt-dlp updater never swaps files under a running search
        val resp = Engine.tracked { YoutubeDL.getInstance().execute(req, "yt-" + System.nanoTime()) { _, _, _ -> } }
        val out = resp.out.trim()
        val start = out.indexOf('{')
        if (start < 0) throw IllegalStateException("empty response")
        val arr = JSONObject(out.substring(start)).optJSONArray("entries") ?: JSONArray()
        if (arr.length() > 0) synchronized(cache) { cache[key] = System.currentTimeMillis() to arr }
        arr
    }

    private fun tracks(arr: JSONArray): List<Track> {
        val res = ArrayList<Track>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.str("id") ?: continue
            if (id.length != 11) continue
            val title = o.str("title") ?: continue
            if (title.startsWith("[Private") || title.startsWith("[Deleted")) continue
            res.add(Track(id, title, o.str("channel") ?: o.str("uploader"), o.optDouble("duration", 0.0).toInt()))
        }
        return res.distinctBy { it.id }
    }

    suspend fun searchSongs(query: String): List<Track> {
        val q = query.replace('\n', ' ').trim()
        return withContext(searchPool) { FastYoutube.songs(q) } ?: tracks(flat("ytsearch20:$q", 20))
    }

    suspend fun searchPlaylists(query: String): List<Playlist> {
        val plain = query.replace('\n', ' ').trim()
        withContext(searchPool) { FastYoutube.playlists(plain) }?.let { return it }
        val q = URLEncoder.encode(plain, "UTF-8")
        val arr = flat("https://www.youtube.com/results?search_query=$q&sp=EgIQAw%253D%253D", 25)
        val res = ArrayList<Playlist>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val fromUrl = o.str("url")?.substringAfter("list=", "")?.substringBefore("&")?.takeIf { it.isNotBlank() }
            val id = fromUrl ?: o.str("id") ?: continue
            if (id.length < 10) continue
            val title = o.str("title") ?: continue
            val thumbs = o.optJSONArray("thumbnails")
            var thumb: String? = null
            if (thumbs != null) {
                for (k in 0 until thumbs.length()) {
                    thumb = thumbs.optJSONObject(k)?.str("url") ?: thumb
                }
            }
            if (thumb != null && thumb.startsWith("//")) thumb = "https:$thumb"
            res.add(Playlist(id, title, o.str("channel") ?: o.str("uploader"), o.optInt("playlist_count", 0), thumb))
        }
        return res.distinctBy { it.id }
    }

    suspend fun playlistTracks(p: Playlist): List<Track> =
        withContext(searchPool) { FastYoutube.tracks(p.url, 200) } ?: tracks(flat(p.url, 200))

    /** One item of a playlist opened from a pasted link, with everything the selection list shows. */
    data class Entry(val url: String, val title: String, val duration: Int, val thumb: String?, val channel: String?)

    data class PlaylistData(val title: String, val entries: List<Entry>)

    private val ytId = Regex("^[A-Za-z0-9_-]{11}$")

    /** Entries of any playlist yt-dlp understands, listed without opening each video (fast). */
    suspend fun playlistFromUrl(url: String, max: Int = 200): PlaylistData = withContext(searchPool) {
        FastYoutube.playlist(url, max)?.let { return@withContext it }
        Engine.ready()
        val req = YoutubeDLRequest(url)
        req.addOption("--flat-playlist")
        req.addOption("--dump-single-json")
        req.addOption("--no-warnings")
        req.addOption("--socket-timeout", "10")
        req.addOption("--extractor-retries", "1")
        req.addOption("--playlist-end", max.toString())
        val resp = Engine.tracked { YoutubeDL.getInstance().execute(req, "pl-" + System.nanoTime()) { _, _, _ -> } }
        val out = resp.out.trim()
        val start = out.indexOf('{')
        if (start < 0) throw IllegalStateException("empty response")
        val root = JSONObject(out.substring(start))
        val arr = root.optJSONArray("entries") ?: JSONArray()
        val youtube = url.contains("youtube.com", ignoreCase = true)
        val list = ArrayList<Entry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.str("id")
            val link = o.str("url")?.takeIf { it.startsWith("http") } ?: o.str("webpage_url")
                ?: if (youtube && id != null && ytId.matches(id)) "https://www.youtube.com/watch?v=$id" else null
            if (link == null || !UrlUtils.isSafe(link)) continue
            val title = o.str("title") ?: continue
            if (title.startsWith("[Private") || title.startsWith("[Deleted")) continue
            var thumb = o.str("thumbnail")
            if (thumb == null) {
                val ts = o.optJSONArray("thumbnails")
                if (ts != null) for (k in 0 until ts.length()) thumb = ts.optJSONObject(k)?.str("url") ?: thumb
            }
            if (thumb == null && id != null && ytId.matches(id)) thumb = "https://i.ytimg.com/vi/$id/mqdefault.jpg"
            if (thumb != null && thumb.startsWith("//")) thumb = "https:$thumb"
            val d = o.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() }
            list.add(Entry(link, title, d, thumb, o.str("channel") ?: o.str("uploader")))
        }
        PlaylistData(root.str("title") ?: "Playlist", list.distinctBy { it.url })
    }
}
