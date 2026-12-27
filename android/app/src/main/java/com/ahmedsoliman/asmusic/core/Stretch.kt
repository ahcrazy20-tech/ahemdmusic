package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

/** Sound that can be read from any place onwards; several channels side by side. */
interface Tape {
    val channels: Int
    /** The next [frames] frames into [out]; fewer at the end, then 0. */
    fun read(out: FloatArray, frames: Int): Int
}

/**
 * Plays a [tape] faster or slower without changing its pitch: [place] says which frame of the
 * tape belongs to each frame that comes out, and must never go back. Short pieces of the tape
 * are laid over each other where they fit best (WSOLA). All channels move together.
 * Pure; tested.
 */
class Stretch(private val tape: Tape, private val place: (Long) -> Double) {
    private val ch = tape.channels
    private var buf = FloatArray(16_384 * ch); private var start = 0L; private var have = 0     // frames start until start+have
    private val block = FloatArray(4096 * ch)
    private var over = false
    private val tail = FloatArray(HOP * ch)
    private val fresh = FloatArray(HOP * ch)
    private var at = 0L                     // the next frame to come out
    private var last = Long.MIN_VALUE       // where on the tape the newest piece began
    private var ready = 0

    private fun need(until: Long) {
        while (!over && start + have < until) {
            val n = tape.read(block, 4096)
            if (n == 0) { over = true; break }
            if ((have + n) * ch > buf.size) buf = buf.copyOf(max(buf.size * 2, (have + n) * ch))
            System.arraycopy(block, 0, buf, have * ch, n * ch); have += n
        }
    }
    private fun forget(before: Long) {
        val k = (before - start).coerceIn(0, have.toLong()).toInt()
        if (k < 8192) return
        System.arraycopy(buf, k * ch, buf, 0, (have - k) * ch); start += k; have -= k
    }
    private fun sample(frame: Long, c: Int): Float { val i = frame - start; return if (i < 0 || i >= have) 0f else buf[(i * ch + c).toInt()] }

    /** Exactly [frames] frames into [out]; silence where the tape has nothing. */
    fun read(out: FloatArray, frames: Int) {
        var n = 0
        while (n < frames) {
            if (ready == 0) piece()
            val k = minOf(ready, frames - n)
            System.arraycopy(fresh, (HOP - ready) * ch, out, n * ch, k * ch)
            ready -= k; n += k
        }
    }

    private fun piece() {
        val want = place(at + HOP / 2).roundToLongSafe() - HOP / 2
        need(want + SEEK + 2 * HOP)
        val from = if (last == Long.MIN_VALUE) want else {
            val next = last + HOP             // what would follow by itself
            need(next + HOP)
            if (kotlin.math.abs(next - want) < 24) next else want + fit(next, want)
        }
        for (i in 0 until HOP) for (c in 0 until ch) {
            fresh[i * ch + c] = tail[i * ch + c] + sample(from + i, c) * UP[i]
        }
        if (last == Long.MIN_VALUE) for (i in 0 until HOP) for (c in 0 until ch) fresh[i * ch + c] = sample(from + i, c)
        need(from + 2 * HOP)
        for (i in 0 until HOP) for (c in 0 until ch) tail[i * ch + c] = sample(from + HOP + i, c) * UP[HOP - 1 - i]
        last = from; at += HOP; ready = HOP
        forget(minOf(from, want) - SEEK - HOP)
    }

    private fun mono(f: Long): Float { var s = 0f; for (c in 0 until ch) s += sample(f, c); return s }

    /** The shift around [want] at which the tape sounds most like what would come at [next]. */
    private fun fit(next: Long, want: Long): Int {
        val ref = FloatArray(HOP / THIN) { mono(next + it * THIN) }
        val span = FloatArray((HOP + 2 * SEEK) / THIN + 1) { mono(want - SEEK + it * THIN) }
        var best = 0; var top = -Float.MAX_VALUE
        for (d in 0..2 * SEEK / THIN) {
            var s = 0f; var e = 1e-6f
            for (i in ref.indices) { val v = span[d + i]; s += ref[i] * v; e += v * v }
            val q = s / sqrt(e)
            if (q > top) { top = q; best = d }
        }
        // then to the exact frame
        val rough = best * THIN - SEEK; var exact = rough; top = -Float.MAX_VALUE
        for (d in rough - THIN + 1 until rough + THIN) {
            var s = 0f; var e = 1e-6f
            for (i in 0 until HOP step 2) { val v = mono(want + d + i); s += mono(next + i) * v; e += v * v }
            val q = s / sqrt(e)
            if (q > top) { top = q; exact = d }
        }
        return exact
    }

    private fun Double.roundToLongSafe() = if (isNaN()) 0L else Math.round(this)

    private companion object {
        const val HOP = 1024; const val SEEK = 560; const val THIN = 8
        val UP = FloatArray(HOP) { (0.5 - 0.5 * cos(PI * (it + 0.5) / HOP)).toFloat() }
    }
}
