package com.ahmedsoliman.asmusic.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Hears the note somebody sings (the YIN method): one value every [HOP_MS], in cents above
 * 55 Hz, 0 = no note. Cents, not piano keys, because Arabic music lives between the keys.
 * Works on 44.1 kHz mono samples pushed in blocks of any size. Pure; tested.
 */
class PitchEar(private val onNote: (Short) -> Unit) {
    private val buf = FloatArray(WIN + MAX_LAG + STEP)
    private var fill = 0
    private var sum = 0f; private var count = 0
    private val d = FloatArray(MAX_LAG + 1)

    fun push(sample: Float) {
        // a quarter of the rate is plenty for a voice, and 16 times less work
        sum += sample
        if (++count < 4) return
        buf[fill++] = sum * 0.25f; sum = 0f; count = 0
        if (fill == WIN + MAX_LAG) {
            onNote(note())
            System.arraycopy(buf, STEP, buf, 0, fill - STEP); fill -= STEP
        }
    }

    private fun note(): Short {
        var e = 0f
        for (i in 0 until WIN) e += buf[i] * buf[i]
        if (sqrt(e / WIN) < 0.006f) return 0
        var run = 0f; d[0] = 1f
        for (lag in 1..MAX_LAG) {
            var s = 0f
            for (i in 0 until WIN) { val x = buf[i] - buf[i + lag]; s += x * x }
            run += s
            d[lag] = if (run <= 0f) 1f else s * lag / run
        }
        var lag = MIN_LAG
        while (lag < MAX_LAG && d[lag] > 0.18f) lag++
        if (lag >= MAX_LAG) return 0
        while (lag + 1 < MAX_LAG && d[lag + 1] < d[lag]) lag++
        val a = d[lag - 1]; val b = d[lag]; val c = d[lag + 1]
        val bend = a - 2 * b + c
        val exact = lag + if (bend > 0) 0.5f * (a - c) / bend else 0f
        return Melody.cents(StemCutter.RATE / 4f / exact)
    }

    companion object {
        private const val WIN = 512
        private const val STEP = 256
        private const val MIN_LAG = 10          // 1100 Hz
        private const val MAX_LAG = 155         // 71 Hz
        const val HOP_MS = STEP * 4 * 1000f / StemCutter.RATE
    }
}

/** The tune of a song as [PitchEar] heard it in the singer's separated voice. */
object Melody {
    fun cents(hz: Float): Short = (1200 * ln(hz / 55f) / ln(2f)).toInt().coerceIn(1, 9600).toShort()

    fun frameAt(ms: Long) = (ms / PitchEar.HOP_MS).toInt()

    /** Drops notes too short to be sung and single jumps an octave away, which are mishearings. */
    fun tidy(raw: ShortArray): ShortArray {
        val o = raw.copyOf()
        for (i in 1 until o.size - 1) {
            val a = raw[i - 1].toInt(); val b = raw[i].toInt(); val c = raw[i + 1].toInt()
            if (a > 0 && c > 0 && abs(a - c) < 150 && (b == 0 || abs(b - a) > 500)) o[i] = ((a + c) / 2).toShort()
        }
        var i = 0
        while (i < o.size) {
            if (o[i] <= 0) { i++; continue }
            var j = i + 1
            while (j < o.size && o[j] > 0 && abs(o[j] - o[j - 1]) < 400) j++
            if (j - i < 4) for (k in i until j) o[k] = 0
            i = j
        }
        return o
    }

    /** Distance between two notes in cents, forgetting octaves: a man may sing a woman's song. */
    fun apart(a: Int, b: Int): Int { val m = Math.floorMod(a - b, 1200); return if (m > 600) 1200 - m else m }

    /** [note] moved by whole octaves to lie closest to [near], for drawing. */
    fun beside(note: Int, near: Int): Int { var n = note; while (n - near > 600) n -= 1200; while (near - n > 600) n += 1200; return n }
}

/** How well a song was sung, compared with the original singer's own tune. Pure; tested. */
object SingScore {

    data class Result(
        /** 0..100, or -1 when there was too little singing to judge. */
        val score: Int,
        /** Share of the sung notes that were right, 0..100. */
        val tune: Int,
        /** Share of the original's singing during which they sang too, 0..100. */
        val along: Int,
        /** Position in the list of lines of the one sung best, or -1. */
        val bestLine: Int,
        /** How late the singing ran against the song, in ms (headphones and habits). */
        val lateMs: Int
    ) { val stars get() = when { score >= 85 -> 5; score >= 70 -> 4; score >= 50 -> 3; score >= 30 -> 2; score >= 0 -> 1; else -> 0 } }

    private const val FULL = 50f; private const val NONE = 170f

    /** 1 = right note, 0 = a wrong one or silence; a note a moment early or late still counts. */
    fun points(ref: ShortArray, at: Int, sung: Int, slack: Int = 2): Float {
        if (sung <= 0) return 0f
        var best = 1200
        for (i in maxOf(0, at - slack)..minOf(ref.size - 1, at + slack)) if (ref[i] > 0) best = minOf(best, Melody.apart(ref[i].toInt(), sung))
        return ((NONE - best) / (NONE - FULL)).coerceIn(0f, 1f)
    }

    /**
     * [ref] is the whole song's tune; [sung] starts at frame [from] of it. [lines] are the
     * lyric lines as frame ranges.
     */
    fun judge(ref: ShortArray, sung: ShortArray, from: Int, lines: List<IntRange> = emptyList()): Result {
        val asked = (from until minOf(ref.size, from + sung.size)).filter { ref[it] > 0 }
        val voiced = sung.count { it > 0 }
        if (asked.size < 120 || voiced < 80) return Result(-1, 0, 0, -1, 0)
        fun heard(frame: Int, lag: Int) = sung.getOrElse(frame - from + lag) { 0 }.toInt()
        // sound reaches wireless headphones late, so the best fitting delay is found first
        val lag = (-3..18).maxByOrNull { l -> asked.sumOf { points(ref, it, heard(it, l)).toDouble() } - abs(l) * 0.01 }!!
        fun share(frames: List<Int>) = if (frames.isEmpty()) 0f else frames.sumOf { points(ref, it, heard(it, lag)).toDouble() }.toFloat() / frames.size
        val p = share(asked)
        val both = asked.filter { f -> (-2..2).any { heard(f + it, lag) > 0 } }
        val along = both.size.toFloat() / asked.size
        val tune = share(both)
        // any note at all is near the right one now and then: that luck is not worth points
        val real = ((p - LUCK * along) / (1 - LUCK)).coerceIn(0f, 1f)
        var best = -1; var top = 0f
        lines.forEachIndexed { i, r ->
            val f = r.filter { it >= from && it < from + sung.size && it < ref.size && ref[it] > 0 }
            if (f.size >= 25) share(f).let { if (it > top) { top = it; best = i } }
        }
        return Result((100 * real.pow(0.8f)).toInt().coerceIn(0, 100), (tune * 100).toInt(), (along * 100).toInt(), best, (lag * PitchEar.HOP_MS).toInt())
    }

    private const val LUCK = 0.3f
}
