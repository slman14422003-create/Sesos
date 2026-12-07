package com.sesos.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Replaces the bundled yt-dlp with a newer release, but only after the download matches the release checksum and
 * is a real yt-dlp package of the announced version. The working copy is kept so a bad update is rolled back.
 *
 * Only the pure-Python package (the "yt-dlp" release asset) is replaced; the bundled Python, ffmpeg and native
 * libraries of every ABI stay untouched. The caller (Engine) guarantees that no yt-dlp process runs meanwhile.
 */
object YtDlpUpdater {
    enum class Outcome {
        UPDATED, UP_TO_DATE, BUSY, OFFLINE, VERIFY_FAILED, ROLLED_BACK_AFTER_FAILURE, UNSUPPORTED_LAYOUT,
        RESTORED_PREVIOUS, NO_PREVIOUS, ERROR
    }

    data class Result(val outcome: Outcome, val version: String? = null, val detail: String? = null) {
        val ok: Boolean get() = outcome == Outcome.UPDATED || outcome == Outcome.UP_TO_DATE || outcome == Outcome.RESTORED_PREVIOUS
    }

    val installed = MutableStateFlow<String?>(null)
    val previous = MutableStateFlow<String?>(null)
    val last: StateFlow<Result?> get() = _last
    private val _last = MutableStateFlow<Result?>(null)
    val running = MutableStateFlow(false)

    private const val API = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"
    private const val MAX_BYTES = 40L * 1024 * 1024
    private const val MIN_BYTES = 200L * 1024
    private const val UA = "Sesos-ytdlp-updater"
    private const val PREFS = "sesos_prefs"

    fun setLast(r: Result) { _last.value = r }

    // ---------- pure helpers (unit tested) ----------

