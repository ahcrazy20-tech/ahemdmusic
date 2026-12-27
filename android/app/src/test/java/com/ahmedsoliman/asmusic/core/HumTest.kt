package com.ahmedsoliman.asmusic.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

class HumTest {
    /** A made-up tune: notes of two to five steps, in cents above 55 Hz. */
    private fun tune(seed: Long, notes: Int): ShortArray {
        val r = Random(seed); var c = 2400; val out = ArrayList<Short>()
        repeat(notes) { c = (c + 100 * (r.nextInt(9) - 4)).coerceIn(1600, 3200); repeat(2 + r.nextInt(4)) { out += c.toShort() } }
        return out.toShortArray()
    }

    @Test fun `a tune is heard as it was played`() {
        val t = tune(3, 30); val n = t.size * TuneEar.HOP
        var ph = 0.0
        val pcm = FloatArray(n) { i -> val f = 55 * 2.0.pow(t[i / TuneEar.HOP] / 1200.0); ph += 2 * PI * f / TuneEar.RATE; (0.3 * (sin(ph) + 0.6 * sin(2 * ph) + 0.4 * sin(3 * ph) + 0.2 * sin(4 * ph))).toFloat() }
        val got = TuneEar.listen(pcm)
        val same = t.indices.count { i -> (-1..1).any { d -> val g = got.getOrElse(i + d) { 0 }.toInt(); g > 0 && Math.floorMod(g - t[i] + 60, 1200) <= 120 } }
        assertTrue("$same of ${t.size}", same > t.size * 0.8)
    }

    @Test fun `a hummed piece finds its song in any key and a little slower`() {
        val songs = (1..60).associate { "s$it" to tune(it.toLong(), 150) }
        val from = 200; val piece = songs.getValue("s17").copyOfRange(from, from + 100)
        // three semitones higher, a tenth slower, not quite in tune
        val r = Random(9); val hum = ShortArray(110) { (piece[it * 100 / 110] + 300 + r.nextInt(60) - 30).toShort() }
        val hits = HumMatch.find(hum, songs, 3)
        assertEquals("s17", hits[0].id); assertTrue(HumMatch.sure(hits))
        assertEquals(from * TuneEar.HOP_MS, hits[0].atMs.toFloat(), 1500f)
    }

    @Test fun `too short a hum finds nothing`() = assertTrue(HumMatch.find(ShortArray(12) { 2400 }, mapOf("a" to tune(1, 80))).isEmpty())
}
