package com.sesos.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Single entry point for diagnostics. Filter Logcat with: tag:SesosDL
 * Every line is passed through [LogRedactor]; debug/info lines reach Logcat only in debuggable builds,
 * warnings and errors always do. A short sanitized history is kept in memory for the error report.
 */
object DLog {
    const val TAG = "SesosDL"
    private const val RING_MAX = 200

    @Volatile private var debuggable = false
    private val ring = ConcurrentLinkedDeque<String>()

    fun init(ctx: Context) {
        debuggable = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    fun isDebuggable(): Boolean = debuggable

    fun recent(limit: Int = 80): List<String> = ring.toList().takeLast(limit)

    fun d(msg: String) = emit('D', msg, null)
    fun i(msg: String) = emit('I', msg, null)
    fun w(msg: String, t: Throwable? = null) = emit('W', msg, t)
    fun e(msg: String, t: Throwable? = null) = emit('E', msg, t)

    private fun emit(level: Char, msg: String, t: Throwable?) {
        try {
            val clean = LogRedactor.sanitize(msg, 2000)
            val trace = if (t != null) LogRedactor.sanitize(LogRedactor.stackTrace(t), 6000) else ""
            ring.addLast(java.time.Instant.now().toString() + " " + level + " " + clean)
            while (ring.size > RING_MAX) ring.pollFirst()
            if ((level == 'D' || level == 'I') && !debuggable) return
            val line = if (trace.isEmpty()) clean else clean + "\n" + trace
            when (level) {
                'D' -> Log.d(TAG, line)
                'I' -> Log.i(TAG, line)
                'W' -> Log.w(TAG, line)
                else -> Log.e(TAG, line)
            }
        } catch (_: Throwable) {
        }
    }
}
