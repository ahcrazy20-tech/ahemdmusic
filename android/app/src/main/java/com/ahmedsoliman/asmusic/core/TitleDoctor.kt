package com.ahmedsoliman.asmusic.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Cleans up the names a downloader leaves behind: "Official Video", "4K", "Lyrics",
 * "|  Exclusive Music Video", emoji, duplicated artist names, stray brackets — and
 * unifies the many spellings of the same artist ("wegz", "Wegz ويجز", "ويجز").
 *
 * Two passes:
 *  1. **rules** — instant, offline, and safe. Handles the 90% of junk that is always junk.
 *  2. **AI** — optional second opinion for the leftovers; it only ever *proposes*, and a
 *     proposal is rejected unless it still looks like the same song, so the model can
 *     never quietly rename your library into something wrong.
 */
object TitleDoctor {

    data class Proposal(
        val songId: String,
        val oldTitle: String,
        val oldArtist: String,
        val newTitle: String,
        val newArtist: String
    ) {
        val changed: Boolean get() = newTitle != oldTitle || newArtist != oldArtist
    }

    /** Bracketed or bare tokens that never belong in a song title. */
    private val JUNK = listOf(
        "official video", "official music video", "official audio", "official lyric video",
        "official lyrics video", "official visualizer", "official trailer", "music video",
        "lyric video", "lyrics video", "with lyrics", "lyrics", "audio only", "full audio",
        "hq audio", "high quality", "official", "exclusive", "premiere", "hd", "fhd", "4k",
        "8k", "1080p", "720p", "remastered", "remaster", "audio", "video clip", "videoclip",
        "free download", "download", "mp3", "youtube", "prod by", "prod.",
        "فيديو كليب", "كليب", "حصريا", "حصرياً", "النسخة الأصلية", "النسخه الاصليه",
        "كلمات", "بالكلمات", "جودة عالية", "اغنية", "أغنية", "الاغنية", "الأغنية",
        "توزيع", "بدون حقوق", "نسخة اصلية", "جديد", "حصري"
    )

    /** Longest first, each with its pattern ready: this runs for every song in the library. */
    private val JUNK_RX = JUNK.sortedByDescending { it.length }
        .map { it to Regex("(?i)(?<![\\p{L}])${Regex.escape(it)}(?![\\p{L}])") }

    private val DASH = Regex("^\\s*(.{2,40}?)\\s+[-–]\\s+(.{2,})$")
    private val BRACKETS = Regex("[\\[(（【]([^\\])）】]*)[\\])）】]")
    private val SEPARATORS = Regex("\\s*[|•·–—]\\s*")
    private val MULTISPACE = Regex("\\s{2,}")
    private val EMOJI = Regex("[\\p{So}\\p{Cn}\\uFE0F\\u2600-\\u27BF\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+")

    /** The offline pass: returns a cleaned (title, artist). */
    fun rules(rawTitle: String, rawArtist: String): Pair<String, String> {
        var title = rawTitle
        var artist = rawArtist.trim()

        title = EMOJI.replace(title, " ")
        artist = EMOJI.replace(artist, " ")

        // drop bracketed junk, keep bracketed content that looks meaningful (feat., remix)
        title = BRACKETS.replace(title) { m ->
            val inner = m.groupValues[1].trim().lowercase()
            val keep = inner.startsWith("feat") || inner.startsWith("ft") ||
                inner.contains("remix") || inner.contains("cover") || inner.contains("live")
            if (keep) " (${m.groupValues[1].trim()}) " else " "
        }

        // "Artist - Title | something else" → keep the first meaningful chunk
        val parts = SEPARATORS.split(title).map { it.trim() }.filter { it.isNotBlank() }
        if (parts.size > 1) {
            val scored = parts.map { p -> p to junkScore(p) }
            title = scored.minByOrNull { it.second }?.first ?: parts.first()
        }

        // strip bare junk words left over
        for ((j, rx) in JUNK_RX) if (title.contains(j, ignoreCase = true)) title = rx.replace(title, " ")

        // "Artist - Title" inside the title itself
        val dash = DASH.find(title.trim())
        if (dash != null) {
            val left = dash.groupValues[1].trim()
            val right = dash.groupValues[2].trim()
            if (artist.isBlank() || left.equals(artist, true) ||
                similar(left, artist) || artist.equals("AS Music", true)
            ) {
                if (artist.isBlank() || artist.equals("AS Music", true)) artist = left
                title = right
            }
        }

        // the artist repeated at the end of the title
        if (artist.isNotBlank() && title.trimEnd().endsWith(artist, ignoreCase = true)) {
            title = Regex("(?i)\\s*[-–|]?\\s*${Regex.escape(artist)}\\s*$").replace(title, "")
        }

        title = tidy(title)
        artist = tidy(artist)
        return (title.ifBlank { rawTitle.trim() }) to (artist.ifBlank { rawArtist.trim() })
    }

