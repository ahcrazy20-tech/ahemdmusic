package com.ahmedsoliman.asmusic.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RefreshGateTest {

    @Test
    fun firstChangePushesRightAway() {
        val g = RefreshGate(900)
        assertEquals(0L, g.request(10_000))
    }

    @Test
    fun changesWhilePendingAreFoldedIntoThatPush() {
        val g = RefreshGate(900)
        assertEquals(0L, g.request(10_000))
        assertNull(g.request(10_001))
        assertNull(g.request(10_002))
    }

    @Test
    fun changeSoonAfterAPushWaitsForTheGapButIsNeverDropped() {
        val g = RefreshGate(900)
        g.request(10_000); g.firing(10_000)
        // next song starts 100 ms later: must still be drawn, ~800 ms later
        assertEquals(800L, g.request(10_100))
    }

    @Test
    fun changeDuringARunningPushSchedulesAnotherOne() {
        // The old throttle lost this case: a push was in flight, the song changed, and
        // the widget kept the previous song.
        val g = RefreshGate(900)
        g.request(10_000)
        g.firing(10_000)            // push starts reading state
        val again = g.request(10_005) // song changes mid-push
        assertEquals(895L, again)
    }

    @Test
    fun quietPeriodMeansNoWait() {
        val g = RefreshGate(900)
        g.request(10_000); g.firing(10_000)
        assertEquals(0L, g.request(20_000))
    }

    @Test
    fun trackChangeSequenceAlwaysEndsWithAPushAfterTheLastChange() {
        val g = RefreshGate(900)
        var scheduledAt: Long? = null
        var lastFire = -1L
        val changes = listOf(0L, 50L, 300L, 1_000L, 1_020L, 4_000L, 4_001L)
        var t = 0L
        var idx = 0
        while (t <= 10_000) {
            if (idx < changes.size && changes[idx] == t) {
                g.request(t)?.let { scheduledAt = t + it }
                idx++
                continue
            }
            if (scheduledAt == t) { g.firing(t); lastFire = t; scheduledAt = null }
            t++
        }
        assert(lastFire >= changes.last()) { "last push $lastFire came before last change ${changes.last()}" }
    }
}
