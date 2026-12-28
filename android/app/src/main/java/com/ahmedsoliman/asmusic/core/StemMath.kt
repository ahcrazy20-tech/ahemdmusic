package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A Fourier transform: in place, forward and unscaled. */
interface Turn { fun run(re: FloatArray, im: FloatArray) }

/** Fourier transform for 3 × a power of two, the size the voice model was trained with. */
class Fft3(private val n: Int) : Turn {
    private val m = n / 3
    private val cosM = FloatArray(m / 2) { cos(2 * PI * it / m).toFloat() }
    private val sinM = FloatArray(m / 2) { sin(2 * PI * it / m).toFloat() }
    private val cosN = FloatArray(n) { cos(2 * PI * it / n).toFloat() }
    private val sinN = FloatArray(n) { sin(2 * PI * it / n).toFloat() }
    private val swap = IntArray(m).also { r ->
        val bits = Integer.numberOfTrailingZeros(m)
        for (i in 0 until m) r[i] = Integer.reverse(i) ushr (32 - bits)
    }
    private val re3 = Array(3) { FloatArray(m) }
    private val im3 = Array(3) { FloatArray(m) }

    init { require(n % 3 == 0 && Integer.bitCount(m) == 1) }

    /** In place, forward and unscaled. The inverse is the same with [re] and [im] exchanged. */
    override fun run(re: FloatArray, im: FloatArray) {
        for (p in 0..2) {
            val r = re3[p]; val i = im3[p]
            for (k in 0 until m) { val at = swap[k] * 3 + p; r[k] = re[at]; i[k] = im[at] }
            pow2(r, i)
        }
        val (r0, r1, r2) = re3; val (i0, i1, i2) = im3
        for (k in 0 until m) {
            val c1 = cosN[k]; val s1 = sinN[k]; val c2 = cosN[2 * k]; val s2 = sinN[2 * k]
            val ar = r1[k] * c1 + i1[k] * s1; val ai = i1[k] * c1 - r1[k] * s1
            val br = r2[k] * c2 + i2[k] * s2; val bi = i2[k] * c2 - r2[k] * s2
            val sr = ar + br; val si = ai + bi
            val dr = (ar - br) * H; val di = (ai - bi) * H
            val hr = r0[k] - sr * 0.5f; val hi = i0[k] - si * 0.5f
            re[k] = r0[k] + sr; im[k] = i0[k] + si
            re[k + m] = hr + di; im[k + m] = hi - dr
            re[k + 2 * m] = hr - di; im[k + 2 * m] = hi + dr
        }
    }

    private fun pow2(re: FloatArray, im: FloatArray) {
        var len = 2
        while (len <= m) {
            val half = len / 2; val step = m / len
            var i = 0
            while (i < m) {
                var t = 0
                for (j in i until i + half) {
                    val c = cosM[t]; val s = sinM[t]; t += step
                    val xr = re[j + half] * c + im[j + half] * s
                    val xi = im[j + half] * c - re[j + half] * s
                    re[j + half] = re[j] - xr; im[j + half] = im[j] - xi
                    re[j] += xr; im[j] += xi
                }
                i += len
            }
            len *= 2
        }
    }

    private companion object { const val H = 0.8660254f }
}

/**
 * Splits a song into the singer's voice and the music, piece by piece, so a long song needs
 * no more memory than a short one. The clever part is [model] (a trained network that is
 * handed the picture of the sound and returns the picture of the voice); this class makes
 * those pictures, turns them back into sound and joins the pieces. Pure; tested with a
 * stand-in model.
 *
 * Input is 44.1 kHz stereo. [out] gets the voice and the music, both interleaved stereo and
 * exactly as long as what went in.
 */
