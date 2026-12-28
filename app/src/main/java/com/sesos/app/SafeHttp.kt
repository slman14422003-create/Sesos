package com.sesos.app

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** HTTPS only, and every redirect hop is checked so a link can never lead into the local network. */
object SafeHttp {
    fun open(url: String, userAgent: String, connectMs: Int = 8_000, readMs: Int = 15_000): HttpURLConnection {
        var next = URL(url)
        repeat(6) {
            if (next.protocol != "https" || !UrlUtils.isSafe(next.toString())) throw IOException("unsafe address")
            val c = next.openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", userAgent)
            c.connectTimeout = connectMs
            c.readTimeout = readMs
            c.instanceFollowRedirects = false
            val code = c.responseCode
            if (code in 200..299) return c
            val location = if (code in 300..399) c.getHeaderField("Location") else null
            c.disconnect()
            next = URL(next, location ?: throw IOException("HTTP $code"))
        }
        throw IOException("too many redirects")
    }
}