    private fun junkScore(s: String): Int {
        val low = s.lowercase()
        return JUNK.count { low.contains(it) } * 10 - s.length / 20
    }

    private fun tidy(s: String): String = MULTISPACE
        .replace(s.replace('_', ' ').trim(), " ")
        .trim(' ', '-', '–', '|', '،', ',', '.', '·')
        .trim()

    private fun similar(a: String, b: String): Boolean {
        val x = a.lowercase().filter { it.isLetterOrDigit() }
        val y = b.lowercase().filter { it.isLetterOrDigit() }
        return x.isNotEmpty() && y.isNotEmpty() && (x.contains(y) || y.contains(x))
    }

    /** Rule pass over the whole library. */
    fun scan(library: Library): List<Proposal> =
        library.songs.value.mapNotNull { s ->
            val (t, a) = rules(s.title, s.artist)
            Proposal(s.id, s.title, s.artist, t, a).takeIf { it.changed }
        }

    /**
     * Second opinion from the model, in batches. It sees only the already-cleaned names
     * and must keep the same song — anything that drifts too far is discarded.
     */
    fun aiPass(proposals: List<Proposal>, library: Library, ai: AiCore): List<Proposal> {
        if (!ai.isConfigured()) return proposals
        val songs = library.songs.value.associateBy { it.id }
        val out = proposals.toMutableList()

        proposals.chunked(25).forEach { chunk ->
            val listing = chunk.mapIndexed { i, p -> "$i|${p.newArtist}|${p.newTitle}" }
                .joinToString("\n")
            val reply = ai.chat(
                system = "You tidy music metadata. For each line `index|artist|title` return " +
                    "the corrected artist and title: remove promo words, fix capitalisation and " +
                    "spacing, keep the original language and script (Arabic stays Arabic), keep " +
                    "feat./remix info in the title, and use the artist's most common spelling. " +
                    "Never invent a different song. Reply ONLY as JSON: " +
                    "[{\"i\":0,\"artist\":\"…\",\"title\":\"…\"}]",
                user = listing,
                temperature = 0.2,
                maxTokens = 900
            ) ?: return@forEach

            val arr = runCatching {
                JSONArray(reply.substring(reply.indexOf('['), reply.lastIndexOf(']') + 1))
            }.getOrNull() ?: return@forEach

            for (k in 0 until arr.length()) {
                val o = arr.optJSONObject(k) ?: continue
                val idx = o.optInt("i", -1)
                val p = chunk.getOrNull(idx) ?: continue
                val newTitle = o.optString("title", "").trim()
                val newArtist = o.optString("artist", "").trim()
                if (newTitle.isBlank()) continue
                // guard: the model must still be talking about the same song
                if (!similar(newTitle, p.newTitle) && !similar(newTitle, p.oldTitle)) continue
                val pos = out.indexOfFirst { it.songId == p.songId }
                if (pos >= 0) {
                    out[pos] = p.copy(
                        newTitle = newTitle,
                        newArtist = newArtist.ifBlank { p.newArtist }
                    )
                }
            }
        }

        // unify artist spellings across everything we are about to write
        val canonical = HashMap<String, String>()
        (out.map { it.newArtist } + songs.values.map { it.artist })
            .filter { it.isNotBlank() }
            .groupBy { it.lowercase().filter { c -> c.isLetterOrDigit() } }
            .forEach { (_, variants) ->
                val best = variants.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                if (best != null) variants.forEach { canonical[it] = best }
            }
        return out.map { it.copy(newArtist = canonical[it.newArtist] ?: it.newArtist) }
            .filter { it.changed }
    }

    fun apply(library: Library, proposals: List<Proposal>): Int {
        var n = 0
        proposals.forEach { p ->
            val song = library.song(p.songId) ?: return@forEach
            library.setSongInfo(song, p.newTitle, p.newArtist)
            n++
        }
        return n
    }

    /** Compact preview for the dialog. */
    fun preview(p: Proposal): String =
        "${p.oldArtist} — ${p.oldTitle}\n→ ${p.newArtist} — ${p.newTitle}"

    fun toJson(list: List<Proposal>): String = JSONArray().apply {
        list.forEach {
            put(
                JSONObject().put("id", it.songId).put("t", it.newTitle).put("a", it.newArtist)
            )
        }
    }.toString()
}
