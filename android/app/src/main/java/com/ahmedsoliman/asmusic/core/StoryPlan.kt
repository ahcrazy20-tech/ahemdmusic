package com.ahmedsoliman.asmusic.core

import org.json.JSONObject

/**
 * An episode about a singer: what is said, which song is heard after it, and when each of them
 * starts and fades. Everything said comes from the page about the singer; a year or a number that
 * isn't on that page is thrown out, whoever wrote it. Pure; tested.
 */
object StoryPlan {
    /** [song] = which of the songs is heard after these words, -1 = none. */
    data class Beat(val say: String, val song: Int)

    private val END = Regex("(?i)^=+ *(references|sources|notes|external links|see also|further reading|discography|filmography|awards.*|المراجع|مراجع|المصادر|مصادر|هوامش|وصلات خارجية|روابط خارجية|انظر أيض.*|اقرأ أيض.*|ألبومات.*|الألبومات.*|أعمال.*|قائمة .*|ديسكوغرافيا|معرض .*) *=+$")

    /** The page as running text: no headings, no lists of works, no brackets nobody would read aloud. */
    fun tidy(page: String, most: Int = 9000): String {
        val out = StringBuilder(); var skip = false
        for (raw in page.lines()) {
            val l = raw.trim()
            if (l.startsWith("=")) { skip = END.matches(l); continue }
            // a line of a list says nothing by itself
            if (skip || l.length < 40) continue
            out.append(l.replace(Regex("\\[[^\\]]*]|\\([^)]{0,120}\\)"), " ")).append(' ')
            if (out.length > most) break
        }
        return out.toString().replace(Regex("\\s+"), " ").replace(Regex(" ([.,،؛:])"), "$1").trim().take(most)
    }

    fun sentences(text: String): List<String> = text.split(Regex("(?<=[.!؟?])\\s+(?=\\S)")).fold(ArrayList<String>()) { l, s ->
        // "م. حسن": a dot after one letter doesn't end anything
        if (l.isNotEmpty() && Regex("(?:^|\\s)\\S{1,2}\\.$").containsMatchIn(l.last())) l[l.size - 1] = l.last() + " " + s else l += s
        l
    }.map { it.trim() }.filter { it.length > 15 }

    /** Without the AI: the page's own sentences, shared out between the songs. */
    fun plain(text: String, singer: String, titles: List<String>): List<Beat> {
        val arabic = ArabArtists.hasArabic(text)
        val all = sentences(text).filter { it.length <= 420 }
        if (all.size < 3) return emptyList()
        val parts = (titles.size + 1).coerceIn(2, 6)
        val out = ArrayList<Beat>()
        // the page tells a life in order, so sentences are taken from all of it, more from the beginning
        val each = (all.size / parts).coerceAtLeast(1)
        for (p in 0 until parts) {
            val from = p * each; if (from >= all.size) break
            val said = StringBuilder()
            for (s in all.subList(from, minOf(all.size, from + each))) { if (said.isNotEmpty() && said.length + s.length > 430) break; said.append(s).append(' ') }
            val song = if (p < titles.size) p else -1
            val lead = if (p == 0) (if (arabic) "معاكم طرب، ودي حكاية $singer. " else "This is Tarab, with the story of $singer. ") else ""
            val next = if (song < 0) (if (arabic) "ودي كانت حكاية $singer." else "And that was the story of $singer.")
            else if (arabic) "نسمع ${titles[song]}." else "Here is ${titles[song]}."
            out += Beat(lead + said.toString().trim() + " " + next, song)
        }
        return out
    }

    /** What the AI is asked. */
    fun ask(text: String, singer: String, titles: List<String>, arabic: Boolean): Pair<String, String> =
        ("You write a warm radio episode for the music app Tarab: the story of a singer, spoken by one voice, with parts of their songs in between. " +
            (if (arabic) "Write in simple Egyptian Arabic, the way a good storyteller talks, easy for a speech engine to read. " else "Write in simple English. ") +
            "Use ONLY the facts in the text below. Never add a date, number, name, award, quote or event that isn't in it; if the text is thin, the episode is short. " +
            "Leave out rumours, illness, private life and politics unless the text makes them the centre of the career. " +
            "Tell it as a story: beginnings, the turning points, the songs, what remains. Write numbers as digits. No headings, no emoji, no music directions. " +
            "Reply with JSON only: {\"parts\":[{\"say\":\"60 to 90 words\",\"song\":1}]} with ${titles.size + 1} parts. The song number is what is heard right after the words; " +
            "lead into it by its name; use each song once; the last part says goodbye and has song 0. Say nothing about a song beyond its name unless the text does.") to
            "Singer: $singer\nSongs: ${titles.withIndex().joinToString("; ") { "${it.index + 1} = ${it.value}" }}\n\nText:\n${text.take(7000)}"

    private fun digits(s: String) = s.map { if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("")
    private val NUMBER = Regex("\\d+")

    /** Null when the answer can't be used. [text] = the facts it had to stay with. */
    fun read(reply: String, text: String, songs: Int): List<Beat>? = runCatching {
        val o = JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1)).getJSONArray("parts")
        val known = NUMBER.findAll(digits(text)).map { it.value }.toSet()
        val used = HashSet<Int>()
        (0 until o.length()).map { o.getJSONObject(it) }.mapNotNull { p ->
            // one or two may be counting ("his 2 brothers"); anything longer has to be on the page
            val said = sentences(p.optString("say").replace(Regex("[*_#\\[\\]]"), "") + " ").filter { s -> NUMBER.findAll(digits(s)).all { it.value.length < 2 || it.value in known } }.joinToString(" ")
            val n = p.optInt("song") - 1
            if (said.length < 30) null else Beat(said, if (n in 0 until songs && used.add(n)) n else -1)
        }.takeIf { l -> l.size >= 2 && l.any { it.song >= 0 } }
    }.getOrNull()

    // ------------------------------------------------------------------ in time

    /** One voice recording or one part of a song on the way through the episode; [curve] = loudness (ms from its start, 0..1). */
    class Piece(val voice: Boolean, val index: Int, val from: Long, val long: Long, private val curve: List<Pair<Long, Float>>) {
        val to get() = from + long
        fun gain(ms: Long): Float {
            if (ms <= curve.first().first) return curve.first().second
            for (i in 1 until curve.size) {
                val (b, y) = curve[i]
                if (ms <= b) { val (a, x) = curve[i - 1]; return x + (y - x) * (ms - a) / (b - a).coerceAtLeast(1) }
            }
            return curve.last().second
        }
    }

    const val CLIP = 24_000L
    private const val UNDER = 1_600L

    /** [said] = how long each recording of the voice is, [songs] = which song follows it (-1 = none). */
    fun lay(said: List<Long>, songs: List<Int>): List<Piece> {
        val out = ArrayList<Piece>(); var at = 400L
        said.forEachIndexed { i, ms ->
            out += Piece(true, i, at, ms, listOf(0L to 1f))
            at += ms
            if (songs[i] < 0) { at += 700; return@forEachIndexed }
            // the song comes in under the last words, and stays a moment under the next ones
            val under = minOf(UNDER, ms / 2); val last = i == said.lastIndex
            val free = CLIP - 4_000
            out += Piece(false, songs[i], at - under, CLIP, listOf(0L to 0f, 700L.coerceAtMost(under) to 0.22f, under to 0.25f, under + 900 to 1f, free to 1f) +
                (if (last) listOf(CLIP to 0f) else listOf(free + 900 to 0.2f, CLIP - 800 to 0.16f, CLIP to 0f)))
            at += if (last) CLIP - under else free - under + 800
        }
        return out
    }
}
