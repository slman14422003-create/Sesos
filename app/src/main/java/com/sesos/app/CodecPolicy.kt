package com.sesos.app

import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.Process
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Decides which codecs a download may use so the result plays in the gallery.
 * Old 32-bit devices (armv7) usually cannot decode AV1/VP9, and many galleries cannot play Opus inside mp4.
 */
object CodecPolicy {
    /** A device (or process) without 64-bit support: the default for "high compatibility" mode. */
    fun isLegacyDevice(): Boolean =
        Build.SUPPORTED_64_BIT_ABIS.isNullOrEmpty() || !Process.is64Bit() || !deviceDecodesFormat("video/avc", 1920, 1080, 30.0, 8)

    private val decoderCache = ConcurrentHashMap<String, Boolean>()

    /** True when the device has a (hardware or software) decoder for [mime]. Unknown -> assume yes. */
    fun deviceDecodes(mime: String): Boolean = decoderCache.getOrPut(mime) {
        try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .any { !it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, ignoreCase = true) } }
        } catch (_: Throwable) {
            true
        }
    }

    /**
     * Whether some decoder of this device can really play a [w]x[h] stream at [fps] with [mime]. Having a decoder for the codec
     * is not enough: many 32-bit chips list H.264 but stop at 720p or at a lower profile/level, and the gallery then says
     * "unsupported format" and plays only the sound. Unknown size -> assume yes.
     */
    fun deviceDecodesFormat(mime: String, w: Int, h: Int, fps: Double, profile: Int = 0, level: Int = 0): Boolean {
        if (w <= 0 || h <= 0) return deviceDecodes(mime)
        return try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                if (info.isEncoder || info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) return@any false
                val caps = info.getCapabilitiesForType(mime)
                val vc = caps.videoCapabilities ?: return@any true
                val sizeOk = if (fps > 0) vc.areSizeAndRateSupported(w, h, fps) else vc.isSizeSupported(w, h)
                val levelOk = profile <= 0 || caps.profileLevels.any { it.profile == profile && (level <= 0 || it.level >= level) }
                sizeOk && levelOk
            }
        } catch (_: Throwable) {
            true
        }
    }

    /** yt-dlp vcodec string -> Android mime; null when unknown or audio-only. */
    fun videoMime(vcodec: String): String? {
        val v = vcodec.lowercase()
        return when {
            v.startsWith("avc1") || v.startsWith("avc3") || v.startsWith("h264") -> "video/avc"
            v.startsWith("hev1") || v.startsWith("hvc1") || v.startsWith("h265") || v.startsWith("hevc") -> "video/hevc"
            v.startsWith("vp09") || v.startsWith("vp9") -> "video/x-vnd.on2.vp9"
            v.startsWith("vp08") || v.startsWith("vp8") -> "video/x-vnd.on2.vp8"
            v.startsWith("av01") || v.startsWith("av1") -> "video/av01"
            else -> null
        }
    }

    /**
     * Whether a video format with [vcodec] is worth offering. H.264 always; in [compat] mode nothing else;
     * otherwise any codec this device can decode.
     */
    fun acceptsVideo(vcodec: String, compat: Boolean, decodes: (String) -> Boolean = ::deviceDecodes): Boolean {
        val mime = videoMime(vcodec) ?: return true
        if (mime == "video/avc") return true
        return !compat && decodes(mime)
    }

    private val forced = ConcurrentHashMap.newKeySet<String>()

    /** After a codec/convert failure the retry of this download uses H.264 + AAC only. */
    fun forceCompat(id: String) { forced.add(id) }

    fun useCompat(id: String): Boolean = AppSettings.compatMode.value || forced.contains(id)

    /** Pure builder for yt-dlp's -f expression, kept separate for tests. */
    fun videoSelector(height: Int?, direct: Boolean, progressiveFirst: Boolean, compat: Boolean, avoidAv1: Boolean): String {
        if (direct) return "b/best"
        val h = height?.let { "[height<=$it]" } ?: ""
        if (compat) {
            val v = "bv*$h[vcodec^=avc1]"
            val a = "ba[acodec^=mp4a]"
            val prog = "b$h[vcodec^=avc1]"
            // some sites (Facebook hd/sd) do not report a codec: try those before falling back to AV1/VP9
            val cap = height?.let { "[height<=?$it]" } ?: ""
            val unknown = "b$cap[vcodec!^=?av01][vcodec!^=?vp]"
            return if (progressiveFirst) "$prog/$v+$a/$v+ba/$unknown/b$h/bv*$h+ba/b"
            else "$v[ext=mp4]+$a/$v+$a/$v+ba/$prog/$unknown/bv*$h+ba/b$h/b"
        }
        val x = if (avoidAv1) "[vcodec!^=av01]" else ""
        return if (progressiveFirst) "b$h/bv*$h$x+ba/b"
        else "bv*$h$x[ext=mp4]+ba[ext=m4a]/bv*$h$x+ba/b$h/b"
    }
}

