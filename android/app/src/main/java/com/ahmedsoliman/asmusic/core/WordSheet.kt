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
        val lyric = lines.filter { l -> !NOTE.matches(l.text) && words(l.text).any { sung(it) } }
        if (lyric.sumOf { l -> words(l.text).count { sung(it) } } < 8) return null
        var sheet = lyric
        var found = follow(said(sheet))
        if (found.sure < ENOUGH) return null
        // a sheet without times often writes the chorus once; the singer comes back to it
        if (lines.none { it.atMs >= 0 }) {
            val order = unfold(sheet.map { words(it.text) }, found)
            if (order.size > sheet.size) { sheet = order.map { lyric[it] }; found = follow(said(sheet)) }
        }
        val at = sheet.map { LongArray(words(it.text).size) { -1 } }
        var n = 0
        sheet.forEachIndexed { i, l -> words(l.text).forEachIndexed { k, w -> if (sung(w)) at[i][k] = found.at[n++] } }

        // lines nobody could place keep the time they came with, moved by what the others were off
        val off = sheet.indices.filter { sheet[it].atMs >= 0 && at[it].any { t -> t >= 0 } }.map { at[it].first { t -> t >= 0 } - sheet[it].atMs }.sorted()
        val shift = off.getOrElse(off.size / 2) { 0L }
        val out = sheet.mapIndexedNotNull { i, l ->
            if (at[i].any { it >= 0 }) line(l.text, at[i]) else if (l.atMs >= 0) Lyrics.Line(max(0, l.atMs + shift), l.text) else null
        }.sortedBy { it.atMs }
        return out.mapIndexed { i, l ->
            val next = out.getOrNull(i + 1)?.atMs ?: Long.MAX_VALUE
            if (l.words.isEmpty()) l else l.copy(endMs = min(l.endMs, max(next, l.words.last() + 80)))
        }
    }

    private fun said(sheet: List<Lyrics.Line>) = sheet.flatMap { l -> words(l.text).filter { sung(it) } }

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

    /** The lines in the order they are really sung, the ones that come back included. */
    internal fun unfold(sheet: List<List<String>>, f: WordEar.Found): List<Int> {
        val flat = ArrayList<String>(); val row = ArrayList<Int>()
        sheet.forEachIndexed { i, l -> l.filter { sung(it) }.forEach { flat += WordMatch.fold(it); row += i } }
        val size = IntArray(sheet.size).also { s -> row.forEach { s[it]++ } }
        val heard = f.heard.map { WordMatch.fold(it.word) }
        val taken = BooleanArray(heard.size)
        class Sung(val row: Int, val from: Int, val to: Int)
        val out = ArrayList<Sung>()

        /** Heard words that belong to one singing of a line: strays far from the rest are left out. */
        fun keep(row: Int, hits: List<Int>): Boolean {
            val h = hits.sorted(); var best = 0 to 0; var a = 0
            for (b in h.indices) { while (h[b] - h[a] > size[row] * 1.5f + 1 || f.heard[h[b]].atMs - f.heard[h[a]].atMs > 1300L * size[row] + 2500) a++; if (b - a > best.second - best.first) best = a to b }
            val part = h.subList(best.first, best.second + 1)
            if (part.size < 2 && size[row] > 1 || part.size < size[row] * 0.45f) return false
            // the words between them were this line too, only misheard
            for (k in part.first()..part.last()) taken[k] = true
            out += Sung(row, part.first(), part.last()); return true
        }
        f.hits.entries.groupBy({ row[it.key] }, { it.value }).forEach { (r, h) -> keep(r, h) }
        var again = true; var rounds = 0
        while (again && rounds++ < 12) {
            again = false
            var i = 0
            while (i < heard.size) {
                if (taken[i]) { i++; continue }
                var k = i; while (k < heard.size && !taken[k]) k++
                val from = i; i = k
                if (k - from < 3) continue
                WordMatch.match(flat, heard.subList(from, k)).entries.groupBy({ row[it.key] }, { it.value + from })
                    .forEach { (r, h) -> if (size[r] > 1 && keep(r, h)) again = true }
            }
        }
        // lines that were never recognised stay where the sheet has them
        val order = out.sortedBy { it.from }.map { it.row }.toMutableList()
        for (r in sheet.indices) if (size[r] > 0 && r !in order) {
            val before = order.indexOf(order.filter { it < r }.maxOrNull() ?: -1)
            order.add(before + 1, r)
        }
        // 4, (5), 6 sung again: the fifth was there as well
        var p = 0
        while (p < order.size - 1) { if (order[p + 1] == order[p] + 2 && size[order[p] + 1] > 0) order.add(p + 1, order[p] + 1); p++ }
        return order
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
