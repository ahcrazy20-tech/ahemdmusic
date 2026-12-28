package com.ahmedsoliman.asmusic.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The chords of a song, for somebody who wants to play along. A small trained network (CREMA by
 * Brian McFee and Juan Pablo Bello, BSD licence) says how likely each of 170 chords is about ten
 * times a second; this joins them on the beats into a sheet that can be read while playing.
 * Pure; tested.
 */
object Chords {
    const val RATE = 44_100
    /** Samples from one answer of the network to the next. */
    const val HOP = 4096
    const val LABELS = 170
    enum class Kind(val sign: String, val arabic: String, val minor: Boolean) {
        MAJOR("", "ماجور", false), MINOR("m", "مينور", true), SEVEN("7", "سابعة", false), MINOR7("m7", "مينور سابعة", true),
        MAJOR7("maj7", "ماجور سابعة", false), DIM("dim", "ناقص", true), SUS("sus", "معلّق", false)
    }
    /** [root] 0 = C … 11 = B, -1 = no chord. */
    data class Chord(val fromMs: Int, val toMs: Int, val root: Int, val kind: Kind = Kind.MAJOR)

    private val NAMES = listOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")
    private val ARABIC = listOf("دو", "دو دييز", "ري", "مي بيمول", "مي", "فا", "فا دييز", "صول", "لا بيمول", "لا", "سي بيمول", "سي")

    /** [shift] = semitones the player moved the song by; [plain] leaves only major and minor. */
    fun name(c: Chord, shift: Int = 0, plain: Boolean = false) = if (c.root < 0) "–" else note(c.root + shift, false) + simple(c, plain).sign
    fun arabic(c: Chord, shift: Int = 0, plain: Boolean = false) = if (c.root < 0) "" else note(c.root + shift, true) + " " + simple(c, plain).arabic
    fun note(n: Int, arabic: Boolean) = (if (arabic) ARABIC else NAMES)[Math.floorMod(n, 12)]
    private fun simple(c: Chord, plain: Boolean) = if (!plain) c.kind else if (c.kind.minor) Kind.MINOR else Kind.MAJOR

    // the network's 170 answers are sorted as words; each one goes to one of our states (root * kinds + kind, the last = none)
    private val KINDS = Kind.entries.size; private val STATES = 12 * KINDS + 1
    private val TO: IntArray = run {
        val roots = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        val kinds = mapOf("maj" to Kind.MAJOR, "maj6" to Kind.MAJOR, "aug" to Kind.MAJOR, "min" to Kind.MINOR, "min6" to Kind.MINOR, "minmaj7" to Kind.MINOR, "7" to Kind.SEVEN,
            "min7" to Kind.MINOR7, "maj7" to Kind.MAJOR7, "dim" to Kind.DIM, "dim7" to Kind.DIM, "hdim7" to Kind.DIM, "sus2" to Kind.SUS, "sus4" to Kind.SUS)
        (roots.flatMap { r -> kinds.keys.map { "$r:$it" } } + listOf("N", "X")).sorted().map { l ->
            if (':' !in l) STATES - 1 else roots.indexOf(l.substringBefore(':')) * KINDS + kinds.getValue(l.substringAfter(':')).ordinal
        }.toIntArray()
    }