/** Looks inside a finished video and, when the device cannot play it, re-encodes it with the bundled ffmpeg. */
object Transcoder {
    data class Probe(
        val videoMime: String?, val audioMime: String?, val durationMs: Long, val height: Int,
        val width: Int = 0, val frameRate: Double = 0.0, val profile: Int = 0, val level: Int = 0
    )
    enum class Need { NONE, AUDIO, VIDEO }

    private val MP4_LIKE = setOf("mp4", "m4v", "mov", "3gp")

    /** Pure decision so it can be tested without a device. */
    fun need(
        p: Probe, ext: String, decodes: (String) -> Boolean,
        formatOk: (Probe) -> Boolean = { true }
    ): Need {
        val v = p.videoMime
        if (v != null && (!decodes(v) || !formatOk(p))) return Need.VIDEO
        val a = p.audioMime
        if (a != null) {
            val badInMp4 = ext.lowercase() in MP4_LIKE && (a == "audio/opus" || a == "audio/vorbis")
            if (badInMp4 || !decodes(a)) return Need.AUDIO
        }
        return Need.NONE
    }

    fun probe(file: File): Probe? = try {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            var v: String? = null
            var a: String? = null
            var dur = 0L
            var h = 0
            var w = 0
            var fps = 0.0
            var prof = 0
            var lvl = 0
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (f.containsKey(MediaFormat.KEY_DURATION)) dur = maxOf(dur, f.getLong(MediaFormat.KEY_DURATION) / 1000L)
                if (m.startsWith("video/") && v == null) {
                    v = m
                    if (f.containsKey(MediaFormat.KEY_HEIGHT)) h = f.getInteger(MediaFormat.KEY_HEIGHT)
                    if (f.containsKey(MediaFormat.KEY_WIDTH)) w = f.getInteger(MediaFormat.KEY_WIDTH)
                    if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) fps = try { f.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() } catch (_: Throwable) { f.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }
                    if (f.containsKey("profile")) prof = try { f.getInteger("profile") } catch (_: Throwable) { 0 }
                    if (f.containsKey("level")) lvl = try { f.getInteger("level") } catch (_: Throwable) { 0 }
                } else if (m.startsWith("audio/") && a == null) a = m
            }
            Probe(v, a, dur, h, w, fps, prof, lvl)
        } finally {
            ex.release()
        }
    } catch (_: Throwable) {
        null
    }

    @Volatile private var ffmpegCache: File? = null

    /** The ffmpeg executable shipped with the youtubedl-android ffmpeg module, or null when it cannot be found. */
    fun ffmpeg(ctx: android.content.Context): File? {
        ffmpegCache?.let { if (it.exists()) return it }
        val native = File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        val found = native.takeIf { it.isFile }
            ?: ctx.noBackupFilesDir.walkTopDown().maxDepth(7).firstOrNull { it.isFile && it.name == "libffmpeg.so" }
        ffmpegCache = found
        return found
    }

    @Volatile var ffmpegBroken = false
        private set

    fun selfTest(ctx: android.content.Context) {
        ffmpegBroken = runCatching { run(ctx, listOf("-version"), 0L, { false }, {}).code }.getOrDefault(-1) != 0
        if (ffmpegBroken) DLog.e("ffmpeg self-test failed", IllegalStateException("ffmpeg"))
    }

    private class Run(val code: Int, val tail: String)

    /** Lines of `-progress` output (key=value); everything else is ffmpeg's own log and goes into the error tail. */
    private val progressKey = Regex("^[a-z_0-9]+=\\S*$")

    private fun run(
        ctx: android.content.Context, args: List<String>, durationMs: Long, shouldStop: () -> Boolean, onProgress: (Float) -> Unit
    ): Run {
        val bin = ffmpeg(ctx) ?: return Run(-1, "ffmpeg not found")
        val pb = ProcessBuilder(listOf(bin.absolutePath) + args).redirectErrorStream(true)
        // libffmpeg.so is only the launcher: its libraries (libavdevice...) are unpacked by youtubedl-android here
        val packages = File(ctx.noBackupFilesDir, "youtubedl-android/packages")
        val dirs = listOf("python", "ffmpeg", "aria2c").map { File(packages, "$it/usr/lib").absolutePath } +
            listOfNotNull(bin.parentFile?.absolutePath, ctx.applicationInfo.nativeLibraryDir)
        pb.environment()["LD_LIBRARY_PATH"] = dirs.joinToString(":")
        pb.environment()["TMPDIR"] = ctx.cacheDir.absolutePath
        val p = pb.start()
        val tail = ArrayDeque<String>()
        var last = -1f
        try {
            p.inputStream.bufferedReader().forEachLine { line ->
                if (shouldStop()) { p.destroy(); throw IllegalStateException("stopped") }
                if (line.startsWith("out_time_us=") || line.startsWith("out_time_ms=")) {
                    val us = line.substringAfter('=').trim().toLongOrNull() ?: return@forEachLine
                    if (durationMs > 0 && us >= 0) {
                        val f = (us / 1000.0 / durationMs).toFloat().coerceIn(0f, 1f)
                        if (f - last >= 0.01f) { last = f; onProgress(f) }
                    }
                } else if (!progressKey.matches(line)) {
                    tail.addLast(line); if (tail.size > 12) tail.removeFirst()
                }
            }
            return Run(p.waitFor(), tail.joinToString("\n"))
        } finally {
            if (p.isAlive) p.destroy()
        }
    }

    /**
     * Returns [file] untouched when it already plays on this device; otherwise a converted H.264/AAC mp4
     * (audio-only fix keeps the video stream as is). A failed conversion keeps the original, so nothing is lost.
     * [onStart] runs once, only when a conversion really begins (so the UI can switch to the "Converting" phase);
     * [onProgress] receives 0..1 for the conversion phase.
     */
    suspend fun ensurePlayable(
        ctx: android.content.Context, file: File, shouldStop: () -> Boolean, onStart: () -> Unit = {}, allowConvert: Boolean = true, onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()[Job]
        val p = probe(file) ?: return@withContext file
        val todo = need(p, file.extension, CodecPolicy::deviceDecodes) { q ->
            q.videoMime == null || CodecPolicy.deviceDecodesFormat(q.videoMime, q.width, q.height, q.frameRate, q.profile, q.level)
        }
        if (todo == Need.NONE) return@withContext file
        if (!allowConvert) throw DownloadFailure(
            ErrorType.CONVERT_FAILED, "This device cannot play the file and auto-convert is off. It was not saved.", null
        )
        DLog.i("convert needed: $todo video=${p.videoMime} ${p.width}x${p.height}@${p.frameRate} profile=${p.profile} level=${p.level} audio=${p.audioMime} file=${file.name}")
        if (ffmpeg(ctx) == null) DLog.w("convert needed but libffmpeg.so was not found")
        onStart()
        val out = File(file.parentFile, file.nameWithoutExtension + ".conv.mp4")
        val stop = { shouldStop() || job?.isActive == false }
        val common = listOf("-y", "-nostdin", "-nostats", "-progress", "pipe:1", "-i", file.absolutePath)
        val tail = listOf("-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart", out.absolutePath)
        val attempts: List<List<String>> = if (todo == Need.AUDIO) {
            listOf(common + listOf("-map", "0:v:0?", "-map", "0:a:0?", "-c:v", "copy") + tail)
        } else {
            // aim at a size and profile this chip really decodes: 720p if it can, otherwise 480p
            val cap = if (CodecPolicy.deviceDecodesFormat("video/avc", 1280, 720, 30.0)) 720 else 480
            val scale = if (p.height > cap) listOf("-vf", "scale=-2:'min($cap,ih)'") else emptyList()
            val safe = listOf("-profile:v", "main", "-level", "3.1", "-r", "30")
            val map = listOf("-map", "0:v:0", "-map", "0:a:0?")
            listOf(
                common + map + scale + listOf("-c:v", "libx264", "-preset", "ultrafast", "-crf", "25", "-pix_fmt", "yuv420p") + safe + tail,
                common + map + scale + listOf("-c:v", "mpeg4", "-q:v", "4", "-pix_fmt", "yuv420p") + tail
            )
        }
        var ok = false
        for (args in attempts) {
            out.delete()
            val r = try { run(ctx, args, p.durationMs, stop, onProgress) } catch (e: IllegalStateException) {
                out.delete()
                if (job?.isActive == false) throw CancellationException("cancelled")
                throw e
            } catch (e: Throwable) {
                DLog.w("ffmpeg could not start: ${e.message}")
                Run(-1, e.message.orEmpty())
            }
            if (r.code == 0 && out.length() > 0L) { ok = true; break }
            DLog.w("convert attempt failed code=${r.code} ${r.tail.takeLast(300)}")
        }
        if (!ok) {
            out.delete()
            val reason = if (ffmpegBroken) " The bundled ffmpeg failed its self-test." else ""
            throw DownloadFailure(
                ErrorType.CONVERT_FAILED, "Could not convert to a playable format. The file was not saved.$reason", null
            )
        }
        val target = File(file.parentFile, file.nameWithoutExtension + ".mp4")
        file.delete()
        target.delete()
        if (!out.renameTo(target)) { out.copyTo(target, overwrite = true); out.delete() }
        target
    }
}
