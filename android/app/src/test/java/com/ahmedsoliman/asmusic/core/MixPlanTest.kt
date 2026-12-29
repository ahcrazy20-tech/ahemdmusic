package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MixPlanTest {
    @Test fun tempoPair() {
        val m = MixPlan.Mix(95000L, 5000L)
        val shorter = MixPlan.pair(m, 120, 165)
        assertTrue(shorter.fadeMs < m.fadeMs)
        assertEquals(100000L, shorter.startMs + shorter.fadeMs)
        assertEquals(m, MixPlan.pair(m, 120, 60))
        assertEquals(m, MixPlan.pair(m, 120, 0))
    }
    @Test fun tempoPreservesEnd() {
        val m = MixPlan.Mix(95000, 5100)
        assertEquals(MixPlan.Mix(95100, 5000), MixPlan.onBeat(m, 120))
        assertEquals(m, MixPlan.onBeat(m, 0))
        assertEquals(m, MixPlan.onBeat(m, 240))
    }

    private val dur = 200_000L
    private val from = dur - 30_000L
    private fun levels(f: (Int) -> Float) = FloatArray(300, f)

    @Test fun `a hard ending gets a short blend right at the end`() {
        val m = MixPlan.smart(levels { 0.2f }, from, dur)!!
        assertEquals(3000L, m.fadeMs)
        assertEquals(dur - 3000L, m.startMs)
    }

    @Test fun `silence after the song is not waited for`() {
        val m = MixPlan.smart(levels { if (it < 220) 0.2f else 0f }, from, dur)!!
        assertEquals(from + 22_000L - 3000L, m.startMs)
    }

    @Test fun `a long fade-out is blended for longer`() {
        val m = MixPlan.smart(levels { if (it < 200) 0.2f else 0.2f * (300 - it) / 100f }, from, dur)!!
        assertTrue("$m", m.fadeMs in 5000L..10_000L)
        assertTrue("$m", m.startMs in dur - 10_500L..dur - 4000L)
    }

    @Test fun `silent, short or unreadable songs are left alone`() {
        assertNull(MixPlan.smart(levels { 0f }, from, dur))
        assertNull(MixPlan.smart(levels { 0.2f }, 0L, 30_000L))
        assertNull(MixPlan.smart(FloatArray(3) { 0.2f }, from, dur))
        assertNull(MixPlan.fixed(30_000L, 6000L))
        assertNull(MixPlan.fixed(dur, 0L))
        assertNotNull(MixPlan.fixed(dur, 6000L))
    }

    @Test fun `the two curves keep the loudness steady`() {
        for (i in 0..10) {
            val a = MixPlan.fadeIn(i / 10f); val b = MixPlan.fadeOut(i / 10f)
            assertEquals(1f, a * a + b * b, 0.001f)
        }
    }
}
