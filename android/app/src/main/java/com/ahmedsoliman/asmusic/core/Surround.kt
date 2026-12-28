package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A place around the listener's head for headphones: a sound from the side reaches the far ear
 * later and darker, a sound from behind is a little duller in both. That is what [Spot] does
 * (a round head, after Brown and Duda). Pure; tested.
 */
class Spot(rate: Int, /** 0 = in front, 90 = right, 180 = behind, minus = left. */ degrees: Float, private val gain: Float = 1f) {
    private class Ear(rate: Int, angle: Double, behind: Double) {
        // the head: 8.75 cm, sound 343 m/s
        private val wait = (HEAD / SOUND * (if (abs(angle) < PI / 2) 1 - cos(angle) else 1 + abs(angle) - PI / 2)) * rate
        private val whole = wait.toInt(); private val part = (wait - whole).toFloat()
        private val b0: Float; private val b1: Float; private val a1: Float
        // the outer ear shades what comes from behind
        private val shade = (behind * 0.45).toFloat(); private var low = 0f
        private val k = (1 - kotlin.math.exp(-2 * PI * 4500 / rate)).toFloat()
        private val line = FloatArray(64 * (1 + rate / 48_000)); private var at = 0
        private var x1 = 0f; private var y1 = 0f
        init {
            // the head's shadow: one gentle shelf, brighter on the near side, darker on the far one
            val w = 2 * SOUND / HEAD; val c = 2.0 * rate
            val alpha = 1.05 + 0.95 * cos(angle * 180 / 150)
            val d = w + c
            b0 = ((w + alpha * c) / d).toFloat(); b1 = ((w - alpha * c) / d).toFloat(); a1 = ((w - c) / d).toFloat()
        }
        fun run(x: Float): Float {
            line[at] = x
            val p = at - whole; val a = line[if (p < 0) p + line.size else p]; val b = line[if (p < 1) p - 1 + line.size else p - 1]
            if (++at == line.size) at = 0
            val v = a + (b - a) * part
            val y = b0 * v + b1 * x1 - a1 * y1; x1 = v; y1 = y
            low += k * (y - low)
            return y + (low - y) * shade
        }
        fun reset() { line.fill(0f); x1 = 0f; y1 = 0f; low = 0f }
    }
    private val angle = degrees * PI / 180
    private val back = (-cos(angle)).coerceAtLeast(0.0)
    // each ear's own angle to the sound
    private fun to(ear: Double): Double { var d = abs(angle - ear) % (2 * PI); if (d > PI) d = 2 * PI - d; return d }
    private val l = Ear(rate, to(-PI / 2), back); private val r = Ear(rate, to(PI / 2), back)
    var left = 0f; private set
    var right = 0f; private set
    fun push(x: Float) { left = l.run(x) * gain; right = r.run(x) * gain }
    fun reset() { l.reset(); r.reset(); left = 0f; right = 0f }

    private companion object { const val HEAD = 0.0875; const val SOUND = 343.0 }
}

/** The first reflections of a room, different for each ear: they move a sound from inside the head to outside it. */
class Walls(rate: Int) {
    private val line = FloatArray(rate / 12); private var at = 0
    private val tl = intArrayOf(131, 229, 307, 419, 547, 691).map { it * rate / 10_000 }; private val tr = intArrayOf(149, 211, 331, 401, 577, 661).map { it * rate / 10_000 }
    private val g = floatArrayOf(0.62f, -0.5f, 0.42f, -0.34f, 0.27f, -0.2f)
    private var lowL = 0f; private var lowR = 0f; private val k = (1 - kotlin.math.exp(-2 * PI * 5000 / rate)).toFloat()
    var left = 0f; private set
    var right = 0f; private set
    fun push(x: Float) {
        line[at] = x
        var a = 0f; var b = 0f
        for (i in g.indices) { var p = at - tl[i]; if (p < 0) p += line.size; a += line[p] * g[i]; p = at - tr[i]; if (p < 0) p += line.size; b += line[p] * g[i] }
        if (++at == line.size) at = 0
        lowL += k * (a - lowL); lowR += k * (b - lowR); left = lowL; right = lowR
    }
    fun reset() { line.fill(0f); lowL = 0f; lowR = 0f }
}

/**
 * Puts the singer in front and the band around the listener, while any song plays. [CenterCut]
 * finds what sits in the middle of the recording; the rest goes left, right and behind. For
 * headphones: from loudspeakers the room already does this. Pure; tested.
 */
class Surround(rate: Int) {
    private val cut = CenterCut(rate)
    private val waitL = FloatArray(cut.latency); private val waitR = FloatArray(cut.latency); private var at = 0
    private val front = Spot(rate, 0f, 1.0f)
    private val sideL = Spot(rate, -65f, 0.72f); private val sideR = Spot(rate, 65f, 0.72f)
    private val backL = Spot(rate, -140f, 0.6f); private val backR = Spot(rate, 140f, 0.6f)
    private val room = Walls(rate)
    private var midPower = 0f; private var sidePower = 0f
    var left = 0f; private set
    var right = 0f; private set

    fun push(l: Float, r: Float) {
        cut.push(l, r)
        val dl = waitL[at]; val dr = waitR[at]; waitL[at] = l; waitR[at] = r; if (++at == waitL.size) at = 0
        val sl = cut.left; val sr = cut.right                   // the band
        val mid = ((dl - sl) + (dr - sr)) * 0.5f                // the singer, and in most songs the bass drum
        front.push(mid); sideL.push(sl); sideR.push(sr)
        // the same band from behind, sides changed over: it wraps around instead of splitting in two
        backL.push(sr); backR.push(sl)
        // an old mono recording has no sides at all: then the room around the listener does more
        midPower += (mid * mid - midPower) * 5e-6f; sidePower += ((sl * sl + sr * sr) * 0.5f - sidePower) * 5e-6f
        val alone = 1f - (sidePower * 12f / (midPower + 1e-9f)).coerceIn(0f, 1f)
        room.push((sl + sr) * 0.5f + mid * (0.45f + 0.55f * alone))
        left = front.left + sideL.left + sideR.left + (backL.left + backR.left) * 0.55f + room.left * 0.5f
        right = front.right + sideL.right + sideR.right + (backL.right + backR.right) * 0.55f + room.right * 0.5f
        left *= 0.78f; right *= 0.78f
    }

    fun reset() { cut.reset(); waitL.fill(0f); waitR.fill(0f); listOf(front, sideL, sideR, backL, backR).forEach { it.reset() }; room.reset(); midPower = 0f; sidePower = 0f; left = 0f; right = 0f }
    val latency get() = cut.latency
}
