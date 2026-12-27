package com.ahmedsoliman.asmusic.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Listens to a piece of a song and says how it *sounds*: its speed, how lively it is, how
 * bright, and the colour of its sound. Names and genres say little about Arabic songs (a
 * sad one can be called "حبيبي يا نور العين"), the sound itself does. No Android and no
 * internet in here, so it is tested on made-up rhythms (SoundSenseTest); decoding the
 * files and remembering the answers is [SongSense]'s job.
 */
object SoundSense {

    /**
     * [bpm] 0 = no clear beat. [energy] and [bright] go 0..1. [colour] is the balance
     * between [BANDS] slices of the spectrum, in tens of dB around their own middle.
     */
    data class Sound(val bpm: Int, val energy: Float, val bright: Float, val colour: FloatArray) {
        override fun equals(other: Any?) = other is Sound && other.bpm == bpm && other.energy == energy &&
            other.bright == bright && other.colour.contentEquals(colour)
        override fun hashCode() = bpm * 31 + energy.hashCode()
    }

    enum class Mood { CALM, MIDDLE, LIVELY }

    const val RATE = 11025
    private const val N = 512
    private const val HOP = 128
    const val BANDS = 10

    /** [pcm] = mono samples (-1..1) at [rate] per second. Null when it is too short or silent. */
    fun listen(pcm: FloatArray, rate: Int = RATE): Sound? {
        val frames = (pcm.size - N) / HOP + 1
        if (rate <= 0 || frames < 4 * rate / HOP) return null            // under four seconds
        val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * Math.PI * it / N)).toFloat() }
        val re = FloatArray(N); val im = FloatArray(N)
        val half = N / 2
        val edges = IntArray(BANDS + 1) { b ->
            // slices of equal musical width, from 60 Hz up
            val hz = 60.0 * Math.pow((rate / 2.0) / 60.0, b / BANDS.toDouble())
            (hz * N / rate).roundToInt().coerceIn(1, half)
        }.also { e -> for (i in 1..BANDS) if (e[i] <= e[i - 1]) e[i] = (e[i - 1] + 1).coerceAtMost(half) }

        val before = FloatArray(half)
        val onset = FloatArray(frames)
        val band = DoubleArray(BANDS)
        var power = 0.0
        var centre = 0.0; var weight = 0.0
        for (f in 0 until frames) {
            val at = f * HOP
            var e = 0.0
            for (i in 0 until N) { val v = pcm[at + i]; re[i] = v * window[i]; im[i] = 0f; e += v * v }
            power += e / N
            fft(re, im)
            var rise = 0f
            for (k in 1 until half) {
                val m = sqrt(re[k] * re[k] + im[k] * im[k])
                val l = ln(1f + 20f * m)
                if (f > 0 && l > before[k]) rise += l - before[k]
                before[k] = l
                centre += k.toDouble() * m; weight += m.toDouble()
            }
            for (b in 0 until BANDS) for (k in edges[b] until edges[b + 1]) band[b] += (re[k] * re[k] + im[k] * im[k]).toDouble()
            onset[f] = rise / half
        }
        power /= frames
        if (power < 1e-7) return null                                    // silence

        val fps = rate.toDouble() / HOP
        val beat = beat(onset, fps)
        val hz = if (weight > 0) centre / weight * rate / N else 0.0
        val bright = ((hz - 500) / 2300).coerceIn(0.0, 1.0).toFloat()
        val loud = ((10 * log10(power) + 32) / 22).coerceIn(0.0, 1.0)    // -32 dB .. -10 dB
        val hits = (hitsPerSecond(onset, fps) / 6).coerceIn(0.0, 1.0)
        val punch = (punch(onset) / 0.16).coerceIn(0.0, 1.0)
        val energy = (0.34 * loud + 0.22 * hits + 0.30 * punch + 0.14 * bright).toFloat()

        val db = FloatArray(BANDS) { b -> log10(band[b] / (edges[b + 1] - edges[b]).coerceAtLeast(1) + 1e-9).toFloat() }
        val mid = db.average().toFloat()
        return Sound(beat, energy, bright, FloatArray(BANDS) { (db[it] - mid).coerceIn(-4f, 4f) })
    }

    /**
     * The speed, from how the hits repeat: a beat's gap also shows up at two, three and four
     * gaps, so those are added up. Equal candidates go to the one nearest 110, where most
     * songs live, because half and double speed fit any rhythm too.
     */
    private fun beat(onset: FloatArray, fps: Double): Int {
        val mean = onset.average().toFloat()
        val x = FloatArray(onset.size) { onset[it] - mean }
        var zero = 0.0
        for (v in x) zero += v * v
        if (zero <= 1e-9) return 0
        val longest = (fps * 60 / MIN_BPM * 4).toInt() + 2
        val auto = DoubleArray(minOf(longest, x.size - 1)) { lag ->
            var s = 0.0
            for (i in lag until x.size) s += x[i] * x[i - lag]
            s / zero * x.size / (x.size - lag)
        }
        fun at(lag: Double): Double {
            val i = lag.toInt()
            if (i + 1 >= auto.size) return 0.0
            val p = lag - i
            return auto[i] * (1 - p) + auto[i + 1] * p
        }
        var best = 0.0; var bpm = 0.0
        var b = MIN_BPM
        while (b <= MAX_BPM) {
            val lag = fps * 60 / b
            val fit = (at(lag) + 0.7 * at(2 * lag) + 0.4 * at(3 * lag) + 0.5 * at(4 * lag)) / 2.6
            val oct = ln(b / 110) / ln(2.0)
            val score = fit * exp(-0.5 * (oct / 0.9) * (oct / 0.9))
            if (score > best) { best = score; bpm = b }
            b += 0.5
        }
        return if (best < 0.10) 0 else bpm.roundToInt()
    }
    private const val MIN_BPM = 60.0
    private const val MAX_BPM = 190.0

    private fun hitsPerSecond(onset: FloatArray, fps: Double): Double {
        val mean = onset.average()
        val gap = (fps * 0.09).toInt().coerceAtLeast(1)
        var n = 0; var last = -gap
        for (i in 1 until onset.size - 1) {
            if (onset[i] > mean * 1.6 && onset[i] > 0.02 && onset[i] >= onset[i - 1] && onset[i] > onset[i + 1] && i - last >= gap) { n++; last = i }
        }
        return n / (onset.size / fps)
    }

    /** How hard the hits stand out of the rest: drums high, strings and voice low. */
    private fun punch(onset: FloatArray): Double {
        val s = onset.sortedArray()
        return (s[(s.size * 0.95).toInt().coerceAtMost(s.size - 1)] - s[s.size / 2]).toDouble()
    }

    // ------------------------------------------------------------- comparing

    /** 0 = the same sound; around 1 and more = nothing in common. */
    fun distance(a: Sound, b: Sound): Double {
        var c = 0.0
        for (i in 0 until minOf(a.colour.size, b.colour.size)) { val d = (a.colour[i] - b.colour[i]).toDouble(); c += d * d }
        val colour = sqrt(c / BANDS)
        val speed = if (a.bpm == 0 || b.bpm == 0) (if (a.bpm == b.bpm) 0.0 else 0.35) else {
            // 70 and 140 feel related: half and double count as near
            val o = abs(ln(a.bpm.toDouble() / b.bpm) / ln(2.0))
            minOf(o, abs(o - 1) + 0.15)
        }
        return 1.3 * abs(a.energy - b.energy) + 0.5 * colour + 0.9 * speed + 0.4 * abs(a.bright - b.bright)
    }

    /** The ids in [others] that sound most like [of], nearest first. */
    fun like(of: Sound, others: Map<String, Sound>, take: Int): List<String> =
        others.entries.map { it.key to distance(of, it.value) }.sortedBy { it.second }.take(take).map { it.first }

    /**
     * Calm and lively are judged against the rest of the library (a rock fan's calm is not a
     * tarab fan's calm), but never against plain sense: a quiet song is not "lively" just
     * because everything else is quieter.
     */
    fun moods(all: Map<String, Sound>): Map<String, Mood> {
        if (all.isEmpty()) return emptyMap()
        val sorted = all.values.map { it.energy }.sorted()
        val low = sorted[(sorted.size * 0.33).toInt().coerceAtMost(sorted.lastIndex)].coerceIn(0.25f, 0.55f)
        val high = sorted[(sorted.size * 0.67).toInt().coerceAtMost(sorted.lastIndex)].coerceIn(0.42f, 0.75f)
        return all.mapValues { (_, s) -> when { s.energy >= maxOf(high, low) -> Mood.LIVELY; s.energy <= low -> Mood.CALM; else -> Mood.MIDDLE } }
    }

    /** Good to run to: steps land on the beat at 145-185 a minute, or on every half beat. */
    fun runs(s: Sound): Boolean = s.energy >= 0.4f && (s.bpm in 145..185 || s.bpm in 73..92)

    /**
     * Orders a set so that it flows: each song is followed by the one nearest to it in sound,
     * starting from the calmest ([rising]) or simply from the first.
     */
    fun flow(ids: List<String>, sounds: Map<String, Sound>, rising: Boolean = false): List<String> {
        val known = ids.filter { it in sounds }.toMutableList()
        if (known.size < 3) return ids
        if (rising) return known.sortedBy { sounds.getValue(it).energy } + ids.filter { it !in sounds }
        val out = ArrayList<String>(ids.size)
        var now = known.removeAt(0)
        out.add(now)
        while (known.isNotEmpty()) {
            val s = sounds.getValue(now)
            now = known.minByOrNull { distance(s, sounds.getValue(it)) }!!
            known.remove(now)
            out.add(now)
        }
        return out + ids.filter { it !in sounds }
    }

    // ------------------------------------------------------------- saving

    fun write(s: Sound): String = listOf(s.bpm.toString(), round(s.energy), round(s.bright)).plus(s.colour.map { round(it) }).joinToString(",")

    fun read(t: String): Sound? {
        val p = t.split(',').map { it.toFloatOrNull() ?: return null }
        if (p.size != 3 + BANDS) return null
        return Sound(p[0].toInt(), p[1], p[2], FloatArray(BANDS) { p[3 + it] })
    }

    private fun round(v: Float) = ((v * 1000).roundToInt() / 1000f).toString()

    /** In place, length a power of two. */
    internal fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
        }
        var len = 2
        while (len <= n) {
            val step = n / len
            for (i in 0 until n step len) for (k in 0 until len / 2) {
                val c = COS[k * step]; val s = SIN[k * step]
                val a = i + k; val b = a + len / 2
                val x = re[b] * c - im[b] * s; val y = re[b] * s + im[b] * c
                re[b] = re[a] - x; im[b] = im[a] - y
                re[a] += x; im[a] += y
            }
            len = len shl 1
        }
    }
    private val COS = FloatArray(N / 2) { cos(-2 * Math.PI * it / N).toFloat() }
    private val SIN = FloatArray(N / 2) { sin(-2 * Math.PI * it / N).toFloat() }
}
