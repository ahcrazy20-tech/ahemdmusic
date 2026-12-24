package com.ahmedsoliman.asmusic.core

/**
 * What a singer released last. Catalogues list everything under a singer's name, and for
 * Arab singers the top of that list is often a machine-made remix, a concert album or a
 * namesake's song; this keeps the real new songs. Pure, tested in NewestTest with what the
 * catalogues really answered (scripts/catalog_check.py). [Catalog.newest] fetches.
 */
object Newest {

    /** One song as the catalogue has it. [lead] = the singer asked for is its main artist. */
    data class Drop(
        val title: String, val artist: String, val album: String, val date: String,   // yyyy-MM-dd
        val trackNo: Int = 1, val trackCount: Int = 1, val lead: Boolean = true,
        val durationSec: Int = 0, val cover: String? = null
    ) {
        /** Without "(feat. …)", which uploads rarely carry. */
        val shortTitle: String get() = title.replace(Regex("(?i)\\s*[\\[(]\\s*(?:feat|ft|with)\\b[^\\])]*[\\])]"), "").trim().ifBlank { title }
        val day: String get() = date.split('-').takeIf { it.size == 3 }?.let { (y, m, d) -> "${d.toInt()}/${m.toInt()}/$y" } ?: date
        fun track() = Catalog.Track(shortTitle, artist, album.ifBlank { null }, cover, durationSec, date.take(4))
    }

    private val STAGE = Regex("(?i)(?<!\\p{L})(?:live|concert|festival|mawazine|season|medley|ميدلي|حفل[ةه]?|لايف|مهرجان|جلسات|جلسة)(?!\\p{L})")
    private val OTHER_SCRIPT = Regex("[\\u0370-\\u052F\\u0590-\\u05FF\\u0900-\\u0DFF\\u3040-\\u9FFF\\uAC00-\\uD7AF]")

    /** The newest real songs first. [today] = yyyy-MM-dd: what isn't out yet can't be played. */
    fun pick(all: List<Drop>, today: String, arabSinger: Boolean): List<Drop> = all
        .filter { it.date.length == 10 && it.date <= today && it.title.isNotBlank() }
        .filter { DupMatch.parse(it.title, it.artist).versions.isEmpty() && !STAGE.containsMatchIn(it.title) && !STAGE.containsMatchIn(it.album) }
        .filter { !arabSinger || !OTHER_SCRIPT.containsMatchIn(it.title) && (it.lead || knownGuest(it)) }
        .sortedWith(compareByDescending<Drop> { it.date }.thenBy { it.trackNo })
        .distinctBy { DupMatch.normalize(it.shortTitle) }

    /** A song of somebody else's with the singer on it: real when that somebody is known or the title is Arabic. */
    private fun knownGuest(d: Drop) = ArabArtists.hasArabic(d.title) ||
        d.artist.split('&', ',', '،').first().let { a -> ArabArtists.find(a)?.names?.any { ArabArtists.key(it) == ArabArtists.key(a) } == true }

    /** The songs of the newest album in [picked], in album order. */
    fun album(picked: List<Drop>): List<Drop> {
        val first = picked.firstOrNull { it.trackCount >= 4 && it.lead } ?: return emptyList()
        return picked.filter { it.album == first.album }.sortedBy { it.trackNo }
    }

    /** The Arab singer named in a sentence, for giving the AI facts about them. */
    fun singerIn(text: String): String? {
        val t = " " + DupMatch.normalize(text) + " "
        return ArabArtists.all.flatMap { e -> e.names.map { DupMatch.normalize(it) to e } }
            .filter { (n, _) -> n.length >= 4 && Regex("(?<=[ لوب])" + Regex.escape(n) + "(?= )").containsMatchIn(t) }
            .maxByOrNull { it.first.length }?.second?.ar
    }
}
