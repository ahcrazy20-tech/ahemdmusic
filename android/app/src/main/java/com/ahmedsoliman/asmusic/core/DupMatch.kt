package com.ahmedsoliman.asmusic.core

import java.text.Normalizer

/**
 * "Do I already have this song?" — the one place that answers it before anything is
 * downloaded. Pure Kotlin (no Android types) so it is covered by unit tests in CI.
 *
 * Tiers, strongest first:
 *  1. **Same source id** (YouTube video id): always the same song.
 *  2. **Same cleaned title** with a compatible artist. Cleaning removes "Official
 *     Video", "Lyrics", "4K", bracketed junk, "feat. …", emoji, diacritics, Arabic
 *     letter variants, case and spacing, and pulls "Artist - Title" apart.
 *  3. **Fuzzy title** (word overlap or edit distance) with a matching artist.
 *  4. **Cross-script**: "Habbek Rezk" vs "حبك رزق" compared by their consonant
 *     skeleton, only when the artist matches too.
 *
 * Remix / live / cover / instrumental versions are never treated as the plain song,
 * and two known lengths more than 20 s apart veto every tier except the source id.
 */
object DupMatch {

    data class Item(
        val id: String,
        val title: String,
        val artist: String,
        val vid: String? = null,
        val durationSec: Int = 0
    )

    enum class Why { SOURCE_ID, SAME_NAME, SIMILAR_NAME, CROSS_SCRIPT }

    data class Hit(val item: Item, val why: Why, val score: Double)

    /**
     * Extra spellings of an artist (Arabic/English names from the artist dictionary the
     * app builds from Deezer/MusicBrainz/Wikidata). Set once at start-up.
     */
    @Volatile var aliases: (String) -> Collection<String> = { emptyList() }

    // ------------------------------------------------------------ normalising

