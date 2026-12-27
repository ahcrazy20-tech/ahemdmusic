package com.ahmedsoliman.asmusic.core

import java.util.concurrent.ConcurrentHashMap

/**
 * Names as a driver should see them: one short line. "اتنين مجانين تامر حسني و ياسمينا
 * العبد Etneen Magneen Tamer Hosny (feat. …)" is shown as "اتنين مجانين", with the singer
 * under it. Only what is shown changes; the library keeps its own titles. Used by the car,
 * the notification and Bluetooth displays. Pure Kotlin, tested in CarTextTest.
 */
object CarText {

    data class Line(val title: String, val artist: String)

    private val SPACES = Regex("\\s+")
    private val FEAT = Regex("(?i)[(\\[]\\s*(?:feat|ft|featuring)\\b[^)\\]]*[)\\]]?")
    private val FEAT_TAIL = Regex("(?i)\\s(?:feat|ft|featuring)\\b\\.?\\s.*$")
    private val BRACKET = Regex("[(\\[{]([^)\\]}]*)[)\\]}]?")
    /** Brackets that make it another recording: they stay. */
    private val VERSION = Regex("(?i)remix|live|acoustic|cover|slowed|sped|instrumental|karaoke|version|part|ريمكس|لايف|حفل|موسيقى|عزف|كاريوكي|نسخة|الجزء")
    private val PIECES = Regex("\\s*[|｜•·]\\s*|\\s+[-–—]+\\s+|[-–—|]+\\s*$|^\\s*[-–—|]+")
    private val HASHTAG = Regex("#\\S+")
    private val SINGERS = Regex("\\s*[,،&/]\\s*")

    private val LINK = setOf("و", "مع", "and", "with", "x", "ft", "feat", "featuring", "&")
    private val JUNK = listOf(
        "official music video", "official lyric video", "official lyrics video", "official video", "official audio",
        "official clip", "music video", "lyric video", "lyrics video", "with lyrics", "full hd", "high quality",
        "official", "video", "videoclip", "clip", "lyrics", "lyric", "audio", "visualizer", "hd", "hq", "4k", "1080p", "720p",
        "exclusive", "vevo", "النسخه الاصليه", "جوده عاليه", "مع الكلمات", "بالكلمات", "كلمات اغنيه", "كلمات الاغنيه", "فيديو كليب",
        "فيديو", "ڤيديو", "كليب", "حصريا", "حصري", "اغنيه", "الاغنيه"
    ).map { it.split(' ') }.sortedByDescending { it.size }

    private class Word(val text: String) {
        val key: String = DupMatch.normalize(text).replace(" ", "")
        val arabic: Boolean = text.any { it in '\u0600'..'\u06FF' }
        val latin: Boolean = text.any { it in 'a'..'z' || it in 'A'..'Z' }
    }

    private val cache = ConcurrentHashMap<String, Line>()

    /** The two lines for a song, worked out once. */
    fun of(title: String, artist: String): Line {
        val k = key(title, artist)
        cache[k]?.let { return it }
        if (cache.size > 8000) cache.clear()
        return Line(title(title, artist, Tr.arabic), singer(artist)).also { cache[k] = it }
    }

    /** [of] when it was worked out before, else the names as they are: never slow, for long queues. */
    fun ready(title: String, artist: String): Line = cache[key(title, artist)] ?: Line(title, artist)

    private fun key(title: String, artist: String) = "${Tr.arabic}\u0000$title\u0000$artist"

    /** The singer in the language of the app; nothing for the stand-in name of songs without one. */
    fun singer(artist: String): String {
        val a = artist.trim()
        if (a.equals("AS Music", true) || a.equals(TagFixer.UNKNOWN, true)) return ""
        val whole = ArabArtists.shown(a)
        if (whole != a) return whole
        return a.split(SINGERS).filter { it.isNotBlank() }.joinToString("، ") { ArabArtists.shown(it) }.takeIf { Tr.arabic } ?: a
    }

    fun title(raw: String, artist: String, arabic: Boolean): String {
        var s = raw.replace('_', ' ')
        val version = BRACKET.findAll(s).map { it.groupValues[1].trim() }
            .firstOrNull { VERSION.containsMatchIn(it) && !FEAT.containsMatchIn("($it)") && it.length <= 24 }
        s = FEAT.replace(s, " ")
        s = BRACKET.replace(s, " ")
        s = FEAT_TAIL.replace(s, " ")
        s = HASHTAG.replace(s, " ")
        val names = names(artist)
        val pieces = s.split(PIECES).map { p -> words(p) }.filter { it.isNotEmpty() }
            .flatMap { scripts(it) }
            .map { dropJunk(dropSinger(it, names)) }
            .filter { it.isNotEmpty() }
        val best = pieces.firstOrNull { p -> p.any { if (arabic) it.arabic else it.latin } } ?: pieces.firstOrNull()
        val out = best?.joinToString(" ") { it.text }?.trim(' ', '-', '.', ',', '،', ':', '"', '“', '”').orEmpty()
        if (out.count { it.isLetterOrDigit() } < 2) return SPACES.replace(raw.trim(), " ")
        return if (version != null) "$out ($version)" else out
    }

    private fun words(s: String): List<Word> = s.split(SPACES).filter { it.isNotBlank() }.map { Word(it) }

