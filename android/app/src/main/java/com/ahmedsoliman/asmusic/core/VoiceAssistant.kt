package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.CommandWords.Command
import com.ahmedsoliman.asmusic.core.CommandWords.Kind
import org.json.JSONObject

/**
 * Understands spoken or typed commands in Arabic and English ("شغلي حاجة هادية",
 * "أغاني عمرو دياب القديمة", "play something upbeat", "next") and carries them out.
 *
 * Simple commands (pause, next, shuffle) are recognised on the phone. Anything that
 * needs understanding (a mood, an artist, an era) goes to the configured AI model when
 * there is one, with built-in word lists as the fallback so it still works offline.
 */
object VoiceAssistant {

    /** The library copy of what [query] names, in either alphabet. */
    fun owned(app: com.ahmedsoliman.asmusic.AsMusicApp, query: String): Song? =
        LibraryFind.find(query, app.library.songs.value, { it.title }, { it.artist })

    /** Songs of that name by different singers, one each; a single one when there is nothing to choose. */
    fun ownedAll(app: com.ahmedsoliman.asmusic.AsMusicApp, query: String): List<Song> =
        LibraryFind.findAll(query, app.library.songs.value, { it.title }, { it.artist }).distinctBy { NameGuess.person(it.artist) }

    /**
     * Blocking when the AI is used (10 seconds at most). [context] = what is playing and the
     * last lines said, so "it" and "the other one" mean something.
     */
    fun parse(text: String, ai: AiCore?, context: String = ""): Command {
        val local = CommandWords.parse(text)
        if (local.kind != Kind.PLAY && local.kind != Kind.SEARCH) return local
        if (ai == null || !ai.isConfigured()) return local
        return runCatching {
            val reply = ai.quick(
                system = "You turn what a listener says to a music app (Egyptian or other Arabic, or English, often from speech " +
                    "recognition with mistakes) into JSON. Reply with ONLY JSON: " +
                    "{\"action\":\"play|download|pause|next|previous|shuffle|favourites|ask\",\"mood\":\"short English mood or empty\"," +
                    "\"artist\":\"artist name as the user said it, or empty\",\"era\":\"old|new|empty\",\"song\":\"song title or empty\"," +
                    "\"check_library\":true if they want to know first whether they already have it,\"play_if_owned\":true if they want the owned copy played}. " +
                    "\"it\" / \"ها\" is the song playing now: put its title and artist. Use ask for a question or for chatting.",
                user = (if (context.isBlank()) "" else "$context\n") + "User: $text", maxTokens = 160
            ) ?: return local
            val o = JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1))
            val kind = when (o.optString("action")) {
                "pause" -> Kind.PAUSE; "next" -> Kind.NEXT; "previous" -> Kind.PREVIOUS
                "shuffle" -> Kind.SHUFFLE; "favourites" -> Kind.FAVOURITES
                "download" -> Kind.DOWNLOAD; "ask" -> Kind.ASK
                else -> if (o.optString("song").isNotBlank() && o.optString("mood").isBlank() && o.optString("era").isBlank()) Kind.SEARCH else Kind.PLAY
            }
            val artist = o.optString("artist").trim()
            val song = o.optString("song").trim()
            val query = listOf(artist, song).filter { it.isNotBlank() }.joinToString(" ")
                .ifBlank { local.query.ifBlank { local.artist } }
            Command(
                kind, mood = o.optString("mood").trim(), artist = artist,
                era = o.optString("era").takeIf { it == "old" || it == "new" }.orEmpty(),
                query = query, heard = text,
                how = AskRules.How(check = o.optBoolean("check_library"), play = o.optBoolean("play_if_owned"))
            )
        }.getOrDefault(local)
    }

    /**
     * Carries the command out. Blocking: call off the main thread. Returns a one-line
     * message for the screen. Playback calls are posted to the main thread by [run].
     */
    fun execute(app: com.ahmedsoliman.asmusic.AsMusicApp, c: Command, run: (() -> Unit) -> Unit): String {
        val lib = app.library
        val songs = lib.songs.value
        val p = app.player
        when (c.kind) {
            Kind.PAUSE -> { run { if (p.isPlaying.value) p.toggle() }; return "Paused" }
            Kind.RESUME -> { run { if (!p.isPlaying.value) p.toggle() }; return "Playing" }
            Kind.NEXT -> { run { p.next() }; return "Next" }
            Kind.PREVIOUS -> { run { p.previous() }; return "Previous" }
            Kind.SHUFFLE -> {
                if (songs.isEmpty()) return "Your library is empty"
                run { p.play(songs.shuffled(), 0) }; return "Shuffling your library"
            }
            Kind.FAVOURITES -> {
                val f = songs.filter { lib.favorites.value.contains(it.id) }
                if (f.isEmpty()) return "No favourites yet"
                run { p.play(f.shuffled(), 0) }; return "Playing your favourites"
            }
            Kind.SEARCH, Kind.ASK -> return playQuery(app, c.query, run)
            Kind.DOWNLOAD -> {
                val have = owned(app, c.query)
                if (have != null) return "You already have \"${have.title}\""
                val best = runCatching { SearchEngine.search(c.query, budgetSec = 12) }.getOrDefault(emptyList()).firstOrNull()
                    ?: return "Found nothing for \"${c.query}\""
                app.downloads.enqueue(best)
                return "Downloading \"${best.title}\""
            }
            Kind.PLAY -> {}
        }
        // ---- PLAY: an artist (maybe with an era), or a mood
        if (c.artist.isNotBlank()) {
            var mine = AgentTools.bySinger(songs, c.artist)
            if (c.era != "") {
                val withYear = mine.filter { lib.tag(it.id, "year")?.toIntOrNull() != null }
                if (withYear.size >= 3) {
                    val cut = if (c.era == "old") 2008 else 2018
                    mine = withYear.filter { val y = lib.tag(it.id, "year")!!.toInt(); if (c.era == "old") y <= cut else y >= cut }
                        .ifEmpty { mine }
                }
            }
            if (mine.size >= 4) {
                run { p.play(mine.shuffled(), 0) }
                return "Playing ${ArabArtists.shown(c.artist)}" + if (c.era == "old") " · older songs" else if (c.era == "new") " · newer songs" else ""
            }
            val q = buildString {
                append(c.artist)
                if (c.era == "old") append(" اغاني قديمة old hits") else if (c.era == "new") append(" new songs 2025")
                if (c.mood.isNotBlank()) append(" ").append(c.mood.substringBefore(','))
            }
            return playOnlineQuery(app, q, run, "Playing ${ArabArtists.shown(c.artist)} online", singer = c.artist)
        }
        if (c.mood.isNotBlank()) {
            if (songs.size >= 8) {
                val set = Smart.dj(c.mood, lib, app.ai)
                if (set.isNotEmpty()) { run { p.play(set, 0) }; return "A ${c.mood.substringBefore(',')} set from your library" }
            }
            return playOnlineQuery(app, c.mood.substringBefore(',') + " songs playlist", run, "Playing ${c.mood.substringBefore(',')} songs online")
        }
        return playQuery(app, c.query, run)
    }

    /** [song] from the library, followed by more of the same singer. Main thread. */
    fun playOwned(app: com.ahmedsoliman.asmusic.AsMusicApp, song: Song) {
        val more = app.library.songs.value.filter { it.id != song.id && Catalog.sameName(it.artist, song.artist) }.shuffled()
        app.player.play(listOf(song) + more, 0)
    }

    private fun playQuery(app: com.ahmedsoliman.asmusic.AsMusicApp, q: String, run: (() -> Unit) -> Unit): String {
        if (q.isBlank()) return "I didn't catch that"
        val local = app.library.songs.value.filter { "${it.artist} ${it.title}".contains(q, true) }
        if (local.isNotEmpty()) { run { app.player.play(local, 0) }; return "Playing ${local.first().title}" }
        owned(app, q)?.let { mine -> run { playOwned(app, mine) }; return "Playing ${mine.title}" }
        return playOnlineQuery(app, q, run, "Playing \"$q\" online")
    }

    private fun playOnlineQuery(app: com.ahmedsoliman.asmusic.AsMusicApp, q: String, run: (() -> Unit) -> Unit, ok: String, singer: String = ""): String {
        val names = if (singer.isBlank()) emptyList() else (ArabArtists.find(singer)?.names.orEmpty() + singer).distinct()
        fun theirs(l: List<SearchResult>) = l.filter { r -> names.any { LibraryFind.within(it, "${r.artist} ${r.title}") } }
        val found = runCatching { SearchEngine.searchFast(q) { (if (names.isEmpty()) it else theirs(it)).size >= 4 } }.getOrDefault(emptyList())
        // asked for one singer: nobody else, unless the name is one we can't check
        val hits = if (names.isEmpty()) found else theirs(found).ifEmpty { if (ArabArtists.find(singer) != null) emptyList() else found }
        if (hits.isEmpty()) return "Found nothing for \"$q\""
        run { app.player.setRadioMode(true); app.player.playOnline(hits, 0) }
        return ok
    }
}
