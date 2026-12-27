package com.ahmedsoliman.asmusic.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Follows the words of an Arabic song: takes the words somebody wrote down and finds the
 * moment each one is sung. A small speech network ([Net], run by [WordNet]) hears most of
 * the words by itself; those are matched to the written ones, and what lies between them is
 * fitted in by asking the network how well each split sounds. Pure; tested, and measured on
 * real songs by `scripts/words_check.py`.
 */
class WordEar(private val net: Net, private val bpe: Bpe) {

    /** The three parts of the network. */
    interface Net {
        /** [mel] = [MEL] rows of [frames] values. Returns one row of numbers per [FRAME_MS]. */
        fun hear(mel: FloatArray, frames: Int): Array<FloatArray>
        class After(val pred: FloatArray, val h: FloatArray, val c: FloatArray)
        /** What the network expects once [token] has been said; [before] = null at the start. */
        fun after(token: Int, before: After?): After
        /** Scores of all [Bpe.size] tokens, then of the [STEPS] durations. */
        fun score(heard: FloatArray, pred: FloatArray): FloatArray
    }

    data class Heard(val word: String, val atMs: Long)
    /** [at] = when each word starts, -1 where nothing fits. [sure] = share of the words that were really heard. */
    class Found(val at: LongArray, val sure: Float, val heard: List<Heard>, /** Written word → heard word. */ val hits: Map<Int, Int>)

    /** Every word the network recognises by itself. */
    fun listen(e: Array<FloatArray>): List<Heard> {
        val out = ArrayList<Heard>(); val word = StringBuilder(); var from = 0
        fun close() { if (word.isNotEmpty()) out += Heard(word.toString(), ms(from)); word.clear() }
        var state = net.after(BLANK, null); var t = 0; var same = 0
        while (t < e.size) {
            val s = net.score(e[t], state.pred)
            val k = best(s, 0, bpe.size); val d = best(s, bpe.size, bpe.size + STEPS)
            if (k == BLANK) { t += max(d, 1); same = 0; continue }
            val piece = bpe.text(k)
            if (piece.startsWith(Bpe.SPACE)) { close(); from = t }
            if (word.isEmpty()) from = t
            word.append(piece.removePrefix(Bpe.SPACE))
            state = net.after(k, state); t += d
            if (d > 0) same = 0 else if (++same >= 10) { t++; same = 0 }
        }
        close()
        return out
    }

    private var lastSong: Array<FloatArray>? = null
    private var lastHeard: List<Heard> = emptyList()

    /** Times for [words]; [stop] is asked now and then. */
    fun follow(e: Array<FloatArray>, words: List<String>, stop: () -> Boolean = { false }): Found {
        // asked twice about the same song when lines turn out to be missing on the sheet
        val heard = if (e === lastSong) lastHeard else listen(e).also { lastSong = e; lastHeard = it }
        if (stop() || words.isEmpty()) return Found(LongArray(words.size) { -1 }, 0f, heard, emptyMap())
        val hits = WordMatch.match(words.map(WordMatch::fold), heard.map { WordMatch.fold(it.word) })
        val at = LongArray(words.size) { i -> hits[i]?.let { heard[it].atMs } ?: -1 }
        var budget = 60_000            // questions to the network: a few seconds on a phone
        var i = 0
        while (i < at.size && !stop()) {
            if (at[i] >= 0) { i++; continue }
            var k = i; while (k < at.size && at[k] < 0) k++
            val a = if (i == 0) 0L else at[i - 1]; val b = if (k == at.size) e.size * FRAME_MS else at[k]
            // before the first and after the last word nobody knows how far to look
            val from = if (i == 0) max(a, b - LONGEST) else a
            val to = if (k == at.size) min(b, a + LONGEST) else b
            if (to - from in (k - i) * 180L..LONGEST) {
                // the neighbours go in as well, or the first word would swallow their ends
                val first = max(0, i - 1); val last = min(at.size, k + 1)
                val pieces = (first until last).map { bpe.split(WordMatch.clean(words[it])) }
                val fa = frame(from); val fb = min(e.size, frame(to) + 4)
                val ids = pieces.flatMap { it.asIterable() }.toIntArray()
                val cost = (fb - fa) * (ids.size + 1)
                if (ids.isNotEmpty() && ids.size < (fb - fa) * 2 && cost <= budget) {
                    budget -= cost
                    val got = fit(e, fa, fb, ids)
                    var p = 0
                    for (w in first until last) { if (at[w] < 0 && p < got.size) at[w] = ms(fa + got[p]).coerceIn(from, to); p += pieces[w - first].size }
                }
            }
            i = k
        }
        return Found(at, hits.size.toFloat() / words.size, heard, hits)
    }

