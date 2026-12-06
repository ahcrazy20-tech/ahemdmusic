package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CastMathTest {

    @Test fun rangeOpenEnded() {
        assertEquals(CastMath.Span(100, 999), CastMath.parseRange("bytes=100-", 1000))
    }

    @Test fun rangeClosedAndClamped() {
        assertEquals(CastMath.Span(0, 499), CastMath.parseRange("bytes=0-499", 1000))
        assertEquals(CastMath.Span(900, 999), CastMath.parseRange("bytes=900-5000", 1000))
    }

    @Test fun rangeSuffix() {
        assertEquals(CastMath.Span(800, 999), CastMath.parseRange("bytes=-200", 1000))
        assertEquals(CastMath.Span(0, 999), CastMath.parseRange("bytes=-5000", 1000))
    }

    @Test fun rangeInvalid() {
        assertNull(CastMath.parseRange(null, 1000))
        assertNull(CastMath.parseRange("bytes=1000-", 1000))
        assertNull(CastMath.parseRange("bytes=5-2", 1000))
        assertNull(CastMath.parseRange("items=0-1", 1000))
        assertNull(CastMath.parseRange("bytes=abc-", 1000))
        assertNull(CastMath.parseRange("bytes=-", 1000))
    }

    @Test fun rangeMultiTakesFirst() {
        assertEquals(CastMath.Span(0, 9), CastMath.parseRange("bytes=0-9, 20-29", 1000))
    }

    @Test fun contentRangeHeader() {
        assertEquals("bytes 100-999/1000", CastMath.contentRange(CastMath.Span(100, 999), 1000))
        assertEquals(900L, CastMath.Span(100, 999).length)
    }

    @Test fun mimes() {
        assertEquals("audio/mpeg", CastMath.mimeForPath("/x/Song.MP3"))
        assertEquals("audio/mp4", CastMath.mimeForPath("/x/a.m4a"))
        assertEquals("audio/webm", CastMath.mimeForPath("a.webm"))
        assertEquals("audio/flac", CastMath.mimeForPath("a.flac"))
        assertEquals("image/jpeg", CastMath.mimeForPath("cover.jpg"))
        assertEquals("audio/mpeg", CastMath.mimeForPath("noext"))
    }

    @Test fun normalize() {
        assertEquals("audio/webm", CastMath.normalizeAudioMime("video/webm; codecs=opus"))
        assertEquals("audio/mp4", CastMath.normalizeAudioMime("video/mp4"))
        assertEquals("audio/mpeg", CastMath.normalizeAudioMime("application/octet-stream"))
        assertEquals("audio/mpeg", CastMath.normalizeAudioMime(null))
        assertEquals("audio/x-custom", CastMath.normalizeAudioMime("audio/x-custom"))
    }

    @Test fun windowSmallQueueIsWhole() {
        assertEquals(0 until 10, CastMath.window(10, 4))
    }

    @Test fun windowKeepsCurrentAndFollowing() {
        val w = CastMath.window(500, 200, max = 100, before = 5)
        assertEquals(195, w.first)
        assertEquals(294, w.last)
    }

    @Test fun windowNearEdges() {
        assertEquals(0..99, CastMath.window(500, 2, max = 100))
        assertEquals(400..499, CastMath.window(500, 498, max = 100))
        assertEquals(IntRange.EMPTY, CastMath.window(0, 0))
    }
}
