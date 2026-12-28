package com.ahmedsoliman.asmusic.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Hears footsteps in what the phone's motion sensor says, in a pocket, a hand or on an arm,
 * and tells how fast the music has to play to fit them. Pure; tested.
 */
class StepBeat {
    private val ring = FloatArray(SPAN); private var count = 0L
    private var next = 0L; private var slow = 9.81f; private var sum = 0f; private var got = 0

    /** Steps a minute, 0 = not walking. */
    var steps = 0f; private set

    /** One reading of the motion sensor (m/s²) at [ns]. True when [steps] was looked at anew. */
    fun push(x: Float, y: Float, z: Float, ns: Long): Boolean {
        val size = sqrt(x * x + y * y + z * z)
        if (next == 0L || ns - next > 2_000_000_000L || ns < next - 2_000_000_000L) { next = ns + TICK; sum = 0f; got = 0; count = 0; slow = size }
        sum += size; got++
        var look = false
        // sensors answer when they like; steps are counted on an even clock
        while (ns >= next) {
            val v = if (got > 0) sum / got else slow
            slow += (v - slow) * 0.02f
            ring[(count % SPAN).toInt()] = v - slow; count++
            sum = 0f; got = 0; next += TICK
            if (count % HZ == 0L && count >= 4 * HZ) { measure(); look = true }
        }
        return look
    }

    private fun measure() {
        val n = minOf(count, SPAN.toLong()).toInt(); val from = count - n
        val x = FloatArray(n) { ring[((from + it) % SPAN).toInt()] }
        val mean = x.average().toFloat(); var e = 0f
        for (i in x.indices) { x[i] -= mean; e += x[i] * x[i] }
        if (sqrt(e / n) < 0.5f) { steps = 0f; return }            // standing, sitting, driving
        val r = FloatArray(MAX + 2) { lag -> if (lag < MIN - 1) 0f else { var s = 0f; for (i in lag until n) s += x[i] * x[i - lag]; s / e * n / (n - lag) } }
        val top = (MIN..MAX).maxByOrNull { r[it] }!!
        if (r[top] < 0.35f) { steps = 0f; return }                // shaking without a rhythm
        // left and right foot differ, so two steps together repeat better than one: take the single step if it is there
        val half = (top / 2 - 1..top / 2 + 1).filter { it >= MIN }.maxByOrNull { r[it] }
        val lag = if (half != null && r[half] > r[top] * 0.45f && r[half] >= r[half - 1] && r[half] >= r[half + 1]) half else top
        val bend = r[lag - 1] - 2 * r[lag] + r[lag + 1]
        val fine = lag + if (bend < -1e-4f) (0.5f * (r[lag - 1] - r[lag + 1]) / bend).coerceIn(-0.5f, 0.5f) else 0f
        steps = 60f * HZ / fine
    }

    companion object {
        private const val HZ = 50; private const val TICK = 1_000_000_000L / HZ; private const val SPAN = 6 * HZ
        // 85 to 215 steps a minute
        private const val MIN = 14; private const val MAX = 70

        /**
         * How fast a song of [bpm] should play for [steps] a minute; one step may take half a beat
         * or two. Null when it would have to be bent so far that it sounds wrong.
         */
        fun speed(steps: Float, bpm: Float): Float? {
            if (steps <= 0f || bpm <= 0f) return null
            val r = listOf(0.5f, 1f, 2f).map { steps / (bpm * it) }.minByOrNull { abs(ln(it)) }!!
            return r.takeIf { it in 0.84f..1.2f }
        }

        /** The next speed on the way from [now] to [want], small enough not to be heard as a jump. */
        fun ease(now: Float, want: Float): Float = if (abs(want - now) < 0.012f) now else now + (want - now).coerceIn(-0.02f, 0.02f)
    }
}