class StemCutter(
    /** What the network was trained to take out decides how the pictures are made. */
    private val cut: Cut = Cut.VOICE,
    /** 4 x [BINS] x [Cut.frames] flattened: left real, left imaginary, right real, right imaginary. */
    private val model: (FloatArray) -> FloatArray,
    private val out: (voice: FloatArray, music: FloatArray, frames: Int) -> Unit
) {
    private val N = cut.size; private val FRAMES = cut.frames; private val CHUNK = HOP * (FRAMES - 1)
    /** Both ends of a piece are heard by the model but not used: it is unsure there. */
    private val EDGE = N / 2
    private val STEP = CHUNK - 2 * EDGE
    private val fft: Turn = if (cut == Cut.VOICE) Fft3(N) else Fft(N)
    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private val inL = FloatArray(CHUNK); private val inR = FloatArray(CHUNK)
    private val spec = FloatArray(4 * BINS * FRAMES)
    private val outL = FloatArray(CHUNK + N); private val outR = FloatArray(CHUNK + N)
    private val weight = FloatArray(CHUNK + N).also { w ->
        for (t in 0 until FRAMES) for (i in 0 until N) w[t * HOP + i] += window[i] * window[i]
    }
    private val re = FloatArray(N); private val im = FloatArray(N)
    private val voice = FloatArray(STEP * 2); private val music = FloatArray(STEP * 2)
    private var fill = EDGE          // the first piece starts with silence before the song
    private var taken = 0L; private var given = 0L

    /** [frames] stereo samples from the interleaved [pcm]. */
    fun push(pcm: FloatArray, frames: Int) {
        taken += frames
        for (i in 0 until frames) {
            inL[fill] = pcm[2 * i]; inR[fill] = pcm[2 * i + 1]
            if (++fill == CHUNK) piece()
        }
    }

    fun finish() {
        while (given < taken) {
            java.util.Arrays.fill(inL, fill, CHUNK, 0f); java.util.Arrays.fill(inR, fill, CHUNK, 0f)
            piece()
        }
    }

    private fun piece() {
        for (t in 0 until FRAMES) {
            for (i in 0 until N) {
                val at = mirror(t * HOP + i - N / 2)
                re[i] = inL[at] * window[i]; im[i] = inR[at] * window[i]
            }
            fft.run(re, im)
            // two real sounds went through one transform: take them apart again
            for (k in 0 until BINS) {
                val j = if (k == 0) 0 else N - k
                val quiet = k < 3        // the model was trained without the lowest rumble
                spec[at(0, k, t)] = if (quiet) 0f else (re[k] + re[j]) * 0.5f
                spec[at(1, k, t)] = if (quiet) 0f else (im[k] - im[j]) * 0.5f
                spec[at(2, k, t)] = if (quiet) 0f else (im[k] + im[j]) * 0.5f
                spec[at(3, k, t)] = if (quiet) 0f else (re[j] - re[k]) * 0.5f
            }
        }
        val v = model(spec)
        outL.fill(0f); outR.fill(0f)
        for (t in 0 until FRAMES) {
            re.fill(0f); im.fill(0f)
            for (k in 0 until BINS) {
                val lr = v[at(0, k, t)]; val li = if (k == 0) 0f else v[at(1, k, t)]
                val rr = v[at(2, k, t)]; val ri = if (k == 0) 0f else v[at(3, k, t)]
                re[k] = lr - ri; im[k] = li + rr
                if (k > 0) { re[N - k] = lr + ri; im[N - k] = rr - li }
            }
            fft.run(im, re)
            for (i in 0 until N) { outL[t * HOP + i] += re[i] * window[i]; outR[t * HOP + i] += im[i] * window[i] }
        }
        val n = minOf(STEP.toLong(), taken - given).toInt()
        for (i in 0 until n) {
            val w = 1f / (weight[N / 2 + EDGE + i] * N)
            val l = outL[N / 2 + EDGE + i] * w; val r = outR[N / 2 + EDGE + i] * w
            voice[2 * i] = l; voice[2 * i + 1] = r
            music[2 * i] = inL[EDGE + i] - l; music[2 * i + 1] = inR[EDGE + i] - r
        }
        if (n > 0) out(voice, music, n)
        given += n
        System.arraycopy(inL, STEP, inL, 0, CHUNK - STEP); System.arraycopy(inR, STEP, inR, 0, CHUNK - STEP)
        fill = CHUNK - STEP
    }

    private fun at(c: Int, k: Int, t: Int) = (c * BINS + k) * FRAMES + t
    private fun mirror(i: Int) = if (i < 0) -i else if (i >= CHUNK) 2 * CHUNK - 2 - i else i

    /** [size] = samples looked at together, [frames] = pictures in a row. */
    enum class Cut(val size: Int, val frames: Int) { VOICE(6144, 256), DRUMS(4096, 128), BASS(16_384, 256) }

    companion object {
        const val RATE = 44_100
        const val BINS = 2048
        private const val HOP = 1024
    }
}

/** Changes the sample rate of interleaved stereo sound, a block at a time (16-point windowed sinc). */
class Resampler(from: Int, to: Int) {
    private val step = from.toDouble() / to
    private val same = from == to
    // going down, everything the new rate can't hold has to be filtered out
    private val cut = minOf(1.0, to.toDouble() / from) * 0.97
    private val half = if (from > to) 12 else 8
    private val table = FloatArray(PHASES * 2 * half + 2 * half).also { t ->
        for (p in 0..PHASES) {
            var sum = 0.0
            for (i in 0 until 2 * half) {
                val x = i - half + 1 - p.toDouble() / PHASES
                val s = if (x == 0.0) 1.0 else sin(PI * x * cut) / (PI * x * cut)
                val w = 0.5 + 0.5 * cos(PI * (x / half).coerceIn(-1.0, 1.0))
                t[p * 2 * half + i] = (s * w).toFloat(); sum += s * w
            }
            for (i in 0 until 2 * half) t[p * 2 * half + i] = (t[p * 2 * half + i] / sum).toFloat()
        }
    }
    private var hold = FloatArray(0)
    private var held = half - 1          // frames in hold; starts with silence before the sound
    private var pos = (half - 1).toDouble()

    init { hold = FloatArray(held * 2) }

    /** The converted samples for [frames] more frames of [pcm]. */
    fun push(pcm: FloatArray, frames: Int): FloatArray {
        if (same) return if (pcm.size == frames * 2) pcm else pcm.copyOf(frames * 2)
        val all = hold.copyOf((held + frames) * 2)
        System.arraycopy(pcm, 0, all, held * 2, frames * 2)
        val have = held + frames
        val last = have - half - 1
        val n = if (pos > last) 0 else ((last - pos) / step).toInt() + 1
        val o = FloatArray(n * 2)
        for (k in 0 until n) {
            val p = pos + k * step
            val base = p.toInt()
            val ph = ((p - base) * PHASES + 0.5).toInt() * 2 * half
            var l = 0f; var r = 0f
            for (i in 0 until 2 * half) {
                val c = table[ph + i]; val at = (base - half + 1 + i) * 2
                l += all[at] * c; r += all[at + 1] * c
            }
            o[2 * k] = l; o[2 * k + 1] = r
        }
        pos += n * step
        val drop = (pos.toInt() - half + 1).coerceIn(0, have)
        hold = all.copyOfRange(drop * 2, have * 2); held = have - drop; pos -= drop
        return o
    }

    private companion object { const val PHASES = 512 }
}
