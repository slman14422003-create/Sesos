package com.sesos.app

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

enum class Site(
    val id: String,
    val label: String,
    val loginUrl: String,
    val hosts: List<String>,
    val cookieUrls: Map<String, String>,   // url to read from WebView -> cookie domain to write
    val sessionCookies: List<String>,      // any of these present = logged in
    val domainKeys: List<String>           // domains allowed in an imported cookies.txt
) {
    INSTAGRAM(
        "instagram", "Instagram", "https://www.instagram.com/accounts/login/",
        listOf("instagram.com"),
        mapOf("https://www.instagram.com" to ".instagram.com"),
        listOf("sessionid"), listOf("instagram.com")
    ),
    FACEBOOK(
        "facebook", "Facebook", "https://m.facebook.com/login",
        listOf("facebook.com", "fb.watch", "fb.com"),
        mapOf("https://www.facebook.com" to ".facebook.com", "https://m.facebook.com" to ".facebook.com"),
        listOf("c_user", "xs"), listOf("facebook.com", "fb.com")
    ),
    YOUTUBE(
        "youtube", "YouTube",
        "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F",
        listOf("youtube.com", "youtu.be"),
        mapOf(
            "https://www.youtube.com" to ".youtube.com",
            "https://accounts.google.com" to ".google.com",
            "https://www.google.com" to ".google.com"
        ),
        listOf("SAPISID", "__Secure-3PSID"), listOf("youtube.com", "google.com")
    );

    companion object {
        fun forUrl(url: String): Site? {
            val host = try { Uri.parse(url).host?.lowercase() } catch (_: Exception) { null } ?: return null
            return entries.firstOrNull { s -> s.hosts.any { host == it || host.endsWith(".$it") } }
        }
    }
}

object CookieStore {
    private const val HEADER = "# Netscape HTTP Cookie File\n"
    private const val SHRED_GRACE_MS = 5_000L

