package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Where the beats of a piece of music are, and which of them is the "one". The listening is
 * done by a small trained network ("Beat This!" of JKU Linz, MIT licence); this makes the
 * picture it wants and turns its answer into an even row of beats. Pure; tested.
 */
object BeatEar {
    const val RATE = 22_050
    const val BANDS = 128
    /** Picture columns a second. */
    const val FPS = 50
    /** Columns the network looks at together: fifteen seconds, a third of the memory it was trained with. */
    const val WINDOW = 750
    private const val N = 1024; private const val HOP = 441; private const val EDGE = 6

    /** [at] = beats in ms from the start of the piece; every fourth one from [one] opens a bar. [steady] 0..1. */
    class Beats(val at: DoubleArray, val one: Int, val bpm: Double, val steady: Float)

    /** The network: [WINDOW] x [BANDS] numbers in, the chance of a beat and of a "one" for each column out. */
    fun interface Net { fun look(picture: FloatArray): Pair<FloatArray, FloatArray> }

    /** [pcm] = [RATE] mono (plain average of left and right). Null when there is no beat to dance to. */
    fun listen(pcm: FloatArray, net: Net, stop: () -> Boolean = { false }): Beats? {
        val n = pcm.size / HOP + 1
        if (n < 8 * FPS) return null
        val pic = picture(pcm, n)
        val beat = FloatArray(n) { -9f }; val one = FloatArray(n) { -9f }
        var a = -EDGE
        while (a < n - EDGE) {
            if (stop()) return null
            val part = FloatArray(WINDOW * BANDS)
            val from = max(0, a); val to = min(n, a + WINDOW)
            System.arraycopy(pic, from * BANDS, part, (from - a) * BANDS, (to - from) * BANDS)
            val (b, d) = net.look(part)
            for (t in max(0, a + EDGE) until min(n, a + WINDOW - EDGE)) { beat[t] = b[t - a]; one[t] = d[t - a] }
            a += WINDOW - 2 * EDGE
        }
        return row(beat, one)
    }

    /** How strong the music is at each beat of [b]. */
    fun loud(pcm: FloatArray, b: Beats) = FloatArray(b.at.size) { k ->
        val from = (b.at[k] * RATE / 1000).toInt().coerceIn(0, pcm.size); val to = ((b.at.getOrNull(k + 1) ?: (b.at[k] + 60_000 / b.bpm)) * RATE / 1000).toInt().coerceIn(from, pcm.size)
        var s = 0.0; for (i in from until to) s += pcm[i] * pcm[i]
        if (to > from) sqrt(s / (to - from)).toFloat() else 0f
    }

    // ---------------------------------------------------------------- the picture

    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private fun toMel(hz: Double) = if (hz >= 1000) 15 + ln(hz / 1000) / (ln(6.4) / 27) else hz * 3 / 200
    private fun toHz(m: Double) = if (m >= 15) 1000 * exp(ln(6.4) / 27 * (m - 15)) else m * 200 / 3
    private val first = IntArray(BANDS)
    private val bank: Array<FloatArray> = toMel(30.0).let { lo ->
        val d = (toMel(11_000.0) - lo) / (BANDS + 1)
        Array(BANDS) { b ->
            val l = toHz(lo + b * d); val c = toHz(lo + (b + 1) * d); val r = toHz(lo + (b + 2) * d)
            val w = FloatArray(N / 2 + 1) { k -> val f = k * RATE.toDouble() / N; max(0.0, min((f - l) / (c - l), (r - f) / (r - c))).toFloat() }
            val a = w.indexOfFirst { it > 0 }.coerceAtLeast(0); first[b] = a
            w.copyOfRange(a, w.indexOfLast { it > 0 }.coerceAtLeast(a) + 1)
        }
    }

    private fun picture(pcm: FloatArray, n: Int): FloatArray {
        val out = FloatArray(n * BANDS); val fft = Fft(N)
        val re = FloatArray(N); val im = FloatArray(N); val mag = FloatArray(N / 2 + 1); val scale = 1f / sqrt(N.toFloat())
        for (t in 0 until n) {
            for (i in 0 until N) {
                var k = t * HOP + i - N / 2
                if (k < 0) k = -k
                if (k >= pcm.size) k = 2 * pcm.size - 2 - k
                re[i] = pcm[k.coerceIn(0, pcm.size - 1)] * window[i]; im[i] = 0f
            }
            fft.run(re, im)
            for (k in mag.indices) mag[k] = sqrt(re[k] * re[k] + im[k] * im[k]) * scale
            for (b in 0 until BANDS) { var s = 0f; val w = bank[b]; val a = first[b]; for (k in w.indices) s += w[k] * mag[a + k]; out[t * BANDS + b] = ln(1 + 1000 * s) }
        }
        return out
    }

