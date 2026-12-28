package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.random.Random

/** The listening behind the parts of a song, old recordings, instruments, chords, steps, clips and stories. */
class BigEightTest {

    private fun power(x: FloatArray, from: Int = 0, to: Int = x.size): Double { var s = 0.0; for (i in from until to) s += x[i] * x[i]; return s / (to - from) }

    // ------------------------------------------------------------ parts of a song

    private fun heard(vararg rows: Pair<Char, Int>): TagEar.Heard {
        val k = rows.flatMap { (c, n) -> List(n) { c } }
        fun of(c: Char, yes: Float, no: Float) = FloatArray(k.size) { if (k[it] == c) yes else no }
        return TagEar.Heard(of('s', 0.4f, 0.002f), of('c', 0.8f, 0.001f), of('t', 0.9f, 0.001f))
    }

    @Test fun `a long song falls into introduction, verses, music and applause`() {
        val p = SongMap.parts(heard('m' to 40, 's' to 60, 'm' to 25, 's' to 50, 'c' to 12, 's' to 45, 'm' to 20))
        assertEquals(listOf("INTRO", "SUNG", "MUSIC", "SUNG", "CLAP", "SUNG", "END"), p.map { it.kind.name })
        assertEquals(listOf(1, 2, 3), p.filter { it.kind == SongMap.Kind.SUNG }.map { it.number })
        assertTrue(abs(p[1].from - 40) <= 2)
        assertEquals(p[1].from - 1, SongMap.voiceAt(p))
        assertEquals(p[3].from, SongMap.jump(p, 60, true))
        assertEquals(p[1].from, SongMap.jump(p, p[3].from + 2, false))
        assertEquals(0, SongMap.at(p, 3)); assertEquals(3, SongMap.at(p, p[3].from + 5))
        // the parts follow each other without holes
        for (i in 1 until p.size) assertEquals(p[i - 1].to, p[i].from)
    }

    @Test fun `nothing to choose from when nobody sings or the song is a moment`() {
        assertTrue(SongMap.parts(heard('m' to 200)).isEmpty())
        assertTrue(SongMap.parts(heard('s' to 20)).isEmpty())
        assertNull(SongMap.voiceAt(SongMap.parts(heard('m' to 4, 's' to 100, 'm' to 20))))
    }

    // --------------------------------------------------------------------- steps

    private fun walk(steps: Double, seconds: Int, rough: Double): Float {
        val b = StepBeat(); val r = Random(4)
        for (i in 0 until seconds * 60) {
            val t = i / 60.0; val f = 2 * PI * steps / 60 * t
            // left and right foot differ a little
            val up = 9.81 + rough * (sin(f) + 0.4 * sin(2 * f) + 0.25 * sin(f / 2)) + r.nextDouble(-0.3, 0.3)
            b.push(0.6f, up.toFloat(), 1.1f, (t * 1e9).toLong() + 1)
        }
        return b.steps
    }

    @Test fun `counts walking and running, and nothing while standing`() {
        for (s in listOf(96.0, 112.0, 128.0, 165.0)) assertEquals(s.toFloat(), walk(s, 14, 2.5), 3f)
        assertEquals(0f, walk(110.0, 14, 0.0), 0f)
    }

    @Test fun `a song is only bent as far as it still sounds right`() {
        assertEquals(1.1f, StepBeat.speed(110f, 100f)!!, 0.001f)
        assertEquals(1.0f, StepBeat.speed(160f, 80f)!!, 0.001f)
        assertNull(StepBeat.speed(110f, 80f)); assertNull(StepBeat.speed(0f, 100f))
        var v = 1f; repeat(20) { v = StepBeat.ease(v, 1.15f) }
        assertEquals(1.15f, v, 0.02f)
        assertTrue(StepBeat.ease(1f, 1.2f) - 1f <= 0.021f)
    }

    // ------------------------------------------------------------------ surround

    @Test fun `a sound on the right reaches the right ear first and louder`() {
        fun ears(deg: Float, hz: Double): Pair<Double, Double> {
            val s = Spot(44_100, deg); val l = FloatArray(8000); val r = FloatArray(8000)
            for (i in l.indices) { s.push((0.5 * sin(2 * PI * hz * i / 44_100)).toFloat()); l[i] = s.left; r[i] = s.right }
            return power(l, 2000) to power(r, 2000)
        }
        val (l, r) = ears(90f, 6000.0)
        assertTrue(10 * log10(r / l) > 8)
        val (a, b) = ears(-90f, 6000.0)
        assertEquals(l, b, l * 0.01); assertEquals(r, a, r * 0.01)
        val (c, d) = ears(0f, 1000.0)
        assertEquals(c, d, c * 0.001)
    }

