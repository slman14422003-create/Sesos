package com.sesos.app

import android.content.Context
import android.os.Environment
import android.os.StatFs

/** Free-space checks before and during a download. Everything is written to the cache folder first, so a full disk never touches saved files. */
object StorageGuard {
    private const val MB = 1024L * 1024L
    const val RESERVE_BYTES = 64 * MB
    const val CRITICAL_BYTES = 48 * MB

    data class Verdict(val ok: Boolean, val needBytes: Long, val freeBytes: Long)

    /** Lowest free space we insist on when the real size is unknown (a floor, not a size claim). */
    fun floorFor(kind: Kind, all: Boolean): Long = when {
        all -> 300 * MB
        kind == Kind.VIDEO -> 150 * MB
        kind == Kind.AUDIO -> 40 * MB
        else -> 10 * MB
    }

    /** Peak use is about twice the file: parts + merged output, then merged file + the copy saved to the gallery. */
    fun requiredBytes(kind: Kind, all: Boolean, expected: Long): Long =
        if (expected > 0L && !all) expected * 2 + RESERVE_BYTES else floorFor(kind, all)

    fun evaluate(required: Long, freeCache: Long, freeShared: Long?): Verdict {
        val free = if (freeShared == null) freeCache else minOf(freeCache, freeShared)
        return Verdict(free >= required, required, free)
    }

    /** True when a running download must stop now to keep the device usable. */
    fun mustHalt(free: Long, expected: Long, progress: Float): Boolean {
        if (free < CRITICAL_BYTES) return true
        if (expected <= 0L) return false
        val remaining = (expected * (1f - progress.coerceIn(0f, 1f))).toLong()
        return free < remaining + CRITICAL_BYTES
    }

    fun freeBytes(path: String): Long = try { StatFs(path).availableBytes } catch (_: Throwable) { Long.MAX_VALUE }

    fun freeCache(ctx: Context): Long = freeBytes(ctx.cacheDir.absolutePath)

    @Suppress("DEPRECATION")
    fun freeShared(): Long? = try {
        StatFs(Environment.getExternalStorageDirectory().absolutePath).availableBytes
    } catch (_: Throwable) { null }

    fun check(ctx: Context, kind: Kind, all: Boolean, expected: Long): Verdict =
        evaluate(requiredBytes(kind, all, expected), freeCache(ctx), freeShared())
}

/** Decisions about mobile data, kept free of Android types. */
object DataPolicy {
    /** Warn only when the size is actually known: an unknown size is never guessed. */
    fun needsMobileWarning(costly: Boolean, sizeBytes: Long, thresholdBytes: Long): Boolean =
        costly && sizeBytes > 0L && sizeBytes >= thresholdBytes

    fun needsBatchWarning(costly: Boolean, count: Int, minCount: Int = 3): Boolean = costly && count >= minCount

    /** [policy]: 0 follows the global switch, 1 allows mobile data, 2 waits for Wi-Fi. */
    fun waitsForWifi(policy: Int, globalWifiOnly: Boolean): Boolean = when (policy) {
        1 -> false
        2 -> true
        else -> globalWifiOnly
    }
}
