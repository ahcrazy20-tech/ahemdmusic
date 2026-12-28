package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Cleans an old recording: takes out the crackle, learns what the hiss alone sounds like and
 * lowers it under the music, removes the rumble of the machine and gives the voice its
 * presence back. No guessing of notes that aren't there: everything that is heard afterwards
 * was in the recording. Two passes over the song: [Listen] first, then [Clean]. Pure; tested.
 */
object OldSound {
    /** [floor] = how far the hiss may go down (dB), [lift] = how much brighter the voice gets (dB). */
    enum class Strength(val floor: Float, val lift: Float) { SOFT(-9f, 1.5f), NORMAL(-15f, 2.5f), STRONG(-22f, 3.5f) }

    private const val N = 2048; private const val HOP = N / 4; private const val HALF = N / 2 + 1

    /** What the first pass learned. [hiss] = its power in every frequency, [level] = how loud the song is, [noisy] = music over hiss, in dB. */
    class Learned(val hiss: FloatArray, val clicks: Float, val noisy: Float, val peak: Float)

    /** The first pass: hears the whole song and works out what never goes away. Mono or stereo makes no difference to it. */
    class Listen(private val rate: Int) {
        private val fft = Fft(N); private val re = FloatArray(N); private val im = FloatArray(N)
        private val buf = FloatArray(N); private var fill = 0
        // for every frequency, how often each loudness occurred (one box per decibel)
        private val box = Array(HALF) { IntArray(BOXES) }; private var seen = 0
        private val clean = Array(2) { Declick() }; private var peak = 0f
        fun push(pcm: FloatArray, frames: Int) {
            for (i in 0 until frames) {
                val l = clean[0].push(pcm[2 * i]); val r = clean[1].push(pcm[2 * i + 1])
                peak = max(peak, max(abs(l), abs(r)))
                buf[fill] = (l + r) * 0.5f
                if (++fill == N) { look(); System.arraycopy(buf, HOP * 2, buf, 0, N - HOP * 2); fill = N - HOP * 2 }
            }
        }
        private fun look() {
            var e = 0f
            for (i in 0 until N) { re[i] = buf[i] * WINDOW[i]; im[i] = 0f; e += buf[i] * buf[i] }
            if (e < N * 1e-9f) return                       // digital silence before the song says nothing about the hiss
            fft.run(re, im)
            for (k in 0 until HALF) {
                val p = re[k] * re[k] + im[k] * im[k]
                box[k][(10 * kotlin.math.log10(p + 1e-9f) + 90).toInt().coerceIn(0, BOXES - 1)]++
            }
            seen++
        }
        fun learned(): Learned {
            val raw = FloatArray(HALF) { k ->
                // pure hiss is under a hundredth of its average for a hundredth of the time, under a tenth for a tenth…
                // music on top only lifts these marks, so the lowest answer is the closest
                var best = Float.MAX_VALUE; var c = 0; var d = 0
                for (q in MARKS) {
                    val want = max(3f, seen * q)
                    while (d < BOXES - 1 && c + box[k][d] < want) { c += box[k][d]; d++ }
                    val inside = if (box[k][d] > 0) (want - c) / box[k][d] else 0.5f
                    best = min(best, d + inside - 90f - 10 * kotlin.math.log10(-ln(1 - want / max(seen, 10))))
                }
                best
            }
            // music fills some frequencies all the time; hiss is smooth, so the low places between show it
            val low = FloatArray(HALF) { k -> val w = 6 + k / 24; val s = FloatArray(min(HALF - 1, k + w) - max(0, k - w) + 1) { raw[max(0, k - w) + it] }; s.sort(); s[s.size / 3] + 1f }
            // Under that a singer and a band never leave a frequency empty for long, so what looks like
            // hiss there is music. The real hiss is judged by the top, where music has pauses, and may
            // only grow gently on the way down.
            fun line(hz: Int) = (hz * N / rate).coerceAtMost(HALF - 1)
            fun usual(a: Int, b: Int) = low.copyOfRange(line(a), line(b)).also { it.sort() }.let { it[it.size / 2] }
            val high = usual(5500, 9000); val mid = usual(3200, 5500)
            // a recording that was cut off at 5 kHz has nothing at the top to judge by
            val sure = if (high > mid - 12) high else mid; val from = line(if (high > mid - 12) 5500 else 3200)
            val hiss = FloatArray(HALF) { k ->
                val most = if (k > from) 200f else sure + 1.5f * ln(max(1f, from.toFloat() / max(k, 1))) / ln(2f)
                10f.pow(min(min(low[k], raw[k] + 1f), most) / 10)
            }
            var h = 0.0; var m = 0.0; val a = 1500 * N / rate; val b = 6000 * N / rate
            for (k in a..b) { h += hiss[k]; var s = 0.0; var c = 0; for (d in 0 until BOXES) { s += box[k][d] * 10.0.pow((d - 89.5) / 10); c += box[k][d] }; m += s / max(1, c) }
            val sec = max(1f, seen * HOP * 2f / rate)
            return Learned(hiss, (clean[0].found + clean[1].found) / 2f / sec, (10 * kotlin.math.log10(m / max(h, 1e-12))).toFloat(), peak)
        }
        private companion object { const val BOXES = 160; val MARKS = floatArrayOf(0.004f, 0.01f, 0.025f, 0.06f, 0.12f) }
    }