    private lateinit var dir: File
    private lateinit var tmpDir: File
    private lateinit var appCtx: Context
    val sessions = MutableStateFlow<Set<String>>(emptySet())
    /** True after unreadable sessions were removed; the UI shows a message once and resets it. */
    val keyReset = MutableStateFlow(false)

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var flags: Set<Site>? = null
    private val baseline = HashMap<Site, String>()
    private val webDigest = HashMap<Site, String>()
    private var lastIssued = 0L
    private var shredJob: Job? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        dir = File(appCtx.filesDir, "cookies")
        tmpDir = File(appCtx.cacheDir, "ck")
        scope.launch { load() }
    }

    private fun enc(site: Site) = File(dir, "${site.id}.enc")
    private fun legacy(site: Site) = File(dir, "${site.id}.txt")
    private fun temp(site: Site) = File(tmpDir, "${site.id}.txt")
    private fun aad(site: Site) = site.id.toByteArray()

    private fun load(): Set<Site> = flags ?: synchronized(lock) {
        flags ?: run {
            dir.mkdirs()
            tmpDir.listFiles()?.forEach { shred(it) }
            Site.entries.forEach { migrate(it) }
            val found = Site.entries.filter { s -> read(s)?.let { hasSessionText(s, it) } == true }.toSet()
            publish(found)
            found
        }
    }

    private fun publish(set: Set<Site>) {
        flags = set
        sessions.value = set.map { it.id }.toSet()
    }

    private fun setFlag(site: Site, on: Boolean) {
        val cur = flags ?: emptySet()
        publish(if (on) cur + site else cur - site)
    }

    private fun migrate(site: Site) {
        val old = legacy(site)
        if (!old.exists()) return
        try {
            if (!enc(site).exists()) {
                val text = old.readText()
                if (hasSessionText(site, text)) {
                    writeBlob(site, text)
                    check(read(site) == text) { "verification failed" }
                }
            }
        } catch (t: Throwable) {
            DLog.w("cookie migration failed site=${site.id}: ${t.javaClass.simpleName}")
            enc(site).delete()
        } finally {
            shred(old)
        }
    }

    private fun writeBlob(site: Site, text: String) {
        val blob = SecureBox.encrypt(text.toByteArray(), aad(site))
        dir.mkdirs()
        val tmp = File(dir, "${site.id}.enc.tmp")
        FileOutputStream(tmp).use { it.write(blob); it.fd.sync() }
        Files.move(tmp.toPath(), enc(site).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Decrypted cookies.txt text, kept in memory only. */
    private fun read(site: Site): String? = synchronized(lock) {
        val f = enc(site)
        if (!f.exists()) return@synchronized null
        try {
            String(SecureBox.decrypt(f.readBytes(), aad(site)), Charsets.UTF_8)
        } catch (e: SecureBox.KeyLostException) {
            onKeyLost(site, e)
            null
        } catch (e: java.io.IOException) {
            DLog.w("cookie read failed site=${site.id}")
            null
        }
    }

    private fun onKeyLost(site: Site, e: SecureBox.KeyLostException) {
        DLog.w("stored session unreadable site=${site.id} keyBroken=${e.keyBroken}")
        if (e.keyBroken) {
            SecureBox.deleteKey()
            dir.listFiles()?.filter { it.name.endsWith(".enc") }?.forEach { it.delete() }
            baseline.clear()
            webDigest.clear()
            publish(emptySet())
        } else {
            enc(site).delete()
            baseline.remove(site)
            webDigest.remove(site)
            setFlag(site, false)
        }
        keyReset.value = true
    }

    private fun hasSessionText(site: Site, text: String) = site.sessionCookies.any { text.contains("\t$it\t") }

    /** Never stores a text without a session cookie. */
    private fun store(site: Site, text: String): Boolean {
        if (!hasSessionText(site, text)) return false
        load()
        return synchronized(lock) {
            try {
                writeBlob(site, text)
                // a newer login wins over whatever a running yt-dlp writes back
                baseline.remove(site)
                temp(site).delete()
                webDigest.remove(site)
                setFlag(site, true)
                true
            } catch (t: Exception) {
                DLog.e("cookie save failed site=${site.id}", t)
                false
            }
        }
    }

    fun hasSession(site: Site): Boolean = site in load()

    /** Plain temporary copy for yt-dlp --cookies; shredded once no yt-dlp process is running. */
    fun cookiePath(site: Site): String? {
        load()
        return synchronized(lock) {
            val f = temp(site)
            if (!f.exists() || site !in baseline) {
                val text = read(site) ?: return null
                tmpDir.mkdirs()
                f.writeText(text)
                baseline[site] = digest(text)
            }
            lastIssued = System.currentTimeMillis()
            scheduleShred()
            f.absolutePath
        }
    }

    private fun scheduleShred() {
        if (shredJob?.isActive == true) return
        shredJob = scope.launch {
            while (true) {
                delay(SHRED_GRACE_MS)
                val finished = synchronized(lock) {
                    if (Engine.ytBusy() || System.currentTimeMillis() - lastIssued < SHRED_GRACE_MS) false
                    else { releaseTemps(); shredJob = null; true }
                }
                if (finished) break
            }
        }
    }

    private fun releaseTemps() {
        for (site in Site.entries) {
            val f = temp(site)
            if (!f.exists()) continue
            try {
                val base = baseline[site]
                if (base != null) {
                    val text = f.readText()
                    if (digest(text) != base && hasSessionText(site, text)) writeBlob(site, text)
                }
            } catch (t: Exception) {
                DLog.w("cookie write-back failed site=${site.id}: ${t.javaClass.simpleName}")
            }
            shred(f)
        }
        baseline.clear()
    }

    private fun shred(f: File) {
        try {
            if (f.isFile) RandomAccessFile(f, "rw").use { r ->
                r.write(ByteArray(r.length().toInt()))
                r.fd.sync()
            }
        } catch (_: Exception) {
        }
        f.delete()
    }

    private fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Value for an HTTP Cookie header, built in memory. */
    fun cookieHeader(site: Site): String? {
        load()
        val text = read(site) ?: return null
        return text.lines().filter { !it.startsWith("#") || it.startsWith("#HttpOnly_") }.mapNotNull { l ->
            val c = l.removePrefix("#HttpOnly_").split('\t')
            if (c.size >= 7) c[5] + "=" + c[6] else null
        }.joinToString("; ").ifBlank { null }
    }

    /** Skips re-encrypting a browser session whose names and values did not change. */
    private fun storeIfChanged(site: Site, text: String): Boolean {
        val key = digest(text.lines().joinToString("\n") { l ->
            val c = l.split('\t')
            if (c.size >= 7) c[0] + c[5] + "=" + c[6] else l
        })
        synchronized(lock) { if (webDigest[site] == key && enc(site).exists()) return true }
        if (!store(site, text)) return false
        synchronized(lock) { webDigest[site] = key }
        return true
    }

    /** Reads the WebView session, stores it encrypted, then optionally clears the WebView. */
    fun saveFromWebView(site: Site, webUa: String? = null, clearWeb: Boolean = true): Boolean {
        val cm = CookieManager.getInstance()
        cm.flush()
        val exp = System.currentTimeMillis() / 1000 + 365L * 24 * 3600
        val sb = StringBuilder(HEADER)
        val seen = HashSet<String>()
        for ((url, domain) in site.cookieUrls) {
            cm.getCookie(url)?.split(";")?.forEach { part ->
                val kv = part.trim()
                val i = kv.indexOf('=')
                if (i > 0) {
                    val name = kv.substring(0, i)
                    val value = kv.substring(i + 1)
                    if (seen.add("$domain|$name")) sb.append("$domain\tTRUE\t/\tTRUE\t$exp\t$name\t$value\n")
                }
            }
        }
        // only overwrite the stored session when the browser really is logged in
        if (!storeIfChanged(site, sb.toString())) return false
        // keep the same browser fingerprint when yt-dlp uses this session
        saveUserAgent(webUa ?: WebSettings.getDefaultUserAgent(appCtx))
        if (clearWeb) cm.removeAllCookies(null)
        return true
    }

    /** Import a cookies.txt (keeps only lines of this site's own domains). */
    fun importFile(ctx: Context, site: Site, uri: Uri): Boolean {
        val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return false
        val kept = text.lines().filter { line ->
            line.startsWith("# Netscape") ||
                (line.isNotBlank() && (!line.startsWith("#") || line.startsWith("#HttpOnly_")) &&
                    site.domainKeys.any { line.substringBefore('\t').contains(it) })
        }
        val out = (if (kept.firstOrNull()?.startsWith("# Netscape") == true) kept else listOf("# Netscape HTTP Cookie File") + kept)
            .joinToString("\n") + "\n"
        return store(site, out)
    }

    /** Accepts a Netscape cookies.txt text, or a plain Cookie header ("name=value; name2=value2"). */
    fun importText(site: Site, raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty()) return false
        val out = StringBuilder("# Netscape HTTP Cookie File\n")
        if (text.startsWith("[") || text.startsWith("{")) {
            // Cookie-Editor / EditThisCookie JSON export
            try {
                val arr = if (text.startsWith("[")) org.json.JSONArray(text)
                else org.json.JSONObject(text).optJSONArray("cookies") ?: org.json.JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val domain = o.optString("domain")
                    if (domain.isBlank() || site.domainKeys.none { domain.contains(it) }) continue
                    val exp = if (o.has("expirationDate")) o.optDouble("expirationDate").toLong()
                    else System.currentTimeMillis() / 1000 + 365L * 24 * 3600
                    val prefix = if (o.optBoolean("httpOnly")) "#HttpOnly_" else ""
                    out.append("$prefix$domain\t${if (domain.startsWith(".")) "TRUE" else "FALSE"}\t${o.optString("path", "/")}\t" +
                        "${if (o.optBoolean("secure", true)) "TRUE" else "FALSE"}\t$exp\t${o.getString("name")}\t${o.optString("value")}\n")
                }
            } catch (_: Exception) { return false }
        } else if (text.contains('\t')) {
            text.lines().forEach { line ->
                if (line.isNotBlank() && (!line.startsWith("#") || line.startsWith("#HttpOnly_")) &&
                    site.domainKeys.any { line.substringBefore('\t').contains(it) }) out.append(line).append('\n')
            }
        } else {
            val exp = System.currentTimeMillis() / 1000 + 365L * 24 * 3600
            val domain = site.cookieUrls.values.first()
            text.removePrefix("Cookie:").trim().split(";").forEach { part ->
                val kv = part.trim()
                val i = kv.indexOf('=')
                if (i > 0) out.append("$domain\tTRUE\t/\tTRUE\t$exp\t${kv.substring(0, i)}\t${kv.substring(i + 1)}\n")
            }
        }
        return storeIfChanged(site, out.toString())
    }

    fun logout(site: Site) {
        load()
        synchronized(lock) {
            enc(site).delete()
            legacy(site).delete()
            baseline.remove(site)
            webDigest.remove(site)
            shred(temp(site))
            setFlag(site, false)
        }
    }

    fun saveUserAgent(ua: String) {
        appCtx.getSharedPreferences("sesos", Context.MODE_PRIVATE).edit().putString("ua", ua).apply()
    }

    fun userAgent(): String? =
        appCtx.getSharedPreferences("sesos", Context.MODE_PRIVATE).getString("ua", null)
}

/** Spaces out requests made with a logged-in session (bursts are what get accounts flagged). */
object Throttle {
    private val m = Mutex()
    private var last = 0L
    suspend fun awaitSlot(gapMs: Long = 3000) = m.withLock {
        val wait = last + gapMs - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        last = System.currentTimeMillis()
    }
}
