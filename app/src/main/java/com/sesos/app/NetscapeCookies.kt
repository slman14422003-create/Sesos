package com.sesos.app

object NetscapeCookies {
    data class Cookie(
        val domain: String, val path: String, val secure: Boolean, val httpOnly: Boolean,
        val expiry: Long, val name: String, val value: String
    )

    fun matches(host: String, domains: List<String>): Boolean {
        val h = host.removePrefix(".").lowercase()
        return domains.any { h == it || h.endsWith(".$it") }
    }

    fun unixExpiry(chromeMicros: Long): Long =
        if (chromeMicros <= 0) 0 else chromeMicros / 1_000_000 - 11_644_473_600L

    fun line(c: Cookie): String = listOf(
        (if (c.httpOnly) "#HttpOnly_" else "") + c.domain,
        if (c.domain.startsWith(".")) "TRUE" else "FALSE",
        c.path,
        if (c.secure) "TRUE" else "FALSE",
        c.expiry.toString(), c.name, c.value
    ).joinToString("\t")

    fun fromHeader(header: String, domain: String, expiry: Long): List<Cookie> =
        header.split(";").mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null
            else Cookie(domain, "/", true, false, expiry, it.substring(0, i).trim(), it.substring(i + 1).trim())
        }
}
