package com.ahmedsoliman.asmusic.core

/**
 * The "smart" layer: auto playlists that need no setup, and an AI DJ that builds a
 * set out of the songs you already own. Everything degrades gracefully — if no AI
 * key is configured the DJ falls back to heuristics, so it always returns a queue.
 */
object Smart {

    data class SmartList(val key: String, val name: String, val subtitle: String, val songs: List<Song>)

    private const val DAY = 24 * 60 * 60 * 1000L

    fun all(library: Library): List<SmartList> {
        val songs = library.songs.value
        val counts = library.playCounts.value
        val favs = library.favorites.value
        val now = System.currentTimeMillis()

        val recent = songs.sortedByDescending { it.addedAt }.take(40)
        val most = songs.filter { (counts[it.id] ?: 0) > 0 }
            .sortedByDescending { counts[it.id] ?: 0 }.take(40)
        val loved = songs.filter { favs.contains(it.id) }
        val never = songs.filter { (counts[it.id] ?: 0) == 0 }.shuffled().take(40)
        val rediscover = songs.filter { (counts[it.id] ?: 0) in 1..2 && now - it.addedAt > 14 * DAY }
            .shuffled().take(40)
        val big = songs.sortedByDescending { it.sizeBytes }.take(25)

        return listOfNotNull(
            recent.takeIf { it.isNotEmpty() }
                ?.let { SmartList("recent", "Just added", "${it.size} newest downloads", it) },
            most.takeIf { it.isNotEmpty() }
                ?.let { SmartList("most", "On repeat", "Your most played", it) },
            loved.takeIf { it.isNotEmpty() }
                ?.let { SmartList("loved", "Loved", "${it.size} favourites", it) },
            never.takeIf { it.isNotEmpty() }
                ?.let { SmartList("never", "Never played", "Downloaded but untouched", it) },
            rediscover.takeIf { it.isNotEmpty() }
                ?.let { SmartList("redis", "Rediscover", "Heard once, long ago", it) },
            big.takeIf { it.size > 4 }
                ?.let { SmartList("long", "Long plays", "Your longest files", it) }
        )
    }

    /** Songs by one artist, used by the library's artist chips. */
    fun byArtist(library: Library, artist: String): List<Song> =
        library.songs.value.filter { it.artist.equals(artist, true) }

    /**
     * AI DJ — asks the model to order YOUR library for a mood, then maps the reply
     * back onto real songs. Anything the model invents is ignored, so the queue can
     * only ever contain files you actually have.
     */
    fun dj(mood: String, library: Library, ai: AiCore, onNote: (String) -> Unit = {}): List<Song> {
        val songs = library.songs.value
        if (songs.isEmpty()) return emptyList()
        val counts = library.playCounts.value

        if (ai.isConfigured()) {
            onNote("Asking the DJ…")
            val catalog = songs.take(120).mapIndexed { i, s -> "$i. ${s.artist} — ${s.title}" }
                .joinToString("\n")
            val reply = ai.chat(
                system = "You are a music DJ. From the numbered library you are given, choose 15-25 tracks " +
                    "that fit the user's mood and order them into a set with a good flow. " +
                    "Reply with ONLY the numbers, comma separated. No text.",
                user = "Mood: $mood\n\nLibrary:\n$catalog",
                temperature = 0.8,
                maxTokens = 300
            )
            val picked = reply?.let { r ->
                Regex("\\d+").findAll(r).mapNotNull { it.value.toIntOrNull() }
                    .filter { it in songs.indices }.distinct().map { songs[it] }.toList()
            } ?: emptyList()
            if (picked.size >= 5) {
                onNote("DJ set ready · ${picked.size} tracks")
                return picked
            }
            onNote("DJ offline, using your habits instead")
        }

        // Heuristic fallback — still better than a plain shuffle.
        val m = mood.lowercase()
        val scored = songs.map { s ->
            var score = (counts[s.id] ?: 0) * 1.5
            if (library.favorites.value.contains(s.id)) score += 4
            val hay = "${s.title} ${s.artist} ${s.genre ?: ""}".lowercase()
            listOf("chill", "calm", "sad", "party", "dance", "work", "focus", "drive", "sleep", "hype", "love")
                .forEach { k -> if (m.contains(k) && hay.contains(k)) score += 6 }
            if (m.split(" ").any { it.length > 3 && hay.contains(it) }) score += 5
            score += Math.random() * 3
            s to score
        }
        return scored.sortedByDescending { it.second }.take(20).map { it.first }
    }
}

/**
 * AI playlist builder — the "make me a playlist" feature.
 *
 * Two halves: it fills the playlist from songs you already own, and (optionally) asks
 * the model for tracks you're missing, hunts them through the normal search race and
 * queues them for download tagged with the playlist id, so they file themselves in
 * when they land.
 */
object AiPlaylist {

    data class Result(val name: String, val fromLibrary: Int, val queued: Int, val note: String)

    fun build(
        request: String,
        library: Library,
        ai: AiCore,
        downloads: DownloadCenter?,
        fillGaps: Boolean,
        onStage: (String) -> Unit
    ): Result {
        onStage("Choosing from your library…")
        val picks = Smart.dj(request, library, ai)

        onStage("Naming it…")
        val name = (if (ai.isConfigured()) ai.chat(
            system = "Reply with ONLY a playlist name, 2-4 words, no quotes, no emoji, no explanation.",
            user = "Playlist for: $request",
            temperature = 0.9,
            maxTokens = 24
        ) else null)
            ?.lines()?.firstOrNull { it.isNotBlank() }
            ?.trim()?.trim('"', '*', '.')?.take(40)
            ?.ifBlank { null }
            ?: request.trim().take(32).ifBlank { "AI Playlist" }

        if (picks.isEmpty() && !fillGaps) {
            return Result(name, 0, 0, "Nothing in your library fits that — try \"hunt songs I don't have\"")
        }
        val playlist = library.createPlaylist(name)
        picks.forEach { library.addToPlaylist(it, playlist) }

        var queued = 0
        if (fillGaps && downloads != null) {
            onStage("Looking for tracks you don't own…")
            val have = library.songs.value.map { "${it.artist} ${it.title}".lowercase() }
            val wanted = ai.suggestSongs(request, library.songs.value)
                .filterNot { (t, a) -> have.any { it.contains(t.lowercase()) } }
                .take(6)
            wanted.forEachIndexed { i, (title, artist) ->
                onStage("Hunting ${i + 1}/${wanted.size}: $title")
                val hit = SearchEngine.search("$artist $title", budgetSec = 8).firstOrNull()
                if (hit != null) {
                    downloads.enqueue(hit, playlistId = playlist.id)
                    queued++
                }
            }
        }

        val note = buildString {
            append("\"$name\" created with ${picks.size} songs")
            if (queued > 0) append(" · $queued more downloading into it")
        }
        return Result(name, picks.size, queued, note)
    }
}
