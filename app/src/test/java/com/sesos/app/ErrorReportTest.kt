package com.sesos.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorReportTest {
    @Test fun reportHasContextAndNoCookies() {
        val entry = ErrorReport.Entry(
            "AUTH", "Cookie: sessionid=SECRET1", ".instagram.com\tTRUE\t/\tTRUE\t1999999999\tsessionid\tSECRET2",
            "https://www.instagram.com/p/x/?igsh=SECRET3", 0L
        )
        val env = ErrorReport.Env("1.0", 1, "14", 34, "Test Device", "arm64-v8a", "2026.01.01", "0.18.1")
        val out = ErrorReport.format(entry, env, listOf("csrftoken=SECRET4"), 0L)
        listOf("SECRET1", "SECRET2", "SECRET3", "SECRET4").forEach { assertFalse(it, out.contains(it)) }
        assertTrue(out.contains("API 34"))
        assertTrue(out.contains("https://www.instagram.com/p/x/"))
    }
}
