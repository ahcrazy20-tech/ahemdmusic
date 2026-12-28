package com.ahmedsoliman.asmusic.core

/**
 * Mixes the parts of a band that were taken apart, each as loud as wanted, either as they were
 * recorded or standing around the listener. The page and the saved file use the same code. Pure; tested.
 */
class StageMix(private val count: Int) {
    /** 0 = silent, 1 = as recorded. */
    val level = FloatArray(count) { 1f }
    /** The singer in front, the drums behind, the band on both sides. For headphones. */
    @Volatile var around = false
    /** 0..1 on the way between the two ways of playing, so switching doesn't click. */
    private var blend = 0f
    private val now = FloatArray(count) { 1f }
    private val spots = Array(count) { i -> PLACES.getOrElse(i) { PLACES[3] }.let { a -> arrayOf(Spot(StemCutter.RATE, -a), Spot(StemCutter.RATE, a)) } }
    private val room = Walls(StemCutter.RATE)

    /** [parts] = one interleaved stereo block for each part (voice, drums, bass, the rest). */
    fun run(parts: Array<FloatArray>, frames: Int, out: FloatArray) {
        val want = if (around) 1f else 0f
        for (i in 0 until frames) {
            blend += (want - blend) * 0.0006f
            var l = 0f; var r = 0f; var sl = 0f; var sr = 0f; var wet = 0f
            val stage = blend > 0.001f
            for (p in 0 until count) {
                now[p] += (level[p] - now[p]) * 0.002f
                val a = parts[p][2 * i] * now[p]; val b = parts[p][2 * i + 1] * now[p]
                l += a; r += b
                if (stage) {
                    val s = spots[p]
                    s[0].push(a); s[1].push(b)
                    sl += s[0].left + s[1].left; sr += s[0].right + s[1].right; wet += (a + b) * WET.getOrElse(p) { 0.5f }
                }
            }
            if (stage) {
                room.push(wet * 0.5f)
                sl = (sl + room.left) * 0.75f; sr = (sr + room.right) * 0.75f
                l += (sl - l) * blend; r += (sr - r) * blend
            }
            out[2 * i] = VoiceMix.soft(l); out[2 * i + 1] = VoiceMix.soft(r)
        }
    }

    private companion object {
        /** Degrees to each side of the front: voice, drums, bass, the rest. */
        val PLACES = floatArrayOf(8f, 145f, 20f, 72f)
        val WET = floatArrayOf(0.5f, 0.55f, 0.1f, 0.6f)
    }
}