    /** The second pass: the same song again, cleaned. [out] gets as many frames as went in, a little later; [finish] gives the rest. */
    class Clean(rate: Int, private val learned: Learned, private val how: Strength, private val out: (FloatArray, Int) -> Unit) {
        private val fft = Fft(N); private val re = FloatArray(N); private val im = FloatArray(N)
        private val inp = Array(2) { FloatArray(N) }; private val sum = Array(2) { FloatArray(N) }
        private var fill = N - HOP; private var taken = 0L; private var given = 0L
        private val clean = Array(2) { Declick() }
        private val before = FloatArray(HALF); private val gain = FloatArray(HALF) { 1f }; private val raw = FloatArray(HALF); private val post = FloatArray(HALF)
        private val floor = 10f.pow(how.floor / 20)
        private val block = FloatArray(HOP * 2)
        private var late = (N - HOP + Declick.LATE).toLong()
        // the machine's rumble goes, the voice's presence comes back; the tone is one fixed curve
        private val tone = FloatArray(HALF) { k ->
            val hz = k * rate.toFloat() / N
            val rumble = ((hz - 25f) / 30f).coerceIn(0f, 1f)
            val x = ln(max(hz, 1f) / 3200f) / ln(2f)
            rumble * 10f.pow(how.lift * exp(-x * x / 2.2f) / 20)
        }
        private val turn = min(1f, 0.94f / max(learned.peak * 1.08f, 1e-3f)).coerceAtLeast(0.5f)

        fun push(pcm: FloatArray, frames: Int) { taken += frames; feed(pcm, frames) }
        private fun feed(pcm: FloatArray, frames: Int) {
            for (i in 0 until frames) {
                inp[0][fill] = clean[0].push(pcm[2 * i]); inp[1][fill] = clean[1].push(pcm[2 * i + 1])
                if (++fill == N) { piece(); fill = N - HOP }
            }
        }
        fun finish() { val quiet = FloatArray(HOP * 2); while (given < taken) feed(quiet, HOP) }

        private fun piece() {
            for (i in 0 until N) { re[i] = inp[0][i] * WINDOW[i]; im[i] = inp[1][i] * WINDOW[i] }
            fft.run(re, im)
            for (k in 0 until HALF) {
                val j = (N - k) and (N - 1)
                val lr = (re[k] + re[j]) * 0.5f; val li = (im[k] - im[j]) * 0.5f; val rr = (im[k] + im[j]) * 0.5f; val ri = (re[j] - re[k]) * 0.5f
                val mr = (lr + rr) * 0.5f; val mi = (li + ri) * 0.5f
                // the louder of "middle" and "average of both": sound that differs between the sides is music as well
                val p = max(mr * mr + mi * mi, (lr * lr + li * li + rr * rr + ri * ri) * 0.25f)
                post[k] = p / max(learned.hiss[k], 1e-12f)
            }
            for (k in 0 until HALF) {
                // a sound that was there a moment ago is believed sooner (Ephraim and Malah): this is what keeps the hiss from twittering
                val prior = 0.97f * before[k] + 0.03f * max(post[k] - 1f, 0f)
                val g = prior / (1 + prior)
                raw[k] = g.coerceIn(0f, 1f)
                before[k] = min(raw[k] * raw[k] * post[k], 1e4f)
            }
            for (k in 0 until HALF) {
                val w = 1 + k / 200; var s = 0f; var c = 0
                for (i in max(0, k - w)..min(HALF - 1, k + w)) { s += raw[i]; c++ }
                val g = max(raw[k] * 0.6f + s / c * 0.4f, floor)
                gain[k] += (g - gain[k]) * if (g > gain[k]) 0.9f else 0.45f       // opens at once, closes softly
                val t = gain[k] * tone[k]; val j = (N - k) and (N - 1)
                re[k] *= t; im[k] *= t; if (j != k) { re[j] *= t; im[j] *= t }
            }
            fft.run(im, re)
            for (i in 0 until N) { sum[0][i] += re[i] * WINDOW[i] * SCALE; sum[1][i] += im[i] * WINDOW[i] * SCALE }
            for (i in 0 until HOP) { block[2 * i] = VoiceMix.soft(sum[0][i] * turn); block[2 * i + 1] = VoiceMix.soft(sum[1][i] * turn) }
            for (c in 0..1) { System.arraycopy(sum[c], HOP, sum[c], 0, N - HOP); sum[c].fill(0f, N - HOP, N); System.arraycopy(inp[c], HOP, inp[c], 0, N - HOP) }
            // what comes first is the silence the pictures started with
            val skip = min(late, HOP.toLong()).toInt(); late -= skip
            val n = min((HOP - skip).toLong(), taken - given).toInt()
            if (n > 0) { if (skip > 0) System.arraycopy(block, skip * 2, block, 0, n * 2); out(block, n); given += n }
        }
        private companion object { const val SCALE = 1f / (N * 1.5f) }
    }

