package com.sesos.app

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream

object FastDownload {
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    private const val CHUNK = 1L * 1024 * 1024
    private const val PARALLEL = 4

    private class Rejected(code: Int) : IOException("HTTP $code")

    private class Src(val url: String, val part: File)

    suspend fun run(
        id: String, info: MediaInfo, kind: Kind, height: Int?, tmpDir: File,
        onEta: (Long) -> Unit, onProgress: (Float) -> Unit
    ): List<File>? {
        repeat(2) {
            try {
                return attempt(id, info, kind, height, tmpDir, onEta, onProgress)
            } catch (e: Rejected) {
                DLog.w("fast download link rejected id=$id ${e.message}")
                FastYoutube.forget(info.pageUrl)
            }
        }
        discard(tmpDir)
        return null
    }

    private fun discard(dir: File) {
        dir.listFiles()?.filter { it.name.endsWith(".fast.part") }?.forEach { it.delete() }
    }

    private suspend fun attempt(
        id: String, info: MediaInfo, kind: Kind, height: Int?, tmpDir: File,
        onEta: (Long) -> Unit, onProgress: (Float) -> Unit
    ): List<File>? {
        val s = FastYoutube.streams(info.pageUrl) ?: return null
        val sources = pick(s, kind, height, tmpDir) ?: return null
        val totals = sources.map { total(it.url) }
        val all = totals.sum()
        var before = 0L
        val started = System.currentTimeMillis()
        var first = -1L
        sources.forEachIndexed { i, src ->
            fetch(id, src, totals[i]) { have ->
                val done = before + have
                if (first < 0L) first = done
                val speed = (done - first) * 1000 / (System.currentTimeMillis() - started).coerceAtLeast(1L)
                if (speed > 0L) onEta((all - done) / speed)
                onProgress((done.toFloat() / all).coerceIn(0f, 0.99f))
            }
            before += totals[i]
        }
        val name = "${UrlUtils.safeName(s.name).take(70)} [${s.id}]"
        val out = File(tmpDir, name + if (kind == Kind.VIDEO) ".mp4" else ".m4a")
        if (sources.size == 2) {
            try {
                merge(sources[0].part, sources[1].part, out)
            } catch (e: Exception) {
                DLog.w("fast merge failed id=$id ${e.javaClass.simpleName}")
                out.delete()
                discard(tmpDir)
                return null
            }
            sources.forEach { it.part.delete() }
        } else if (!sources[0].part.renameTo(out)) {
            throw IOException("rename failed")
        }
        onProgress(1f)
        return listOf(out)
    }

    private fun pick(s: StreamInfo, kind: Kind, height: Int?, dir: File): List<Src>? {
        val audio = s.audioStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.codec.orEmpty().startsWith("mp4a") }
            .maxByOrNull { it.averageBitrate } ?: return null
        val audioSrc = Src(audio.content, File(dir, "a${audio.itag}.fast.part"))
        if (kind == Kind.AUDIO) return listOf(audioSrc)

        val videos = (s.videoOnlyStreams + s.videoStreams)
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        val wanted = minOf(height ?: Int.MAX_VALUE, videos.maxOfOrNull { it.height } ?: return null)
        val best = videos
            .filter { it.codec.orEmpty().startsWith("avc1") && it.height <= wanted }
            .maxWithOrNull(compareBy<VideoStream>({ it.height }, { if (it.isVideoOnly) 0 else 1 }))
            ?: return null
        if (best.height < wanted) return null
        val videoSrc = Src(best.content, File(dir, "v${best.itag}.fast.part"))
        return if (best.isVideoOnly) listOf(videoSrc, audioSrc) else listOf(videoSrc)
    }

    private fun open(url: String, from: Long, to: Long): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Range", "bytes=$from-$to")
        val code = c.responseCode
        if (code != 206) {
            c.disconnect()
            if (code >= 500) throw IOException("HTTP $code")
            throw Rejected(code)
        }
        return c
    }

    private fun total(url: String): Long {
        val c = open(url, 0, 0)
        val n = c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull()
        c.inputStream.close()
        return n?.takeIf { it > 0L } ?: throw Rejected(206)
    }

    private suspend fun chunk(url: String, from: Long, to: Long): ByteArray {
        var tries = 0
        while (true) {
            try {
                val bytes = open(url, from, to).inputStream.use { it.readBytes() }
                if (bytes.size.toLong() != to - from + 1) throw IOException("short read")
                return bytes
            } catch (e: Rejected) {
                throw e
            } catch (e: IOException) {
                if (++tries >= 3) throw e
                delay(1_000L * tries)
            }
        }
    }

    private fun checkStop(id: String) {
        if (DownloadCenter.stopRequested(id)) throw IllegalStateException("stopped")
    }

    private suspend fun fetch(id: String, src: Src, total: Long, onBytes: (Long) -> Unit) {
        if (src.part.length() > total) src.part.delete()
        var have = src.part.length()
        onBytes(have)
        FileOutputStream(src.part, true).use { out ->
            while (have < total) {
                checkStop(id)
                coroutineScope {
                    (0 until PARALLEL)
                        .map { have + it * CHUNK }
                        .filter { it < total }
                        .map { from -> async(Dispatchers.IO) { chunk(src.url, from, minOf(from + CHUNK, total) - 1) } }
                        .forEach {
                            val bytes = it.await()
                            out.write(bytes)
                            have += bytes.size
                            onBytes(have)
                        }
                }
            }
        }
        checkStop(id)
    }

    private fun merge(video: File, audio: File, out: File) {
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val inputs = listOf(video to "video/", audio to "audio/").map { MediaExtractor() to it }
        try {
            var size = 4 * 1024 * 1024
            val tracks = inputs.map { (ex, source) ->
                ex.setDataSource(source.first.absolutePath)
                val index = (0 until ex.trackCount).first {
                    ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(source.second)
                }
                ex.selectTrack(index)
                val format = ex.getTrackFormat(index)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    size = maxOf(size, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                muxer.addTrack(format)
            }
            muxer.start()
            val buffer = ByteBuffer.allocate(size)
            val meta = MediaCodec.BufferInfo()
            while (true) {
                val next = inputs.indices
                    .filter { inputs[it].first.sampleTime >= 0L }
                    .minByOrNull { inputs[it].first.sampleTime } ?: break
                val ex = inputs[next].first
                val read = ex.readSampleData(buffer, 0)
                if (read < 0) break
                val key = ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                meta.set(0, read, ex.sampleTime, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(tracks[next], buffer, meta)
                ex.advance()
            }
            muxer.stop()
        } finally {
            inputs.forEach { it.first.release() }
            muxer.release()
        }
    }
}
