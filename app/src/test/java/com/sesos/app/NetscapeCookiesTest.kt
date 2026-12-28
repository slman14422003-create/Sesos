package com.sesos.app

import org.junit.Assert.*
import org.junit.Test

class NetscapeCookiesTest {
    @Test fun httpOnlyLineIsTabSeparated() {
        val c = NetscapeCookies.Cookie(".youtube.com", "/", true, true, 10, "a", "b")
        assertEquals("#HttpOnly_.youtube.com\tTRUE\t/\tTRUE\t10\ta\tb", NetscapeCookies.line(c))
    }

    @Test fun domainMatchIsExact() {
        assertTrue(NetscapeCookies.matches(".youtube.com", listOf("youtube.com")))
        assertFalse(NetscapeCookies.matches("evilyoutube.com", listOf("youtube.com")))
    }

    @Test fun chromeTimeAndHeader() {
        assertEquals(1L, NetscapeCookies.unixExpiry(11_644_473_601_000_000L))
        assertEquals("x=y", NetscapeCookies.fromHeader("a=x=y", ".a.com", 0).single().value)
    }
}
