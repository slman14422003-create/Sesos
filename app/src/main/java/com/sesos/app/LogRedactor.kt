package com.sesos.app

import java.io.PrintWriter
import java.io.StringWriter

/**
 * Removes credentials and private paths from any text that can leave the app (Logcat, saved error messages, reports).
 * Pure Kotlin so it can be unit tested on the JVM.
 */
object LogRedactor {
    private const val MASK = "[redacted]"

    private val sensitiveKeys = listOf(
        "sessionid", "sessionid_ss", "csrftoken", "ds_user_id", "c_user", "access_token", "refresh_token", "id_token",
        "token", "auth", "authorization", "password", "passwd", "secret", "api_key", "apikey", "signature", "sig",
        "sapisid", "apisid", "hsid", "ssid", "sid", "lsid", "login_info", "oauth_token", "__secure-1psid",
        "__secure-3psid", "__secure-1psidts", "__secure-3psidts", "__secure-1papisid", "__secure-3papisid"
    )

    private val netscapeLine = Regex(
        "^(#HttpOnly_)?([^\\s]+)\\t(?:TRUE|FALSE)\\t[^\\t\\r\\n]*\\t(?:TRUE|FALSE)\\t\\d+\\t([^\\t\\r\\n]+)\\t[^\\r\\n]*$",
        RegexOption.MULTILINE
    )
    private val headerLine = Regex(
        "\\b(cookie|set-cookie|authorization|proxy-authorization|x-csrftoken|x-ig-[a-z-]+|x-fb-[a-z-]+)\\s*[:=]\\s*[^\\r\\n]*",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val urlUserInfo = Regex("(://)[^/\\s@]+:[^/\\s@]+@")
    private val urlQuery = Regex("(https?://[^\\s?#\"'<>]+)\\?[^\\s#\"'<>)]*")
    private val keyValue = Regex(
        "(?<![A-Za-z0-9_])(" + sensitiveKeys.joinToString("|") { Regex.escape(it) } + ")([\"']?\\s*[=:]\\s*[\"']?)([^\\s;&,\"'}\\]]+)",
        RegexOption.IGNORE_CASE
    )
    private val jsonValue = Regex("(\"value\"\\s*:\\s*\")[^\"]*(\")")
    private val bearer = Regex("\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]{8,}", RegexOption.IGNORE_CASE)
    private val jwt = Regex("\\beyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]*")
    private val appPath = Regex("/data/(?:user/\\d+|data)/[A-Za-z0-9_.]+/")
    private val storagePath = Regex("/storage/emulated/\\d+/|/sdcard/|/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}/")
    private val longToken = Regex("(?<![A-Za-z0-9+/_-])[A-Za-z0-9+/_-]{40,}={0,2}")
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")

    fun sanitize(text: String?, maxLen: Int = Int.MAX_VALUE): String {
        if (text.isNullOrEmpty()) return ""
        var s = text
        s = netscapeLine.replace(s, "\$1\$2 \$3=$MASK")
        s = headerLine.replace(s) { it.groupValues[1] + ": " + MASK }
        s = urlUserInfo.replace(s, "\$1$MASK@")
        s = urlQuery.replace(s, "\$1?$MASK")
        s = keyValue.replace(s) { it.groupValues[1] + it.groupValues[2] + MASK }
        s = jsonValue.replace(s, "\$1$MASK\$2")
        s = bearer.replace(s) { it.groupValues[1] + " " + MASK }
        s = jwt.replace(s, MASK)
        s = appPath.replace(s, "<app>/")
        s = storagePath.replace(s, "<storage>/")
        s = longToken.replace(s, MASK)
        s = email.replace(s, "[email]")
        return if (s.length > maxLen) s.take(maxLen) + "…" else s
    }

    /** Stack trace text without any Android dependency. */
    fun stackTrace(t: Throwable?): String {
        if (t == null) return ""
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }
}
