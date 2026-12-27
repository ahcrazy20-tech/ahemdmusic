package com.ahmedsoliman.asmusic.core

import kotlin.math.max
import kotlin.math.min

/**
 * A sheet of lyrics whose words know their moment: made by [time] from what [WordEar] heard,
 * kept as enhanced LRC (`[line]<word>…`), and read while the song plays by [lit].
 * Pure; tested.
 */
object WordSheet {

    /** Under this share of really heard words it is another song, another version or a remix. */
    const val ENOUGH = 0.3f
    /** The eye likes to be a moment ahead of the ear. */
    private const val EARLY = 100L
    private val SPACES = Regex("\\s+")
    /** "[كورس]", "كلمات: فلان", "(x2)": written on the sheet, never sung. */
    private val NOTE = Regex("^\\s*(?:[\\[({].*[])}]|[^:：]{2,24}[:：].*|[-–—*_.♪\\s]+)\\s*$")
    private val TIMES = Regex("^[(\\[]?(?:[xX×]\\s?\\d|\\d\\s?[xX×]|\\d)[)\\]]?$")

    fun words(text: String): List<String> = text.trim().split(SPACES).filter { it.isNotEmpty() }

    fun arabic(lines: List<Lyrics.Line>): Boolean {
        val t = lines.joinToString("") { it.text }
        val letters = t.count { it.isLetter() }
        return letters > 20 && t.count { it in '\u0600'..'\u06FF' && it.isLetter() } > letters * 0.6
    }

    /** The same lines with their words timed, or null when the song doesn't match the sheet. */
    fun time(lines: List<Lyrics.Line>, follow: (List<String>) -> WordEar.Found): List<Lyrics.Line>? {
        val timed = lines.any { it.atMs >= 0 }
        val sung = lines.filter { l -> !NOTE.matches(l.text) && words(l.text).any { sung(it) } }
        val all = sung.map { words(it.text) }
        // flat list of the words the singer has to say, and where each one stands
        val flat = ArrayList<String>(); val place = ArrayList<Pair<Int, Int>>()
        all.forEachIndexed { i, w -> w.forEachIndexed { k, x -> if (sung(x)) { flat += x; place += i to k } } }
        if (flat.size < 8) return null
        val found = follow(flat)
        if (found.sure < ENOUGH) return null
        val at = all.map { LongArray(it.size) { -1 } }
        found.at.forEachIndexed { n, t -> val (i, k) = place[n]; at[i][k] = t }

        // lines nobody could place keep the time they came with, moved by what the others were off
        val off = sung.indices.filter { sung[it].atMs >= 0 && at[it].any { t -> t >= 0 } }.map { at[it].first { t -> t >= 0 } - sung[it].atMs }.sorted()
        val shift = off.getOrElse(off.size / 2) { 0L }
        val out = ArrayList<Lyrics.Line>()
        sung.indices.forEach { i ->
            val t = at[i]
            if (t.any { it >= 0 }) out += line(sung[i].text, t)
            else if (sung[i].atMs >= 0) out += Lyrics.Line(max(0, sung[i].atMs + shift), sung[i].text)
        }
        // a sheet without times often writes the chorus once; the singer comes back to it
        if (!timed) out += again(all, sung.map { it.text }, found, out)
        val sorted = out.sortedBy { it.atMs }
        return sorted.mapIndexed { i, l ->
            val next = sorted.getOrNull(i + 1)?.atMs ?: Long.MAX_VALUE
            if (l.words.isEmpty()) l else l.copy(endMs = min(l.endMs, max(next, l.words.last() + 80)))
        }
    }

    private fun sung(w: String) = WordMatch.clean(w).isNotEmpty() && !TIMES.matches(w)

    private fun line(text: String, at: LongArray): Lyrics.Line {
        val t = at.copyOf()
        val known = t.indices.filter { t[it] >= 0 }
        for (i in t.indices) if (t[i] < 0) {
            val a = known.lastOrNull { it < i }; val b = known.firstOrNull { it > i }
            t[i] = when {
                a != null && b != null -> t[a] + (t[b] - t[a]) * (i - a) / (b - a)
                a != null -> t[a] + 350L * (i - a)
                else -> t[b!!] - 350L * (b - i)
            }
        }
        for (i in t.indices) { t[i] = max(0, t[i] - EARLY); if (i > 0 && t[i] < t[i - 1]) t[i] = t[i - 1] }
        return Lyrics.Line(t[0], text, t.asList(), t.last() + 900)
    }

