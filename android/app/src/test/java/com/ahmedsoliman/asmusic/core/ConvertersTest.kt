package com.ahmedsoliman.asmusic.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConvertersTest {

    private fun link(s: String) = Converters.link(JSONObject(s), "https://site.example")

    @Test fun `finds the file at the top, deeper, and as a path`() {
        assertEquals("https://cdn.example/a", link("""{"download_url":"https://cdn.example/a"}"""))
        assertEquals("https://cdn.example/b", link("""{"status":true,"result":{"title":"x","mp3Url":"https://cdn.example/b"}}"""))
        assertEquals("https://cdn.example/c", link("""{"files":[{"n":1},{"url":"https://cdn.example/c"}]}"""))
        assertEquals("https://site.example/dl/1", link("""{"download_url":"/dl/1"}"""))
    }

    @Test fun `the video page and the cover are not the song`() {
        assertNull(link("""{"url":"https://www.youtube.com/watch?v=x","thumb":{"url":"https://i.ytimg.com/vi/x/hq.jpg"}}"""))
        assertEquals("https://cdn.example/d", link("""{"url":"https://youtu.be/x","image":{"url":"https://a.example/x.jpg"},"data":{"url":"https://cdn.example/d"}}"""))
    }

    @Test fun `waiting and refusing are told apart`() {
        assertTrue(Converters.pending(JSONObject("""{"status":true,"result":{"pending":true}}""")))
        assertFalse(Converters.pending(JSONObject("""{"status":true,"result":{}}""")))
        assertTrue(Converters.failed(JSONObject("""{"error":"no"}""")))
        assertTrue(Converters.failed(JSONObject("""{"status":"failed"}""")))
        assertFalse(Converters.failed(JSONObject("""{"error":null,"status":"processing"}""")))
        assertFalse(Converters.failed(JSONObject("""{"error":false,"status":"done"}""")))
    }
}
