package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Fourier transform for any power of two. One thread at a time. */
class Fft(val n: Int) : Turn {
    private val c = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val s = FloatArray(n / 2) { -sin(2 * PI * it / n).toFloat() }
    private val swap = IntArray(n).also { r -> val bits = Integer.numberOfTrailingZeros(n); for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits) }
    init { require(Integer.bitCount(n) == 1) }

    /** In place, forward and unscaled; exchange [re] and [im] for the way back. */
    override fun run(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) { val j = swap[i]; if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b } }
        var len = 2
        while (len <= n) {
            val half = len / 2; val step = n / len
            var i = 0
            while (i < n) {
                var t = 0
                for (a in i until i + half) {
                    val b = a + half; val wr = c[t]; val wi = s[t]; t += step
                    val x = re[b] * wr - im[b] * wi; val y = re[b] * wi + im[b] * wr
                    re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y
                }
                i += len
            }
            len *= 2
        }
    }
}

/**
 * The tune of a whole song as one line, heard straight out of the full music: in every
 * moment the note whose overtones stand out most, and over time the path that jumps least.
 * One value every [HOP_MS], in cents above 55 Hz like [PitchEar], 0 = no clear note.
 * Pure; tested.
 */
object TuneEar {
    const val RATE = 11_025
    const val HOP = 1024
    const val HOP_MS = HOP * 1000f / RATE
    private const val N = 2048; private const val PAD = 4096
    private const val STEP = 20                                  // cents between two candidates
    private val LOW = Melody.cents(98f).toInt(); private val HIGH = Melody.cents(1050f).toInt()
    private val BINS = (HIGH - LOW) / STEP + 1

    /** [pcm] = [RATE] mono. */
    fun listen(pcm: FloatArray): ShortArray {
        val frames = (pcm.size - N) / HOP + 1
        if (frames < 20) return ShortArray(0)
        val fft = Fft(PAD); val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
        val re = FloatArray(PAD); val im = FloatArray(PAD); val mag = FloatArray(PAD / 2)
        val rows = Array(frames) { FloatArray(BINS) }
        for (t in 0 until frames) {
            re.fill(0f); im.fill(0f)
            for (i in 0 until N) re[i] = pcm[t * HOP + i] * win[i]
            fft.run(re, im)
            for (k in mag.indices) mag[k] = sqrt(re[k] * re[k] + im[k] * im[k])
            salience(mag, rows[t])
        }
        return path(rows)
    }

    private fun salience(mag: FloatArray, row: FloatArray) {
        // a drum or a bass note is loud over a whole region: each peak counts against its neighbourhood
        val sum = FloatArray(mag.size + 1); for (k in mag.indices) sum[k + 1] = sum[k] + mag[k]
        val hz = RATE.toFloat() / PAD
        for (k in 36 until mag.size - 1) {
            val m = mag[k]
            if (m <= mag[k - 1] || m < mag[k + 1] || m < 0.02f) continue
            val w = max(20, k / 3); val a = max(0, k - w); val b = min(mag.size, k + w)
            val around = (sum[b] - sum[a]) / (b - a)
            if (m < around * 1.5f) continue
            val l = mag[k - 1]; val r = mag[k + 1]; val bend = l - 2 * m + r
            val f = (k + if (bend < 0) 0.5f * (l - r) / bend else 0f) * hz
            val power = m * min(m / around, 4f)
            var share = 1f
            for (h in 1..8) {
                val c = 1200f * ln(f / h / 55f) / LN2
                if (c < LOW - 40) break
                val at = (c - LOW) / STEP; val i = at.roundToInt()
                for (j in i - 2..i + 2) if (j in 0 until BINS) row[j] += power * share * max(0f, 1f - abs(at - j) / 2.5f)
                share *= 0.7f
            }
        }
    }

    private fun path(rows: Array<FloatArray>): ShortArray {
        val n = rows.size
        val tops = FloatArray(n) { rows[it].max() }
        val usual = tops.filter { it > 0 }.sorted().let { if (it.isEmpty()) return ShortArray(n) else it[it.size / 2] }
        var sum = FloatArray(BINS); val back = Array(n) { ShortArray(BINS) }
        for (t in 0 until n) {
            val next = FloatArray(BINS); val r = rows[t]
            // from anywhere, at the price of a big jump
            var any = 0; for (b in 1 until BINS) if (sum[b] > sum[any]) any = b
            for (b in 0 until BINS) {
                var top = sum[any] - JUMP * usual; var from = any
                for (p in max(0, b - REACH)..min(BINS - 1, b + REACH)) { val v = sum[p] - abs(p - b) * SLIDE * usual; if (v > top) { top = v; from = p } }
                next[b] = top + r[b]; back[t][b] = from.toShort()
            }
            sum = next
        }
        var b = sum.indices.maxByOrNull { sum[it] }!!
        val out = ShortArray(n)
        for (t in n - 1 downTo 0) {
            if (rows[t][b] > usual * 0.3f) out[t] = (LOW + b * STEP).toShort()
            b = back[t][b].toInt()
        }
        return out
    }

    private const val REACH = 12; private const val SLIDE = 0.008f; private const val JUMP = 0.5f
    private val LN2 = ln(2f)
}

