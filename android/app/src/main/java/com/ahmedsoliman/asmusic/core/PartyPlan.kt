package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What a DJ decides before the party: which part of every song, in which order, at which
 * speed, and how each one hands over to the next. Everything is counted in beats, so the
 * songs lie on each other bar for bar. Pure; tested.
 */
object PartyPlan {

    /** What is known about a song. [loud] = how strong each beat is. [apart] = the notes it is made of ([KeyFit.colour]), only when the studio has its singer apart. */
    class Track(val id: String, val beats: BeatEar.Beats, val loud: FloatArray, val apart: FloatArray? = null)

    enum class How {
        /** On the same beat, the bass changing hands in the middle. */ BLEND,
        /** The old singer goes on over the new music for a while. */ SINGER,
        /** Too far apart in speed: the new one starts on the next beat. */ CUT
    }
    class Join(val how: How, val beats: Int)
    /** Beats [first] until [first]+[count] of [track]; [into] = how it hands over, null for the last one. */
    class Part(val track: Track, val first: Int, val count: Int, val into: Join?)

    const val BLEND = 16; const val SINGER = 32
    /** More than this and the music sounds rushed or sleepy. */
    private const val FAR = 0.13

    /** Nobody can dance to it: a song without a steady beat stays out. */
    fun danceable(b: BeatEar.Beats?) = b != null && b.steady >= 0.5f && b.at.size >= 64

    /** Slow ones first, the speed rising through the evening. */
    fun order(tracks: List<Track>): List<Track> = tracks.sortedBy { it.beats.bpm }

    fun join(a: Track, b: Track): Join = when {
        abs(ln(b.beats.bpm / a.beats.bpm)) > FAR -> Join(How.CUT, 0)
        a.apart != null && b.apart != null && KeyFit.near(a.apart, b.apart) -> Join(How.SINGER, SINGER)
        else -> Join(How.BLEND, BLEND)
    }

    /** [seconds] = how long each song is heard by itself, about. */
    fun plan(tracks: List<Track>, seconds: Int): List<Part> {
        val joins = tracks.zipWithNext { a, b -> join(a, b) }
        return tracks.mapIndexed { i, t ->
            val before = joins.getOrNull(i - 1); val into = joins.getOrNull(i)
            val lead = before?.beats ?: 0
            val alone = (seconds * t.beats.bpm / 60 / 16).roundToInt().coerceAtLeast(2) * 16
            val most = (t.beats.at.size - 2 - t.beats.one) / 4 * 4
            val count = min(lead + alone + (into?.beats ?: 0), most)
            Part(t, best(t, count, lead), count, into)
        }
    }

    /** The bar to start on: where the song is at its strongest, ideally coming in just as the last one leaves. */
    internal fun best(t: Track, count: Int, lead: Int): Int {
        val l = t.loud; val n = t.beats.at.size
        fun mean(a: Int, b: Int): Float { var s = 0f; var k = 0; for (i in max(0, a) until min(l.size, b)) { s += l[i]; k++ }; return if (k == 0) 0f else s / k }
        var top = -1f; var at = t.beats.one
        var k = t.beats.one
        while (k + count < n) {
            val v = mean(k, k + count) + 0.35f * (mean(k + lead, k + lead + 8) - mean(k + lead - 8, k + lead)).coerceAtLeast(0f)
            // of two equally good places the earlier one: that is where people know the song from
            if (v > top * 1.05f) { top = v; at = k }
            k += 4
        }
        return at
    }

    /** When each beat of the party sounds. */
    class Clock(/** ms. */ val beats: DoubleArray, /** The party's beat on which each part begins. */ val start: IntArray)

    fun clock(parts: List<Part>): Clock {
        val start = IntArray(parts.size)
        for (i in 1 until parts.size) start[i] = start[i - 1] + parts[i - 1].count - parts[i - 1].into!!.beats
        val total = if (parts.isEmpty()) 0 else start.last() + parts.last().count
        val bpm = DoubleArray(total + 1)
        parts.forEachIndexed { i, p ->
            val own = p.track.beats.bpm
            fun meet(a: Part, b: Part) = if (a.into!!.how == How.CUT) null else sqrt(a.track.beats.bpm * b.track.beats.bpm)
            val x = parts.getOrNull(i - 1); val y = parts.getOrNull(i + 1)
            val lead = x?.into?.beats ?: 0; val out = p.count - (p.into?.beats ?: 0)
            val a = x?.let { meet(it, p) } ?: own; val b = y?.let { meet(p, it) } ?: own
            for (j in lead until p.count) {
                // from the shared speed to the song's own within four bars, and back before the next
                val u = ((j - lead) / GLIDE).coerceIn(0.0, 1.0); val v = ((out - j) / GLIDE).coerceIn(0.0, 1.0)
                bpm[start[i] + j] = own + (a - own) * (1 - u) + (b - own) * (1 - v)
            }
            if (i == 0 || lead == 0) return@forEachIndexed
            for (j in 0 until lead) bpm[start[i] + j] = a
        }
        val at = DoubleArray(total + 1)
        for (k in 0 until total) at[k + 1] = at[k] + 60_000 / bpm[k]
        return Clock(at, start)
    }
    private const val GLIDE = 16.0