    @Test fun `surround neither swallows the singer nor gets louder than the song`() {
        val s = Surround(44_100); val n = 44_100; val r = Random(1); val out = FloatArray(n * 2); val src = FloatArray(n * 2)
        for (i in 0 until n) {
            val mid = 0.3 * sin(2 * PI * 440 * i / 44_100); val side = 0.12 * r.nextDouble(-1.0, 1.0)
            src[2 * i] = (mid + side).toFloat(); src[2 * i + 1] = (mid - side).toFloat()
            s.push(src[2 * i], src[2 * i + 1]); out[2 * i] = s.left; out[2 * i + 1] = s.right
        }
        val change = 10 * log10(power(out, n) / power(src, n))
        assertTrue("$change dB", abs(change) < 4)
        assertTrue(out.all { abs(it) < 1.5f })
    }

    @Test fun `the mixer gives back the song when nothing is touched, and silence when all is off`() {
        val n = 4096; val r = Random(2)
        val parts = Array(4) { FloatArray(n * 2) { r.nextDouble(-0.1, 0.1).toFloat() } }; val out = FloatArray(n * 2)
        val m = StageMix(4); m.run(parts, n, out)
        for (i in out.indices step 31) assertEquals(parts.map { it[i] }.sum(), out[i], 0.01f)
        m.level.fill(0f)
        repeat(4) { m.run(parts, n, out) }
        assertTrue(power(out) < 1e-6)
    }

    // ------------------------------------------------------------ old recordings

    @Test fun `hiss and scratches go, the music stays`() {
        val rate = 44_100; val n = rate * 8; val r = Random(3)
        val song = FloatArray(n * 2); val bad = FloatArray(n * 2)
        for (i in 0 until n) {
            // notes with an end, so there are moments with only hiss
            val e = if ((i / (rate / 2)) % 3 == 2) 0.0 else 1.0
            val v = e * 0.25 * (sin(2 * PI * 330 * i / rate) + 0.5 * sin(2 * PI * 660 * i / rate))
            for (c in 0..1) { song[2 * i + c] = v.toFloat(); bad[2 * i + c] = (v + r.nextDouble(-0.02, 0.02)).toFloat() }
        }
        repeat(24) { k -> val at = rate / 3 + k * rate / 4; for (j in 0 until 6) for (c in 0..1) bad[2 * (at + j) + c] += if (j % 2 == 0) 0.6f else -0.5f }
        val ear = OldSound.Listen(rate); ear.push(bad, n)
        val out = FloatArray(n * 2); var at = 0
        val c = OldSound.Clean(rate, ear.learned(), OldSound.Strength.NORMAL) { b, k -> System.arraycopy(b, 0, out, at * 2, k * 2); at += k }
        var i = 0; while (i < n) { val k = minOf(5000, n - i); c.push(bad.copyOfRange(2 * i, 2 * (i + k)), k); i += k }
        c.finish()
        assertEquals(n, at)
        fun off(x: FloatArray) = power(FloatArray(n * 2) { x[it] - song[it] }, rate, n * 2 - rate)
        val gain = 10 * log10(off(bad) / off(out))
        assertTrue("only $gain dB better", gain > 6)
        assertTrue(abs(10 * log10(power(out) / power(song))) < 1.5)
    }

    // --------------------------------------------------------------- instruments

    @Test fun `every kind of cut gives the song back whole`() {
        for (cut in listOf(StemCutter.Cut.DRUMS, StemCutter.Cut.BASS)) {
            val n = 330_000; val song = FloatArray(n * 2) { (0.3 * sin(it * 0.031) + 0.2 * sin(it * 0.0047)).toFloat() }
            val a = FloatArray(n * 2); val b = FloatArray(n * 2); var at = 0
            val c = StemCutter(cut, { it.copyOf() }) { v, m, k -> System.arraycopy(v, 0, a, at * 2, k * 2); System.arraycopy(m, 0, b, at * 2, k * 2); at += k }
            var i = 0; while (i < n) { val k = minOf(8192, n - i); c.push(song.copyOfRange(i * 2, (i + k) * 2), k); i += k }
            c.finish()
            assertEquals(cut.name, n, at)
            for (k in 0 until n * 2 step 101) assertEquals(cut.name, song[k], a[k] + b[k], 1e-3f)
        }
    }