    /** The likeliest frame (counted from [fa]) at which each of [ids] begins, if exactly these are said there. */
    private fun fit(e: Array<FloatArray>, fa: Int, fb: Int, ids: IntArray): IntArray {
        val n = fb - fa; val u = ids.size; val w = u + 1
        val preds = ArrayList<FloatArray>(w); var st = net.after(BLANK, null); preds += st.pred
        for (k in ids) { st = net.after(k, st); preds += st.pred }
        val sum = FloatArray((n + 1) * w) { NEVER }; val back = IntArray((n + 1) * w); sum[0] = 0f
        for (t in 0 until n) for (j in 0..u) {
            val here = sum[t * w + j]
            if (here <= NEVER / 2) continue
            val s = net.score(e[fa + t], preds[j])
            val all = total(s, 0, bpe.size); val steps = total(s, bpe.size, bpe.size + STEPS)
            for (d in 0 until STEPS) {
                val to = min(n, t + d); val long = here + s[bpe.size + d] - steps - all
                if (d > 0) (long + s[BLANK]).let { if (it > sum[to * w + j]) { sum[to * w + j] = it; back[to * w + j] = t * 2 } }
                if (j < u) (long + s[ids[j]]).let { if (it > sum[to * w + j + 1]) { sum[to * w + j + 1] = it; back[to * w + j + 1] = t * 2 + 1 } }
            }
        }
        val at = IntArray(u); var t = n; var j = u
        while (j > 0) { val b = back[t * w + j]; if (b and 1 == 1) at[--j] = b shr 1; t = b shr 1; if (t == 0 && b and 1 == 0) break }
        return at
    }

    private fun best(s: FloatArray, a: Int, b: Int): Int { var k = a; for (i in a until b) if (s[i] > s[k]) k = i; return k - a }
    private fun total(s: FloatArray, a: Int, b: Int): Float {
        var top = s[a]; for (i in a until b) if (s[i] > top) top = s[i]
        var sum = 0.0; for (i in a until b) if (s[i] > top - 20) sum += Math.exp((s[i] - top).toDouble())
        return top + ln(sum).toFloat()
    }

    companion object {
        const val RATE = 16_000
        const val MEL = 128
        const val FRAME_MS = 80L
        const val STEPS = 5
        const val BLANK = 0
        private const val LONGEST = 25_000L
        private const val NEVER = -1e9f
        private fun ms(frame: Int) = frame * FRAME_MS
        private fun frame(ms: Long) = (ms / FRAME_MS).toInt()

        /**
         * The whole song through the network in pieces of half a minute, so memory stays small.
         * [pcm] (16 kHz mono) is asked for samples from..to. Null when [stop] said so.
         */
        fun hearAll(net: Net, size: Int, stop: () -> Boolean, progress: (Float) -> Unit, pcm: (Int, Int) -> FloatArray): Array<FloatArray>? {
            val out = ArrayList<FloatArray>(size / 1280 + 1)
            val step = 24 * RATE; val edge = 3 * RATE
            var s = 0
            while (s < size) {
                if (stop()) return null
                val a = max(0, s - edge); val b = min(size, s + step + edge)
                val mel = Mel.of(pcm(a, b))
                if (mel.isEmpty()) break
                val e = net.hear(mel, mel.size / MEL)
                val k0 = (s - a) / 1280; val k1 = if (b >= size) e.size else min(e.size, (s + step - a) / 1280)
                for (k in k0 until k1) out += e[k]
                s += step
                if (b >= size) break
                progress(s.toFloat() / size)
            }
            return out.toTypedArray()
        }
    }
}

/** Cuts words into the pieces the network was taught (its own list of pieces and merges). */
class Bpe(private val pieces: List<String>, merges: List<Pair<String, String>>) {
    val size get() = pieces.size
    private val ids = HashMap<String, Int>().also { m -> pieces.forEachIndexed { i, s -> m[s] = i } }
    private val rank = HashMap<Pair<String, String>, Int>().also { m -> merges.forEachIndexed { i, p -> m.putIfAbsent(p, i) } }
    fun text(id: Int) = pieces[id]
    fun split(word: String): IntArray {
        if (word.isEmpty()) return IntArray(0)
        val s = (SPACE + word).map { it.toString() }.toMutableList()
        while (s.size > 1) {
            val i = (0 until s.size - 1).minByOrNull { rank[s[it] to s[it + 1]] ?: Int.MAX_VALUE }!!
            if (s[i] to s[i + 1] !in rank) break
            s[i] = s[i] + s[i + 1]; s.removeAt(i + 1)
        }
        return IntArray(s.size) { ids[s[it]] ?: 1 }
    }
    companion object { const val SPACE = "▁" }
}

/** The picture of the sound the network was trained on: 128 mel bands, one column each 10 ms (Kaldi's recipe). */
object Mel {
    private const val N = 512; private const val LEN = 400; private const val HOP = 160
    private val window = FloatArray(LEN) { (0.5 - 0.5 * cos(2 * PI * it / (LEN - 1))).pow(0.85).toFloat() }
    private fun mel(hz: Double) = 1127 * ln(1 + hz / 700)
    private val first = IntArray(WordEar.MEL); private val bank: Array<FloatArray>
    init {
        val lo = mel(20.0); val d = (mel(8000.0) - lo) / (WordEar.MEL + 1)
        bank = Array(WordEar.MEL) { b ->
            val l = lo + b * d
            val w = FloatArray(N / 2) { k -> val m = mel(k * 16_000.0 / N); max(0.0, min((m - l) / d, (l + 2 * d - m) / d)).toFloat() }
            val a = w.indexOfFirst { it > 0 }.coerceAtLeast(0)
            first[b] = a; w.copyOfRange(a, w.indexOfLast { it > 0 }.coerceAtLeast(a) + 1)
        }
    }

