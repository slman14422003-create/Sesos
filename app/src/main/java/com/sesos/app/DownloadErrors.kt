package com.sesos.app

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.random.Random

/** Carries the classified reason of a failed download out of the retry loop. */
class DownloadFailure(val type: ErrorType, val userMessage: String, cause: Throwable?) :
    RuntimeException(userMessage, cause)

object ErrorClassifier {
    private val storage = Regex("no space left|enospc|disk full|insufficient storage|read-only file system|disk quota|mediastore insert failed|failed to create|permission denied|eacces|erofs", RegexOption.IGNORE_CASE)
    private val auth = Regex("login required|log in|sign in|cookies|authentication|not logged|private video|members-only|http error 401|requires authentication|confirm your age|age-restricted|checkpoint|rate-limit|this content isn.t available", RegexOption.IGNORE_CASE)
    private val expired = Regex("http error 410|expired|link has expired|url signature|signature has|token has|403.{0,40}expire", RegexOption.IGNORE_CASE)
    private val forbidden = Regex("http error 403|403 forbidden|forbidden", RegexOption.IGNORE_CASE)
    private val unsupported = Regex("unsupported url|no video formats|requested format is not available|no video found|unable to extract|no output file|unknown format|invalid data found|unsupported|no suitable|no image url", RegexOption.IGNORE_CASE)
    private val codec = Regex("codec not currently supported|unsupported codec|codec .{0,20}not supported|unknown encoder|encoder .{0,40}not found|decoder .{0,40}not found|could not find codec|error while decoding", RegexOption.IGNORE_CASE)
    private val convert = Regex("postprocessing|conversion failed|could not write header|ffmpeg exited|moov atom|fixup|error (muxing|initializing output)", RegexOption.IGNORE_CASE)
    private val network = Regex("http error 5\\d\\d|http error 429|timed out|timeout|connection (reset|refused|aborted|closed)|unable to download|name or service not known|temporary failure|unreachable|incompleteread|unexpected end of stream|premature end|ssl|transporterror|network|broken pipe|connection lost|eof occurred|incomplete", RegexOption.IGNORE_CASE)

    fun classify(t: Throwable): ErrorType {
        val chain = generateSequence(t) { it.cause?.takeIf { c -> c !== it } }.take(8).toList()
        for (e in chain) {
            if (e is DownloadFailure) return e.type
        }
        val text = chain.joinToString(" | ") { (it.message ?: "") + " " + it.javaClass.simpleName }
        if (chain.any { it is IOException && storage.containsMatchIn(it.message ?: "") }) return ErrorType.STORAGE
        if (storage.containsMatchIn(text) && chain.none { it is UnknownHostException || it is SocketTimeoutException }) return ErrorType.STORAGE
        if (auth.containsMatchIn(text)) return ErrorType.AUTH
        if (expired.containsMatchIn(text)) return ErrorType.EXPIRED_URL
        if (forbidden.containsMatchIn(text)) return ErrorType.HTTP_403
        if (chain.any {
                it is UnknownHostException || it is SocketTimeoutException || it is ConnectException ||
                    it is NoRouteToHostException || it is SSLException || it is SocketException
            }) return ErrorType.NETWORK
        if (codec.containsMatchIn(text)) return ErrorType.CODEC_UNSUPPORTED
        if (convert.containsMatchIn(text)) return ErrorType.CONVERT_FAILED
        if (unsupported.containsMatchIn(text)) return ErrorType.UNSUPPORTED
        if (network.containsMatchIn(text)) return ErrorType.NETWORK
        if (chain.any { it is FileNotFoundException }) return ErrorType.STORAGE
        return ErrorType.UNKNOWN
    }
}

object RetryPolicy {
    const val MAX_ATTEMPTS = 4
    private const val BASE_MS = 2_000L
    private const val CAP_MS = 60_000L

    /** Network errors deserve the full budget; 403 / expired links get one fresh-extraction retry; the rest never repeat. */
    fun maxAttempts(type: ErrorType): Int = when (type) {
        ErrorType.NETWORK -> MAX_ATTEMPTS
        ErrorType.HTTP_403, ErrorType.EXPIRED_URL -> 2
        ErrorType.UNKNOWN -> 2
        // one retry, forced to H.264 + AAC (see CodecPolicy.forceCompat)
        ErrorType.CODEC_UNSUPPORTED, ErrorType.CONVERT_FAILED -> 2
        else -> 0
    }

    /** [attemptsDone] counts failures so far (1 after the first failure). */
    fun shouldRetry(type: ErrorType, attemptsDone: Int): Boolean = maxAttempts(type) > 0 && attemptsDone < maxAttempts(type)

    /** Exponential backoff with "equal jitter": half fixed, half random, so parallel retries do not synchronise. */
    fun delayMs(retryIndex: Int, random: Random = Random.Default): Long {
        val exp = BASE_MS shl retryIndex.coerceIn(0, 10)
        val cap = exp.coerceAtMost(CAP_MS)
        val half = cap / 2
        return half + random.nextLong(half + 1)
    }

    /** Only errors that a resume cannot fix drop the partial file; a storage error keeps it so Retry just re-saves. */
    fun clearsPartial(type: ErrorType): Boolean =
        type == ErrorType.AUTH || type == ErrorType.UNSUPPORTED || type == ErrorType.CODEC_UNSUPPORTED || type == ErrorType.CONVERT_FAILED
}

object ExpiringUrl {
    private val oe = Regex("[?&]oe=([0-9a-fA-F]{6,10})")
    private val expires = Regex("[?&]expires?=(\\d{9,11})", RegexOption.IGNORE_CASE)

    /** Signed CDN links (Facebook "oe=", generic "expires=") carry their own deadline in epoch seconds. */
    fun isExpired(url: String?, nowMs: Long = System.currentTimeMillis(), marginSec: Long = 30): Boolean {
        if (url.isNullOrBlank()) return false
        val sec = oe.find(url)?.groupValues?.get(1)?.toLongOrNull(16)
            ?: expires.find(url)?.groupValues?.get(1)?.toLongOrNull()
            ?: return false
        return sec - marginSec <= nowMs / 1000
    }
}

object Integrity {
    /** A download counts as finished only when every output is a non-empty, complete file. */
    fun verify(files: List<File>, kind: Kind, directUrl: String?, expectedBytes: Long) {
        if (files.isEmpty()) throw DownloadFailure(ErrorType.UNSUPPORTED, "no output file", null)
        for (f in files) {
            if (!f.isFile || f.length() <= 0L) throw DownloadFailure(ErrorType.NETWORK, "empty output file", null)
            if (File(f.path + ".part").exists()) throw DownloadFailure(ErrorType.NETWORK, "partial output file", null)
        }
        if (kind == Kind.VIDEO && directUrl != null && expectedBytes > 0 && files.size == 1 && files[0].length() < expectedBytes) {
            throw DownloadFailure(ErrorType.NETWORK, "incomplete file: ${files[0].length()} of $expectedBytes bytes", null)
        }
    }
}