    /** Straight lines between pairs of moments, going on at both ends. */
    class Line(private val x: DoubleArray, private val y: DoubleArray) {
        private var i = 0
        operator fun invoke(v: Double): Double {
            while (i < x.size - 2 && v >= x[i + 1]) i++
            while (i > 0 && v < x[i]) i--
            return y[i] + (y[i + 1] - y[i]) * (v - x[i]) / (x[i + 1] - x[i])
        }
    }

    /** Volume of the four strands of a song: treble and bass of the music, the singer. */
    class Gains(var high: Float = 1f, var low: Float = 1f, var voice: Float = 1f)

    private fun step(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /** The gains of [p] at its beat [j]; [from] = how the one before handed over. */
    fun gains(p: Part, from: Join?, j: Float, g: Gains) {
        g.high = 1f; g.low = 1f; g.voice = 1f
        if (from != null && from.beats > 0 && j < from.beats) {
            val f = j / from.beats
            if (from.how == How.SINGER) { g.high = step(f / 0.25f); g.low = step((f - 0.2f) / 0.08f); g.voice = step((f - 0.84f) / 0.14f) }
            else { g.high = sin(PI.toFloat() / 2 * (f / 0.6f).coerceIn(0f, 1f)); g.low = step((f - 0.45f) / 0.1f); g.voice = g.high }
        } else if (j < 0) { g.high = 0f; g.low = 0f; g.voice = 0f }
        val to = p.into
        if (to == null) {
            // the end of the party
            val f = 1f - step((j - (p.count - 8)) / 8f); g.high *= f; g.low *= f; g.voice *= f
        } else if (to.how == How.CUT) {
            val f = 1f - step((j - p.count) / 1.5f); g.high *= f; g.low *= 1f - step((j - p.count) / 0.25f); g.voice *= f
        } else if (j >= p.count - to.beats) {
            val f = (j - (p.count - to.beats)) / to.beats
            if (to.how == How.SINGER) { g.high *= 1 - step((f - 0.05f) / 0.3f); g.low *= 1 - step((f - 0.2f) / 0.08f); g.voice *= 1 - step((f - 0.8f) / 0.18f) }
            else { val o = cos(PI.toFloat() / 2 * ((f - 0.4f) / 0.6f).coerceIn(0f, 1f)); g.high *= o; g.low *= 1 - step((f - 0.45f) / 0.1f); g.voice *= o }
        }
    }
}

/** Which key change lets one singer fit another one's music. Pure; tested. */
object KeyFit {
    private const val UNIT = 20; private const val OCT = 60; private const val N = 16_384

    /**
     * Which notes a song is made of: how strong each fifth of a semitone of the octave is, over
     * the whole sound ([BeatEar.RATE] mono). In our tests the two halves of a song agreed on the
     * key for 109 of 110 songs this way; with only the singer's notes it was half of them.
     */
    fun colour(pcm: FloatArray): FloatArray {
        val fft = Fft(N); val h = FloatArray(OCT); val re = FloatArray(N); val im = FloatArray(N); val m = FloatArray(N / 2)
        val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
        var t = 0
        while (t + N <= pcm.size) {
            for (i in 0 until N) { re[i] = pcm[t + i] * win[i]; im[i] = 0f }
            fft.run(re, im)
            for (k in m.indices) m[k] = sqrt(re[k] * re[k] + im[k] * im[k])
            val f = FloatArray(OCT); var top = 1e-6f
            for (k in 100 * N / BeatEar.RATE..5000 * N / BeatEar.RATE) if (m[k] > m[k - 1] && m[k] >= m[k + 1]) {
                // the exact place of the peak between two lines
                val a = ln(m[k - 1] + 1e-9f); val b = ln(m[k] + 1e-9f); val c = ln(m[k + 1] + 1e-9f)
                val d = (0.5f * (a - c) / (a - 2 * b + c)).coerceIn(-0.5f, 0.5f)
                val bin = (1200 * ln((k + d) * BeatEar.RATE / N / 55.0) / ln(2.0) / UNIT).roundToInt()
                for (e in -2..2) f[Math.floorMod(bin + e, OCT)] += sqrt(m[k]) * (1 - abs(e) / 3f)
            }
            for (v in f) top = max(top, v)
            if (top > 1e-5f) for (i in h.indices) h[i] += f[i] / top
            t += N / 2
        }
        val mid = h.average().toFloat(); for (i in h.indices) h[i] -= mid
        val e = sqrt(h.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-6f); for (i in h.indices) h[i] /= e
        return h
    }

