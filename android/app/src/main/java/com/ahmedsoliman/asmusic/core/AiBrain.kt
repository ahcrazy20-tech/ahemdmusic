package com.ahmedsoliman.asmusic.core

import org.json.JSONObject

/**
 * The layer that turns the chat model into something that actually *does* things:
 *
 *  · **Natural-language library search** — "that sad song I downloaded last Ramadan"
 *    resolves to real files, using metadata plus play history, never inventing a track.
 *  · **AI radio** — picks what should come next from taste, not from a keyword match.
 *  · **Command router** — one sentence in, one executed action out (play, download,
 *    playlist, radio, stats).
 *  · **Taste summary** — a short human read on your listening.
 *
 * Every function degrades to a local heuristic when no AI key is configured, so nothing
 * here can dead-end.
 */
object AiBrain {

    // ------------------------------------------------- natural-language search

    fun findInLibrary(query: String, library: Library, ai: AiCore): List<Song> {
        val songs = library.songs.value
        if (songs.isEmpty()) return emptyList()
        val local = keywordMatch(query, songs, library)
        if (!ai.isConfigured()) return local

        val counts = library.playCounts.value
        val fmt = java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US)
        val catalog = songs.take(150).mapIndexed { i, s ->
            "$i|${s.artist} - ${s.title}|genre=${s.genre ?: "?"}" +
                "|added=${if (s.addedAt > 0) fmt.format(java.util.Date(s.addedAt)) else "?"}" +
                "|plays=${counts[s.id] ?: 0}"
        }.joinToString("\n")

