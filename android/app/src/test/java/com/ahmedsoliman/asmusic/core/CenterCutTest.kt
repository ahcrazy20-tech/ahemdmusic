package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class CenterCutTest {
    private val rate = 44_100
    private fun tone(hz: Double, i: Int) = (0.4 * sin(2 * PI * hz * i / rate)).toFloat()

    /** Loudness of each side once the filter has settled. */
    private fun run(l: (Int) -> Float, r: (Int) -> Float): Pair<Double, Double> {
        val c = CenterCut(rate)
        var a = 0.0; var b = 0.0; var n = 0
        for (i in 0 until rate) {
            c.push(l(i), r(i))
            if (i > c.latency * 2) { a += c.left * c.left; b += c.right * c.right; n++ }
        }
        return sqrt(a / n) to sqrt(b / n)
    }
    private val full = 0.4 / sqrt(2.0)

    @Test fun `a voice in the middle disappears`() {
        val (l, r) = run({ tone(1000.0, it) }, { tone(1000.0, it) })
        assertTrue("$l $r", l < full * 0.01 && r < full * 0.01)
    }

    @Test fun `an instrument on one side stays there`() {
        val (l, r) = run({ tone(1000.0, it) }, { 0f })
        assertEquals(full, l, full * 0.02)
        assertTrue("$r", r < full * 0.02)
    }

    @Test fun `voice goes while the instrument beside it stays`() {
        val (l, r) = run({ tone(1000.0, it) + tone(2500.0, it) }, { tone(1000.0, it) })
        assertEquals(full, l, full * 0.05)
        assertTrue("$r", r < full * 0.05)
    }

    @Test fun `bass in the middle is kept`() {
        val (l, r) = run({ tone(60.0, it) }, { tone(60.0, it) })
        assertEquals(full, l, full * 0.03)
        assertEquals(full, r, full * 0.03)
    }
}
