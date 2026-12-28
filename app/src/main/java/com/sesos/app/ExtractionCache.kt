package com.sesos.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * URL-keyed cache for extraction results (5 minute TTL) that also collapses concurrent requests for the same URL
 * into one running extraction. Callers that cancel do not cancel the shared extraction.
 */
class ExtractionCache<T : Any>(
    private val ttlMs: Long = 5 * 60_000L,
    private val maxEntries: Int = 32,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private class Entry<T>(val at: Long, val value: T)

    private val lock = Any()
    private val done = LinkedHashMap<String, Entry<T>>(16, 0.75f, true)
    private val inflight = HashMap<String, Deferred<T>>()

    @Volatile var startedCount = 0
        private set

    suspend fun get(rawUrl: String, loader: suspend () -> T): T {
        val key = keyOf(rawUrl)
        var cached: T? = null
        var shared: Deferred<T>? = null
        synchronized(lock) {
            val hit = done[key]
            if (hit != null && clock() - hit.at < ttlMs) {
                cached = hit.value
            } else {
                done.remove(key)
                val running = inflight[key]
                if (running != null) {
                    shared = running
                } else {
                    val d = CompletableDeferred<T>()
                    inflight[key] = d
                    startedCount++
                    shared = d
                    scope.launch {
                        try {
                            val v = loader()
                            synchronized(lock) {
                                done[key] = Entry(clock(), v)
                                while (done.size > maxEntries) done.remove(done.keys.first())
                                inflight.remove(key)
                            }
                            d.complete(v)
                        } catch (t: Throwable) {
                            synchronized(lock) { inflight.remove(key) }
                            d.completeExceptionally(t)
                        }
                    }
                }
            }
        }
        cached?.let { DLog.d("extract cache hit: $key"); return it }
        DLog.d("extract wait: $key")
        return shared!!.await()
    }

    fun invalidate(rawUrl: String) {
        val key = keyOf(rawUrl)
        synchronized(lock) { done.remove(key) }
    }

    fun clear() { synchronized(lock) { done.clear() } }

    companion object {
        /** Same page, different tracking noise, must share one entry. */
        fun keyOf(url: String): String {
            val noHash = url.trim().substringBefore('#')
            val base = noHash.substringBefore('?')
            val q = noHash.substringAfter('?', "")
            val head = Regex("^(https?://[^/]+)(.*)$", RegexOption.IGNORE_CASE).find(base)
            val norm = if (head != null) head.groupValues[1].lowercase() + head.groupValues[2].trimEnd('/') else base.trimEnd('/')
            if (q.isEmpty()) return norm
            val drop = Regex("^(utm_.*|fbclid|igshid|igsh|si|feature|ref|ref_src|mibextid|__tn__|__cft__.*|__xts__.*|rdid|share_url)$", RegexOption.IGNORE_CASE)
            val kept = q.split('&').filter { it.isNotEmpty() && !drop.matches(it.substringBefore('=')) }.sorted()
            return norm + if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
        }
    }
}
