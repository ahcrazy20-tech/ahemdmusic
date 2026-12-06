package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class RaceTest {

    private fun lane(name: String, sleepMs: Long, value: String?, timeout: Long = 10_000) =
        Race.Lane(name, timeout) { Thread.sleep(sleepMs); value }

    @Test
    fun fastestNonNullAnswerWins() {
        val win = Race.first(
            listOf(lane("slow", 1500, "slow"), lane("fast", 50, "fast"), lane("broken", 10, null)),
            budgetMs = 5000
        )
        assertEquals("fast", win?.lane)
        assertTrue(win!!.tookMs < 1000)
    }

    @Test
    fun failedLanesDoNotStopTheRace() {
        val win = Race.first(
            listOf(lane("a", 10, null), lane("b", 20, null), lane("c", 200, "ok")),
            budgetMs = 5000
        )
        assertEquals("c", win?.lane)
    }

    @Test
    fun everyLaneFailingReturnsNullQuickly() {
        val t0 = System.currentTimeMillis()
        assertNull(Race.first(listOf(lane("a", 10, null), lane("b", 30, null)), budgetMs = 5000))
        assertTrue(System.currentTimeMillis() - t0 < 2000)
    }

    @Test
    fun budgetCapsTheWholeRace() {
        val t0 = System.currentTimeMillis()
        assertNull(Race.first(listOf(lane("hang", 10_000, "late")), budgetMs = 400))
        assertTrue(System.currentTimeMillis() - t0 < 2000)
    }

    @Test
    fun aLaneOverItsOwnTimeoutIsDroppedButOthersContinue() {
        val win = Race.first(
            listOf(lane("stuck", 10_000, "stuck", timeout = 300), lane("ok", 800, "ok")),
            budgetMs = 5000
        )
        assertEquals("ok", win?.lane)
    }

    @Test
    fun cancellingStopsTheRace() {
        val stop = AtomicBoolean(false)
        Thread { Thread.sleep(200); stop.set(true) }.start()
        val t0 = System.currentTimeMillis()
        assertNull(Race.first(listOf(lane("hang", 10_000, "x")), budgetMs = 10_000, isCancelled = { stop.get() }))
        assertTrue(System.currentTimeMillis() - t0 < 2000)
    }

    /** The real bug: losing requests kept their connections open after the race. */
    @Test
    fun losersConnectionsAreClosedWhenSomeoneWins() {
        val closed = CountDownLatch(1)
        val loser = Race.Lane<String>("loser", 10_000) {
            // stands in for HttpURLConnection: a blocking read that ignores interrupts
            val unblock = CountDownLatch(1)
            Race.token()!!.register(Closeable { closed.countDown(); unblock.countDown() })
            while (true) {
                try { if (unblock.await(50, TimeUnit.MILLISECONDS)) break } catch (_: InterruptedException) { /* ignored, like a socket read */ }
            }
            null
        }
        val win = Race.first(listOf(loser, lane("winner", 100, "w")), budgetMs = 5000)
        assertEquals("winner", win?.lane)
        assertTrue("loser's connection was not closed", closed.await(2, TimeUnit.SECONDS))
    }
}
