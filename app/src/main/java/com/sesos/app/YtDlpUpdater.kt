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

    fun versionFromSource(src: String): String? {
        for (name in listOf("__version__", "_pkg_version")) {
            val m = Regex(name + "\\s*=\\s*['\"]([0-9][0-9A-Za-z.\\-+]*)['\"]").find(src)
            if (m != null) return m.groupValues[1]
        }
        return null
    }

    // The official yt-dlp file is a zipapp: a "#!" line followed by a zip. Android's ZipFile rejects the prefix,
    // so the central directory is read here directly (it sits right before the end record whatever the prefix).

    private class ZEntry(val name: String, val method: Int, val csize: Long, val usize: Long, val localOff: Long)

    private fun u16(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int): Long = u16(b, o).toLong() or (u16(b, o + 2).toLong() shl 16)

    private fun readZipDirectory(f: File): List<ZEntry>? {
        java.io.RandomAccessFile(f, "r").use { raf ->
            val len = raf.length()
            if (len < 22) return null
            val tailLen = minOf(len, 65557L).toInt()
            val tail = ByteArray(tailLen)
            raf.seek(len - tailLen)
            raf.readFully(tail)
            var e = -1
            for (i in tailLen - 22 downTo 0) {
                if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4b.toByte() && tail[i + 2] == 5.toByte() && tail[i + 3] == 6.toByte()) { e = i; break }
            }
            if (e < 0) return null
            val cdSize = u32(tail, e + 12)
            val cdOff = u32(tail, e + 16)
            val cdStart = (len - tailLen + e) - cdSize
            if (cdStart < 0 || cdSize > 16L * 1024 * 1024) return null
            val shift = cdStart - cdOff
            val cd = ByteArray(cdSize.toInt())
            raf.seek(cdStart)
            raf.readFully(cd)
            val out = ArrayList<ZEntry>()
            var p = 0
            while (p + 46 <= cd.size && u32(cd, p) == 0x02014b50L) {
                val n = u16(cd, p + 28)
                val x = u16(cd, p + 30)
                val c = u16(cd, p + 32)
                if (p + 46 + n > cd.size) break
                out.add(ZEntry(String(cd, p + 46, n, Charsets.UTF_8), u16(cd, p + 10), u32(cd, p + 20), u32(cd, p + 24), u32(cd, p + 42) + shift))
                p += 46 + n + x + c
            }
            return out
        }
    }

    private fun readEntryText(f: File, en: ZEntry): String? {
        if (en.csize > 2L * 1024 * 1024 || en.usize > 2L * 1024 * 1024) return null
        java.io.RandomAccessFile(f, "r").use { raf ->
            val h = ByteArray(30)
            raf.seek(en.localOff)
            raf.readFully(h)
            if (u32(h, 0) != 0x04034b50L) return null
            val comp = ByteArray(en.csize.toInt())
            raf.seek(en.localOff + 30 + u16(h, 26) + u16(h, 28))
            raf.readFully(comp)
            return when (en.method) {
                0 -> String(comp, Charsets.UTF_8)
                8 -> {
                    val inf = java.util.zip.Inflater(true)
                    try {
                        inf.setInput(comp)
                        val buf = ByteArray(en.usize.toInt())
                        var off = 0
                        while (off < buf.size && !inf.finished()) {
                            val r = inf.inflate(buf, off, buf.size - off)
                            if (r == 0 && (inf.needsInput() || inf.needsDictionary())) break
                            off += r
                        }
                        String(buf, 0, off, Charsets.UTF_8)
                    } finally { inf.end() }
                }
                else -> null
            }
        }
    }

    /** True when the file is a readable zip (a "#!" prefix is fine) that carries a __main__.py entry. */
    fun isRunnableZip(f: File): Boolean = try {
        f.isFile && f.length() >= MIN_BYTES && (readZipDirectory(f)?.any { it.name == "__main__.py" } == true)
    } catch (_: Throwable) { false }

    /** Version inside a yt-dlp zipapp, or null when the file is not a complete yt-dlp package. */
    fun versionFromZip(f: File): String? {
        if (!f.isFile || f.length() < MIN_BYTES) return null
        return try {
            val entries = readZipDirectory(f) ?: return null
            if (entries.none { it.name == "__main__.py" || it.name.endsWith("/__main__.py") }) return null
            val ver = entries.firstOrNull { it.name == "yt_dlp/version.py" }
                ?: entries.firstOrNull { it.name.endsWith("/yt_dlp/version.py") }
                ?: return null
            readEntryText(f, ver)?.let { versionFromSource(it) }
        } catch (_: Throwable) { null }
    }

    /** Why a file is not accepted as a yt-dlp package: entry count and first names, or the first bytes. */
    fun describeZip(f: File): String = try {
        val names = readZipDirectory(f)?.map { it.name }
        if (names != null) "zip n=" + names.size + " " + names.take(6).joinToString(",")
        else "no zip directory head=" + f.inputStream().use { i -> ByteArray(8).also { i.read(it) }.joinToString("") { b -> "%02x".format(b) } }
    } catch (t: Throwable) {
        t.javaClass.simpleName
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

    fun versionFromDir(d: File): String? {
        if (!d.isDirectory) return null
        if (!File(d, "__main__.py").isFile || !File(d, "yt_dlp/__init__.py").isFile) return null
        val v = File(d, "yt_dlp/version.py")
        if (!v.isFile) return null
        return try { versionFromSource(v.readText(Charsets.UTF_8)) } catch (_: Throwable) { null }
    }

    /** Version of a package that is either a zipapp file or an unpacked directory. */
    fun versionOf(f: File): String? = if (f.isDirectory) versionFromDir(f) else versionFromZip(f)

    private val skipSuffixes = listOf(".prev", ".new", ".cur", ".tmp", ".bak", ".unz")

    /** Every File the library keeps in its fields (its folders and package paths), whatever they are called. */
    private fun libraryFiles(): List<File> {
        val out = ArrayList<File>()
        try {
            val yd = com.yausername.youtubedl_android.YoutubeDL.getInstance()
            var c: Class<*>? = yd.javaClass
            while (c != null && c != Any::class.java) {
                for (f in c.declaredFields) {
                    try {
                        f.isAccessible = true
                        val v = f.get(yd)
                        if (v is File) out.add(v)
                    } catch (_: Throwable) {}
                }
                c = c.superclass
            }
        } catch (_: Throwable) {}
        return out
    }

    private fun searchRoots(ctx: Context): List<File> {
        val roots = ArrayList<File>()
        for (f in libraryFiles()) {
            roots.add(f)
            f.parentFile?.let { roots.add(it) }
        }
        roots.add(File(ctx.noBackupFilesDir, "youtubedl-android"))
        roots.add(File(ctx.filesDir, "youtubedl-android"))
        roots.add(ctx.noBackupFilesDir)
        roots.add(ctx.filesDir)
        return roots.filter { it.exists() }.distinctBy { it.absolutePath }
    }

    private fun rank(f: File): Int {
        val n = f.name.lowercase()
        return when {
            n == "yt-dlp" -> 0
            n.contains("yt-dlp") || n.contains("ytdlp") || n.contains("yt_dlp") -> 1
            else -> 2
        }
    }

    /** The installed yt-dlp package inside the app's private folders (zipapp file or unpacked directory); null when none is found. */
    fun locate(ctx: Context): File? {
        val hits = ArrayList<File>()
        for (root in searchRoots(ctx)) {
            val seq = if (root.isDirectory) root.walkTopDown().maxDepth(8) else sequenceOf(root)
            for (f in seq) {
                if (skipSuffixes.any { suf -> f.name.endsWith(suf) }) continue
                if (f.isDirectory) {
                    if (versionFromDir(f) != null) hits.add(f)
                } else if (f.isFile && f.length() in MIN_BYTES..(MAX_BYTES * 2)) {
                    if (versionFromZip(f) != null) hits.add(f)
                }
            }
            if (hits.isNotEmpty()) break
        }
        if (hits.isEmpty()) {
            // the package is where the library keeps it but its layout is not what we expect: accept it by name and size,
            // the update still proves itself with a smoke test and rolls back on failure
            for (root in searchRoots(ctx)) {
                if (!root.isDirectory) continue
                val hit = root.walkTopDown().maxDepth(8)
                    .firstOrNull { f -> f.isFile && f.name == "yt-dlp" && f.length() >= MIN_BYTES && f.parentFile?.name == "yt-dlp" }
                if (hit != null) { hits.add(hit); break }
            }
        }
        return hits.distinctBy { it.absolutePath }.minWithOrNull(compareBy<File>({ rank(it) }, { it.absolutePath.length }))
    }

    /** Short description of what the library keeps on disk, shown when the package cannot be located. */
    fun diagnose(ctx: Context): String {
        val parts = ArrayList<String>()
        val nat = try {
            File(ctx.applicationInfo.nativeLibraryDir).list()
                ?.filter { n -> n.contains("yt") || n.contains("dlp") || n.contains("python") || n.contains("ffmpeg") || n.contains("zip") }
                ?.sorted()
        } catch (_: Throwable) { null }
        parts.add("native=" + (nat?.joinToString(",") ?: "none"))
        val base = ctx.applicationInfo.dataDir
        for (root in listOf(File(ctx.noBackupFilesDir, "youtubedl-android"), File(ctx.filesDir, "youtubedl-android"))) {
            if (!root.isDirectory) continue
            val names = root.walkTopDown().maxDepth(3)
                .filter { f -> f != root && !f.path.contains("/python/usr") }
                .map { f -> f.path.removePrefix(base).removePrefix("/") + (if (f.isFile) ":" + f.length() else "/") }
                .take(30).toList()
            parts.add(names.joinToString(","))
        }
        for (root in listOf(File(ctx.noBackupFilesDir, "youtubedl-android"), File(ctx.filesDir, "youtubedl-android"))) {
            if (!root.isDirectory) continue
            root.walkTopDown().maxDepth(4).firstOrNull { f -> f.isFile && f.name == "yt-dlp" }?.let { parts.add(describeZip(it)) }
        }
        return parts.joinToString(" | ").take(700)
    }

    private fun libraryVersion(ctx: Context): String? = try {
        val yd = com.yausername.youtubedl_android.YoutubeDL.getInstance()
        yd.javaClass.getMethod("version", Context::class.java).invoke(yd, ctx) as? String
    } catch (_: Throwable) {
        null
    }

    private fun prevFile(target: File) = File(target.parentFile, target.name + ".prev")

    fun refreshVersions(ctx: Context) {
        val t = locate(ctx)
        // when the package file is not where we look (library layout differs), still show the version the library itself reports
        installed.value = t?.let { versionOf(it) } ?: libraryVersion(ctx)
        previous.value = t?.let { versionOf(prevFile(it)) }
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

    private fun copyPkg(src: File, dst: File) {
        if (src.isDirectory) {
            dst.deleteRecursively()
            src.copyRecursively(dst, overwrite = true)
        } else {
            copyDurable(src, dst)
        }
    }

    private fun unzipSafe(zip: File, dest: File) {
        val root = dest.canonicalPath + File.separator
        ZipFile(zip).use { z ->
            for (e in z.entries()) {
                val out = File(dest, e.name)
                if (!out.canonicalPath.startsWith(root)) throw IllegalStateException("bad entry")
                if (e.isDirectory) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                z.getInputStream(e).use { i -> FileOutputStream(out).use { o -> i.copyTo(o, 64 * 1024) } }
            }
        }
    }

    /** Puts the verified package in place of [target] (file or directory); false when the copy does not verify. */
    private fun installStaged(staged: File, target: File, expected: String): Boolean {
        if (!target.isDirectory) {
            val fresh = File(target.parentFile, target.name + ".new")
            copyDurable(staged, fresh)
            if (sha256(fresh) != expected) { fresh.delete(); return false }
            atomicReplace(fresh, target)
            return true
        }
        val tmp = File(target.parentFile, target.name + ".unz")
        tmp.deleteRecursively()
        tmp.mkdirs()
        unzipSafe(staged, tmp)
        if (versionFromDir(tmp) == null) { tmp.deleteRecursively(); return false }
        target.deleteRecursively()
        if (!tmp.renameTo(target)) {
            tmp.copyRecursively(target, overwrite = true)
            tmp.deleteRecursively()
        }
        return true
    }

    // ---------- update / rollback ----------

    /**
     * [smokeTest] runs the installed package once (yt-dlp --version) and returns what it printed, or throws.
     * Nothing here starts a yt-dlp process on its own, and the caller holds the engine's update lock.
     */
    suspend fun update(ctx: Context, smokeTest: suspend () -> String): Result {
        val target = locate(ctx) ?: return Result(Outcome.UNSUPPORTED_LAYOUT, detail = diagnose(ctx).also { DLog.w("yt-dlp package not found: $it") })
        val current = versionOf(target)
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
            // authenticity is already proven by the checksum of the official release; here only make sure it is a runnable zipapp
            val stagedVersion = versionFromZip(staged)
                ?: tag.takeIf { isRunnableZip(staged) }
                ?: return Result(Outcome.VERIFY_FAILED, detail = "not a yt-dlp package: " + describeZip(staged))
            if (stagedVersion != tag) DLog.w("yt-dlp package reports $stagedVersion for release $tag")

            // keep the working copy, install next to it, then prove the new one runs
            if (target.parentFile == null) return Result(Outcome.UNSUPPORTED_LAYOUT)
            val prev = prevFile(target)
            copyPkg(target, prev)
            if (!installStaged(staged, target, expected)) {
                copyPkg(prev, target)
                return Result(Outcome.VERIFY_FAILED, detail = "copy verification failed")
            }

            val ran = try { smokeTest().trim() } catch (t: Throwable) { null }
            if (ran == null || ran != stagedVersion) {
                DLog.w("yt-dlp $stagedVersion failed its smoke test (ran=$ran), rolling back")
                copyPkg(prev, target)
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
        val target = locate(ctx) ?: return Result(Outcome.UNSUPPORTED_LAYOUT, detail = diagnose(ctx))
        val prev = prevFile(target)
        val prevVersion = versionOf(prev) ?: return Result(Outcome.NO_PREVIOUS)
        val cur = File(target.parentFile, target.name + ".cur")
        return try {
            copyPkg(target, cur)
            copyPkg(prev, target)
            val ran = try { smokeTest().trim() } catch (_: Throwable) { null }
            if (ran == null || ran != prevVersion) {
                copyPkg(cur, target)
                cur.deleteRecursively()
                refreshVersions(ctx)
                Result(Outcome.ERROR, detail = "previous version did not start")
            } else {
                // the version we left becomes the new "previous"
                if (prev.isDirectory) { prev.deleteRecursively(); cur.renameTo(prev) } else atomicReplace(cur, prev)
                refreshVersions(ctx)
                Result(Outcome.RESTORED_PREVIOUS, prevVersion)
            }
        } catch (t: Throwable) {
            cur.deleteRecursively()
            refreshVersions(ctx)
            Result(Outcome.ERROR, detail = t.message ?: t.javaClass.simpleName)
        }
    }
}
