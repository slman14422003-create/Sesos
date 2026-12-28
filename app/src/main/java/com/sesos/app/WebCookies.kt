package com.sesos.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.webkit.CookieManager
import java.io.File

object WebCookies {
    fun export(ctx: Context, site: Site): String? {
        CookieManager.getInstance().flush()
        val cookies = fromStore(ctx, site) ?: fromManager(site)
        return if (cookies.isEmpty()) null else cookies.joinToString("\n") { NetscapeCookies.line(it) }
    }

    private fun fromStore(ctx: Context, site: Site): List<NetscapeCookies.Cookie>? = try {
        val file = File(ctx.applicationInfo.dataDir, "app_webview/Default/Cookies")
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery(
                "SELECT host_key,path,is_secure,is_httponly,expires_utc,name,value FROM cookies", null
            ).use { c ->
                val out = ArrayList<NetscapeCookies.Cookie>()
                var unreadable = false
                while (c.moveToNext()) {
                    if (!NetscapeCookies.matches(c.getString(0), site.domainKeys)) continue
                    val value = c.getString(6)
                    if (value.isNullOrEmpty()) unreadable = true
                    else out.add(
                        NetscapeCookies.Cookie(
                            c.getString(0), c.getString(1), c.getInt(2) != 0, c.getInt(3) != 0,
                            NetscapeCookies.unixExpiry(c.getLong(4)), c.getString(5), value
                        )
                    )
                }
                out.takeIf { !unreadable && it.isNotEmpty() }
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun fromManager(site: Site): List<NetscapeCookies.Cookie> {
        val expiry = System.currentTimeMillis() / 1000 + 30L * 24 * 3600
        return site.cookieUrls.flatMap { (url, domain) ->
            NetscapeCookies.fromHeader(CookieManager.getInstance().getCookie(url).orEmpty(), domain, expiry)
        }.distinctBy { it.domain + it.name }
    }

    fun clear() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }
}
