package com.ahmedsoliman.asmusic.core

/**
 * Finds a song in the library from how someone *says* it: "عمرو دياب تملي معاك" finds
 * "Tamally Maak" by "Amr Diab". [DupMatch] compares two clean title/artist pairs; here the
 * words come in any order, with or without the singer. Pure, tested in LibraryFindTest.
 */
object LibraryFind {

    private val SKIP = setOf(
        "ال", "el", "al", "the", "a", "by", "of", "for", "song", "songs", "لي", "من", "بتاعه", "بتاعت", "بتاع", "اغنيه", "الاغنيه", "اغاني"
    )

    private fun words(s: String) = DupMatch.normalize(s).split(' ').filter { it.isNotBlank() && it !in SKIP }
    private fun arabic(w: String) = w.any { it in '\u0600'..'\u06FF' }

    /** The word itself, then without what Arabic glues to its front: "لعمرو" → "عمرو", "الدنيا" → "دنيا". */
    private fun forms(w: String): List<String> {
        if (!arabic(w) || w.length < 4) return listOf(w)
        val out = arrayListOf(w)
        if (w.startsWith("ال")) out.add(w.drop(2))
        if (w[0] in "لوب") out.add(w.drop(1))
        return out
    }

    private fun same(said: String, word: String): Boolean = forms(said).any { a ->
        forms(word).any { b ->
            if (a == b) return@any true
            if (arabic(a) != arabic(b)) DupMatch.skeleton(a).let {
                // one consonant is enough only between two short words ("عين" / "ain")
                it.length >= (if (maxOf(a.length, b.length) <= 4) 1 else 2) && it == DupMatch.skeleton(b)
            }
            else minOf(a.length, b.length) >= 4 && DupMatch.levenshtein(a, b) <= 1
        }
    }

    /**
     * The song meant by [query], or null. Every word said must be in the title or the
     * singer's name, and they must cover at least half of the title, so a singer's name
     * alone is not a song.
     */
    fun <T> find(query: String, items: List<T>, title: (T) -> String, artist: (T) -> String): T? =
        findAll(query, items, title, artist).firstOrNull()

    /** Every song that fits [query] equally well: two singers may have a song of that name. */
    fun <T> findAll(query: String, items: List<T>, title: (T) -> String, artist: (T) -> String): List<T> {
        val said = words(query)
        if (said.isEmpty()) return emptyList()
        val best = ArrayList<T>()
        var bestScore = 0.0
        for (it in items) {
            val name = words(artist(it))
            val song = DupMatch.parse(title(it), artist(it)).words.filter { w -> w !in SKIP }
            if (song.isEmpty()) continue
            val all = song + name + words(title(it))
            if (!said.all { s -> all.any { w -> same(s, w) } }) continue
            val covered = song.count { w -> said.any { s -> same(s, w) } }.toDouble() / song.size
            // a title that is only the singer's name says nothing about the song
            if (covered < 0.5 || covered < bestScore) continue
            if (covered > bestScore) best.clear()
            best.add(it); bestScore = covered
        }
        return best
    }

    /** Every word of [said] is in [text], in either alphabet. */
    fun within(said: String, text: String): Boolean {
        val s = words(said)
        val t = words(text)
        return s.isNotEmpty() && s.all { a -> t.any { same(a, it) } }
    }
}
