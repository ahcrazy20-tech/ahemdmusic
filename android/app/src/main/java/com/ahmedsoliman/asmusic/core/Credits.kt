package com.ahmedsoliman.asmusic.core

/**
 * Reads who made a song, and its words, out of the text the label writes under it on YouTube.
 * No free catalogue knows the lyricist or composer of an Arabic song, but that text nearly
 * always does ("كلمات: أمير طعيمة", "• Composition : Sherif Tag | شريف تاج"), and it often has
 * the whole lyrics too. No Android here; tested in CreditsTest on real descriptions.
 */
object Credits {

    enum class Role(val label: String) { WRITER("Lyrics by"), COMPOSER("Music by"), ARRANGER("Arranged by"), MIX("Mix and master"), DIRECTOR("Video by") }

    /** The same person as written in each alphabet; one of the two may be empty. */
    data class Person(val latin: String = "", val arabic: String = "") {
        fun show(inArabic: Boolean) = if (inArabic) arabic.ifEmpty { latin } else latin.ifEmpty { arabic }
        fun isSame(name: String) = listOf(latin, arabic).any { it.isNotEmpty() && key(it) == key(name) }
    }

    data class Sheet(
        val people: Map<Role, List<Person>> = emptyMap(),
        val album: String = "", val date: String = "", val label: String = "",
        /** One line of the song per line; empty = not in the text. */
        val words: String = ""
    ) {
        val isEmpty get() = people.isEmpty() && album.isEmpty() && date.isEmpty() && words.isEmpty()

        /** Fills the gaps of this one with [o]. */
        fun plus(o: Sheet) = Sheet(
            people = Role.entries.mapNotNull { r -> both(people[r].orEmpty(), o.people[r].orEmpty()).takeIf { it.isNotEmpty() }?.let { r to it } }.toMap(),
            album = album.ifEmpty { o.album }, date = date.ifEmpty { o.date }, label = label.ifEmpty { o.label }, words = words.ifEmpty { o.words }
        )
    }

    /** The first list, with the other alphabet from the second when each names one person. */
    private fun both(a: List<Person>, b: List<Person>): List<Person> {
        if (a.isEmpty()) return b
        if (a.size != 1 || b.size != 1) return a
        return listOf(Person(a[0].latin.ifEmpty { b[0].latin }, a[0].arabic.ifEmpty { b[0].arabic }))
    }

    fun key(name: String) = DupMatch.normalize(name).replace(" ", "")

    // ------------------------------------------------------------------- roles

    // the longer names first: "music production" is not "music"
    private val ROLE_WORDS: List<Pair<Regex, Role?>> = listOf(
        w("music(?:al)? (?:arrangement|arranger|arranged|distribution|distributor|production|producer|produced)") to Role.ARRANGER,
        w("arrangement|arranger|arranged") to Role.ARRANGER,
        w("(?:ال)?توزيع(?: (?:ال)?موسيق\\p{L}*)?|(?:ال)?موزع|(?:ال)?موسيقي") to Role.ARRANGER,
        w("lyrics?|lyricist|words|written|writer|songwriter") to Role.WRITER,
        w("(?:ال)?كلمات|(?:ال)?شاعر|كتابه|تاليف") to Role.WRITER,
        w("composition|composer|composed|melody|music") to Role.COMPOSER,
        w("(?:ال)?الحان|لحن|تلحين|(?:ال)?ملحن") to Role.COMPOSER,
        w("mix|mixed|mixing|master|mastered|mastering") to Role.MIX,
        w("(?:ال)?مي?كس(?:ا[جچ]|ينج)?|ماستر(?:ينج)?") to Role.MIX,
        w("director|directed") to Role.DIRECTOR, w("(?:ال)?اخراج|(?:ال)?مخرج") to Role.DIRECTOR
    )
    // "و" is written on to the word after it: "كلمات وألحان"
    private fun w(p: String) = Regex("(?<![\\p{L}\\p{N}])و?(?:$p)(?![\\p{L}\\p{N}])")
    private val GLUE = setOf("and", "by", "و", "the", "of")

