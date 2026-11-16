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
        val host = uri.host?.lowercase()
        uri.scheme?.lowercase() in setOf("http", "https") && !host.isNullOrBlank() &&
            uri.userInfo == null && !privateHost.matches(host) && u.length <= 2048
    } catch (_: Exception) { false }

    fun safeName(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").replace("..", "_").trim().take(80).ifBlank { "sesos" }
}