    /** [WordEar.MEL] rows, each with one value per 10 ms of [pcm] (16 kHz mono, -1..1). */
    fun of(pcm: FloatArray): FloatArray {
        val n = (pcm.size + HOP / 2) / HOP
        if (n < 8 || pcm.size < LEN) return FloatArray(0)
        val out = FloatArray(WordEar.MEL * n); val re = FloatArray(N); val im = FloatArray(N); val f = FloatArray(LEN); val power = FloatArray(N / 2)
        for (t in 0 until n) {
            var mean = 0f
            for (i in 0 until LEN) {
                var k = t * HOP + HOP / 2 - LEN / 2 + i
                if (k < 0) k = -k - 1
                if (k >= pcm.size) k = 2 * pcm.size - 1 - k
                f[i] = pcm[k] * 32768f; mean += f[i]
            }
            mean /= LEN
            for (i in 0 until LEN) f[i] -= mean
            re.fill(0f); im.fill(0f)
            for (i in 0 until LEN) re[i] = (f[i] - 0.97f * f[if (i == 0) 0 else i - 1]) * window[i]
            SoundSense.fft(re, im)
            for (k in 0 until N / 2) power[k] = re[k] * re[k] + im[k] * im[k]
            for (b in 0 until WordEar.MEL) {
                var s = 0f; val w = bank[b]; val a = first[b]
                for (k in w.indices) s += w[k] * power[a + k]
                out[b * n + t] = ln(max(s, 1.1920929e-7f))
            }
        }
        return out
    }
}

/** Compares written words with heard ones: spelling differs, songs repeat, singers skip. */
object WordMatch {
    private val MARKS = Regex("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED\\u0640]")
    private val JUNK = Regex("[^\\p{L}\\p{N}]")
    private val TWICE = Regex("(.)\\1+")

    /** The word without vowel marks and punctuation, as the network writes it. */
    fun clean(w: String) = JUNK.replace(MARKS.replace(w, ""), "").replace('ٱ', 'ا')

    /** The same for words that sound alike: أ/ا, ة/ه, ى/ي, حبيبيييي/حبيبي. */
    fun fold(w: String) = TWICE.replace(
        clean(w).map { when (it) { 'أ', 'إ', 'آ' -> 'ا'; 'ة' -> 'ه'; 'ى', 'ئ' -> 'ي'; 'ؤ' -> 'و'; else -> it } }.filter { it != 'ء' }.joinToString(""), "$1"
    )

    /** 1 = the same, 0 = nothing alike. */
    fun alike(a: String, b: String): Float {
        if (a == b) return if (a.isEmpty()) 0f else 1f
        if (a.isEmpty() || b.isEmpty() || abs(a.length - b.length) > 2) return 0f
        var p = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val q = IntArray(b.length + 1); q[0] = i + 1
            for (j in b.indices) q[j + 1] = min(min(p[j + 1], q[j]) + 1, p[j] + if (a[i] == b[j]) 0 else 1)
            p = q
        }
        return 1f - p[b.length].toFloat() / max(a.length, b.length)
    }

    private fun worth(a: String, b: String): Float {
        val s = alike(a, b)
        return if (s > 0.6f) (s - 0.55f) / 0.45f * min(a.length, 5) / 3f else 0f
    }

    /** Written word → heard word, both in order. A word next to another match counts more than a lonely one. */
    fun match(written: List<String>, heard: List<String>): Map<Int, Int> {
        val n = written.size; val m = heard.size; val w = m + 1
        val sum = FloatArray((n + 1) * w); val way = ByteArray((n + 1) * w); val hit = BooleanArray((n + 1) * w)
        for (i in 1..n) for (j in 1..m) {
            val at = i * w + j
            var top = sum[at - w]; var k = 1
            if (sum[at - 1] > top) { top = sum[at - 1]; k = 2 }
            val v = worth(written[i - 1], heard[j - 1])
            if (v > 0) {
                val near = hit[at - w - 1] || (i > 1 && hit[at - 2 * w - 1]) || (j > 1 && hit[at - w - 2])
                val s = sum[at - w - 1] + if (near) v else v * 0.6f
                if (s > top) { top = s; k = 3; hit[at] = true }
            }
            sum[at] = top; way[at] = k.toByte()
        }
        val out = HashMap<Int, Int>(); var i = n; var j = m
        while (i > 0 && j > 0) when (way[i * w + j].toInt()) { 3 -> { out[--i] = --j }; 1 -> i--; else -> j-- }
        return out
    }
}
