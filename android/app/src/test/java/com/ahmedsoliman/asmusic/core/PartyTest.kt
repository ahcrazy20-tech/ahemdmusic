package com.ahmedsoliman.asmusic.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

class PartyTest {
    private fun beats(bpm: Double, n: Int, one: Int = 0, from: Double = 300.0) = BeatEar.Beats(DoubleArray(n) { from + it * 60_000 / bpm }, one, bpm, 1f)
    private fun track(id: String, bpm: Double, n: Int = 400) = PartyPlan.Track(id, beats(bpm, n), FloatArray(n) { if (it in 100..200) 0.3f else 0.1f })

    @Test fun `an even row of beats comes out of uneven guesses`() {
        // 120 a minute = every 25 columns; every fourth is the one, a few are missing
        val beat = FloatArray(3000) { -6f }; val one = FloatArray(3000) { -6f }
        for (k in 0 until 119) { if (k % 17 != 5) beat[10 + k * 25] = 4f; if (k % 4 == 2) one[10 + k * 25] = 4f }
        val b = BeatEar.row(beat, one)!!
        assertEquals(120.0, b.bpm, 0.5); assertEquals(2, b.one % 4)
        assertTrue(b.at.toList().zipWithNext().all { (x, y) -> abs(y - x - 500) < 25 })
        assertNull(BeatEar.row(FloatArray(3000) { -6f }, one))
    }

    @Test fun `the party gets faster and starts songs where they are strong`() {
        val order = PartyPlan.order(listOf(track("c", 128.0), track("a", 95.0), track("b", 100.0)))
        assertEquals(listOf("a", "b", "c"), order.map { it.id })
        val p = PartyPlan.plan(order, 45)
        assertEquals(PartyPlan.How.BLEND, p[0].into!!.how); assertEquals(PartyPlan.How.CUT, p[1].into!!.how); assertNull(p[2].into)
        p.forEach { assertEquals(0, it.first % 4); assertTrue(it.first > 40) }
        val c = PartyPlan.clock(p)
        assertTrue(c.beats.toList().zipWithNext().all { (x, y) -> y - x in 400.0..700.0 })
    }

    @Test fun `only one song has the bass at any moment`() {
        val p = PartyPlan.plan(PartyPlan.order(listOf(track("a", 100.0), track("b", 104.0))), 30)
        val g = PartyPlan.Gains(); val h = PartyPlan.Gains(); val lead = p[0].into!!.beats
        for (j in 0..lead * 4) {
            PartyPlan.gains(p[0], null, p[0].count - lead + j / 4f, g); PartyPlan.gains(p[1], p[0].into, j / 4f, h)
            assertTrue(g.low + h.low in 0.45f..1.05f); assertTrue(g.high * g.high + h.high * h.high > 0.5f)
        }
    }

    /** A click on every beat; what comes out must click on every beat of the party. */
    private class Clicks(val b: BeatEar.Beats, fromMs: Double) : Tape {
        var at = (fromMs * PartyDesk.PER_MS).toLong()
        override val channels = 2
        override fun read(out: FloatArray, frames: Int): Int {
            for (i in 0 until frames) {
                val ms = (at + i) / PartyDesk.PER_MS; val k = ((ms - b.at[0]) * b.bpm / 60_000)
                val since = (k - Math.floor(k)) * 60_000 / b.bpm
                val v = if (k < 0 || k > b.at.size) 0f else (0.6 * exp(-since / 12) * sin(2 * PI * 1000 * since / 1000)).toFloat()
                out[2 * i] = v; out[2 * i + 1] = v
            }
            at += frames; return frames
        }
    }

    @Test fun `songs of different speed click together`() {
        val parts = PartyPlan.plan(PartyPlan.order(listOf(track("a", 100.0), track("b", 106.0))), 20)
        val desk = PartyDesk(parts) { t, ms -> Clicks(t.beats, ms) }
        val all = ArrayList<Float>()
        assertTrue(desk.render({ false }, {}) { b, n -> for (i in 0 until n) all += b[2 * i] })
        assertEquals(desk.lengthMs, all.size / PartyDesk.PER_MS, 30.0)
        // attacks: loud after 60 ms of near silence
        val hits = ArrayList<Double>(); var quiet = 99_999
        for (i in all.indices) { if (abs(all[i]) > 0.08f) { if (quiet > 2600) hits += i / PartyDesk.PER_MS; quiet = 0 } else quiet++ }
        val clock = PartyPlan.clock(parts).beats
        val far = hits.count { h -> clock.minOf { abs(it - h) } > 25 }
        assertTrue("$far of ${hits.size} off the beat, ${clock.size} beats", hits.size > clock.size * 0.8 && far < hits.size * 0.1)
    }

    @Test fun `a voice moves into the key of the other song`() {
        // the same chords in another key, and played in another order
        val chords = listOf(listOf(0, 4, 7), listOf(5, 9, 12), listOf(7, 11, 14), listOf(0, 4, 7), listOf(9, 12, 16))
        fun play(up: Int, turn: Int): FloatArray = KeyFit.colour(FloatArray(BeatEar.RATE * 12) { i ->
            val t = i.toDouble() / BeatEar.RATE
            chords[(t / 0.8).toInt() * turn % 5].sumOf { n -> val f = 220 * Math.pow(2.0, (n + up) / 12.0); sin(2 * PI * f * t) + 0.4 * sin(4 * PI * f * t) }.toFloat() * 0.1f
        })
        val here = play(0, 1)
        assertEquals(0, KeyFit.shift(here, play(0, 2))); assertTrue(KeyFit.near(here, play(0, 2))); assertFalse(KeyFit.near(here, play(3, 2)))
        assertEquals(200, KeyFit.shift(here, play(2, 2))); assertEquals(-300, KeyFit.shift(play(3, 1), play(0, 2)))
    }

    @Test fun `a singer lies on the beats of another song`() {
        val a = beats(80.0, 300); val b = beats(150.0, 500, from = 900.0)
        fun voice(startMs: Long) = ShortArray(9000) { if (it >= Melody.frameAt(startMs)) 2400 else 0 }
        val p = MashPlan.make(a, voice(12_300), b, voice(20_000))
        assertEquals(2.0, p.ratio, 0.0); assertEquals(150.0 / 160, p.speed, 0.001)
        assertEquals(0, p.a % 4); assertEquals(0, p.b % 4)
        val line = MashPlan.line(p, a, b, 0); val later = MashPlan.line(p, a, b, 1)
        assertEquals(a.at[p.a], line(b.at[p.b]), 0.5); assertEquals(a.at[p.a + 3], line(b.at[p.b + 6]), 0.5)
        assertEquals(a.at[p.a], later(b.at[p.b + 4]), 0.5)
    }

    @Test fun `asked for in plain words`() {
        assertEquals("party", Acts.local("اعملي حفلة")?.name)
        assertEquals("party", Acts.local("اعمل ميكس من أغانيا")?.name)
        assertEquals("عمرو دياب", Acts.local("اعملي ميكس لعمرو دياب")?.artist)
        assertEquals("hum", Acts.local("عايز ادندن لك لحن")?.value)
        assertEquals("hum", Acts.local("افتح الدندنة")?.value)
        assertEquals("party", Acts.local("افتح دي جي الحفلة")?.value)
        assertNull(Acts.local("شغل حفلة عمرو دياب")?.takeIf { it.name == "party" })
        assertNull(Acts.local("اعملي قايمة لعمرو دياب")?.takeIf { it.name == "party" })
    }
}
