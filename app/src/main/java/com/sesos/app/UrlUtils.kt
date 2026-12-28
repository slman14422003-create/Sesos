package com.sesos.app

import java.net.URI

object UrlUtils {
    private val regex = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
    private val privateHost = Regex(
        "^(localhost|.*\\.local|.*\\.internal|127\\..*|10\\..*|0\\..*|169\\.254\\..*|192\\.168\\..*|172\\.(1[6-9]|2\\d|3[01])\\..*|\\[.*\\])$",
        RegexOption.IGNORE_CASE
    )

    fun extract(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val m = regex.find(text.take(4096)) ?: return null
        val u = m.value.trimEnd('.', ',', ')', ']', '"', '\'', '،')
        return if (isSafe(u)) u else null
    }

    /** Only public http(s) hosts: no local/private network addresses, no credentials in the URL. */
    fun isSafe(u: String): Boolean = try {
        val uri = URI(u)
        val host = uri.host?.lowercase()?.trimEnd('.')
        uri.scheme?.lowercase() in setOf("http", "https") && !host.isNullOrBlank() &&
            uri.userInfo == null && !privateHost.matches(host) && !disguisedIp(host) && u.length <= 2048
    } catch (_: Exception) { false }

    private val numericHost = Regex("^(0x[0-9a-f]+|\\d+)(\\.(0x[0-9a-f]+|\\d+))*$")

    private fun disguisedIp(host: String): Boolean {
        if (!numericHost.matches(host)) return false
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.startsWith("0x") || (it.length > 1 && it.startsWith("0")) }) return true
        val n = parts.map { it.toIntOrNull() ?: return true }
        return n.any { it > 255 } || n[0] >= 224 || (n[0] == 100 && n[1] in 64..127)
    }

    fun safeName(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").replace("..", "_").trim().take(80).ifBlank { "sesos" }

    private fun queryParam(query: String?, key: String): String? =
        query?.split('&')?.firstOrNull { it.substringBefore('=') == key }?.substringAfter('=', "")?.takeIf { it.isNotBlank() }

    /**
     * True for pages that are a whole list rather than one video: a YouTube /playlist?list= page, a SoundCloud set,
     * a Dailymotion or Vimeo collection. A watch link that merely carries list= stays a single video.
     */
    fun isPlaylistUrl(u: String): Boolean = try {
        val uri = URI(u)
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: ""
        val path = uri.path ?: ""
        when {
            host == "youtube.com" || host == "music.youtube.com" ->
                path.trimEnd('/') == "/playlist" && queryParam(uri.rawQuery, "list") != null
            host == "soundcloud.com" -> Regex("^/[^/]+/sets/[^/]+/?$").matches(path)
            host == "dailymotion.com" -> path.startsWith("/playlist/")
            host == "vimeo.com" -> path.startsWith("/showcase/") || path.startsWith("/album/")
            else -> false
        }
    } catch (_: Exception) { false }
}