    /** [tags] = [LABELS] chances for every frame; [beats] in ms, chords change on them. Without a beat the song is cut into even pieces. */
    fun sheet(tags: FloatArray, beats: DoubleArray?): List<Chord> {
        val n = tags.size / LABELS
        if (n < 8) return emptyList()
        val end = n * HOP * 1000.0 / RATE
        val marks = ArrayList<Double>()
        if (beats != null && beats.size > 8) {
            // the beat goes on before the drummer comes in and after he stops
            val g = beats[1] - beats[0]; var x = beats[0]; while (x - g > 0) x -= g
            while (x < beats[0] - 1) { marks += x; x += g }
            beats.forEach { marks += it }
            val h = beats.last() - beats[beats.size - 2]; x = beats.last() + h; while (x < end) { marks += x; x += h }
        } else { var x = 0.0; while (x < end) { marks += x; x += 400 } }
        val edges = (listOf(0.0) + marks.filter { it > 100 && it < end - 100 } + end).distinct(); val seg = edges.size - 1
        val v = FloatArray(STATES); val from = Array(seg) { IntArray(STATES) }; val s = FloatArray(STATES)
        for (i in 0 until seg) {
            val a = (edges[i] / 1000 * RATE / HOP).roundToInt().coerceIn(0, n - 1); val b = (edges[i + 1] / 1000 * RATE / HOP).roundToInt().coerceIn(a + 1, n)
            s.fill(0f)
            for (t in a until b) for (l in 0 until LABELS) s[TO[l]] += tags[t * LABELS + l] / (b - a)
            val best = v.indices.maxByOrNull { v[it] }!!; val leave = v[best] - CHANGE
            for (k in 0 until STATES) { val e = ln(s[k] + 0.004f); if (v[k] >= leave) from[i][k] = k else { v[k] = leave; from[i][k] = best }; s[k] = v[k] + e }
            s.copyInto(v)
        }
        var k = v.indices.maxByOrNull { v[it] }!!; val path = IntArray(seg)
        for (i in seg - 1 downTo 0) { path[i] = k; k = from[i][k] }
        val out = ArrayList<Chord>()
        for (i in 0 until seg) {
            val none = path[i] == STATES - 1; val root = if (none) -1 else path[i] / KINDS; val kind = if (none) Kind.MAJOR else Kind.entries[path[i] % KINDS]
            val last = out.lastOrNull(); val to = edges[i + 1].roundToInt()
            if (last != null && last.root == root && last.kind == kind) out[out.size - 1] = last.copy(toMs = to) else out += Chord(edges[i].roundToInt(), to, root, kind)
        }
        return out
    }

    fun at(s: List<Chord>, ms: Long): Int { var a = 0; var b = s.size - 1; while (a < b) { val m = (a + b + 1) / 2; if (s[m].fromMs <= ms) a = m else b = m - 1 }; return a }

    /** The move, in semitones, that turns most of a song into chords a beginner can hold on a guitar without a barré. */
    fun easier(s: List<Chord>): Int {
        val easy = setOf(0, 2, 4, 7, 9, 2 + 12, 4 + 12, 9 + 12)
        val t = FloatArray(24); s.forEach { if (it.root >= 0) t[it.root + if (it.kind.minor) 12 else 0] += (it.toMs - it.fromMs).toFloat() }
        return (-5..6).maxByOrNull { m -> (0 until 24).sumOf { c -> if ((c % 12 + m + 12) % 12 + c / 12 * 12 in easy) t[c].toDouble() else 0.0 } - abs(m) * t.sum() * 0.012 }!!
    }

    /** How many cents the recording lies above (or below) concert pitch, from [KeyFit.colour]: an instrument has to be tuned to it. */
    fun off(colour: FloatArray): Int {
        if (colour.size != 60) return 0
        // every fifth place belongs to the same note of the piano, 0 = exactly in tune
        val f = FloatArray(5) { o -> (0 until 12).sumOf { (colour[it * 5 + o] - colour.min()).toDouble() }.toFloat() }
        var x = 0f; var y = 0f; for (o in 0 until 5) { val a = 2 * Math.PI * o / 5; x += f[o] * kotlin.math.cos(a).toFloat(); y += f[o] * kotlin.math.sin(a).toFloat() }
        return (kotlin.math.atan2(y, x) / (2 * Math.PI) * 100).roundToInt()
    }

    private const val CHANGE = 2.2f
}

/**
 * Which maqam a song moves in. A maqam is a scale with steps the piano doesn't have (the
 * three-quarter tones of Rast, Bayati, Sikah and Saba) and a note it comes home to, so both are
 * looked at: how long each note sounds, measured finely, and where the melody rests. A song may
 * wander through several; the answer is the one it spends most of its time in. Pure; tested.
 */