    /** The roles in front of a name; empty when there is anything else in it ("Lyrics Video", "Music Publisher"). */
    private fun roles(raw: String): Set<Role> {
        if (raw.length > 60) return emptySet()
        var t = DupMatch.normalize(raw)
        if (t.isEmpty()) return emptySet()
        val out = LinkedHashSet<Role>()
        for ((rx, role) in ROLE_WORDS) if (rx.containsMatchIn(t)) { role?.let { out.add(it) }; t = rx.replace(t, " ") }
        return if (t.split(' ').all { it.isEmpty() || it in GLUE }) out else emptySet()
    }

    // ------------------------------------------------------------------- lines

    private val HIDDEN = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")
    private val BULLET = Regex("^[^\\p{L}\\p{N}#@/(\"“«\\-_=℗©]+")
    private val BY = Regex("^(.{3,40}?)\\s+by\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val LINK = Regex("https?:|www\\.|bit\\.ly|\\.com|\\.lnk|@|#")
    private val OUTRO = Regex("(?i)subscribe|follow|اشترك|إشترك|تابع|call ?tone|كول ?تون|digital stores|official (?:youtube|insta|face|site)|social media|connect with|download|لتحميل|auto-generated|all rights|جميع الحقوق|للحجز|management")
    private val HEADER = setOf("lyrics", "كلمات", "الكلمات", "كلمات الاغنيه", "كلمات اغنيه", "كلمات المهرجان", "song lyrics", "the lyrics")
    private val RULE = Regex("^[\\s\\-_=*~.•]{3,}$")

    private fun arabic(s: String) = s.any { it in '\u0621'..'\u064A' }
    private fun latin(s: String) = s.any { it in 'a'..'z' || it in 'A'..'Z' }

    private fun isHeader(line: String): Boolean {
        val parts = line.split('|', '/').map { DupMatch.normalize(it) }.filter { it.isNotEmpty() }
        return parts.isNotEmpty() && parts.all { it in HEADER }
    }

    /** "Aziz El Shafei | عزيز الشافعي" is one person, "أمير محروس - نادر حمدي" are two. */
    private fun people(value: String): List<Person> {
        val parts = value.split(SEVERAL).map { clean(it) }.filter { it.length in 2..40 && it.any(Char::isLetter) }
        val ar = parts.filter { arabic(it) }
        val la = parts.filter { !arabic(it) }
        return if (ar.size == la.size) ar.indices.map { Person(la[it], ar[it]) } else parts.map { if (arabic(it)) Person(arabic = it) else Person(latin = it) }
    }

    // "Yasser Al-Twaijri" is one name: a dash only parts names when it stands alone
    private val SEVERAL = Regex("[|,،&/+]|\\s[-–ـ]\\s")

    private fun clean(s: String) = s.replace(Regex("\\(.*?\\)|\\(.*$"), " ").trim(' ', '.', ':', '"', '\'', '*', '•', '\t', '#', '“', '”').replace(Regex("\\s+"), " ")

    private class Line(val roles: Set<Role>, val who: List<Person>)

    /** null = this line names nobody. */
    private fun credit(line: String): List<Line>? {
        if (LINK.containsMatchIn(line.replace("#", ""))) return null
        val out = ArrayList<Line>()
        var open: Pair<Set<Role>, String>? = null
        fun close() { open?.let { (r, v) -> people(v).takeIf { it.isNotEmpty() }?.let { who ->
            // "Lyrics by Aziz Shafie | كلمات: عزيز الشافعي": the same line again in the other alphabet
            val i = out.indexOfFirst { it.roles == r }
            if (i < 0) out.add(Line(r, who)) else out[i] = Line(r, both(out[i].who, who))
        } }; open = null }
        for (part in line.split('|')) {
            val cut = part.indexOfFirst { it == ':' || it == '：' || (it == '/' && arabic(part.substringBefore('/'))) }
            val by = if (cut < 0) BY.find(part.trim()) else null
            val r = if (cut > 0) roles(part.substring(0, cut)) else by?.let { roles(it.groupValues[1]) }.orEmpty()
            when {
                r.isNotEmpty() -> { close(); open = r to (if (cut > 0) part.substring(cut + 1) else by!!.groupValues[2]) }
                // a key we don't know: its name must not land on the one before it
                cut > 0 -> close()
                else -> open = open?.let { (o, v) -> o to "$v | $part" }
            }
        }
        close()
        return out.takeIf { it.isNotEmpty() }
    }

    // ------------------------------------------------------------------- sheet

    fun read(text: String): Sheet {
        val lines = text.lines().map { BULLET.replace(HIDDEN.replace(it, "").trim(), "").trim() }
        val people = LinkedHashMap<Role, List<Person>>()
        var lastCredit = -1
        lines.forEachIndexed { i, l ->
            credit(l)?.forEach { c ->
                lastCredit = i
                c.roles.forEach { r ->
                    val have = people[r].orEmpty()
                    // the automatic text has a line for each composer; elsewhere the first one is the song's
                    if (have.isEmpty() || (auto(lines) && have.size < 4)) people[r] = have + c.who.filter { p -> have.none { it == p } }
                }
            }
        }
        val made = if (auto(lines)) label(lines) else Triple("", "", "")
        return Sheet(
            people.filterValues { it.isNotEmpty() }, album = made.first.ifEmpty { album(lines) }, date = made.second.ifEmpty { year(lines) },
            label = made.third, words = words(lines, lastCredit, Role.WRITER in people)
        )
    }

    private fun auto(lines: List<String>) = lines.firstOrNull { it.isNotEmpty() }?.startsWith("Provided to YouTube by") == true

    /** Album, date and label from the text YouTube writes itself: "Title · Singer", then the album, then "℗ 2000 Label". */
    private fun label(lines: List<String>): Triple<String, String, String> {
        val full = lines.filter { it.isNotEmpty() }
        val p = full.indexOfFirst { it.startsWith("℗") }
        val date = full.firstOrNull { it.startsWith("Released on:") }?.substringAfter(':')?.trim().orEmpty()
        return Triple(
            if (p >= 3) full[p - 1].removeSuffix(" - Single").removeSuffix(" - EP").takeUnless { it == "Single" }.orEmpty() else "",
            // the first of January stands for "some time that year"
            if (date.endsWith("-01-01")) date.take(4) else date,
            if (p >= 0) full[p].removePrefix("℗").trim().replace(Regex("^(?:19|20)\\d\\d\\s*"), "") else ""
        )
    }

    private val FROM_ALBUM = Regex("من (?:ال)?[أا]لبوم\\s*[\"“”«'']\\s*([^\"“”»'']{2,40}?)\\s*[\"“”»'']")
    private fun album(lines: List<String>) = lines.firstNotNullOfOrNull { FROM_ALBUM.find(it)?.groupValues?.get(1) }.orEmpty()
    private fun year(lines: List<String>) = lines.firstOrNull { FROM_ALBUM.containsMatchIn(it) }
        ?.let { Regex("(?<!\\d)(?:19|20)\\d\\d(?!\\d)").findAll(it).lastOrNull()?.value }.orEmpty()

    // ------------------------------------------------------------------- words

    private fun words(lines: List<String>, lastCredit: Int, hasWriter: Boolean): String {
        val at = lines.indexOfLast { isHeader(it.trimEnd(':', ' ')) }
        if (at >= 0) sung(lines, at + 1).takeIf { it.size >= 6 }?.let { return it.joinToString("\n") }
        // no title above them, but they follow the names: only a long run of short plain lines counts
        if (hasWriter && lastCredit >= 0) {
            for (from in lastCredit + 1 until minOf(lines.size, lastCredit + 6)) {
                val s = sung(lines, from)
                if (s.size >= 10 && s.none { ':' in it }) return s.joinToString("\n")
            }
        }
        return ""
    }

    private fun sung(lines: List<String>, from: Int): List<String> {
        val out = ArrayList<String>()
        for (i in from until lines.size) {
            val l = lines[i]
            if (l.isEmpty()) continue
            if (RULE.matches(l)) { if (out.size >= 4) break else continue }
            if (LINK.containsMatchIn(l) || l.startsWith("/") || OUTRO.containsMatchIn(l) || l.length > 140 || credit(l) != null) break
            out.add(l)
        }
        return out
    }
}
