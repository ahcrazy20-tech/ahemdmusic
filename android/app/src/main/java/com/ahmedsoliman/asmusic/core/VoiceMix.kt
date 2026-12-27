package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Makes a phone recording of a voice sit in a song: takes out the rumble, evens out loud and
 * soft words, adds a room around it, and mixes it with the music and (if wanted) the original
 * singer. The same code plays the preview and writes the file. Pure; tested.
 */
class VoiceMix(private val rate: Int = StemCutter.RATE) {
    @Volatile var voice = 1f
    @Volatile var music = 0.85f
    /** The original singer underneath, 0 = not at all. */
    @Volatile var guide = 0f
    /** 0 = a dry room, 1 = a big hall. */
    @Volatile var echo = 0.35f

    // rumble and pops under 90 Hz
    private val g = tan(PI * 90 / rate).toFloat()
    private var s1 = 0f; private var s2 = 0f
    private var env = 0f
    private val attack = exp(-1f / (0.004f * rate)); private val release = exp(-1f / (0.16f * rate))
    private val hall = Hall(rate)

    /** Mixes [frames] into [out] (interleaved stereo). [sung] is mono; [level] evens out quiet microphones. */
    fun run(musicPcm: FloatArray, guidePcm: FloatArray?, sung: FloatArray, level: Float, frames: Int, out: FloatArray) {
        val v = voice; val m = music; val gd = guide; val e = echo
        for (i in 0 until frames) {
            // a second-order high-pass (state variable filter)
            val x = sung[i] * level
            val hp = (x - (1.4142f + g) * s1 - s2) / (1f + g * (1.4142f + g))
            val bp = g * hp + s1; s1 = g * hp + bp
            val lp = g * bp + s2; s2 = g * bp + lp
            val a = abs(hp)
            env = if (a > env) a + (env - a) * attack else a + (env - a) * release
            val squeeze = if (env > 0.16f) sqrt(0.16f / env) else 1f
            val dry = hp * squeeze * 1.3f * v
            hall.push(dry)
            val wet = e * 0.9f
            out[2 * i] = soft(musicPcm[2 * i] * m + (guidePcm?.get(2 * i) ?: 0f) * gd + dry + hall.left * wet)
            out[2 * i + 1] = soft(musicPcm[2 * i + 1] * m + (guidePcm?.get(2 * i + 1) ?: 0f) * gd + dry + hall.right * wet)
        }
    }

    companion object {
        /** Loud peaks bend instead of breaking. */
        fun soft(x: Float): Float {
            val a = abs(x)
            if (a <= 0.8f) return x
            val y = 0.8f + 0.2f * (1f - exp(-(a - 0.8f) / 0.2f))
            return if (x < 0) -y else y
        }

        /** What to multiply a recording with so it is as loud as a studio voice; silence stays silence. */
        fun levelFor(sung: FloatArray, n: Int = sung.size): Float {
            var sum = 0.0; var count = 0
            var i = 0
            while (i + 1024 <= n) {
                var e = 0.0
                for (k in i until i + 1024) e += sung[k] * sung[k]
                if (e / 1024 > 1.6e-5) { sum += e / 1024; count++ }       // only where somebody sings
                i += 1024
            }
            return if (count < 8) 1f else (0.12 / sqrt(sum / count)).toFloat().coerceIn(0.5f, 12f)
        }
    }
}

/** A small concert hall: combs and all-passes, the classic recipe. Mono in, stereo out. */
private class Hall(rate: Int) {
    private class Line(n: Int) { val b = FloatArray(n); var i = 0; var low = 0f }
    private fun lines(vararg n: Int, plus: Int = 0) = Array(n.size) { Line((n[it] + plus) * RATE_NOW / 44_100) }
    private val RATE_NOW = rate
    private val combL = lines(1557, 1617, 1491, 1422, 1277, 1356); private val combR = lines(1557, 1617, 1491, 1422, 1277, 1356, plus = 23)
    private val passL = lines(225, 556, 441); private val passR = lines(225, 556, 441, plus = 23)
    private val wait = Line(rate * 22 / 1000)       // the first reflection comes a moment later
    var left = 0f; private set
    var right = 0f; private set

    fun push(x: Float) {
        val inp = wait.b[wait.i]; wait.b[wait.i] = x; if (++wait.i == wait.b.size) wait.i = 0
        left = side(inp, combL, passL); right = side(inp, combR, passR)
    }

    private fun side(x: Float, combs: Array<Line>, passes: Array<Line>): Float {
        var s = 0f
        for (c in combs) {
            val y = c.b[c.i]
            c.low = y * 0.72f + c.low * 0.28f + 1e-20f
            c.b[c.i] = x * 0.14f + c.low * 0.83f
            if (++c.i == c.b.size) c.i = 0
            s += y
        }
        for (p in passes) {
            val b = p.b[p.i]
            val y = b - s
            p.b[p.i] = s + b * 0.5f
            if (++p.i == p.b.size) p.i = 0
            s = y
        }
        return s
    }
}
