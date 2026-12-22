package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.RoomRules.Do
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomRulesTest {
    private val song = RoomRules.Track("تملي معاك", "عمرو دياب", "abcdefghijk")
    private val state = RoomRules.State(song, 10_000, 200_000, true, 1_000_000, RoomRules.Track("Next = one", "B"))

    @Test fun `messages survive the trip and only open with the room's code`() {
        val code = RoomRules.newCode()
        assertTrue(RoomRules.validCode(code))
        listOf(state, RoomRules.Hello("سارة"), RoomRules.Ask("Ali", song), RoomRules.Bye).forEach { m ->
            val sealed = RoomRules.seal(code, RoomRules.write(m))
            assertEquals(m, RoomRules.read(RoomRules.open(code, sealed)!!))
            assertNull(RoomRules.open(RoomRules.newCode(), sealed))
        }
        assertNull(RoomRules.open(code, "hello"))
        assertNotEquals(RoomRules.topic(code), RoomRules.topic(RoomRules.newCode()))
    }

    @Test fun `the longest message fits the relay's 4096 bytes`() {
        val t = RoomRules.Track("ط".repeat(300), "ط".repeat(300), "v".repeat(90), "https://" + "u".repeat(490), "")
        val s = RoomRules.seal(RoomRules.newCode(), RoomRules.write(state.copy(track = t, next = song)))
        assertTrue("${s.length}", s.length <= 4096)
    }

    @Test fun `unsafe addresses are dropped`() {
        val m = RoomRules.read(RoomRules.write(state.copy(track = song.copy(url = "file:///data/x")))) as RoomRules.State
        assertEquals("", m.track.url)
    }

    @Test fun `a guest starts, follows and corrects`() {
        fun step(now: Long, mine: Boolean = true, pos: Long = 0, playing: Boolean = true, held: Boolean = false, s: RoomRules.State = state) =
            RoomRules.step(s, now, mine, pos, playing, held)
        assertEquals(Do.START, step(1_005_000, mine = false))
        assertEquals(Do.NOTHING, step(1_005_000, pos = 15_400))
        assertEquals(Do.SEEK, step(1_005_000, pos = 9_000))
        assertEquals(Do.RESUME, step(1_005_000, playing = false))
        assertEquals(Do.NOTHING, step(1_005_000, mine = false, held = true))
        assertEquals(Do.NOTHING, step(1_189_500, mine = false))
        assertEquals(Do.PAUSE, step(1_005_000, s = state.copy(playing = false)))
    }

    @Test fun `the host only speaks when guests would be wrong`() {
        assertTrue(RoomRules.stale(null, state))
        assertFalse(RoomRules.stale(state, state.copy(posMs = 40_300, atMs = 1_030_000)))
        assertTrue(RoomRules.stale(state, state.copy(posMs = 90_000, atMs = 1_030_000)))
        assertTrue(RoomRules.stale(state, state.copy(playing = false)))
    }

    @Test fun `a right clock is left alone and a wrong one is found`() {
        val good = RoomRules.Clock()
        good.reply(1_000, 1_000_400, 1_000_600)
        assertEquals(0L, good.offsetMs)
        val slow = RoomRules.Clock()                                   // this phone is 5 s behind
        for (i in 0 until 10) { val real = 2_000_000L + i * 1_130; slow.reply(real / 1000, real - 5_100, real - 4_950) }
        assertTrue("${slow.offsetMs}", slow.offsetMs in 4_800..5_200)
    }
}
