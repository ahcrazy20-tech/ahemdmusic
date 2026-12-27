package com.ahmedsoliman.asmusic.core

import java.io.File
import java.net.URLEncoder

/**
 * Synced lyrics, from LRCLIB (free, keyless, no account), else the plain words the label
 * wrote under the official video ([SongFacts]), with an on-disk cache and
 * support for a hand-dropped `.lrc` sitting next to the audio file.
 *
 * Returned as a list of (timestampMs, line); a plain unsynced lyric sheet comes back
 * with every timestamp at -1 so the UI can still show it.
 */
object Lyrics {

    /** [words] = when each word of [text] starts, empty when nobody knows; [endMs] = when the last one is over. */
    data class Line(val atMs: Long, val text: String, val words: List<Long> = emptyList(), val endMs: Long = 0L) {
        fun moved(ms: Long) = if (atMs < 0) this else copy(atMs = (atMs + ms).coerceAtLeast(0), words = words.map { (it + ms).coerceAtLeast(0) }, endMs = endMs + ms)
    }

    private lateinit var dir: File

    fun init(ctx: android.content.Context) {
        dir = File(ctx.filesDir, "lyrics").also { it.mkdirs() }
    }

    /** Songs whose saved lyrics contain [query] (only lyrics already opened or fetched once). */
    fun searchCached(query: String): Set<String> {
        val q = Dedupe.normalize(query)
        if (q.length < 3) return emptySet()
        val ts = Regex("\\[[^\\]]*\\]")
        return (dir.listFiles { f -> f.name.endsWith(".lrc") } ?: emptyArray()).mapNotNull { f ->
            val text = runCatching { f.readText() }.getOrNull() ?: return@mapNotNull null
            if (Dedupe.normalize(ts.replace(text, " ")).contains(q)) f.name.removeSuffix(".lrc") else null
        }.toSet()
    }

    private fun cacheFile(songId: String) = File(dir, "$songId.lrc")

    fun cached(songId: String): List<Line>? {
        val f = cacheFile(songId)
        if (!f.exists()) return null
        val text = runCatching { f.readText() }.getOrNull() ?: return null
        if (text.isBlank()) return emptyList()
        val timed = runCatching { wordsFile(songId).takeIf { it.exists() }?.readText() }.getOrNull()?.takeIf { WordSheet.belongs(it, text) && '<' in it }
        return shift(parse(timed ?: text), offset(songId))
    }

    // ---- times of the single words, found by [WordSync]

    private fun wordsFile(songId: String) = File(dir, "$songId.words")

    /** The sheet as it was found, without what [WordSync] added. */
    fun untimed(songId: String): List<Line> = parse(raw(songId))

    fun hasWords(songId: String): Boolean = runCatching { wordsFile(songId).let { it.exists() && WordSheet.belongs(it.readText(), raw(songId)) } }.getOrDefault(false)

    /** The song doesn't follow its sheet: remembered, so it isn't listened to every time. */
    fun noWords(songId: String) = AtomicFile.write(wordsFile(songId), WordSheet.write(emptyList(), raw(songId)))

    /** Keeps what was heard. The user's own shift was for the old times, so it goes. */
    fun saveWords(songId: String, lines: List<Line>) {
        AtomicFile.write(wordsFile(songId), WordSheet.write(lines, raw(songId)))
        setOffset(songId, 0)
        // it has one line for each of the old ones
        runCatching { trFile(songId).delete() }
    }

    // ---- sync offset and manual edits (the lyrics a user fixes stay fixed)

    private fun offFile(songId: String) = File(dir, "$songId.off")

    /** Shift in ms, positive = lyrics appear later. */
    fun offset(songId: String): Long =
        runCatching { offFile(songId).takeIf { it.exists() }?.readText()?.trim()?.toLong() }.getOrNull() ?: 0L

    fun setOffset(songId: String, ms: Long) {
        runCatching { if (ms == 0L) offFile(songId).delete() else offFile(songId).writeText(ms.toString()) }
    }

    private fun shift(l: List<Line>, ms: Long): List<Line> =
        if (ms == 0L) l else l.map { it.moved(ms) }