    /** "<hex>  name" or "<hex> *name" lines of a SHA2-256SUMS file -> name to lowercase hex. */
    fun parseSums(text: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val m = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$").find(line) ?: continue
            out[m.groupValues[2].trim()] = m.groupValues[1].lowercase()
        }
        return out
    }

    /** Compares dotted numeric versions like 2025.11.12 or 2025.11.12.232748; non-numeric parts count as 0. */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = candidate.trim().split('.').map { it.toIntOrNull() ?: 0 }
        val b = current.trim().split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun versionFromSource(src: String): String? =
        Regex("__version__\\s*=\\s*['\"]([0-9][0-9A-Za-z.\\-+]*)['\"]").find(src)?.groupValues?.get(1)

    /** Version inside a yt-dlp zipapp, or null when the file is not a complete yt-dlp package. */
    fun versionFromZip(f: File): String? {
        if (!f.isFile || f.length() < MIN_BYTES) return null
        return try {
            ZipFile(f).use { z ->
                if (z.getEntry("__main__.py") == null || z.getEntry("yt_dlp/__init__.py") == null) return null
                val v = z.getEntry("yt_dlp/version.py") ?: return null
                val text = z.getInputStream(v).use { String(it.readBytes(), Charsets.UTF_8) }
                versionFromSource(text)
            }
        } catch (_: Throwable) { null }
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Only the real GitHub release hosts, only over https. */
    fun isAllowedHost(url: URL): Boolean {
        if (!url.protocol.equals("https", ignoreCase = true)) return false
        val h = url.host.lowercase()
        return h == "github.com" || h == "api.github.com" || h.endsWith(".githubusercontent.com")
    }

    // ---------- locating files ----------

    /** The installed yt-dlp package inside the library's private folder; null when the layout is not recognised. */
    fun locate(ctx: Context): File? {
        val roots = listOf(File(ctx.noBackupFilesDir, "youtubedl-android"), File(ctx.filesDir, "youtubedl-android"))
        for (root in roots) {
            if (!root.isDirectory) continue
            val hit = root.walkTopDown().maxDepth(6)
                .firstOrNull { it.isFile && (it.name == "yt-dlp" || it.name == "yt-dlp.zip" || it.name == "ytdlp.zip") && versionFromZip(it) != null }
            if (hit != null) return hit
        }
        return null
    }

    private fun libraryVersion(ctx: Context): String? = try {
        val yd = com.yausername.youtubedl_android.YoutubeDL.getInstance()
        yd.javaClass.getMethod("version", Context::class.java).invoke(yd, ctx) as? String
    } catch (_: Throwable) {
        null
    }

    private fun prevFile(target: File) = File(target.parentFile, "yt-dlp.prev")

    fun refreshVersions(ctx: Context) {
        val t = locate(ctx)
        // when the package file is not where we look (library layout differs), still show the version the library itself reports
        installed.value = t?.let { versionFromZip(it) } ?: libraryVersion(ctx)
        previous.value = t?.let { versionFromZip(prevFile(it)) }
    }

    // ---------- network ----------

    private fun open(url: String, accept: String?): HttpURLConnection {
        val u = URL(url)
        require(isAllowedHost(u)) { "blocked host ${u.host}" }
        val c = u.openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", UA)
        if (accept != null) c.setRequestProperty("Accept", accept)
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.connect()
        // a redirect must still end on an allowed host
        require(isAllowedHost(c.url)) { "redirected to blocked host ${c.url.host}" }
        return c
    }

    private fun readText(url: String, accept: String?): String {
        val c = open(url, accept)
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        } finally { c.disconnect() }
    }

    private fun download(url: String, to: File): String {
        val c = open(url, "application/octet-stream")
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            FileOutputStream(to).use { out ->
                c.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IllegalStateException("download too large")
                        md.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                    out.fd.sync()
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        } finally { c.disconnect() }
    }

    private fun atomicReplace(src: File, dst: File) {
        Files.move(src.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun copyDurable(src: File, dst: File) {
        val tmp = File(dst.parentFile, dst.name + ".tmp")
        src.inputStream().use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o, 64 * 1024); o.fd.sync() } }
        atomicReplace(tmp, dst)
    }

    // ---------- update / rollback ----------

    /**
     * [smokeTest] runs the installed package once (yt-dlp --version) and returns what it printed, or throws.
     * Nothing here starts a yt-dlp process on its own, and the caller holds the engine's update lock.
     */
    suspend fun update(ctx: Context, smokeTest: suspend () -> String): Result {
        val target = locate(ctx) ?: return Result(Outcome.UNSUPPORTED_LAYOUT, detail = "yt-dlp package not found")
        val current = versionFromZip(target)
        val stage = File(ctx.cacheDir, "ytdlp-update").apply { deleteRecursively(); mkdirs() }
        try {
            val release = try {
                JSONObject(readText(API, "application/vnd.github+json"))
            } catch (t: java.io.IOException) {
                return Result(Outcome.OFFLINE, detail = t.message)
            }
            val tag = release.optString("tag_name", "").trim()
            if (!Regex("^[0-9][0-9.]*$").matches(tag)) return Result(Outcome.VERIFY_FAILED, detail = "unexpected release tag")
            if (current != null && !isNewer(tag, current)) return Result(Outcome.UP_TO_DATE, current)

            val assets = release.optJSONArray("assets") ?: return Result(Outcome.VERIFY_FAILED, detail = "no assets")
            var binUrl: String? = null; var sumsUrl: String? = null; var binDigest: String? = null; var binSize = 0L
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                when (a.optString("name")) {
                    "yt-dlp" -> {
                        binUrl = a.optString("browser_download_url", "").ifBlank { null }
                        binSize = a.optLong("size", 0L)
                        binDigest = a.optString("digest", "").removePrefix("sha256:").lowercase().ifBlank { null }
                    }
                    "SHA2-256SUMS" -> sumsUrl = a.optString("browser_download_url", "").ifBlank { null }
                }
            }
            if (binUrl == null || sumsUrl == null) return Result(Outcome.VERIFY_FAILED, detail = "release has no checksum file")
            if (binSize > MAX_BYTES) return Result(Outcome.VERIFY_FAILED, detail = "package too large")

            val expected = parseSums(readText(sumsUrl, null))["yt-dlp"]
                ?: return Result(Outcome.VERIFY_FAILED, detail = "checksum for yt-dlp missing")
            if (binDigest != null && binDigest != expected) return Result(Outcome.VERIFY_FAILED, detail = "release checksums disagree")

            val staged = File(stage, "yt-dlp")
            val got = download(binUrl, staged)
            if (got != expected) return Result(Outcome.VERIFY_FAILED, detail = "checksum mismatch")
            val stagedVersion = versionFromZip(staged) ?: return Result(Outcome.VERIFY_FAILED, detail = "not a yt-dlp package")
            if (stagedVersion != tag) return Result(Outcome.VERIFY_FAILED, detail = "version $stagedVersion does not match release $tag")

            // keep the working copy, install next to it, then prove the new one runs
            val dir = target.parentFile ?: return Result(Outcome.UNSUPPORTED_LAYOUT)
            val prev = prevFile(target)
            copyDurable(target, prev)
            val fresh = File(dir, "yt-dlp.new")
            copyDurable(staged, fresh)
            if (sha256(fresh) != expected) { fresh.delete(); return Result(Outcome.VERIFY_FAILED, detail = "copy verification failed") }
            atomicReplace(fresh, target)

            val ran = try { smokeTest().trim() } catch (t: Throwable) { null }
            if (ran == null || ran != stagedVersion) {
                DLog.w("yt-dlp $stagedVersion failed its smoke test (ran=$ran), rolling back")
                copyDurable(prev, target)
                val back = try { smokeTest().trim() } catch (_: Throwable) { null }
                refreshVersions(ctx)
                return Result(
                    Outcome.ROLLED_BACK_AFTER_FAILURE, current,
                    if (back == null) "new version failed and the restored one did not answer either" else "new version failed to start"
                )
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("ytdlp_updated_at", System.currentTimeMillis()).apply()
            refreshVersions(ctx)
            return Result(Outcome.UPDATED, stagedVersion)
        } catch (t: Throwable) {
            DLog.w("yt-dlp update failed: ${t.javaClass.simpleName}: ${t.message}", t)
            refreshVersions(ctx)
            return Result(Outcome.ERROR, detail = t.message ?: t.javaClass.simpleName)
        } finally {
            stage.deleteRecursively()
        }
    }

    /** Swaps the installed package with the kept previous one (a second call swaps back). */
    suspend fun rollback(ctx: Context, smokeTest: suspend () -> String): Result {
        val target = locate(ctx) ?: return Result(Outcome.UNSUPPORTED_LAYOUT)
        val prev = prevFile(target)
        val prevVersion = versionFromZip(prev) ?: return Result(Outcome.NO_PREVIOUS)
        val cur = File(target.parentFile, "yt-dlp.cur")
        return try {
            copyDurable(target, cur)
            copyDurable(prev, target)
            val ran = try { smokeTest().trim() } catch (_: Throwable) { null }
            if (ran == null || ran != prevVersion) {
                copyDurable(cur, target)
                cur.delete()
                refreshVersions(ctx)
                Result(Outcome.ERROR, detail = "previous version did not start")
            } else {
                // the version we left becomes the new "previous"
                atomicReplace(cur, prev)
                refreshVersions(ctx)
                Result(Outcome.RESTORED_PREVIOUS, prevVersion)
            }
        } catch (t: Throwable) {
            cur.delete()
            refreshVersions(ctx)
            Result(Outcome.ERROR, detail = t.message ?: t.javaClass.simpleName)
        }
    }
}
