package com.sesos.app

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ExtractionCacheTest {
    @Test fun concurrentCallsShareOneExtraction() = runBlocking {
        val cache = ExtractionCache<String>()
        val calls = AtomicInteger(0)
        val results = (1..8).map {
            async { cache.get("https://www.facebook.com/watch/?v=123") { calls.incrementAndGet(); delay(150); "info" } }
        }.awaitAll()
        assertEquals(1, calls.get())
        assertTrue(results.all { it == "info" })
    }

    @Test fun resultIsReusedForFiveMinutesThenRefreshed() = runBlocking {
        var now = 1_000_000L
        val cache = ExtractionCache<Int>(clock = { now })
        val calls = AtomicInteger(0)
        val load: suspend () -> Int = { calls.incrementAndGet() }
        assertEquals(1, cache.get("https://a.com/v", load))
        now += 4 * 60_000L
        assertEquals(1, cache.get("https://a.com/v", load))
        now += 61_000L
        assertEquals(2, cache.get("https://a.com/v", load))
        assertEquals(2, calls.get())
    }

    @Test fun invalidateForcesNewExtraction() = runBlocking {
        val cache = ExtractionCache<Int>()
        val calls = AtomicInteger(0)
        cache.get("https://a.com/v") { calls.incrementAndGet() }
        cache.invalidate("https://a.com/v")
        cache.get("https://a.com/v") { calls.incrementAndGet() }
        assertEquals(2, calls.get())
    }

    @Test fun failureIsNotCachedAndNextCallRetries() = runBlocking {
        val cache = ExtractionCache<Int>()
        val calls = AtomicInteger(0)
        try { cache.get("https://a.com/v") { calls.incrementAndGet(); error("boom") } } catch (_: IllegalStateException) {}
        assertEquals(7, cache.get("https://a.com/v") { calls.incrementAndGet(); 7 })
        assertEquals(2, calls.get())
    }

    @Test fun differentUrlsAreIndependent() = runBlocking {
        val cache = ExtractionCache<String>()
        assertEquals("a", cache.get("https://a.com/1") { "a" })
        assertEquals("b", cache.get("https://a.com/2") { "b" })
    }

    @Test fun trackingNoiseSharesAnEntryButVideoIdsDoNot() {
        assertEquals(
            ExtractionCache.keyOf("https://www.youtube.com/watch?v=AbCdEfGhIjK&utm_source=x&si=1"),
            ExtractionCache.keyOf("https://www.youtube.com/watch?si=2&v=AbCdEfGhIjK")
        )
        assertNotEquals(
            ExtractionCache.keyOf("https://www.youtube.com/watch?v=AbCdEfGhIjK"),
            ExtractionCache.keyOf("https://www.youtube.com/watch?v=abcdefghijk")
        )
    }
}
