package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Takes the singer out of a stereo song, one frequency at a time. Pure maths, tested.
 *
 * The old karaoke subtracted right from left, which made everything mono and thin. This
 * looks at each frequency separately: only the part that is identical in both speakers
 * (where the voice sits) is removed, so guitars, strings and the stereo picture stay.
 * Bass and the very top are left alone, since the voice isn't there.
 */
class CenterCut(sampleRate: Int) {

    private val n = if (sampleRate > 50_000) 8192 else 4096
    private val hop = n / 4
    /** The output runs this many samples behind the input. */
    val latency = n

    private val window = FloatArray(n) { sin(PI * (it + 0.5) / n).toFloat() }
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    private val gain = FloatArray(n / 2 + 1) { k ->
        val hz = k * sampleRate.toFloat() / n
        ramp(hz, 120f, 220f) * (1f - ramp(hz, 11_000f, 15_000f))
    }

    private val inL = FloatArray(n); private val inR = FloatArray(n)
    private val outL = FloatArray(n); private val outR = FloatArray(n)
    private val re = FloatArray(n); private val im = FloatArray(n)
    private var fill = 0            // new samples since the last block

    private fun ramp(x: Float, a: Float, b: Float) = ((x - a) / (b - a)).coerceIn(0f, 1f)

    fun reset() { inL.fill(0f); inR.fill(0f); outL.fill(0f); outR.fill(0f); fill = 0 }

    /** One stereo sample in, one out (delayed by [latency]). Read the result from [left]/[right]. */
    var left = 0f; private set
    var right = 0f; private set

    fun push(l: Float, r: Float) {
        val at = n - hop + fill
        inL[at] = l; inR[at] = r
        left = outL[fill]; right = outR[fill]
        if (++fill == hop) { block(); fill = 0 }
    }

    private fun block() {
        // left goes in the real part and right in the imaginary: one transform for both
        for (i in 0 until n) { re[i] = inL[i] * window[i]; im[i] = inR[i] * window[i] }
        fft(re, im)
        for (k in 0..n / 2) {
            val g = gain[k]
            if (g == 0f) continue
            val j = (n - k) and (n - 1)
            val lr = (re[k] + re[j]) * 0.5f; val li = (im[k] - im[j]) * 0.5f
            val rr = (im[k] + im[j]) * 0.5f; val ri = (re[j] - re[k]) * 0.5f
            val sr = lr + rr; val si = li + ri
            val dr = lr - rr; val di = li - ri
            val sum = sr * sr + si * si
            if (sum < 1e-12f) continue
            val a = (0.5f - 0.5f * sqrt((dr * dr + di * di) / sum)).coerceAtLeast(0f) * g
            val cr = sr * a; val ci = si * a       // what both sides share
            // take it off both: (L-C) + i(R-C)
            re[k] += -cr + ci; im[k] += -ci - cr
            if (j != k) { re[j] += -cr - ci; im[j] += ci - cr }
        }
        // inverse transform = forward transform with the parts swapped
        fft(im, re)
        val scale = 1f / (n * 2f)                 // window² at 4x overlap adds up to 2
        System.arraycopy(outL, hop, outL, 0, n - hop); outL.fill(0f, n - hop, n)
        System.arraycopy(outR, hop, outR, 0, n - hop); outR.fill(0f, n - hop, n)
        for (i in 0 until n) {
            outL[i] += re[i] * window[i] * scale
            outR[i] += im[i] * window[i] * scale
        }
        System.arraycopy(inL, hop, inL, 0, n - hop)
        System.arraycopy(inR, hop, inR, 0, n - hop)
    }

    private fun fft(a: FloatArray, b: FloatArray) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val x = a[i]; a[i] = a[j]; a[j] = x; val y = b[i]; b[i] = b[j]; b[j] = y }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2; val step = n / len
            var i = 0
            while (i < n) {
                var t = 0
                for (k in i until i + half) {
                    val wr = cosT[t]; val wi = -sinT[t]; t += step
                    val xr = a[k + half] * wr - b[k + half] * wi
                    val xi = a[k + half] * wi + b[k + half] * wr
                    a[k + half] = a[k] - xr; b[k + half] = b[k] - xi
                    a[k] += xr; b[k] += xi
                }
                i += len
            }
            len *= 2
        }
    }
}
