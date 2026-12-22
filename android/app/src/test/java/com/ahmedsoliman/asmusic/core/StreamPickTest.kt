package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamPickTest {
    private fun o(ext: String, kbps: Int, original: Boolean = true) =
        StreamPick.Option("https://x/$ext$kbps$original", ext, kbps, original)

    @Test fun m4aBeatsAHigherBitrateWebm() =
        assertEquals(128, StreamPick.best(listOf(o("webm", 160), o("m4a", 48), o("m4a", 128)))!!.kbps)

    @Test fun originalBeatsDubbed() =
        assertEquals("webm", StreamPick.best(listOf(o("m4a", 128, original = false), o("webm", 70)))!!.ext)

    @Test fun dubbedIsBetterThanSilence() =
        assertEquals("m4a", StreamPick.best(listOf(o("m4a", 128, original = false)))!!.ext)

    @Test fun nothingUsable() {
        assertNull(StreamPick.best(emptyList()))
        assertNull(StreamPick.best(listOf(StreamPick.Option("", "m4a", 128))))
    }

    @Test fun cacheNeverMixesEncodings() {
        val phone = StreamPick.cacheKey("stream:a", StreamPick.DEVICE, "m4a")
        assertEquals(phone, StreamPick.cacheKey("stream:a", "Piped", "m4a"))
        assertNotEquals(phone, StreamPick.cacheKey("stream:a", "cnv.cx", "mp3"))
        assertNotEquals(StreamPick.cacheKey("stream:a", "cnvmp3", "mp3"), StreamPick.cacheKey("stream:a", "cnv.cx", "mp3"))
    }

    @Test fun serverRestsAfterRepeatedFailuresThenGetsAnotherChance() {
        val now = 1_000_000_000_000L
        assertFalse(ServerRest.resting(ServerRest.LIMIT - 1, now, now))
        assertTrue(ServerRest.resting(ServerRest.LIMIT, now, now + 1000))
        assertFalse(ServerRest.resting(ServerRest.LIMIT, now, now + ServerRest.RETRY_MS))
    }

    @Test fun noInternetDoesNotCountAgainstAServer() {
        assertEquals(3, ServerRest.next(3, ok = false, othersWorked = false))
        assertEquals(4, ServerRest.next(3, ok = false, othersWorked = true))
        assertEquals(0, ServerRest.next(3, ok = true, othersWorked = true))
    }
}