    // ------------------------------------------------------------ chords and maqam

    @Test fun `chords are named and moved`() {
        val am = Chords.Chord(0, 1000, 9, Chords.Kind.MINOR); val none = Chords.Chord(0, 1000, -1)
        assertEquals("Am", Chords.name(am)); assertEquals("Bm", Chords.name(am, 2)); assertEquals("–", Chords.name(none))
        val l = listOf(am, am.copy(fromMs = 1000, toMs = 2000, root = 0, kind = Chords.Kind.MAJOR), am.copy(fromMs = 2000, toMs = 3000))
        assertEquals(0, Chords.at(l, 0)); assertEquals(1, Chords.at(l, 1500)); assertEquals(2, Chords.at(l, 9000))
        // B flat minor, E flat minor: hard to hold; the move makes them easy ones
        val hard = listOf(10, 3, 10, 5).mapIndexed { i, r -> Chords.Chord(i * 1000, i * 1000 + 1000, r, Chords.Kind.MINOR) }
        val move = Chords.easier(hard)
        assertTrue(hard.map { Chords.name(it, move) }.toString(), hard.all { Chords.name(it, move) in setOf("Am", "Em", "Dm", "Bm") })
    }

    @Test fun `a melody in bayati is not taken for a minor scale`() {
        val r = Random(5)
        for (kind in listOf(Maqam.Kind.BAYATI, Maqam.Kind.RAST, Maqam.Kind.HIJAZ, Maqam.Kind.NAHAWAND)) {
            val home = 200 + 1200                                        // B, above the 55 Hz the ear counts from
            val tune = ArrayList<Short>(); var at = 0
            repeat(60) { p ->
                repeat(6) { at = (at + r.nextInt(-2, 3)).coerceIn(0, 6); repeat(12) { tune += (home + kind.steps[at] + r.nextInt(-10, 11)).toShort() } }
                // every phrase comes home
                at = 0; repeat(30) { tune += (home + r.nextInt(-8, 9)).toShort() }
                if (p % 5 == 0) repeat(8) { tune += (home + kind.second).toShort() }
                repeat(15) { tune += 0.toShort() }
            }
            val g = Maqam.ofMelody(tune.toShortArray())
            assertNotNull(g)
            assertEquals(kind, g!!.kind); assertEquals(11, g.note)
        }
        assertNull(Maqam.ofMelody(ShortArray(3000)))
    }

    // --------------------------------------------------------------------- clips

    private fun v(id: String, title: String, channel: String, s: Int) = ClipPick.Found(id, title, channel, s)

    @Test fun `the real clip wins over still pictures, concerts and other songs`() {
        val l = listOf(
            v("aud", "Amr Diab - Tamally Maak (Audio)", "Amr Diab - Topic", 268), v("lyr", "عمرو دياب - تملي معاك | كلمات", "Lyrics", 268),
            v("live", "Amr Diab - Tamally Maak Live Concert", "Amr Diab", 330), v("clip", "Amr Diab - Tamally Maak (Official Video)", "Amr Diab", 290),
            v("else", "Amr Diab - Nour El Ein (Official Video)", "Amr Diab", 270)
        )
        assertEquals("clip", ClipPick.ranked("Tamally Maak", "Amr Diab", 268, l).first().vid)
        assertFalse("else" in ClipPick.ranked("Tamally Maak", "Amr Diab", 268, l).map { it.vid })
        assertTrue(ClipPick.sure(l[3])); assertFalse(ClipPick.sure(l[0])); assertFalse(ClipPick.sure(null))
        assertTrue(ClipPick.ranked("Something Else", "Nobody", 200, l).isEmpty())
    }

    @Test fun `takes the sharpest file within the limit`() {
        fun f(h: Int, mp4: Boolean = true) = ClipPick.File("https://x/$h", h, mp4, true)
        assertEquals(720, ClipPick.best(listOf(f(360), f(1080), f(720), f(720, false)), 720)!!.height)
        assertEquals(1080, ClipPick.best(listOf(f(1080)), 480)!!.height)
        assertNull(ClipPick.best(emptyList(), 720))
        assertTrue(ClipPick.inStep(200_000, 202_000)); assertFalse(ClipPick.inStep(200_000, 230_000)); assertFalse(ClipPick.inStep(0, 100))
    }

    // ------------------------------------------------------------------- stories

