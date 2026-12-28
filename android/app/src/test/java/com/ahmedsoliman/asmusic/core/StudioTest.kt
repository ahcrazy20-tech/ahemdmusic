package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class StudioTest {

    private fun tone(hz: Double, frames: Int, rate: Int = 44_100) = FloatArray(frames * 2) { (0.4 * sin(2 * PI * hz * (it / 2) / rate)).toFloat() }

    /** With a model that calls everything voice, the voice is the song and the music is silence. */
    @Test fun `cutting and joining loses nothing`() {
        val n = 400_000
        val song = FloatArray(n * 2) { (0.3 * sin(it * 0.031) + 0.2 * sin(it * 0.0047)).toFloat() }
        val voice = FloatArray(n * 2); val music = FloatArray(n * 2); var at = 0
        val c = StemCutter(model = { it.copyOf() }) { v, m, k ->
            System.arraycopy(v, 0, voice, at * 2, k * 2); System.arraycopy(m, 0, music, at * 2, k * 2); at += k
        }
        var i = 0
        while (i < n) { val k = minOf(7001, n - i); c.push(song.copyOfRange(i * 2, (i + k) * 2), k); i += k }
        c.finish()
        assertEquals(n, at)
        for (k in 0 until n * 2 step 97) {
            assertEquals(song[k], voice[k] + music[k], 1e-4f)
            // everything below 14.7 kHz went through the model; the lowest rumble never does
            assertEquals("at $k", song[k], voice[k], 0.05f)
        }
    }

    @Test fun `a phone recording at 48 kHz keeps its pitch and length`() {
        val r = Resampler(48_000, 44_100)
        val src = tone(1000.0, 48_000, 48_000)
        val out = ArrayList<Float>(); var i = 0
        while (i < 48_000) { val k = minOf(999, 48_000 - i); r.push(src.copyOfRange(i * 2, (i + k) * 2), k).forEach { out += it }; i += k }
        assertTrue(abs(out.size / 2 - 44_100) < 40)
        val want = tone(1000.0, out.size / 2)
        for (k in 400 until out.size - 400) assertEquals(want[k], out[k], 0.002f)
    }

    private fun notes(hz: (Int) -> Double, frames: Int): ShortArray {
        val l = ArrayList<Short>(); val ear = PitchEar { l += it }
        var phase = 0.0
        for (i in 0 until frames) { phase += 2 * PI * hz(i) / 44_100; ear.push((0.3 * sin(phase) + 0.1 * sin(2 * phase)).toFloat()) }
        return l.toShortArray()
    }

    @Test fun `hears the right note, quarter tones too`() {
        for (hz in listOf(98.0, 220.0, 226.4, 440.0, 880.0)) {
            val got = notes({ hz }, 44_100)
            assertTrue(got.size > 35)
            got.forEach { assertTrue("$hz: $it", abs(it - Melody.cents(hz.toFloat())) <= 12) }
        }
        assertTrue(notes({ 0.0 }, 20_000).all { it.toInt() == 0 })
    }

    private val tune = ShortArray(1200) { if (it % 60 < 45) (1200 + (it / 60) * 217 % 1100).toShort() else 0 }

    @Test fun `the score follows the singing`() {
        assertTrue(SingScore.judge(tune, tune, 0).score >= 95)
        // an octave lower and 160 ms late (wireless headphones) is still the right song
        val low = ShortArray(tune.size) { i -> tune.getOrElse(i - 7) { 0 }.let { if (it > 0) (it - 1100 + 1100 - 1200 + 2400).toShort() else 0 } }
        val late = SingScore.judge(tune, low, 0)
        assertTrue("$late", late.score >= 90 && late.lateMs in 130..200)
        val rnd = Random(3); var n = 1500
        val wild = ShortArray(tune.size) { if (it % 20 == 0) n = 900 + rnd.nextInt(1500); n.toShort() }
        assertTrue(SingScore.judge(tune, wild, 0).score < 35)
        assertEquals(-1, SingScore.judge(tune, ShortArray(tune.size), 0).score)
    }

    @Test fun `the best line is found and a recording may start late`() {
        val lines = listOf(0..299, 300..599, 600..899, 900..1199)
        val sung = ShortArray(900) { i -> val r = tune[i + 300].toInt(); if (r == 0) 0 else if (i in 300..599) r.toShort() else (r + 500).toShort() }
        assertEquals(2, SingScore.judge(tune, sung, 300, lines).bestLine)
    }

    @Test fun `mishearings are tidied`() {
        val raw = shortArrayOf(0, 1500, 1505, 2700, 1502, 1500, 0, 0, 900, 0, 0)
        val t = Melody.tidy(raw)
        assertTrue(abs(t[3] - 1503) < 5)
        assertEquals(0, t[8].toInt())
        assertEquals(100, Melody.apart(2500, 1200)); assertEquals(1300, Melody.beside(2500, 1200))
    }

    @Test fun `the mix never breaks and quiet voices come up`() {
        val m = VoiceMix().also { it.voice = 2f; it.music = 1.2f; it.echo = 1f }
        val out = FloatArray(44_100 * 2)
        m.run(FloatArray(44_100 * 2) { if (it % 200 < 100) 1f else -1f }, null, FloatArray(44_100) { sin(it * 0.05f) }, 3f, 44_100, out)
        assertTrue(out.all { abs(it) <= 1f && !it.isNaN() })
        assertTrue(VoiceMix.levelFor(FloatArray(44_100) { 0.02f * sin(it * 0.05f) }) > 5f)
        assertEquals(1f, VoiceMix.levelFor(FloatArray(44_100)), 0f)
    }

    private val songs = (1..12).map { Song("s$it", "Song name $it", if (it % 2 == 0) "A" else "B", "/x/$it.mp3") }

    @Test fun `every question has one right answer among four`() {
        val g = GuessRules.game(songs, 30, setOf("s3"), Random(5))
        assertEquals(30, g.size)
        g.forEach { r ->
            assertEquals(4, r.choices.toSet().size); assertTrue(r.answer in r.choices)
            assertTrue(r.choices.any { it != r.answer && it.artist == r.answer.artist })
            assertEquals(r.answer.id != "s3", r.sound == GuessRules.Sound.SONG)
        }
        assertTrue(g.zipWithNext().all { (a, b) -> a.answer != b.answer })
        assertTrue(GuessRules.game(songs.take(3), 10, emptySet(), Random(1)).isEmpty())
        assertTrue(GuessRules.points(true, 1f, 0) > GuessRules.points(true, 9f, 0)); assertEquals(0, GuessRules.points(false, 1f, 9))
    }

    @Test fun `asked for in plain words`() {
        assertEquals("studio", Acts.local("عايز اغني الاغنية دي")?.name)
        assertEquals("studio", Acts.local("سجل صوتي")?.name)
        assertEquals("status_video", Acts.local("اعملي حالة واتساب من الأغنية دي")?.name)
        assertEquals("status_video", Acts.local("اعمل ستوري")?.name)
        assertEquals("guess", Acts.local("يلا نلعب")?.value)
        assertEquals("guess", Acts.local("افتح لعبة خمن الاغنية")?.value)
        assertNull(Acts.local("غنيلي أغنية لعمرو دياب")?.takeIf { it.name == "studio" })
    }
}
