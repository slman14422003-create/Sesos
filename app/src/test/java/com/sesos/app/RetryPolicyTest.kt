package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RetryPolicyTest {
    @Test fun budgetsPerType() {
        assertTrue(RetryPolicy.shouldRetry(ErrorType.NETWORK, 1))
        assertTrue(RetryPolicy.shouldRetry(ErrorType.NETWORK, 3))
        assertFalse(RetryPolicy.shouldRetry(ErrorType.NETWORK, 4))
        assertTrue(RetryPolicy.shouldRetry(ErrorType.HTTP_403, 1))
        assertFalse(RetryPolicy.shouldRetry(ErrorType.HTTP_403, 2))
        assertFalse(RetryPolicy.shouldRetry(ErrorType.AUTH, 1))
        assertFalse(RetryPolicy.shouldRetry(ErrorType.UNSUPPORTED, 1))
        assertFalse(RetryPolicy.shouldRetry(ErrorType.STORAGE, 1))
    }

    @Test fun backoffGrowsWithinJitterBounds() {
        val rnd = Random(7)
        var prevCap = 0L
        for (i in 0..8) {
            val cap = (2_000L shl i).coerceAtMost(60_000L)
            repeat(50) {
                val d = RetryPolicy.delayMs(i, rnd)
                assertTrue("retry $i delay $d", d in (cap / 2)..cap)
            }
            assertTrue(cap >= prevCap)
            prevCap = cap
        }
    }

    @Test fun jitterActuallyVaries() {
        val rnd = Random(1)
        val set = (1..30).map { RetryPolicy.delayMs(3, rnd) }.toSet()
        assertTrue(set.size > 5)
    }

    @Test fun neverOverflows() {
        assertEquals(60_000L / 2 <= RetryPolicy.delayMs(500), true)
    }

    @Test fun onlyUnfixableErrorsDropPartials() {
        assertTrue(RetryPolicy.clearsPartial(ErrorType.AUTH))
        assertTrue(RetryPolicy.clearsPartial(ErrorType.UNSUPPORTED))
        assertFalse(RetryPolicy.clearsPartial(ErrorType.NETWORK))
        assertFalse(RetryPolicy.clearsPartial(ErrorType.STORAGE))
        assertFalse(RetryPolicy.clearsPartial(ErrorType.INTERRUPTED))
    }
}
