package com.ahmedsoliman.asmusic.core

/**
 * "عمر دياب" is Amr Diab misheard, "تامر عشور" may be Tamer Ashour. Finds the singer that was
 * probably meant, and reads the answer to "did you mean…?". Pure, tested in NameGuessTest.
 */
object NameGuess {

    /** [fixed] = sure enough to use; otherwise ask about [ask]. */
    data class Guess(val fixed: String? = null, val ask: List<String> = emptyList())

    /** The same singer in both alphabets counts once. */
    fun person(name: String): String = ArabArtists.key(name).let { k ->
        ArabArtists.find(name)?.takeIf { e -> e.names.any { ArabArtists.key(it) == k } }?.id ?: k
    }

    fun known(said: String, mine: List<String>): Boolean {
        val k = ArabArtists.key(said)
        return k.isNotEmpty() && (mine.any { ArabArtists.key(it) == k } || ArabArtists.find(said)?.names?.any { ArabArtists.key(it) == k } == true)
    }

    /** null = the name is known, or nothing is close to it. [mine] = the singers of this library. */
    fun near(said: String, mine: List<String>, most: Int = 2): Guess? {
        val k = ArabArtists.key(said)
        if (k.length < 6 || known(said, mine)) return null
        val own = mine.map { person(it) }.toSet()
        val limit = if (k.length >= 8) most else 1
        val close = (mine + ArabArtists.all.flatMap { it.names }).asSequence().distinct()
            .map { it to ArabArtists.key(it) }.filter { (_, n) -> n.length >= 6 && kotlin.math.abs(n.length - k.length) <= limit }
            .map { (name, n) -> Triple(name, person(name), DupMatch.levenshtein(n, k)) }.filter { it.third <= limit }
            .sortedWith(compareBy({ it.third }, { it.second !in own })).distinctBy { it.second }.toList()
        if (close.isEmpty()) return null
        val first = close.first()
        // one letter away from a singer they listen to, and from nobody else
        if (first.third == 1 && first.second in own && close.count { it.third == 1 } == 1) return Guess(fixed = first.first)
        return Guess(ask = close.take(2).map { it.first })
    }

    /** What is kept after "did you mean…?", in words they can read and delete, and that the AI understands too. */
    fun lesson(heard: String, meant: String) = "لما أقول \"${heard.trim()}\" أقصد \"${meant.trim()}\""
    private val LESSON = Regex("^لما (?:أقول|اقول) \"(.+)\" (?:أقصد|اقصد) \"(.+)\"$")

    /** Whom they mean by [heard], from the [notes]; the name itself when they said it was right. null = never asked. */
    fun learned(heard: String, notes: List<String>): String? {
        val k = ArabArtists.key(heard)
        return notes.asReversed().firstNotNullOfOrNull { n -> LESSON.matchEntire(n)?.takeIf { ArabArtists.key(it.groupValues[1]) == k }?.groupValues?.get(2) }
            ?.let { if (ArabArtists.key(it) == k) heard else it }
    }

    private val PLACES = listOf(
        setOf("الاول", "الاولي", "الاولاني", "الاولانيه", "اول واحد", "اول واحده", "اول حاجه", "1", "first", "the first", "the first one", "اي حاجه", "اي واحد", "اي واحده", "either", "any"),
        setOf("التاني", "التانيه", "الثاني", "الثانيه", "تاني واحد", "تاني واحده", "2", "second", "the second", "the second one"),
        setOf("التالت", "التالته", "الثالث", "الثالثه", "تالت واحد", "تالت واحده", "3", "third", "the third", "the third one")
    )

    /** Which of [labels] was chosen, -1 = none: they said something else. */
    fun pick(said: String, labels: List<String>): Int {
        val t = AskRules.fold(said).trim(' ', '.', '،', ',', '!', '؟', '?').removePrefix("قصدي ").removePrefix("اقصد ")
        labels.indexOfFirst { AskRules.fold(it) == t }.takeIf { it >= 0 }?.let { return it }
        PLACES.indexOfFirst { t in it }.takeIf { it >= 0 }?.let { return if (it < labels.size) it else -1 }
        return labels.indices.filter { LibraryFind.within(t, labels[it]) }.singleOrNull() ?: -1
    }
}