    /** Hears the scratches of a record and draws the wave across them from what is on both sides. One channel; [LATE] samples behind. */
    class Declick {
        private val line = FloatArray(SIZE); private val err = FloatArray(SIZE); private var n = 0L; private var level = 1e-4f
        private var hot = 0; private var start = 0L; private var hold = 0
        var found = 0; private set
        private fun at(i: Long) = (i and (SIZE - 1).toLong()).toInt()

        fun push(x: Float): Float {
            line[at(n)] = x
            // a scratch is a corner no instrument makes: how far each sample is from the bend its neighbours describe
            val i = n - 2
            val e = if (n >= 4) abs(line[at(i)] - (4 * (line[at(i - 1)] + line[at(i + 1)]) - line[at(i - 2)] - line[at(i + 2)]) / 6) else 0f
            err[at(max(0, i))] = e
            val limit = max(level * 10f, 0.004f)
            if (e > limit) { if (hot == 0) { start = i; most = 0f }; hot = 1; hold = 0; most = max(most, e) }
            else if (hot == 1 && ++hold > 6) { hot = 0; if (i - hold - start < LONG) waiting.addLast(Scratch(start, i - hold, most)) }
            while (waiting.isNotEmpty() && i >= waiting.first().to + CALM) waiting.removeFirst().let { if (alone(it)) mend(it.from - 3, it.to + 3) }
            if (e < limit) level += (e - level) * 0.002f else level *= 1.0005f
            val o = n - LATE; n++
            return if (o < 0) 0f else line[at(o)]
        }

        private class Scratch(val from: Long, val to: Long, val most: Float)
        private val waiting = ArrayDeque<Scratch>(); private var most = 0f

        /** A drum or a consonant is rough before or after its loudest corner as well; a scratch comes out of nothing and is gone. */
        private fun alone(s: Scratch): Boolean {
            if (s.from < CALM + 4) return false
            var m = 0f
            for (i in s.from - CALM..s.from - 6) m = max(m, err[at(i)])
            for (i in s.to + 6..s.to + CALM) m = max(m, err[at(i)])
            return m < s.most * 0.3f
        }

        private fun mend(a: Long, b: Long) {
            val gap = (b - a + 1).toInt(); if (a < CTX + 4 || gap < 1) return
            found++
            // both sides continued with their own tone (a short prediction), then faded into each other
            val left = FloatArray(gap); val right = FloatArray(gap)
            grow(left) { line[at(a - 1 - it)] }
            // what follows the scratch is already here except for its last samples
            val have = (n - b).toInt() - 1
            if (have >= 24) grow(right, have) { line[at(b + 1 + it)] }
            for (i in 0 until gap) {
                val t = (i + 1f) / (gap + 1); val w = 0.5f - 0.5f * kotlin.math.cos(PI.toFloat() * t)
                line[at(a + i)] = if (have >= 24) left[i] * (1 - w) + right[gap - 1 - i] * w else left[i] + (line[at(b + 1)] - left[gap - 1]) * w
            }
        }

        /** Continues a wave by linear prediction (Burg). [back] gives the samples from the nearest on. */
        private fun grow(out: FloatArray, have: Int = CTX, back: (Int) -> Float) {
            val m = min(CTX, have); val p = min(ORDER, m / 3)
            val x = FloatArray(m) { back(m - 1 - it) }
            val f = x.copyOf(); val b = x.copyOf(); var a = FloatArray(p + 1); a[0] = 1f
            for (k in 1..p) {
                var num = 0.0; var den = 1e-12
                for (i in k until m) { num -= 2.0 * f[i] * b[i - 1]; den += f[i] * f[i].toDouble() + b[i - 1] * b[i - 1] }
                val r = (num / den).toFloat() * 0.9995f
                val c = a.copyOf(); for (i in 1..k) c[i] = a[i] + r * a[k - i]; a = c
                for (i in m - 1 downTo k) { val u = f[i]; f[i] = u + r * b[i - 1]; b[i] = b[i - 1] + r * u }
            }
            val all = x.copyOf(m + out.size); val most = x.maxOf { abs(it) } * 1.2f
            for (i in out.indices) { var s = 0f; for (k in 1..p) s -= a[k] * all[m + i - k]; all[m + i] = s.coerceIn(-most, most); out[i] = all[m + i] }
        }

        companion object { private const val SIZE = 2048; const val LATE = 400; private const val LONG = 90; private const val CALM = 110L; private const val CTX = 220; private const val ORDER = 24 }
    }

    // the square of it, laid over itself four times, is even
    private val WINDOW = FloatArray(N) { sin(PI * (it + 0.5) / N).let { s -> s * s }.toFloat() }
}