    private val MARKS = Regex("\\p{Mn}+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val SPACES = Regex("\\s+")
    private val TOPIC = Regex("(?i)\\s*-\\s*topic$")
    private val VEVO = Regex("(?i)vevo$")
    private val SINGERS = Regex("\\s(?:feat|ft|featuring|x|and|with|و|مع)\\s|,|&|/|\\+")
    private val SPED = Regex("(?i)sped\\s*up")

    /** Lowercase, no diacritics or harakat, one form per Arabic letter, single spaces. */
    fun normalize(text: String): String {
        var t = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        t = MARKS.replace(t, "")                       // é→e, أ→ا, harakat
        val sb = StringBuilder(t.length)
        for (c in t) {
            sb.append(
                when (c) {
                    'ـ' -> ""                            // tatweel
                    'أ', 'إ', 'آ', 'ٱ' -> "ا"
                    'ى', 'ئ', 'ی' -> "ي"
                    'ة' -> "ه"
                    'ؤ' -> "و"
                    'ک' -> "ك"
                    'ß' -> "ss"
                    in '٠'..'٩' -> ('0' + (c - '٠')).toString()
                    in '۰'..'۹' -> ('0' + (c - '۰')).toString()
                    else -> c.toString()
                }
            )
        }
        t = NON_WORD.replace(sb.toString(), " ")
        return SPACES.replace(t.trim(), " ")
    }

    // --------------------------------------------------------- title cleaning

    /** Words that never make two uploads different songs. */
    private val JUNK = listOf(
        "official music video", "official lyric video", "official lyrics video", "official video",
        "official audio", "official visualizer", "official clip", "music video", "lyric video",
        "lyrics video", "video lyrics", "with lyrics", "lyrics", "lyric", "audio only", "full audio",
        "hq audio", "high quality", "official", "exclusive", "premiere", "visualizer", "hd", "hq",
        "fhd", "uhd", "4k", "8k", "1080p", "720p", "remastered", "remaster", "audio", "video clip",
        "videoclip", "clip", "video", "free download", "mp3", "explicit",
        "فيديو كليب", "كليب", "فيديو", "حصريا", "النسخه الاصليه", "نسخه اصليه", "كلمات",
        "بالكلمات", "مع الكلمات", "جوده عاليه", "اغنيه", "الاغنيه", "اغاني", "جديد", "حصري",
        "اوديو", "بدون حقوق", "official", "توزيع جديد", "2024", "2025", "2026"
    )
    private val JUNK_RE: Regex by lazy {
        val alt = JUNK.map { normalize(it) }.filter { it.isNotBlank() }.distinct()
            .sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
        Regex("(?<![\\p{L}\\p{N}])(?:$alt)(?![\\p{L}\\p{N}])")
    }

    /** Markers of a different recording of the same song. Normalised forms. */
    private val VERSIONS = mapOf(
        "remix" to "remix", "ريمكس" to "remix", "rmx" to "remix", "mix" to "remix",
        "live" to "live", "لايف" to "live", "حفله" to "live", "concert" to "live",
        "cover" to "cover", "كفر" to "cover",
        "acoustic" to "acoustic", "اكوستيك" to "acoustic", "unplugged" to "acoustic",
        "instrumental" to "instrumental", "موسيقي" to "instrumental", "عزف" to "instrumental",
        "karaoke" to "karaoke", "كاريوكي" to "karaoke",
        "slowed" to "slowed", "reverb" to "slowed", "sped" to "speed", "speed" to "speed", "nightcore" to "speed",
        "8d" to "8d", "edit" to "edit", "extended" to "extended", "demo" to "demo"
    )

    private val EMOJI = Regex("[\\p{So}\\p{Cs}\\uFE0F\\u200D]+")
    private val BRACKETS = Regex("[\\[(（【{]([^\\])）】}]*)[\\])）】}]")
    private val FEAT = Regex("(?i)(?<![\\p{L}])(feat\\.?|ft\\.?|featuring|prod\\.?|prod by)\\s.*$")
    private val PIPE = Regex("\\s*[|•·]\\s*|\\s+[-–—]{1,2}\\s+|\\s*[–—]\\s*")

    /** A title broken down for comparison. */
    class Parsed(
        val key: String,                 // normalised title words
        val words: List<String>,
        val artistKeys: Set<String>,     // every known spelling of every credited artist, no spaces
        val weakArtist: Boolean,         // blank, "AS Music", a channel name…
        val versions: Set<String>,
        val arabic: Boolean,
        val skeleton: String,
        val artistSkeletons: Set<String>
    )

    private val GENERIC_ARTISTS = setOf(
        "", "as music", "asmusic", "web", "unknown", "unknown artist", "various artists", "va",
        "<unknown>", "youtube", "music", "topic", "غير معروف", "فنان غير معروف"
    )
    private val CHANNEL_WORDS = Regex(
        "(?i)(?<![\\p{L}])(rotana|mazzika|melody|nogoum|records|recordings|music|musics|tv|channel|official|vevo|production|productions|" +
            "studio|studios|entertainment|media|قناه|مزيكا|ميوزك|روتانا|انتاج|للانتاج|ستوديو|اغاني)(?![\\p{L}])"
    )

    fun isWeakArtist(artist: String): Boolean {
        val n = normalize(artist.replace(TOPIC, ""))
        return n in GENERIC_ARTISTS || CHANNEL_WORDS.containsMatchIn(n)
    }

    private fun cleanArtist(a: String): String =
        a.replace(TOPIC, "").replace(VEVO, "").trim()

    private fun splitArtists(a: String): List<String> =
        normalize(cleanArtist(a))
            .split(SINGERS)
            .map { it.trim() }.filter { it.isNotBlank() }

    private fun artistKeySet(artist: String): Set<String> {
        val out = HashSet<String>()
        val parts = splitArtists(artist)
        parts.forEach { out.add(it.replace(" ", "")) }
        out.add(normalize(cleanArtist(artist)).replace(" ", ""))
        (listOf(artist) + parts).forEach { name ->
            runCatching { aliases(name) }.getOrNull()?.forEach { al ->
                normalize(al).replace(" ", "").takeIf { it.isNotEmpty() }?.let { out.add(it) }
            }
        }
        out.remove("")
        return out
    }

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Parsed>()

    fun parse(title: String, artist: String): Parsed = cache.getOrPut("$title\u0000$artist") {
        if (cache.size > 20_000) cache.clear()
        parseUncached(title, artist)
    }

    private fun parseUncached(rawTitle: String, rawArtist: String): Parsed {
        var title = EMOJI.replace(rawTitle, " ")
        var artist = cleanArtist(EMOJI.replace(rawArtist, " "))
        // the singer named in "Singer - Song" when the artist field holds something else
        var embedded: String? = null

        // version markers anywhere (brackets included) before brackets are dropped
        val versions = normalize(title).split(' ').mapNotNull { VERSIONS[it] }.toMutableSet()
        if (SPED.containsMatchIn(title)) versions.add("speed")
        title = BRACKETS.replace(title, " ")
        title = FEAT.replace(title, " ")

        // "Artist - Title | Channel" → pick the title part, learn the artist if unknown
        val parts = PIPE.split(title).map { it.trim() }.filter { it.isNotBlank() }
        if (parts.size > 1) {
            val ak = normalize(artist).replace(" ", "")
            val artistIdx = parts.indexOfFirst { p ->
                val pk = normalize(p).replace(" ", "")
                ak.length >= 2 && pk.isNotEmpty() && (pk == ak || (minOf(pk.length, ak.length) >= 4 && (pk.contains(ak) || ak.contains(pk))))
            }
            val rest = parts.filterIndexed { i, _ -> i != artistIdx }
                .filter { normalize(JUNK_RE.replace(normalize(it), " ")).isNotBlank() }
            title = when {
                artistIdx >= 0 && rest.isNotEmpty() -> rest.first()
                rest.size >= 2 -> {
                    // no artist named in the title: "Left - Right" is "Artist - Title"
                    if (isWeakArtist(artist)) artist = rest[0] else embedded = rest[0]
                    rest[1]
                }
                rest.isNotEmpty() -> rest.first()
                else -> parts.first()
            }
        }

        var key = normalize(title)
        key = SPACES.replace(JUNK_RE.replace(key, " "), " ").trim()
        // a version word left in the bare title is not part of the name
        key = key.split(' ').filter { it !in VERSIONS }.joinToString(" ")
        // the artist repeated in the title ("Wegz - Wegz Song")
        val na = normalize(artist)
        if (na.length >= 3 && key.startsWith("$na ") && key.length > na.length + 3) key = key.removePrefix("$na ").trim()
        if (na.length >= 3 && key.endsWith(" $na") && key.length > na.length + 3) key = key.removeSuffix(" $na").trim()
        if (key.isBlank()) key = normalize(rawTitle)

        val weak = isWeakArtist(artist)
        val keys = (if (weak) emptySet() else artistKeySet(artist)) + (embedded?.let { artistKeySet(it) } ?: emptySet())
        val skels = (if (weak) emptyList() else splitArtists(artist).map { skeleton(it) } + skeleton(normalize(artist))) +
            (embedded?.let { e -> splitArtists(e).map { skeleton(it) } } ?: emptyList())
        return Parsed(
            key = key,
            words = key.split(' ').filter { it.isNotBlank() },
            artistKeys = keys,
            weakArtist = weak && embedded == null,
            versions = versions,
            arabic = key.any { it in '؀'..'ۿ' },
            skeleton = skeleton(key),
            artistSkeletons = skels.filter { it.length >= 3 }.toSet()
        )
    }

    // ------------------------------------------------------- cross-script key

    /**
     * Consonant skeleton shared by Arabic and its Latin spellings: vowels and letters
     * that are often dropped (ع, ء, ي, و) go, letters with several Latin spellings
     * collapse to one (ق/q/k, ج/j/g, ش/sh/s, خ/kh/k, ح/7/h…), doubled letters collapse.
     */
    fun skeleton(normalized: String): String =
        // a word-final ه/h is usually a vowel (ة, "-a"/"-ah"), so it is dropped on both sides
        normalized.split(' ').joinToString(" ") { w ->
            if (w.length > 2 && (w.endsWith('ه') || w.endsWith('h')) && !w.endsWith("sh") && !w.endsWith("kh") && !w.endsWith("gh") && !w.endsWith("th") && !w.endsWith("ch")) w.dropLast(1) else w
        }.let { skeletonRaw(it) }

    private fun skeletonRaw(normalized: String): String {
        var t = normalized
        // Latin digraphs and chat digits first
        t = t.replace("sh", "s").replace("kh", "k").replace("gh", "g").replace("th", "t")
            .replace("dh", "z").replace("ou", "u").replace("ch", "s").replace("ph", "f")
        val sb = StringBuilder()
        for (c in t) {
            val m: Char? = when (c) {
                'a', 'e', 'i', 'o', 'u', 'y', 'w', '3', '2', '\'' -> null
                'q', 'c' -> 'k'
                'j' -> 'g'
                'v' -> 'f'
                'p' -> 'b'
                'x' -> 'k'
                '7' -> 'h'
                '5' -> 'k'
                'ب' -> 'b'; 'ت', 'ط', 'ث' -> 't'; 'ج' -> 'g'; 'ح', 'ه' -> 'h'
                'خ' -> 'k'; 'د', 'ض' -> 'd'; 'ذ', 'ز', 'ظ' -> 'z'; 'ر' -> 'r'
                'س', 'ش', 'ص' -> 's'; 'غ' -> 'g'; 'ف' -> 'f'; 'ق', 'ك' -> 'k'
                'ل' -> 'l'; 'م' -> 'm'; 'ن' -> 'n'
                'ا', 'ع', 'ء', 'و', 'ي', 'ى', 'ة' -> null
                ' ' -> null
                else -> if (c.isLetterOrDigit() && c.code < 128) c else null
            }
            if (m != null && (sb.isEmpty() || sb[sb.length - 1] != m)) sb.append(m)
        }
        return sb.toString()
    }

    // ---------------------------------------------------------------- scoring

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** 1.0 = identical. Best of edit-distance ratio and word overlap. */
    fun similarity(a: Parsed, b: Parsed): Double {
        if (a.key == b.key) return 1.0
        val x = a.key.replace(" ", ""); val y = b.key.replace(" ", "")
        val longest = maxOf(x.length, y.length)
        val edit = if (longest == 0) 0.0 else 1.0 - levenshtein(x, y).toDouble() / longest
        val wa = a.words.filter { it.length > 1 }.toSet(); val wb = b.words.filter { it.length > 1 }.toSet()
        val overlap = if (wa.isEmpty() || wb.isEmpty()) 0.0 else {
            val inter = wa.intersect(wb).size.toDouble()
            // both directions must agree, so "Ya Habibi" is not "Ya Habibi Ya Albi Ya Rouhi"
            minOf(inter / wa.size, inter / wb.size) * 0.5 + inter / minOf(wa.size, wb.size) * 0.5
        }
        return maxOf(edit, overlap)
    }

    private fun closeKey(x: String, y: String): Boolean {
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        val n = minOf(x.length, y.length)
        if (n >= 5 && levenshtein(x, y) <= 1) return true
        if (n >= 8 && levenshtein(x, y) <= 2) return true
        return n >= 5 && (x.contains(y) || y.contains(x))
    }

    enum class ArtistFit { SAME, UNKNOWN, DIFFERENT }

    fun artistFit(a: Parsed, b: Parsed): ArtistFit {
        if (a.weakArtist || b.weakArtist || a.artistKeys.isEmpty() || b.artistKeys.isEmpty()) return ArtistFit.UNKNOWN
        if (a.artistKeys.any { x -> b.artistKeys.any { y -> closeKey(x, y) } }) return ArtistFit.SAME
        if (a.artistSkeletons.any { it in b.artistSkeletons }) return ArtistFit.SAME
        return ArtistFit.DIFFERENT
    }

    private fun numbers(p: Parsed): Set<String> = p.words.filter { w -> w.all { it.isDigit() } }.toSet()

    private fun durationsClash(a: Item, b: Item): Boolean {
        if (a.durationSec <= 0 || b.durationSec <= 0) return false
        val d = kotlin.math.abs(a.durationSec - b.durationSec)
        return d > 20 && d > maxOf(a.durationSec, b.durationSec) * 0.1
    }

    /** Compares two items directly; null when they are different songs. */
    fun compare(q: Item, c: Item): Hit? {
        if (!q.vid.isNullOrBlank() && q.vid == c.vid) return Hit(c, Why.SOURCE_ID, 1.0)
        if (durationsClash(q, c)) return null
        val a = parse(q.title, q.artist)
        val b = parse(c.title, c.artist)
        if (a.versions != b.versions) return null
        // "Part 1" / "Part 2", "Song 7" / "Song 8": a different number is a different song
        if (numbers(a) != numbers(b)) return null
        val fit = artistFit(a, b)
        if (fit == ArtistFit.DIFFERENT) {
            // channel names in the artist field: only a long, identical title still counts
            val long = a.words.size >= 3 && a.key.length >= 14
            return if (long && a.key == b.key) Hit(c, Why.SAME_NAME, 0.9) else null
        }
        if (a.key == b.key && a.key.length >= 2) {
            // a one-word title with no artist on either side is too thin to call
            if (fit == ArtistFit.UNKNOWN && a.words.size < 2 && a.key.length < 6) return null
            return Hit(c, Why.SAME_NAME, 1.0)
        }
        val sim = similarity(a, b)
        val enough = when (fit) {
            ArtistFit.SAME -> a.words.size + b.words.size >= 2 && sim >= 0.84
            else -> minOf(a.words.size, b.words.size) >= 3 && sim >= 0.92
        }
        if (enough) return Hit(c, Why.SIMILAR_NAME, sim)
        if (fit == ArtistFit.SAME && a.arabic != b.arabic && a.skeleton.length >= 3 && a.skeleton == b.skeleton) {
            return Hit(c, Why.CROSS_SCRIPT, 0.85)
        }
        return null
    }

    /**
     * Fast lookup over a whole library or queue: exact keys are hashed, fuzzy
     * comparison only runs against items sharing a word or skeleton.
     */
    class Index(items: Collection<Item> = emptyList()) {
        private val all = ArrayList<Item>()
        private val byVid = HashMap<String, Item>()
        private val byWord = HashMap<String, MutableList<Item>>()
        private val bySkeleton = HashMap<String, MutableList<Item>>()

        init { items.forEach { add(it) } }

        val size: Int get() = all.size

        fun add(item: Item) {
            all.add(item)
            item.vid?.takeIf { it.isNotBlank() }?.let { byVid.putIfAbsent(it, item) }
            val p = parse(item.title, item.artist)
            p.words.filter { it.length > 1 }.toSet().forEach { byWord.getOrPut(it) { ArrayList() }.add(item) }
            if (p.skeleton.length >= 3) bySkeleton.getOrPut(p.skeleton) { ArrayList() }.add(item)
        }

        fun find(q: Item): Hit? {
            q.vid?.takeIf { it.isNotBlank() }?.let { v -> byVid[v]?.let { return Hit(it, Why.SOURCE_ID, 1.0) } }
            val p = parse(q.title, q.artist)
            val seen = HashSet<Item>()
            val pool = ArrayList<Item>()
            p.words.filter { it.length > 1 }.toSet().forEach { w -> byWord[w]?.forEach { if (seen.add(it)) pool.add(it) } }
            bySkeleton[p.skeleton]?.forEach { if (seen.add(it)) pool.add(it) }
            if (pool.isEmpty() && p.words.size <= 1) {
                // one-word titles that only differ by a letter ("Habibi"/"Habiby")
                all.forEach { if (seen.add(it)) pool.add(it) }
            }
            var best: Hit? = null
            for (c in pool) {
                if (c.id == q.id && q.id.isNotEmpty()) continue
                val h = compare(q, c) ?: continue
                if (best == null || rank(h) > rank(best)) best = h
                if (h.why == Why.SAME_NAME && h.score >= 1.0) break
            }
            return best
        }

        private fun rank(h: Hit) = when (h.why) { Why.SOURCE_ID -> 3.0; Why.SAME_NAME -> 2.0; else -> 1.0 } + h.score
    }
}