    /** The raw text of a song's lyrics, for the editor. */
    fun raw(songId: String): String = runCatching { cacheFile(songId).takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()

    /** Saves hand-edited lyrics (plain text or `[mm:ss.xx]` lines). Blank text removes them. */
    fun saveRaw(songId: String, text: String) {
        // a line break = "no words, and that is how they want it"; an empty file is only a miss
        runCatching { cacheFile(songId).writeText(text.trim().ifEmpty { "\n" }) }
        runCatching { trFile(songId).delete() }
    }

    /** Forget the cached lyrics so the next open fetches them again. */
    fun reset(songId: String) {
        runCatching { cacheFile(songId).delete() }
        runCatching { trFile(songId).delete() }
        runCatching { wordsFile(songId).delete() }
        setOffset(songId, 0)
    }

    /**
     * Blocking: call from a background thread. Returns null when nothing was found.
     * [deep] = false keeps it to a few requests, for downloads and widgets; a miss is then
     * looked for properly the next time somebody opens the lyrics.
     */
    fun fetch(song: Song, durationMs: Long, deep: Boolean = true): List<Line>? {
        val missed = cacheFile(song.id).let { it.exists() && it.length() == 0L }
        if (!missed || !deep) cached(song.id)?.let { return it }

        // 1. A .lrc file next to the track wins — the user's own copy.
        val sidecar = File(song.path.substringBeforeLast('.') + ".lrc")
        if (sidecar.exists()) {
            val t = runCatching { sidecar.readText() }.getOrNull()
            if (!t.isNullOrBlank()) {
                runCatching { cacheFile(song.id).writeText(t) }
                return shift(parse(t), offset(song.id))
            }
        }

        // 2. LRCLIB, exact match first, then a plain search.
        val artist = URLEncoder.encode(song.artist, "UTF-8")
        val track = URLEncoder.encode(song.title, "UTF-8")
        val seconds = (durationMs / 1000).coerceAtLeast(0)
        val exact = "https://lrclib.net/api/get?artist_name=$artist&track_name=$track" +
            if (seconds > 0) "&duration=$seconds" else ""
        val body = Net.getString(exact, 12000)
            ?: Net.getString("https://lrclib.net/api/search?q=$artist%20$track", 12000)
        // 3. LRCLIB has few Arabic songs; the text under the official video often has the words.
        val text = extract(body, seconds) ?: runCatching { SongFacts.words(song, durationMs, deep) }.getOrNull() ?: run {
            // remember the miss, unless nobody answered: that was the connection
            if (body != null) runCatching { cacheFile(song.id).writeText(if (deep) "\n" else "") }
            return null
        }
        runCatching { cacheFile(song.id).writeText(text) }
        return shift(parse(text), offset(song.id))
    }

    // ----------------------------------------------------------- translation

    /** The song's file was replaced and has a new id: its words, timing and translation go along. */
    fun copy(from: String, to: String) = listOf(::cacheFile, ::offFile, ::trFile, ::wordsFile).forEach { f ->
        runCatching { f(from).takeIf { it.exists() }?.copyTo(f(to), overwrite = true) }
    }

    private fun trFile(songId: String) = File(dir, "$songId.tr.txt")

    /** Arabic lyrics go to English, anything else to Arabic. */
    fun targetFor(lines: List<Line>): String =
        if (lines.joinToString(" ") { it.text }.any { it in '\u0600'..'\u06FF' }) "en" else "ar"

    /** One translated line per lyric line, cached on disk. Blocking. */
    fun translate(songId: String, lines: List<Line>, ai: AiCore?): List<String>? {
        if (lines.isEmpty()) return null
        val f = trFile(songId)
        val cachedTr = runCatching { if (f.exists()) f.readLines() else null }.getOrNull()
        if (cachedTr != null && cachedTr.size >= lines.size) return cachedTr.take(lines.size)
        val target = targetFor(lines)
        val texts = lines.map { it.text.replace("\n", " ").ifBlank { "·" } }
        val out = ArrayList<String>()
        // keyless Google endpoint, in chunks; the AI is the fallback
        val chunks = ArrayList<List<String>>()
        var cur = ArrayList<String>(); var len = 0
        texts.forEach { t ->
            if (len + t.length > 1800 && cur.isNotEmpty()) { chunks.add(cur); cur = ArrayList(); len = 0 }
            cur.add(t); len += t.length + 1
        }
        if (cur.isNotEmpty()) chunks.add(cur)
        for (c in chunks) {
            val got = google(c, target) ?: ai?.takeIf { it.isConfigured() }?.let { aiTranslate(c, target, it) }
            if (got == null || got.size != c.size) return null
            out.addAll(got)
        }
        runCatching { f.writeText(out.joinToString("\n")) }
        return out
    }

    private fun google(lines: List<String>, target: String): List<String>? = runCatching {
        val body = "q=" + java.net.URLEncoder.encode(lines.joinToString("\n"), "UTF-8")
        val raw = Net.postRaw(
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$target&dt=t",
            body, 15000, headers = mapOf("Content-Type" to "application/x-www-form-urlencoded;charset=UTF-8")
        ) ?: return null
        val segs = org.json.JSONArray(raw).getJSONArray(0)
        val sb = StringBuilder()
        for (i in 0 until segs.length()) sb.append(segs.getJSONArray(i).optString(0))
        sb.toString().split("\n").map { it.trim() }.let { if (it.size == lines.size) it else null }
    }.getOrNull()

    private fun aiTranslate(lines: List<String>, target: String, ai: AiCore): List<String>? = runCatching {
        val reply = ai.chat(
            system = "Translate each song lyric line to ${if (target == "ar") "Arabic" else "English"}. " +
                "Keep the meaning and feeling. Reply ONLY with a JSON array of strings, one per input line, same order.",
            user = org.json.JSONArray(lines).toString(),
            temperature = 0.3,
            maxTokens = 1500
        ) ?: return null
        val arr = org.json.JSONArray(reply.substring(reply.indexOf('['), reply.lastIndexOf(']') + 1))
        (0 until arr.length()).map { arr.optString(it) }
    }.getOrNull()

    /**
     * Picks the best lyric from LRCLIB: synced beats plain, and among candidates the
     * one whose length is closest to this file's (a different cut of the song would
     * drift out of time).
     */
    private fun extract(body: String?, seconds: Long = 0): String? {
        if (body.isNullOrBlank()) return null
        val obj = runCatching { org.json.JSONObject(body) }.getOrNull()
        if (obj != null) {
            obj.optString("syncedLyrics", "").ifBlank { null }?.let { return it }
            obj.optString("plainLyrics", "").ifBlank { null }?.let { return it }
        }
        val arr = runCatching { org.json.JSONArray(body) }.getOrNull() ?: return null
        val items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        fun gap(o: org.json.JSONObject) = if (seconds > 0 && o.has("duration")) kotlin.math.abs(o.optDouble("duration") - seconds) else 0.0
        val ranked = items.sortedBy { gap(it) }
        // a cut that is more than 8 s off will not stay in sync
        val usable = if (seconds > 0) ranked.filter { gap(it) <= 8 }.ifEmpty { ranked.take(1) } else ranked
        usable.firstNotNullOfOrNull { it.optString("syncedLyrics", "").ifBlank { null } }?.let { return it }
        return usable.firstNotNullOfOrNull { it.optString("plainLyrics", "").ifBlank { null } }
    }

    /** `[mm:ss.xx] text` → timed lines; anything else becomes an untimed sheet. */
    /** `[ar:…]`, `[re:…]`: about the file, not sung. */
    private val ABOUT = Regex("""\[[a-z#]+:.*]""")

    fun parse(raw: String): List<Line> {
        val stamp = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
        val out = ArrayList<Line>()
        raw.lines().forEach { line ->
            val matches = stamp.findAll(line).toList()
            val text = line.replace(stamp, "").trim()
            if (matches.isEmpty()) {
                if (text.isNotBlank() && !ABOUT.matches(text)) out.add(Line(-1, text))
            } else {
                matches.forEach { m ->
                    val min = m.groupValues[1].toLong()
                    val sec = m.groupValues[2].toLong()
                    val frac = m.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0
                    if (text.isNotBlank()) out.add(WordSheet.read(min * 60_000 + sec * 1000 + frac, text))
                }
            }
        }
        return out.sortedBy { if (it.atMs < 0) Long.MAX_VALUE else it.atMs }
    }
}