    // ---------------------------------------------------------------- the row of beats

    private fun chance(x: Float) = 1f / (1f + exp(-x))

    /** An even row through the network's guesses: it may bend with the drummer but never skips or doubles. */
    internal fun row(beat: FloatArray, one: FloatArray): Beats? {
        val n = beat.size; val p = FloatArray(n) { chance(beat[it]) }
        val peaks = (0 until n).filter { t -> p[t] > 0.5f && (max(0, t - 3)..min(n - 1, t + 3)).all { p[it] <= p[t] } }
        if (peaks.size < n / FPS / 2) return null
        val gaps = peaks.zipWithNext { a, b -> b - a }.filter { it in 14..75 }.sorted()
        if (gaps.size < 8) return null
        var gap = gaps[gaps.size / 2].toDouble()
        // the columns are 20 ms wide; the average around the middle is finer than that
        gap = gaps.filter { abs(it - gap) <= 2 }.average()

        val best = FloatArray(n); val from = IntArray(n) { -1 }
        for (t in 0 until n) {
            var top = 0f
            for (k in max(0, t - (gap * 1.6).toInt())..t - (gap * 0.6).roundToInt()) {
                val off = ln((t - k) / gap).toFloat()
                val v = best[k] - 60 * off * off
                if (v > top) { top = v; from[t] = k }
            }
            best[t] = top + p[t] - 0.05f
        }
        var t = (max(0, n - (gap * 1.5).toInt()) until n).maxByOrNull { best[it] }!!
        val rows = ArrayList<Int>(); while (t >= 0) { rows += t; t = from[t] }
        rows.reverse()
        // finer than a column, from how the chance leans to one side
        var at = rows.map { i ->
            val l = p[max(0, i - 1)]; val r = p[min(n - 1, i + 1)]; val bend = l - 2 * p[i] + r
            (i + if (bend < -1e-3f) (0.5f * (l - r) / bend).coerceIn(-0.5f, 0.5f) else 0f) * 1000.0 / FPS
        }
        val ones = rows.map { i -> (max(0, i - 2)..min(n - 1, i + 2)).maxOf { chance(one[it]) } }
        fun phase(o: List<Float>, m: Int) = (0 until m).maxByOrNull { k -> var s = 0f; for (i in k until o.size step m) s += o[i]; s / ((o.size - k + m - 1) / m).coerceAtLeast(1) }!!
        var first = phase(ones, 4)
        var bpm = 60.0 * FPS / gap
        // the same song can be counted slow or fast; one common way of counting lets songs meet
        if (bpm < SLOW) { at = at.zipWithNext().flatMap { (a, b) -> listOf(a, (a + b) / 2) } + at.last(); first = phase(ones, 2) * 2; bpm *= 2 }
        else if (bpm >= FAST) { val o = first % 2; at = at.filterIndexed { i, _ -> i % 2 == o }; first = phase(ones.filterIndexed { i, _ -> i % 2 == o }, 4); bpm /= 2 }
        val hit = rows.count { p[it] > 0.4f }.toFloat() / rows.size
        val even = at.zipWithNext { a, b -> b - a }.let { g -> g.count { abs(it - 60_000 / bpm) < 60_000 / bpm * 0.08 }.toFloat() / g.size }
        return Beats(smooth(at.toDoubleArray()), first, bpm, hit * even)
    }

    /** Evens out the few milliseconds by which each beat is misheard. */
    private fun smooth(at: DoubleArray) = DoubleArray(at.size) { i ->
        val k = min(min(i, at.size - 1 - i), 4)
        // a straight line through the neighbours, which a steady drummer keeps to
        var s = 0.0; for (j in i - k..i + k) s += at[j]
        s / (2 * k + 1)
    }

    const val SLOW = 78.0; const val FAST = 156.0
}
