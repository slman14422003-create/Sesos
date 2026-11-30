package com.sesos.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpiringUrlTest {
    private val now = 1_800_000_000_000L

    @Test fun facebookOeHex() {
        val past = java.lang.Long.toHexString(1_800_000_000L - 600)
        val future = java.lang.Long.toHexString(1_800_000_000L + 3600)
        assertTrue(ExpiringUrl.isExpired("https://video.xx.fbcdn.net/v.mp4?oh=a&oe=$past", now))
        assertFalse(ExpiringUrl.isExpired("https://video.xx.fbcdn.net/v.mp4?oh=a&oe=$future", now))
    }

    @Test fun plainUrlNeverExpires() {
        assertFalse(ExpiringUrl.isExpired("https://example.com/a.mp4", now))
        assertFalse(ExpiringUrl.isExpired(null, now))
    }

    @Test fun genericExpires() {
        assertTrue(ExpiringUrl.isExpired("https://x.com/a.mp4?expires=1700000000", now))
        assertFalse(ExpiringUrl.isExpired("https://x.com/a.mp4?expires=1900000000", now))
    }
}
