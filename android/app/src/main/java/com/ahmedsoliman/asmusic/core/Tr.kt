package com.ahmedsoliman.asmusic.core

import java.util.concurrent.ConcurrentHashMap

/**
 * The interface language. The code keeps its English sentences; this turns them into
 * Arabic at the moment they are drawn, from `res/raw/ar.txt` (one "English|Arabic" per
 * line, `{}` = a part that changes: a number, a song, an artist). A sentence with no
 * line there simply stays in English, so a missing translation never breaks a screen.
 * Pure Kotlin so the matching rules are tested.
 */
object Tr {

    private class Template(val literal: String, val regex: Regex, val out: String, val weight: Int)

    @Volatile var arabic = false
    /** Reads the dictionary the first time it is needed. */
    @Volatile var source: () -> Sequence<String> = { emptySequence() }

    private class Dict(val exact: Map<String, String>, val templates: List<Template>)
    @Volatile private var dict: Dict? = null
    private val cache = ConcurrentHashMap<String, String>()

    fun reset() { dict = null; cache.clear() }

    private fun dict(): Dict = dict ?: synchronized(this) {
        dict ?: build(runCatching { source().toList() }.getOrDefault(emptyList())).also { dict = it }
    }

    private fun build(lines: List<String>): Dict {
        val exact = HashMap<String, String>()
        val templates = ArrayList<Template>()
        for (l in lines) {
            val cut = l.indexOf('|')
            if (cut <= 0) continue
            val en = l.substring(0, cut).trim().replace("\\n", "\n")
            val ar = l.substring(cut + 1).trim().replace("\\n", "\n")
            if (ar.isEmpty()) continue
            if ("{}" !in en) { exact[en] = ar; continue }
            val parts = en.split("{}")
            // a changing part never crosses " · " or a line: those join separate sentences
            val rx = parts.joinToString("([^·\\n]+?)") { Regex.escape(it) }
            templates += Template(parts.maxByOrNull { it.length }.orEmpty(), Regex(rx), ar, parts.sumOf { it.length })
        }
        // the most specific sentence wins: "Removed {} duplicate files" before "Removed {}"
        templates.sortByDescending { it.weight }
        return Dict(exact, templates)
    }

    /** [s] in the interface language. */
    fun tr(s: String): String {
        if (!arabic || s.isEmpty() || s.length > 600) return s
        cache[s]?.let { return it }
        val out = translate(s) ?: s
        if (cache.size > 3000) cache.clear()   // progress lines ("Downloading 41%") add up
        cache[s] = out
        return out
    }

    private fun translate(raw: String): String? {
        // some parts are drawn on their own as " · 3 songs": the dot stays outside
        val s = raw.trim { it.isWhitespace() || it == '·' }
        // nothing Latin in it: a number, a time, or already Arabic
        if (s.none { it in 'a'..'z' || it in 'A'..'Z' }) return null
        val hit = dict().exact[s]
            // "2 new, 5 updated" is two short sentences, not one long "{} updated"
            ?: join(s, ", ", all = true)
            ?: one(s)
            ?: join(s, " · ", all = false)
            ?: join(s, "\n", all = false)
            ?: join(s, " — ", all = true)
            ?: join(s, ". ", all = true)
            ?: return null
        val at = raw.indexOf(s)
        return raw.substring(0, at) + hit + raw.substring(at + s.length)
    }

    private fun one(s: String): String? {
        val d = dict()
        d.exact[s]?.let { return it }
        for (t in d.templates) {
            if (s.length <= t.weight || !s.contains(t.literal)) continue
            val m = t.regex.matchEntire(s) ?: continue
            var i = 0
            return buildString {
                var from = 0
                while (true) {
                    val at = t.out.indexOf("{}", from)
                    if (at < 0) { append(t.out, from, t.out.length); break }
                    append(t.out, from, at)
                    i++
                    val part = m.groupValues.getOrNull(i).orEmpty()
                    // "Finding the starter pack…": a lower-case part is our own words, a name isn't
                    append(if (part.firstOrNull()?.isLowerCase() == true) d.exact[part] ?: part else part)
                    from = at + 2
                }
            }
        }
        // the same sentence with or without its full stop
        if (s.endsWith(".") && !s.endsWith("..")) d.exact[s.dropLast(1)]?.let { return "$it." }
        return null
    }

    private fun join(s: String, sep: String, all: Boolean): String? {
        if (sep !in s) return null
        val parts = s.split(sep)
        val done = parts.map { p ->
            val t = p.trim()
            if (t.none { it in 'a'..'z' || it in 'A'..'Z' }) p to false else {
                // one level deeper: "A · B — C"
                val x = one(t) ?: if (sep == " · " || sep == "\n") join(t, " — ", true) ?: join(t, ". ", true) ?: join(t, ", ", true) else null
                (x ?: p) to (x != null)
            }
        }
        if (done.none { it.second }) return null
        if (all && done.any { (p, ok) -> !ok && p.any { it in 'a'..'z' || it in 'A'..'Z' } }) return null
        return done.joinToString(if (sep == ", ") "، " else sep) { it.first }
    }
}

/** Short form used where text is not drawn by a Text (toasts, notifications, snackbars). */
fun tr(s: String): String = Tr.tr(s)