    private fun fits(a: FloatArray, b: FloatArray, shift: Int): Float { var s = 0f; for (i in 0 until OCT) s += a[i] * b[Math.floorMod(i + shift, OCT)]; return s }

    /** Cents by which a singer from the song [a] should move to sing with the song [b], at most half an octave. */
    fun shift(a: FloatArray, b: FloatArray): Int =
        // a small change sounds more natural, so a big one has to be worth it
        (-OCT / 2 until OCT / 2).maxByOrNull { fits(a, b, it) - abs(it) * 0.008f }!! * UNIT

    /** They can sound together as they are. */
    fun near(a: FloatArray, b: FloatArray): Boolean = abs(shift(a, b)) <= 2 * UNIT && (-2..2).maxOf { fits(a, b, it) } > 0.5f
}

/** One singer over the music of another song. Pure; tested. */
object MashPlan {
    /** [ratio] = beats of the music for every beat of the singer. [speed] = how much faster the singer gets (1 = unchanged). */
    class Plan(val ratio: Double, val speed: Double, val a: Int, val b: Int)

    /** The beat of the bar on which the singing begins. */
    fun entry(b: BeatEar.Beats, voice: ShortArray): Int {
        val span = Melody.frameAt(4000)
        var sung = 0; var at = -1
        for (i in voice.indices) {
            if (voice[i] > 0) sung++
            if (i >= span && voice[i - span] > 0) sung--
            if (i >= span && sung > span * 0.45f) { at = (i - span until i).first { voice[it] > 0 }; break }
        }
        val ms = if (at < 0) 0.0 else at * PitchEar.HOP_MS.toDouble()
        var k = b.one
        while (k + 4 < b.at.size && b.at[k + 4] <= ms + 120) k += 4
        return k
    }

    fun make(singer: BeatEar.Beats, singing: ShortArray, music: BeatEar.Beats, musicVoice: ShortArray): Plan {
        val ratio = listOf(0.5, 1.0, 2.0).minByOrNull { abs(ln(music.bpm / it / singer.bpm)) }!!
        return Plan(ratio, music.bpm / ratio / singer.bpm, entry(singer, singing), entry(music, musicVoice))
    }

    /** Moment of the music (ms) → moment of the singer (ms). [later] moves the singer by whole bars. */
    fun line(p: Plan, singer: BeatEar.Beats, music: BeatEar.Beats, later: Int): PartyPlan.Line {
        val x = ArrayList<Double>(); val y = ArrayList<Double>()
        for (k in singer.at.indices) {
            val m = p.b + later * 4 + (k - p.a) * p.ratio
            if (m < 0 || m > music.at.size - 1) continue
            val i = min(m.toInt(), music.at.size - 2)
            x += music.at[i] + (music.at[i + 1] - music.at[i]) * (m - i); y += singer.at[k]
        }
        if (x.size < 2) return PartyPlan.Line(doubleArrayOf(0.0, 1.0), doubleArrayOf(-1e9, -1e9 + 1))
        return PartyPlan.Line(x.toDoubleArray(), y.toDoubleArray())
    }
}

/** Mixes the planned party. [open] gives a song from a moment (ms) on, with two channels, or four when music and singer are apart. Pure; tested. */
class PartyDesk(private val parts: List<PartyPlan.Part>, private val open: (PartyPlan.Track, Double) -> Tape) {
    private val clock = PartyPlan.clock(parts)
    val lengthMs = clock.beats.lastOrNull() ?: 0.0
    /** When each song takes over, for the list. */
    val starts = parts.indices.map { i -> clock.beats[min(clock.beats.size - 1, clock.start[i] + (parts.getOrNull(i - 1)?.into?.beats ?: 0) / 2)].toLong() }

