package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Tells, second by second, whether somebody sings, claps or talks. The listening is done by a
 * small trained network ("CED-tiny" by Heinrich Dinkel and others, Apache 2.0) that knows 527 kinds of
 * sound; this makes the picture it wants. The sound is handed over in pieces, so a concert of
 * two hours needs no more memory than a short song. Pure; tested.
 */
class TagEar(private val net: Net) {
    /** [count] pictures of [BANDS] x [WIDTH] numbers in, [KINDS] chances for each of them out. */
    fun interface Net { fun look(pictures: FloatArray, count: Int): FloatArray }

    /** One number a second, 0..1. */
    class Heard(val sing: FloatArray, val clap: FloatArray, val talk: FloatArray)

    private val fft = Fft(N)
    private val re = FloatArray(N); private val im = FloatArray(N); private val power = FloatArray(N / 2 + 1)
    private var wait = FloatArray(N * 4); private var held = N / 2      // half a window of silence before the song
    private var cols = ArrayDeque<FloatArray>(); private var first = -WIDTH / 4      // number of the oldest column kept
    private var made = 0; private var sec = 0; private var samples = 0L
    private val batch = FloatArray(BATCH * BANDS * WIDTH); private var full = 0
    private val sing = ArrayList<Float>(); private val clap = ArrayList<Float>(); private val talk = ArrayList<Float>()

    init { repeat(WIDTH / 4) { cols.addLast(SILENT) } }

    /** The next [n] samples, [RATE] mono. */
    fun push(pcm: FloatArray, n: Int = pcm.size) {
        samples += n
        feed(pcm, n)
    }

    private fun feed(pcm: FloatArray, n: Int) {
        if (held + n > wait.size) wait = wait.copyOf(max(wait.size * 2, held + n))
        System.arraycopy(pcm, 0, wait, held, n); held += n
        var a = 0
        while (a + N <= held) { column(a); a += HOP }
        System.arraycopy(wait, a, wait, 0, held - a); held -= a
        ready()
    }

    private fun column(a: Int) {
        for (i in 0 until N) { re[i] = wait[a + i] * WINDOW[i]; im[i] = 0f }
        fft.run(re, im)
        for (k in power.indices) power[k] = re[k] * re[k] + im[k] * im[k]
        cols.addLast(FloatArray(BANDS) { b -> var s = 0f; val w = BANK[b]; val f = FROM[b]; for (k in w.indices) s += w[k] * power[f + k]; 10 * log10(max(s, 1e-10f)) })
        made++
    }

    /** Every second is looked at together with half a second on both sides. */
    private fun ready() {
        while (first + cols.size >= sec * 100 + WIDTH * 3 / 4) {
            while (first < sec * 100 - WIDTH / 4) { cols.removeFirst(); first++ }
            var top = -100f
            for (t in 0 until WIDTH) for (v in cols[t]) top = max(top, v)
            val at = full * BANDS * WIDTH
            for (t in 0 until WIDTH) { val c = cols[t]; for (b in 0 until BANDS) batch[at + b * WIDTH + t] = max(c[b], top - 120) }
            sec++
            if (++full == BATCH) look()
        }
    }

    private fun look() {
        if (full == 0) return
        val p = net.look(batch, full)
        for (i in 0 until full) {
            val o = i * KINDS
            sing += p[o + SINGING]; talk += p[o + SPEECH]
            clap += maxOf(p[o + CLAPPING], p[o + CHEERING], p[o + APPLAUSE])
        }
        full = 0
    }

    fun finish(): Heard {
        val want = (samples / RATE).toInt()
        val quiet = FloatArray(RATE)
        while (sec < want) feed(quiet, RATE)
        look()
        fun List<Float>.cut() = FloatArray(min(want, size)) { this[it] }
        return Heard(sing.cut(), clap.cut(), talk.cut())
    }

    companion object {
        const val RATE = 16_000
        const val BANDS = 64
        /** Picture columns the network looks at together: two seconds. Longer ones blur where the voice begins. */
        const val WIDTH = 200
        const val KINDS = 527
        const val BATCH = 8
        private const val N = 512; private const val HOP = 160
        private const val SPEECH = 0; private const val SINGING = 27; private const val CLAPPING = 63; private const val CHEERING = 66; private const val APPLAUSE = 67
        private val SILENT = FloatArray(BANDS) { -100f }
        private val WINDOW = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
        private val FROM = IntArray(BANDS)
        private val BANK: Array<FloatArray> = run {
            val top = 2595 * log10(1 + 8000 / 700.0)
            fun hz(i: Int) = 700 * (10.0.pow(top * i / (BANDS + 1) / 2595) - 1)
            Array(BANDS) { b ->
                val l = hz(b); val c = hz(b + 1); val r = hz(b + 2)
                val w = FloatArray(N / 2 + 1) { k -> val f = k * RATE.toDouble() / N; max(0.0, min((f - l) / (c - l), (r - f) / (r - c))).toFloat() }
                val a = w.indexOfFirst { it > 0 }
                if (a < 0) FloatArray(0) else { FROM[b] = a; w.copyOfRange(a, w.indexOfLast { it > 0 } + 1) }
            }
        }
    }
}
