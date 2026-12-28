package com.sesos.app

import java.net.HttpURLConnection
import java.net.URL

/** Asks a direct media URL whether it honours HTTP range requests (needed to resume a partial file). */
object RangeProbe {
    data class Result(val resumable: Boolean, val totalBytes: Long, val known: Boolean)

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /** Blocking; call from an IO dispatcher. Network failure => unknown, which callers treat as "keep the partial file". */
    fun probe(url: String): Result {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Range", "bytes=0-0")
                connectTimeout = 6_000
                readTimeout = 6_000
                instanceFollowRedirects = true
            }
            val code = conn.responseCode
            val range = conn.getHeaderField("Content-Range")
            val total = range?.substringAfter('/', "")?.toLongOrNull() ?: conn.contentLengthLong.takeIf { code == 200 } ?: -1L
            val accepts = conn.getHeaderField("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
            val ok = code == 206 || (code == 200 && accepts && total > 0)
            DLog.d("range probe code=$code accept=$accepts total=$total resumable=$ok")
            Result(ok, total, true)
        } catch (t: Throwable) {
            DLog.w("range probe failed: ${t.javaClass.simpleName}: ${t.message}")
            Result(true, -1L, false)
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }
}
