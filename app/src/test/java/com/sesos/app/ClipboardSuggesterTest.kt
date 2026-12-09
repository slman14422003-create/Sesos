package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardSuggesterTest {
    @Test fun extractsKnownHostsFromText() {
        assertEquals("https://youtu.be/abc", ClipboardSuggester.pick("look https://youtu.be/abc"))
        assertEquals("https://m.facebook.com/watch", ClipboardSuggester.pick("https://m.facebook.com/watch"))
    }

    @Test fun rejectsUnknownAndLookalikeHosts() {
        assertNull(ClipboardSuggester.pick("https://example.com/video"))
        assertNull(ClipboardSuggester.pick("https://notyoutube.com/x"))
        assertNull(ClipboardSuggester.pick("https://youtube.com.evil.org/x"))
        assertNull(ClipboardSuggester.pick("no link here"))
    }
}