object Maqam {
    enum class Kind(val arabic: String, val english: String, val steps: IntArray, /** The step the melody likes to rest on besides the first. */ val second: Int) {
        AJAM("عجم", "Ajam", intArrayOf(0, 200, 400, 500, 700, 900, 1100), 700), NAHAWAND("نهاوند", "Nahawand", intArrayOf(0, 200, 300, 500, 700, 800, 1050), 700),
        KURD("كرد", "Kurd", intArrayOf(0, 100, 300, 500, 700, 800, 1000), 500), HIJAZ("حجاز", "Hijaz", intArrayOf(0, 100, 400, 500, 700, 800, 1000), 500),
        BAYATI("بياتي", "Bayati", intArrayOf(0, 150, 300, 500, 700, 800, 1000), 500), RAST("راست", "Rast", intArrayOf(0, 200, 350, 500, 700, 900, 1050), 700),
        SIKAH("سيكاه", "Sikah", intArrayOf(0, 150, 350, 550, 700, 850, 1050), 350), SABA("صبا", "Saba", intArrayOf(0, 150, 300, 400, 700, 800, 1000), 300)
    }
    /** [tonic] in cents above C of concert pitch; [sure] 0..1; [other] = the next likely one. */
    class Guess(val kind: Kind, val tonic: Int, val sure: Float, val other: Kind) { /** The nearest piano note. */ val note get() = Math.floorMod((tonic / 100f).roundToInt(), 12) }

    private const val UNIT = 10; private const val OCT = 1200 / UNIT

    /** [tune] = cents above 55 Hz for every frame of [PitchEar], 0 = nobody sings: the singer's own melody. */
    fun ofMelody(tune: ShortArray): Guess? {
        val h = FloatArray(OCT); val rest = FloatArray(OCT); var sung = 0
        var run = 0
        for (i in tune.indices) {
            val c = tune[i].toInt()
            if (c <= 0) { if (run > 12) for (k in max(0, i - 14) until i - 2) if (tune[k] > 0) put(rest, tune[k] + 900f, 1f); run = 0; continue }
            run++; sung++
            // a held note says more than a slide through it
            val still = if (i > 2 && tune[i - 2] > 0) abs(c - tune[i - 2]) else 200
            put(h, c + 900f, if (still < 25) 1f else 0.25f)
        }
        return if (sung < 400) null else decide(h, rest)
    }

    /** From the whole sound when the singer's voice isn't apart: [colour] of [KeyFit] (a fifth of a semitone each, from A), [end] = the same for the last seconds. */
    fun ofSound(colour: FloatArray, end: FloatArray?): Guess? {
        if (colour.size != 60) return null
        fun wide(c: FloatArray): FloatArray { val low = c.min(); val h = FloatArray(OCT); for (i in c.indices) put(h, i * 20f + 900f, c[i] - low); return h }
        return decide(wide(colour), end?.takeIf { it.size == 60 }?.let { wide(it) } ?: FloatArray(OCT))
    }

    private fun put(h: FloatArray, cents: Float, w: Float) {
        val x = cents / UNIT; val a = kotlin.math.floor(x).toInt()
        for (d in -2..3) { val e = (x - a - d) * UNIT / 14f; h[Math.floorMod(a + d, OCT)] += w * exp(-e * e / 2) }
    }

    private fun decide(h: FloatArray, rest: FloatArray): Guess? {
        fun even(x: FloatArray): FloatArray { val s = x.sum(); return if (s <= 0f) x else FloatArray(OCT) { sqrt(x[it] / s) } }
        val a = even(h); val r = even(rest)
        val e = sqrt(a.map { it * it }.sum()); if (e <= 0f) return null
        val all = ArrayList<Triple<Float, Kind, Int>>()
        for (k in Kind.entries) {
            val t = FloatArray(OCT); k.steps.forEachIndexed { i, c -> put(t, c.toFloat(), if (i == 0) 1.5f else if (c == k.second) 1.25f else 1f) }
            for (i in t.indices) t[i] = sqrt(t[i]); val n = sqrt(t.map { it * it }.sum())
            for (o in 0 until OCT) {
                var s = 0f; for (i in 0 until OCT) s += t[i] * a[(i + o) % OCT]
                var home = 0f; for (i in -3..3) home = max(home, r[Math.floorMod(o + i, OCT)])
                all += Triple(s / n / e + home * 0.55f, k, o)
            }
        }
        val best = all.maxByOrNull { it.first }!!; val second = all.filter { it.second != best.second }.maxByOrNull { it.first }!!
        return Guess(best.second, best.third * UNIT, ((best.first - second.first) * 14).coerceIn(0f, 1f), second.second)
    }
}
