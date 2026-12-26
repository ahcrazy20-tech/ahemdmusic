package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

class SoundSenseTest {

    private val rate = SoundSense.RATE
    private val rnd = Random(4)

    /** A drum pattern: [hits] = places in the bar (0..1) and how low the drum is. */
    private fun drums(bpm: Double, seconds: Int, hits: List<Pair<Double, Boolean>>, level: Float = 0.5f): FloatArray {
        val out = FloatArray(rate * seconds)
        val bar = 60.0 / bpm * 4
        var t = 0.13
        while (t < seconds) {
            for ((at, low) in hits) {
                val s = ((t + at * bar) * rate).toInt()
                for (i in 0 until rate / 6) {
                    val p = s + i
                    if (p >= out.size) break
                    val x = i.toDouble() / rate
                    val v = if (low) sin(2 * PI * 80 * x) * exp(-x * 18) else rnd.nextGaussian() * 0.5 * exp(-x * 45)
                    out[p] += (v * level).toFloat()
                }
            }
            t += bar
        }
        return out
    }

    private fun strings(seconds: Int, level: Float = 0.08f) = FloatArray(rate * seconds) { i ->
        val t = i.toDouble() / rate
        val swell = 0.7 + 0.3 * sin(2 * PI * 0.2 * t)
        ((sin(2 * PI * 220 * t) + 0.5 * sin(2 * PI * 330 * t) + 0.3 * sin(2 * PI * 440 * t)) * swell * level).toFloat()
    }

    private fun mix(a: FloatArray, b: FloatArray) = FloatArray(minOf(a.size, b.size)) { a[it] + b[it] }

    private val four = listOf(0.0 to true, 0.25 to true, 0.5 to true, 0.75 to true, 0.125 to false, 0.375 to false, 0.625 to false, 0.875 to false)
    // dum tek . tek dum . tek .
    private val maqsoum = listOf(0.0 to true, 0.125 to false, 0.375 to false, 0.5 to true, 0.75 to false)

    /** Right, or the same beat counted at half or double speed, which people do too. */
    private fun near(want: Double, got: Int) = listOf(0.5, 1.0, 2.0).any { abs(want * it - got) <= 2.5 }

    @Test fun findsTheSpeedOfADanceBeat() {
        for (bpm in listOf(95.0, 110.0, 128.0)) {
            val s = SoundSense.listen(mix(drums(bpm, 20, four), strings(20)))!!
            assertTrue("$bpm came out as ${s.bpm}", abs(s.bpm - bpm) <= 2.5)
        }
        for (bpm in listOf(72.0, 150.0, 170.0)) {
            val s = SoundSense.listen(mix(drums(bpm, 20, four), strings(20)))!!
            assertTrue("$bpm came out as ${s.bpm}", near(bpm, s.bpm))
        }
    }

    @Test fun findsTheSpeedOfMaqsoum() {
        for (bpm in listOf(90.0, 105.0, 120.0)) {
            val s = SoundSense.listen(mix(drums(bpm, 24, maqsoum), strings(24)))!!
            assertTrue("$bpm came out as ${s.bpm}", near(bpm, s.bpm))
        }
    }

    @Test fun stringsAloneAreCalmAndDrumsAreLively() {
        val calm = SoundSense.listen(strings(15))!!
        val party = SoundSense.listen(mix(drums(128.0, 15, four, 0.8f), strings(15)))!!
        assertTrue("calm ${calm.energy}", calm.energy < 0.4f)
        assertTrue("party ${party.energy}", party.energy > 0.55f)
        val m = SoundSense.moods(mapOf("a" to calm, "b" to party))
        assertEquals(SoundSense.Mood.CALM, m["a"])
        assertEquals(SoundSense.Mood.LIVELY, m["b"])
    }

    @Test fun aLibraryOfCalmSongsHasNoLivelyOnes() {
        val calm = (1..9).associate { "$it" to SoundSense.Sound(80, 0.1f + it * 0.02f, 0.2f, FloatArray(SoundSense.BANDS)) }
        assertTrue(SoundSense.moods(calm).values.none { it == SoundSense.Mood.LIVELY })
    }

    @Test fun silenceAndScrapsSayNothing() {
        assertNull(SoundSense.listen(FloatArray(rate * 10)))
        assertNull(SoundSense.listen(strings(2)))
    }

    @Test fun theNearestSoundComesFirst() {
        val a = SoundSense.listen(mix(drums(125.0, 12, four, 0.8f), strings(12)))!!
        val twin = SoundSense.listen(mix(drums(128.0, 12, four, 0.75f), strings(12)))!!
        val slow = SoundSense.listen(strings(12))!!
        assertEquals(listOf("twin", "slow"), SoundSense.like(a, mapOf("slow" to slow, "twin" to twin), 5))
        assertEquals(0.0, SoundSense.distance(a, a), 1e-9)
    }

    @Test fun savedAndReadBack() {
        val s = SoundSense.listen(mix(drums(110.0, 10, four), strings(10)))!!
        val back = SoundSense.read(SoundSense.write(s))!!
        assertEquals(s.bpm, back.bpm)
        assertEquals(s.energy, back.energy, 0.001f)
        assertNull(SoundSense.read("nonsense"))
        assertNull(SoundSense.read("1,2,3"))
    }

    @Test fun aSetFlowsAndKeepsEverySong() {
        fun s(e: Float) = SoundSense.Sound(100, e, 0.3f, FloatArray(SoundSense.BANDS))
        val sounds = mapOf("a" to s(0.2f), "b" to s(0.9f), "c" to s(0.3f), "d" to s(0.8f))
        assertEquals(listOf("a", "c", "d", "b", "x"), SoundSense.flow(listOf("a", "b", "c", "d", "x"), sounds))
        assertEquals(listOf("a", "c", "d", "b"), SoundSense.flow(listOf("b", "a", "d", "c"), sounds, rising = true))
    }
}
