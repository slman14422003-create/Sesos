package com.sesos.app

import android.content.ClipboardManager
import android.content.Context
import java.net.URI
import java.security.MessageDigest

/** One-shot clipboard check on window focus; no listeners. */
object ClipboardSuggester {
    private val videoHosts = listOf(
        "youtube.com", "youtu.be", "instagram.com", "facebook.com", "fb.watch", "tiktok.com",
        "x.com", "twitter.com", "vimeo.com", "dailymotion.com", "soundcloud.com"
    )
    private const val PREFS = "sesos_prefs"

    fun isVideoHost(url: String): Boolean {
        val host = try { URI(url).host?.lowercase() } catch (_: Exception) { null } ?: return false
        return videoHosts.any { host == it || host.endsWith(".$it") }
    }

    fun pick(text: String?): String? = UrlUtils.extract(text)?.takeIf { isVideoHost(it) }

    private fun hash(s: String) =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    fun peek(ctx: Context): String? = try {
        read(ctx)
    } catch (e: Exception) {
        DLog.d("clipboard unavailable: ${e.javaClass.simpleName}")
        null
    }

    private fun read(ctx: Context): String? {
        val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return null
        val desc = cm.primaryClipDescription ?: return null
        if (!desc.hasMimeType("text/*")) return null
        if (desc.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return null
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stamp = desc.timestamp
        if (stamp != 0L && stamp == prefs.getLong("clip_stamp", 0L)) return null
        val item = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
        prefs.edit().putLong("clip_stamp", stamp).apply()
        val url = pick(item.text?.toString() ?: item.uri?.toString()) ?: return null
        return url.takeIf { hash(it) != prefs.getString("clip_url_hash", null) }
    }

    fun markSurfaced(ctx: Context, url: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("clip_url_hash", hash(url)).apply()
    }
}
