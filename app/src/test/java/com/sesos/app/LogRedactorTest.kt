package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {
    @Test fun netscapeCookieValueIsRemoved() {
        val out = LogRedactor.sanitize(".instagram.com\tTRUE\t/\tTRUE\t1999999999\tsessionid\tSECRET123")
        assertFalse(out.contains("SECRET123"))
    }

    @Test fun headerAndQueryAreRemoved() {
        val out = LogRedactor.sanitize("Cookie: c_user=111; xs=SECRET\nGET https://a.com/v?token=SECRET")
        assertFalse(out.contains("SECRET"))
        assertTrue(out.contains("https://a.com/v"))
    }

    @Test fun plainTextIsKeptAndLengthIsCapped() {
        assertEquals("hello", LogRedactor.sanitize("hello"))
        assertTrue(LogRedactor.sanitize("a ".repeat(500), 20).length <= 21)
    }
}