        val reply = ai.chat(
            system = "You match a user's description to songs in their own library. " +
                "You are given numbered lines: index|artist - title|genre|added month|play count. " +
                "Reply with ONLY the matching indices, comma separated, best first, max 20. " +
                "If nothing matches, reply NONE.",
            user = "Description: $query\n\nLibrary:\n$catalog",
            temperature = 0.3,
            maxTokens = 200
        )
        val picked = reply?.let { r ->
            Regex("\\d+").findAll(r).mapNotNull { it.value.toIntOrNull() }
                .filter { it in songs.indices }.distinct().map { songs[it] }.toList()
        }.orEmpty()
        return if (picked.isNotEmpty()) picked else local
    }

    private fun keywordMatch(query: String, songs: List<Song>, library: Library): List<Song> {
        val words = query.lowercase().split(' ', ',').filter { it.length > 2 }
        val counts = library.playCounts.value
        val favs = library.favorites.value
        val moodWords = mapOf(
            "favourite" to 1, "favorite" to 1, "loved" to 1, "مفضل" to 1,
            "most" to 2, "played" to 2, "repeat" to 2, "كتير" to 2,
            "new" to 3, "recent" to 3, "last" to 3, "جديد" to 3
        )
        val mood = moodWords.entries.firstOrNull { query.lowercase().contains(it.key) }?.value
        val base = when (mood) {
            1 -> songs.filter { favs.contains(it.id) }
            2 -> songs.sortedByDescending { counts[it.id] ?: 0 }.take(25)
            3 -> songs.sortedByDescending { it.addedAt }.take(25)
            else -> emptyList()
        }
        if (base.isNotEmpty() && words.isEmpty()) return base
        val scored = (base.ifEmpty { songs }).map { s ->
            val hay = "${s.artist} ${s.title} ${s.genre ?: ""}".lowercase()
            s to words.count { hay.contains(it) }
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        return if (scored.isNotEmpty()) scored.map { it.first }.take(25) else base
    }

    // ----------------------------------------------------------- AI radio

    /**
     * What should play next online. The model names real songs; each one is then put
     * through the normal search race, so a hallucinated title simply finds nothing and
     * is dropped instead of breaking the queue.
     */
    fun radioPicks(seed: SearchResult?, library: Library, ai: AiCore, avoid: Set<String>): List<SearchResult> {
        if (!ai.isConfigured()) return emptyList()
        val reply = ai.chat(
            system = "You are a radio DJ. Given a seed track and the listener's habits, name " +
                "10 real, released songs that should play next — similar mood, era and language, " +
                "mixing familiar and new. Skip artists the listener keeps skipping and lean on what " +
                "they finish, replay and like at this time of day. Reply as JSON array only: " +
                "[{\"title\":\"…\",\"artist\":\"…\"}]. No commentary.",
            user = buildString {
                append("Seed: ${seed?.artist ?: "?"} - ${seed?.title ?: "?"}\n")
                append("Listening habits: ${PlayHistory.digest()}\n")
                TasteStore.digest().takeIf { it.isNotBlank() }?.let { append("Reactions (skips, replays, likes, time of day): $it\n") }
                append("Library artists: ")
                append(library.songs.value.map { it.artist }.distinct().take(20).joinToString(", "))
            },
            temperature = 0.9,
            maxTokens = 500
        ) ?: return emptyList()

        val wanted = parsePairs(reply)
        val out = ArrayList<SearchResult>()
        for ((title, artist) in wanted.take(8)) {
            val hit = SearchEngine.search("$artist $title", budgetSec = 8)
                .firstOrNull { it.vid.isNotBlank() && it.vid !in avoid }
            if (hit != null) out.add(hit)
            if (out.size >= 6) break
        }
        return out
    }

    private fun parsePairs(reply: String): List<Pair<String, String>> {
        val start = reply.indexOf('[')
        val end = reply.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arr = runCatching { org.json.JSONArray(reply.substring(start, end + 1)) }.getOrNull()
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val t = o.optString("title", "").ifBlank { return@mapNotNull null }
            t to o.optString("artist", "")
        }
    }

    // -------------------------------------------------------- command router

    data class Command(val action: String, val query: String, val name: String = "")

    /**
     * One sentence → one action. Works in Arabic or English; falls back to keyword
     * rules when there is no model, so the box is never dead.
     */
    fun route(sentence: String, ai: AiCore): Command {
        val fallback = localRoute(sentence)
        if (!ai.isConfigured()) return fallback
        val reply = ai.chat(
            system = "Classify a music app command. Reply with ONLY JSON: " +
                "{\"action\":\"play_library|play_online|download|playlist|radio|stats|search\"," +
                "\"query\":\"…\",\"name\":\"…\"}. " +
                "play_library = play something the user already owns; play_online = stream something; " +
                "download = save it; playlist = build a playlist (name it); radio = endless similar music; " +
                "stats = listening statistics. Keep query in the user's own language.",
            user = sentence,
            temperature = 0.2,
            maxTokens = 160
        ) ?: return fallback
        val j = runCatching {
            JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1))
        }.getOrNull() ?: return fallback
        val action = j.optString("action", "").ifBlank { return fallback }
        return Command(action, j.optString("query", sentence), j.optString("name", ""))
    }

    private fun localRoute(s: String): Command {
        val t = s.lowercase()
        val strip = Regex("^(play|listen to|شغل|شغّل|سمعني|نزل|حمل|حمّل)\\s+", RegexOption.IGNORE_CASE)
        val q = s.replace(strip, "").trim()
        return when {
            t.contains("download") || t.contains("نزل") || t.contains("حمل") -> Command("download", q)
            t.contains("playlist") || t.contains("قائمة") || t.contains("ليستة") -> Command("playlist", q, q.take(30))
            t.contains("radio") || t.contains("راديو") -> Command("radio", q)
            t.contains("stats") || t.contains("احصائ") || t.contains("إحصائ") -> Command("stats", q)
            t.contains("my library") || t.contains("مكتبتي") -> Command("play_library", q)
            else -> Command("play_online", q)
        }
    }

    // --------------------------------------------------------- taste summary

    fun tasteSummary(ai: AiCore): String {
        val s = PlayHistory.stats()
        if (s.totalPlays == 0) return "No listening recorded yet — play something and check back."
        val local = buildString {
            append("${s.totalPlays} plays of ${s.uniqueSongs} songs")
            if (s.thisWeek > 0) append(", ${s.thisWeek} this week")
            if (s.streakDays > 1) append(", ${s.streakDays}-day streak")
            append(". Roughly ${s.minutesEstimate} minutes. ")
            if (s.topArtists.isNotEmpty()) append("Most played: ${s.topArtists.first().first}. ")
            append("You listen most around ${s.peakHour}:00.")
        }
        if (!ai.isConfigured()) return local
        return ai.chat(
            system = "You describe someone's music taste in 2-3 warm, specific sentences. " +
                "No lists, no markdown, no greeting.",
            user = PlayHistory.digest(),
            temperature = 0.8,
            maxTokens = 220
        )?.trim()?.ifBlank { null } ?: local
    }
}