    private val page = """
        أم كلثوم (30 ديسمبر 1898 - 3 فبراير 1975) مغنية وممثلة مصرية، وواحدة من أشهر مغنيات القرن العشرين.
        == النشأة ==
        ولدت في قرية طماي الزهايرة بمركز السنبلاوين في محافظة الدقهلية. تعلمت الغناء من والدها في سن صغيرة. انتقلت إلى القاهرة سنة 1922 وبدأت شهرتها.
        == الألبومات ==
        ألبوم أول طويل جدا لا يصلح للقراءة في حلقة إذاعية أبدا.
        == العمل مع الملحنين ==
        لحن لها رياض السنباطي أشهر قصائدها، ومنها الأطلال. ثم التقت محمد عبد الوهاب في أغنية إنت عمري سنة 1964. كانت حفلاتها تذاع في أول خميس من كل شهر.
        == المراجع ==
        كتاب عن حياتها صدر في القاهرة وفيه كلام كثير لا يهم المستمع هنا.
    """.trimIndent()

    @Test fun `the page is read without its lists and sources`() {
        val t = StoryPlan.tidy(page)
        assertTrue("القاهرة سنة 1922" in t); assertFalse("==" in t); assertFalse("إذاعية" in t); assertFalse("كتاب عن حياتها" in t); assertFalse("(" in t)
        val b = StoryPlan.plain(t, "أم كلثوم", listOf("الأطلال", "إنت عمري"))
        assertEquals(listOf(0, 1, -1), b.map { it.song })
        assertTrue(b.first().say.startsWith("معاكم طرب")); assertTrue("نسمع الأطلال" in b.first().say)
        assertTrue(StoryPlan.plain("جملة واحدة قصيرة هنا.", "حد", listOf("أغنية")).isEmpty())
    }

    @Test fun `a year the page doesn't know is thrown out`() {
        val t = StoryPlan.tidy(page)
        val said = """Here: {"parts":[{"say":"راحت القاهرة سنة ١٩٢٢ وابتدت الحكاية من هناك. وفي سنة 1931 كسبت جايزة كبيرة جدا.","song":1},{"say":"وبعدها قابلت عبد الوهاب في أغنية إنت عمري سنة 1964.","song":1},{"say":"ودي كانت حكاية أم كلثوم، نشوفكم على خير.","song":0}]}"""
        val b = StoryPlan.read(said, t, 2)!!
        assertEquals(listOf(0, -1, -1), b.map { it.song })
        assertTrue("١٩٢٢" in b[0].say); assertFalse("1931" in b[0].say)
        assertNull(StoryPlan.read("sorry", t, 2)); assertNull(StoryPlan.read("""{"parts":[]}""", t, 2))
    }

    @Test fun `songs come in under the last words and leave under the next`() {
        val p = StoryPlan.lay(listOf(20_000, 25_000, 8_000), listOf(0, 1, -1))
        val voices = p.filter { it.voice }; val songs = p.filter { !it.voice }
        assertEquals(3, voices.size); assertEquals(2, songs.size)
        for (i in 0..1) {
            assertTrue(songs[i].from < voices[i].to); assertTrue(songs[i].to > voices[i + 1].from)
            // never loud while somebody talks
            for (ms in songs[i].from..songs[i].to step 100) if (voices.any { ms in it.from until it.to - 100 }) assertTrue(songs[i].gain(ms - songs[i].from) <= 0.45f)
            assertEquals(1f, songs[i].gain(10_000), 0f); assertEquals(0f, songs[i].gain(StoryPlan.CLIP), 0f)
        }
        for (i in 1 until voices.size) assertTrue(voices[i].from > voices[i - 1].to)
    }

    // ------------------------------------------------------------- spoken requests

    @Test fun `the new requests are understood from the words`() {
        fun one(s: String) = Acts.local(s)
        assertEquals("clip", one("شغل الكليب")?.name)
        assertEquals("clip", one("play the music video")?.name)
        assertEquals("skip_intro", one("فوت المقدمة")?.name)
        assertEquals("chords", one("هات الكوردات")?.name)
        assertEquals("next_part", one("الكوبليه اللي بعده")?.name)
        assertEquals("clean_recording", one("نضف الأغنية دي")?.name)
        assertEquals("story", one("احكيلي حكاية أم كلثوم")?.name)
        assertEquals("ام كلثوم", AskRules.fold(one("احكيلي حكاية أم كلثوم")!!.artist))
        // what a song is about stays a question about the song
        assertEquals("song_info", one("قصة الأغنية دي")?.name)
    }
}
