package com.ahmedsoliman.asmusic.core

/**
 * Splits "A & B", "A و B", "A feat. B", "A x B" into one main singer plus the guests.
 * The main singer becomes the artist (so per-artist playlists group correctly) and the
 * guests move into the title as "(feat. B)". Real band names with "&" stay whole.
 */
object TitleParse {

    private val SPLIT = Regex(
        "(?i)\\s+(?:&|و|x|×|and|feat\\.?|ft\\.?|featuring)\\s+|\\s*[,،/]\\s*|\\s*&\\s*"
    )
    private val FEAT = Regex("(?i)\\s*[\\(\\[]?\\s*\\b(?:feat|ft|featuring)\\b\\.?\\s+([^\\)\\]]+?)\\s*[\\)\\]]?\\s*$")

    private val BANDS = setOf(
        "simon&garfunkel", "earthwindfire", "earthwind&fire", "hall&oates", "mumford&sons", "florence+themachine",
        "brooks&dunn", "bob marley&thewailers".replace(" ", ""), "kool&thegang", "prince&therevolution"
    )

    private fun isBand(name: String, online: Boolean): Boolean {
        val k = Intel.nameKey(name)
        if (BANDS.any { Intel.nameKey(it) == k }) return true
        if (!online) return false
        val a = runCatching { Catalog.findArtist(name) }.getOrNull() ?: return false
        return Intel.nameKey(a.name) == k
    }

    /** Returns (title, artist) with duets and features sorted out. */
    fun split(title: String, artist: String, online: Boolean): Pair<String, String> {
        var t = title.trim()
        var a = artist.trim()
        val others = ArrayList<String>()

        FEAT.find(t)?.let { m ->
            others.addAll(m.groupValues[1].split(SPLIT).map { it.trim() }.filter { it.length >= 2 })
            t = t.removeRange(m.range).trim()
        }

        val parts = a.split(SPLIT).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size > 1 && parts.all { it.length >= 2 && !TagFixer.suspicious(it) } && !isBand(a, online)) {
            a = parts[0]
            others.addAll(parts.drop(1))
        }

        val guests = others.distinctBy { Intel.nameKey(it) }.filter { Intel.nameKey(it) != Intel.nameKey(a) }
        if (guests.isNotEmpty() && !t.contains("feat", true) && !t.contains("ft.", true)) {
            t = "$t (feat. ${guests.joinToString(", ")})"
        }
        return t to a
    }
}