    /** Lines that were sung again although the sheet has them once. */
    private fun again(all: List<List<String>>, texts: List<String>, f: WordEar.Found, have: List<Lyrics.Line>): List<Lyrics.Line> {
        val fold = all.map { l -> l.map(WordMatch::fold) }
        val flat = ArrayList<String>(); val place = ArrayList<Pair<Int, Int>>()
        fold.forEachIndexed { i, l -> l.forEachIndexed { k, w -> flat += w; place += i to k } }
        val out = ArrayList<Lyrics.Line>()
        var i = 0
        while (i < f.heard.size) {
            if (i in f.used) { i++; continue }
            var k = i; while (k < f.heard.size && k !in f.used) k++
            val run = f.heard.subList(i, k); i = k
            if (run.size < 4) continue
            val hits = WordMatch.match(flat, run.map { WordMatch.fold(it.word) })
            for ((n, h) in hits.entries.groupBy { place[it.key].first }) {
                val at = LongArray(all[n].size) { -1 }
                h.forEach { (w, r) -> at[place[w].second] = run[r].atMs }
                val need = all[n].count { sung(it) }
                if (h.size < 2 || h.size < need * 0.5f) continue
                val l = line(texts[n], at)
                // hits far apart belong to different moments
                if (l.words.last() - l.atMs > 1500L * all[n].size + 2000) continue
                if ((have + out).none { it.words.isNotEmpty() && l.atMs < it.words.last() + 200 && it.atMs < l.words.last() + 200 }) out += l
            }
        }
        return out
    }

    // ------------------------------------------------------------------ on the screen

    /** How many words of [l] are sung at [now]; 2.5 = the third one is halfway. [next] = when the next line begins. */
    fun lit(l: Lyrics.Line, now: Long, next: Long?): Float {
        val n = words(l.text).size
        if (n == 0 || l.atMs < 0 || now < l.atMs) return 0f
        if (l.words.size == n) {
            val i = l.words.indexOfLast { it <= now }
            if (i < 0) return 0f
            val a = l.words[i]; val b = if (i < n - 1) l.words[i + 1] else max(l.endMs, a + 200)
            // a held word fills slowly, but a pause after it is not part of the word
            return i + ((now - a).toFloat() / (b - a).coerceIn(80, 1600)).coerceIn(0f, 1f)
        }
        // nobody timed the words: longer ones get more of the line
        val end = next?.takeIf { it > l.atMs } ?: (l.atMs + 4000)
        val part = ((now - l.atMs).toFloat() / min(end - l.atMs, 7000L).coerceAtLeast(1000)).coerceIn(0f, 1f)
        val len = words(l.text).map { it.length + 1 }; var left = part * len.sum()
        len.forEachIndexed { i, x -> if (left < x) return i + left / x; left -= x }
        return n.toFloat()
    }

    // ------------------------------------------------------------------ in a file

    private const val HEAD = "[re:tarab "
    private fun stamp(ms: Long) = "%02d:%02d.%03d".format(java.util.Locale.ROOT, ms / 60_000, ms / 1000 % 60, ms % 1000)

    /** [of] = the sheet these times belong to; when somebody edits it they are out of date. */
    fun write(lines: List<Lyrics.Line>, of: String): String = buildString {
        append(HEAD).append(of.trim().hashCode()).append("]\n")
        for (l in lines) {
            append('[').append(stamp(l.atMs)).append(']')
            val w = words(l.text)
            if (l.words.size == w.size && w.isNotEmpty()) {
                w.forEachIndexed { i, x -> append('<').append(stamp(l.words[i])).append('>').append(x).append(' ') }
                append('<').append(stamp(l.endMs)).append('>')
            } else append(l.text)
            append('\n')
        }
    }

    fun belongs(file: String, of: String) = file.startsWith("$HEAD${of.trim().hashCode()}]")

    private val WORD = Regex("<(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?>([^<]*)")

    /** Text of one line after its `[time]`: plain, or with a time before every word. */
    fun read(atMs: Long, text: String): Lyrics.Line {
        val m = if ('<' in text) WORD.findAll(text).toList() else emptyList()
        if (m.isEmpty()) return Lyrics.Line(atMs, text.trim())
        val at = ArrayList<Long>(); val w = ArrayList<String>(); var end = 0L
        for (x in m) {
            val (min, sec, frac, said) = x.destructured
            val t = min.toLong() * 60_000 + sec.toLong() * 1000 + frac.padEnd(3, '0').take(3).toLong()
            val here = words(said)
            if (here.isEmpty()) end = t
            here.forEach { at += t; w += it }
        }
        val plain = text.substringBefore('<').trim()
        if (plain.isNotEmpty()) { words(plain).reversed().forEach { at.add(0, atMs); w.add(0, it) } }
        return Lyrics.Line(atMs, w.joinToString(" "), at, max(end, (at.lastOrNull() ?: atMs) + 200))
    }
}