/**
 * Finds the song somebody hums: compares the shape of the tune with the tunes of all songs,
 * in any key, somewhat faster or slower, starting anywhere. Pure; tested.
 */
object HumMatch {
    data class Hit(val id: String, /** 0 = the same, about 1 = nothing in common. */ val off: Float, val atMs: Long)

    /** Four values of [PitchEar] (23 ms each) make one of [TuneEar]: the middle one of those that are notes. */
    fun coarse(fine: ShortArray): ShortArray = ShortArray(fine.size / 4) { i ->
        val v = (0 until 4).map { fine[i * 4 + it].toInt() }.filter { it > 0 }.sorted()
        if (v.size < 2) 0 else v[v.size / 2].toShort()
    }

    /** What is left of the humming to compare: only notes, steps of [UNIT] cents within one octave. */
    fun query(tune: ShortArray): IntArray = tune.filter { it > 0 }.map { Math.floorMod((it / UNIT.toFloat()).roundToInt(), OCT) }.toIntArray()

    private const val UNIT = 20; private const val OCT = 1200 / UNIT
    private const val HOLE = 0.55f          // a moment without a note in the song
    private const val CAP = 240f
    private val COST = FloatArray(OCT) { val a = min(it, OCT - it) * UNIT; min(a / CAP, 1f).pow(0.8f) }

    /** The best place for [q] in [song] for one key; the mean cost and where it ends. */
    private fun warp(q: IntArray, song: IntArray, key: Int, stopAt: Float): Pair<Float, Int> {
        val m = song.size
        // rows of the last two query steps: a step in one is matched by one, two or half a step in the other
        var a = FloatArray(m) { BIG }; var b = FloatArray(m); var c = FloatArray(m)
        val price = FloatArray(OCT + 1); price[OCT] = HOLE
        fun prices(i: Int) { for (n in 0 until OCT) price[n] = COST[Math.floorMod(n - q[i] - key, OCT)] }
        prices(0); for (j in 0 until m) b[j] = price[song[j]]
        for (i in 1 until q.size) {
            if (q[i] != q[i - 1]) prices(i)
            c[0] = BIG; c[1] = b[0] + price[song[1]]; var low = c[1]
            for (j in 2 until m) {
                val x = price[song[j]]
                var v = b[j - 1]
                val fast = b[j - 2] + WARP; if (fast < v) v = fast             // the hummer is faster
                val slow = a[j - 1] + WARP + x; if (slow < v) v = slow         // slower
                v += x; c[j] = v; if (v < low) low = v
            }
            if (low > stopAt * q.size) return BIG to 0
            val t = a; a = b; b = c; c = t
        }
        var at = 0; for (j in 0 until m) if (b[j] < b[at]) at = j
        return b[at] / q.size to at
    }

    private const val WARP = 0.12f
    private const val BIG = 1e9f
    private fun line(tune: ShortArray, every: Int) = IntArray(tune.size / every) { val v = tune[it * every].toInt(); if (v <= 0) OCT else Math.floorMod((v / UNIT.toFloat()).roundToInt(), OCT) }

    /** The [take] songs closest to the humming, best first. [songs] = id → tune from [TuneEar]. */
    fun find(hum: ShortArray, songs: Map<String, ShortArray>, take: Int = 5, threads: Int = 1): List<Hit> {
        val q = query(hum)
        if (q.size < MIN_NOTES) return emptyList()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        try {
            // quickly through everything first, in wide steps of time and key; only the best get a closer look
            class Try(val id: String, val off: Float, val key: Int, val end: Int)
            fun look(id: String, every: Int, keys: IntProgression): Try? {
                val s = line(songs.getValue(id), every); val r = IntArray(q.size / every) { q[it * every] }
                if (s.size < max(8, r.size / 2)) return null
                var top = BIG; var key = 0; var end = 0
                for (k in keys) { val (v, e) = warp(r, s, Math.floorMod(k, OCT), top); if (v < top) { top = v; key = k; end = e * every } }
                return Try(id, top, key, end)
            }
            fun <T> best(l: Collection<T>, keep: Int, f: (T) -> Try?) =
                l.map { x -> pool.submit(java.util.concurrent.Callable { f(x) }) }.mapNotNull { it.get() }.sortedBy { it.off }.take(keep)
            var l = best(songs.keys, max(40, songs.size / 10)) { look(it, 3, 0 until OCT step 3) }
            l = best(l, max(24, take * 2)) { look(it.id, 2, 0 until OCT step 3) }
            l = best(l, take) { look(it.id, 1, it.key - 2..it.key + 2) }
            return l.map { Hit(it.id, it.off, ((it.end - q.size).coerceAtLeast(0) * TuneEar.HOP_MS).toLong()) }
        } finally { pool.shutdown() }
    }

    /** The first one stands out: in our tests nine of ten wrong answers were closer than this to the second. */
    fun sure(hits: List<Hit>) = hits.isNotEmpty() && hits[0].off < 0.36f && (hits.size < 2 || hits[1].off > hits[0].off * 1.1f)

    /** About three seconds of notes; less fits everywhere. */
    const val MIN_NOTES = 32
}
