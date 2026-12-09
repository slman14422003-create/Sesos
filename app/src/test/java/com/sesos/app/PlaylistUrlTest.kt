package com.sesos.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistUrlTest {
    @Test fun wholePlaylistPagesAreDetected() {
        assertTrue(UrlUtils.isPlaylistUrl("https://www.youtube.com/playlist?list=PLabc123"))
        assertTrue(UrlUtils.isPlaylistUrl("https://m.youtube.com/playlist?list=PL1&si=x"))
        assertTrue(UrlUtils.isPlaylistUrl("https://music.youtube.com/playlist?list=OLAK5uy"))
        assertTrue(UrlUtils.isPlaylistUrl("https://soundcloud.com/user/sets/mix"))
        assertTrue(UrlUtils.isPlaylistUrl("https://vimeo.com/showcase/123"))
    }

    @Test fun singleVideosStaySingle() {
        assertFalse(UrlUtils.isPlaylistUrl("https://www.youtube.com/watch?v=abcdefghijk&list=PLx"))
        assertFalse(UrlUtils.isPlaylistUrl("https://youtu.be/abcdefghijk?list=PLx"))
        assertFalse(UrlUtils.isPlaylistUrl("https://www.youtube.com/playlist"))
        assertFalse(UrlUtils.isPlaylistUrl("https://soundcloud.com/user/track"))
        assertFalse(UrlUtils.isPlaylistUrl("https://example.com/playlist?list=1"))
        assertFalse(UrlUtils.isPlaylistUrl("not a url"))
    }
}