    private inner class Deck(val i: Int) {
        val p = parts[i]; val from = parts.getOrNull(i - 1)?.into
        val begin = clock.beats[clock.start[i]]
        val end = clock.beats[min(clock.beats.size - 1, clock.start[i] + p.count + if (p.into?.how == PartyPlan.How.CUT) 2 else 0)]
        private val x = DoubleArray(min(p.count + 3, clock.beats.size - clock.start[i])) { clock.beats[clock.start[i] + it] }
        private val src = PartyPlan.Line(x, DoubleArray(x.size) { val b = p.track.beats.at; val k = p.first + it; if (k < b.size) b[k] else b.last() + (k - b.size + 1) * 60_000 / p.track.beats.bpm })
        private val zero = max(0.0, p.track.beats.at[p.first] - 100)
        val tape = open(p.track, zero)
        private val offset = begin * PER_MS
        val sound = Stretch(tape) { o -> (src((o + offset) / PER_MS) - zero) * PER_MS }
        private val beat = PartyPlan.Line(x, DoubleArray(x.size) { it.toDouble() })
        fun beatAt(ms: Double) = beat(ms).toFloat()
        val level = p.track.loud.let { l -> var s = 0.0; var n = 0; for (k in p.first until min(l.size, p.first + p.count)) { s += l[k] * l[k]; n++ }; (0.17 / sqrt(s / max(1, n)).coerceAtLeast(0.02)).toFloat().coerceIn(0.4f, 2.5f) }
        val low = Array(2) { Low() }
        val buf = FloatArray(BLOCK * tape.channels)
        fun close() { (tape as? java.io.Closeable)?.close() }
    }

    /** Fourth-order low-pass around 170 Hz: the part of the sound that only one song may have at a time. */
    private class Low {
        private val a = (1 - kotlin.math.exp(-2 * PI * 170 / StemCutter.RATE)).toFloat()
        private var x1 = 0f; private var x2 = 0f; private var x3 = 0f; private var x4 = 0f
        fun run(x: Float): Float { x1 += a * (x - x1); x2 += a * (x1 - x2); x3 += a * (x2 - x3); x4 += a * (x3 - x4); return x4 }
    }

    /** [sink] gets interleaved stereo. Returns false when [stop] ended it. */
    fun render(stop: () -> Boolean, progress: (Float) -> Unit, sink: (FloatArray, Int) -> Unit): Boolean {
        val total = (lengthMs * PER_MS).toLong(); val out = FloatArray(BLOCK * 2)
        val on = ArrayList<Deck>(); var next = 0; var at = 0L
        val g = PartyPlan.Gains(); val h = PartyPlan.Gains()
        try {
            while (at < total) {
                if (stop()) return false
                val ms = at / PER_MS
                out.fill(0f)
                val n = min(BLOCK.toLong(), total - at).toInt()
                on.removeAll { d -> (ms >= d.end).also { if (it) d.close() } }
                while (next < parts.size && clock.beats[clock.start[next]] < ms + n / PER_MS) on += Deck(next++)
                for (d in on) {
                    // the song starts inside this block
                    val skip = ((d.begin - ms) * PER_MS).toInt().coerceIn(0, n)
                    d.sound.read(d.buf, n - skip)
                    PartyPlan.gains(d.p, d.from, d.beatAt(max(ms, d.begin)), g); PartyPlan.gains(d.p, d.from, d.beatAt(ms + n / PER_MS), h)
                    val ch = d.tape.channels
                    for (i in 0 until n - skip) {
                        val t = i.toFloat() / n
                        val hi = (g.high + (h.high - g.high) * t) * d.level; val lo = (g.low + (h.low - g.low) * t) * d.level; val vo = (g.voice + (h.voice - g.voice) * t) * d.level
                        for (c in 0..1) {
                            val x = d.buf[i * ch + c]; val l = d.low[c].run(x)
                            var y = l * lo + (x - l) * hi
                            if (ch == 4) y += d.buf[i * ch + 2 + c] * vo
                            out[(i + skip) * 2 + c] += y
                        }
                    }
                }
                for (i in 0 until n * 2) out[i] = VoiceMix.soft(out[i])
                sink(out, n); at += n
                if (at / BLOCK % 40 == 0L) progress(at.toFloat() / total)
            }
            return true
        } finally { on.forEach { it.close() } }
    }

    companion object { private const val BLOCK = 1024; const val PER_MS = StemCutter.RATE / 1000.0 }
}