    /**
     * The same title written twice, once in each alphabet, becomes two pieces. A single
     * foreign word inside an Arabic title ("Ex حبيبي") belongs to it and stays.
     */
    private fun scripts(w: List<Word>): List<List<Word>> {
        val ar = w.count { it.arabic }
        val la = w.count { it.latin && it.key !in LINK }
        if (ar == 0 || la == 0) return listOf(w)
        if (la == 1 || ar == 1) {
            val one = if (la == 1) w.first { it.latin && it.key !in LINK } else w.first { it.arabic }
            val same = w.any { it !== one && it.arabic != one.arabic && DupMatch.skeleton(it.key).let { k -> k.length >= 2 && k == DupMatch.skeleton(one.key) } }
            val junk = JUNK.any { it.size == 1 && it[0] == one.key }
            if (!same && !junk) return listOf(w)
        }
        val runs = ArrayList<MutableList<Word>>()
        var last: Boolean? = null
        for (x in w) {
            val side = if (x.arabic) true else if (x.latin) false else last
            if (runs.isEmpty() || (side != null && last != null && side != last)) runs.add(mutableListOf())
            runs.last().add(x)
            if (side != null) last = side
        }
        return runs
    }

    private fun names(artist: String): List<List<String>> =
        (artist.split(SINGERS) + artist).filter { it.isNotBlank() }
            .flatMap { a -> ArabArtists.find(a)?.names.orEmpty() + a }
            .map { n -> DupMatch.normalize(n).split(' ').filter { it.isNotBlank() } }
            .filter { it.isNotEmpty() }.distinct().sortedByDescending { it.size }

    /** The singer is on the line below already, and so is "و فلان" right behind the name. */
    private fun dropSinger(w: List<Word>, names: List<List<String>>): List<Word> {
        for (n in names) {
            for (at in 0..w.size - n.size) {
                if (!n.indices.all { w[at + it].key == n[it] }) continue
                val before = w.subList(0, at).dropLastWhile { it.key in LINK }
                var after = w.subList(at + n.size, w.size)
                if (after.firstOrNull()?.key in LINK) {
                    // the guest's name ends the title, or it is only "و" left over
                    after = if (before.isNotEmpty() && after.size <= 4) emptyList() else after.drop(1)
                }
                val rest = before + after
                if (rest.isEmpty()) return emptyList()
                // a one-word name can be a word of the song too ("يا وردة")
                if (n.size == 1 && (rest.size < 2 || (at != 0 && after.isNotEmpty()))) continue
                return dropSinger(rest, names)
            }
        }
        return w
    }

    private fun dropJunk(w: List<Word>): List<Word> {
        var out = w
        var again = true
        while (again) {
            again = false
            for (j in JUNK) {
                val at = (0..out.size - j.size).firstOrNull { i ->
                    // one word alone may belong to the song ("Video Games"): only noise at the edges goes
                    (j.size > 1 || i == out.size - 1 || (i == 0 && (out[0].arabic || out[0].key == "official"))) &&
                        j.indices.all { out[i + it].key == j[it] }
                } ?: continue
                out = out.subList(0, at) + out.subList(at + j.size, out.size)
                again = true
            }
        }
        return out
    }
}

/** How the car names things: the folder a song was tapped in travels with it, so next/previous follow that list. */
object CarIds {

    const val RESUME = "do:resume"
    private const val IN = "in:"
    private const val PLAY = "do:play:"
    private const val MIX = "do:mix:"

    fun item(parent: String, id: String) = "$IN${parent.length}:$parent$id"

    /** (folder, song) of a tapped row, or null when it isn't one of ours. */
    fun split(mediaId: String): Pair<String, String>? {
        if (!mediaId.startsWith(IN)) return null
        val cut = mediaId.indexOf(':', IN.length)
        val n = if (cut < 0) null else mediaId.substring(IN.length, cut).toIntOrNull()
        if (n == null || n < 0 || cut + 1 + n > mediaId.length) return null
        return mediaId.substring(cut + 1, cut + 1 + n) to mediaId.substring(cut + 1 + n)
    }

    /** One tap plays the whole folder, in its order. */
    fun play(parent: String) = PLAY + parent
    /** One tap plays the whole folder, shuffled. */
    fun mix(parent: String) = MIX + parent

    /** (folder, shuffled) */
    fun whole(mediaId: String): Pair<String, Boolean>? = when {
        mediaId.startsWith(PLAY) -> mediaId.removePrefix(PLAY) to false
        mediaId.startsWith(MIX) -> mediaId.removePrefix(MIX) to true
        else -> null
    }

    /** Reciters most people look for come first; the server lists over two hundred by letter. */
    private val RECITERS = listOf(
        "محمود خليل الحصري", "عبدالباسط عبدالصمد", "محمد صديق المنشاوي", "مصطفى إسماعيل", "محمود علي البنا", "محمد رفعت",
        "مشاري العفاسي", "ماهر المعيقلي", "عبدالرحمن السديس", "سعود الشريم", "سعد الغامدي", "أحمد بن علي العجمي",
        "ياسر الدوسري", "ناصر القطامي", "فارس عباد", "إدريس أبكر", "محمد أيوب", "علي الحذيفي", "هاني الرفاعي", "محمد جبريل"
    ).map { DupMatch.normalize(it).replace(" ", "") }

    fun reciterRank(name: String): Int {
        val k = DupMatch.normalize(name).replace(" ", "")
        val i = RECITERS.indexOfFirst { it in k || k in it }
        return if (i < 0) RECITERS.size else i
    }
}
