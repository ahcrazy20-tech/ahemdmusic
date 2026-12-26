package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Acts.Act

/** The eyes of "Ask Tarab": answers the [Agent.LOOKS], and picks the songs for a playlist. Blocking, off the main thread. */
object AgentTools {

    private fun line(s: Song) = "${AskMemory.ref(s)} ${s.title.take(60)} - ${s.artist.take(30)}"
    private fun line(r: SearchResult) = "${AskMemory.ref(r)} ${r.title.take(60)} - ${r.artist.take(30)}"

    /** What a look found, as text for the AI. */
    fun look(app: AsMusicApp, a: Act): String = runCatching {
        val lib = app.library
        when (a.name) {
            "find_songs" -> {
                val plays = lib.playCounts.value
                var set = lib.songs.value
                if (a.artist.isNotBlank()) set = bySinger(set, a.artist)
                if (a.song.isNotBlank()) set = set.filter { LibraryFind.within(a.song, "${it.title} ${it.artist} ${it.genre.orEmpty()}") }
                set = when (a.value) {
                    "newest" -> set.sortedByDescending { it.addedAt }
                    "never_played" -> set.filter { (plays[it.id] ?: 0) == 0 }
                    "favourites" -> set.filter { lib.isFavorite(it) }
                    else -> set.sortedByDescending { plays[it.id] ?: 0 }
                }
                if (set.isEmpty()) "no such songs on the phone"
                else "${set.size} on the phone: " + set.take((a.n?.toInt() ?: 15).coerceIn(1, 25)).joinToString("; ") { line(it) }
            }
            "show_playlist" -> AppControl.findList(lib, a.list)?.let { p ->
                val songs = lib.songsOf(p)
                "${AskMemory.ref(p)} \"${p.name}\", ${songs.size} songs: " + songs.take(25).joinToString("; ") { line(it) }
            } ?: "no such playlist"
            "top_songs" -> top(a.artist, 15).ifEmpty { null }?.joinToString("; ") { t ->
                app.downloads.ownedCopy(t.title, t.artist)?.let { line(it) + " (on the phone)" } ?: line(t.asResult())
            } ?: "nothing found"
            "new_songs" -> Catalog.newest(a.artist).take(10).ifEmpty { null }?.joinToString("; ") { d ->
                (app.downloads.ownedCopy(d.shortTitle, d.artist)?.let { line(it) + " (on the phone)" } ?: line(d.track().asResult())) + ", ${d.day}"
            } ?: "nothing found"
            "search_online" -> SearchEngine.search("${a.artist} ${a.song}".trim(), budgetSec = 8).take(8).ifEmpty { null }?.joinToString("; ") { line(it) } ?: "nothing found"
            "lyrics" -> {
                val now = app.player.current.value
                val words = now?.let { Lyrics.cached(it.id)?.ifEmpty { null } ?: Lyrics.fetch(it, app.player.duration.value) }
                words?.joinToString(" / ") { it.text }?.take(1500)?.ifBlank { null } ?: "no lyrics known"
            }
            "song_facts" -> about(app, a)?.let { s -> SongFacts.of(s, app.player.duration.value.takeIf { app.player.current.value?.id == s.id } ?: 0L)?.let { SongFacts.line(it) } } ?: "nothing known"
            "listening" -> (PlayHistory.digest() + ". " + TasteStore.digest()).take(900)
            "downloads" -> {
                val t = app.downloads.tasks.value
                if (t.isEmpty()) "the list is empty"
                else t.groupBy { it.state }.entries.joinToString(". ") { (s, l) -> "${s.name.lowercase()}: ${l.size} (${l.take(5).joinToString("; ") { it.title.take(40) }})" }
            }
            "check_singer" -> checkSinger(app, a.artist.ifBlank { a.value })
            "which_song" -> whichSong(app, a)
            "wiki" -> SongFacts.wiki(a.value.ifBlank { "${a.artist} ${a.song}".trim() })
            "skill" -> Skills.steps(a.value.ifBlank { a.song })
            "app_state" -> AppControl.state(app)
            "queue" -> {
                val q = app.player.queue.value
                val at = q.indexOfFirst { it.id == app.player.current.value?.id }
                q.drop(at + 1).take(12).ifEmpty { null }?.joinToString("; ") { "${it.title.take(60)} - ${it.artist.take(30)}" } ?: "nothing after this song"
            }
            "recent" -> PlayHistory.all().takeLast(15).asReversed().ifEmpty { null }?.joinToString("; ") { "${it.title.take(60)} - ${it.artist.take(30)}" } ?: "nothing yet"
            else -> "unknown tool"
        }
    }.getOrElse { CrashLog.note("agent look ${a.name}: ${it.javaClass.simpleName}"); "that didn't work" }

    private fun checkSinger(app: AsMusicApp, name: String): String {
        if (name.isBlank()) return "no name given"
        val mine = Ears.singers(app)
        fun about(n: String) = "$n${ArabArtists.find(n)?.let { " (${it.en} / ${it.ar})" }.orEmpty()}, ${bySinger(app.library.songs.value, n).size} songs on the phone"
        if (NameGuess.known(name, mine)) return "right: " + about(name)
        val near = NameGuess.near(name, mine, most = 3)?.let { listOfNotNull(it.fixed) + it.ask }.orEmpty()
        val world = Catalog.searchTracks(name, 5).map { it.artist }.distinct().take(3)
        return (if (near.isEmpty()) "no known singer is spelled like that" else "not a known name; closest: " + near.joinToString("; ") { about(it) }) +
            if (world.isEmpty()) "" else ". The catalogue finds songs by: " + world.joinToString(", ")
    }

    private fun whichSong(app: AsMusicApp, a: Act): String {
        val q = "${a.artist} ${a.song}".trim()
        if (q.isBlank()) return "no words given"
        val here = VoiceAssistant.ownedAll(app, q).take(4)
        val facts = Catalog.searchTracks(q, 5)
        // a line of the words is something only the video sites find
        val online = if (facts.size >= 3) emptyList() else SearchEngine.searchFast(q, 6) { it.size >= 5 }.take(5)
        return listOfNotNull(
            here.ifEmpty { null }?.let { l -> "on the phone: " + l.joinToString("; ") { line(it) } },
            facts.ifEmpty { null }?.let { l -> "in the catalogue: " + l.joinToString("; ") { line(it.asResult()) } },
            online.ifEmpty { null }?.let { l -> "online: " + l.joinToString("; ") { line(it) } }
        ).joinToString(". ").ifEmpty { "nothing found" }
    }

    /** The song a question is about: the one named (on the phone, or just by its name), or the one playing. */
    fun about(app: AsMusicApp, a: Act): Song? {
        a.refs.firstOrNull()?.let { r ->
            AskMemory.song(app.library, r)?.let { return it }
            AskMemory.online(r)?.let { return Song("stream:" + it.vid, it.title, it.artist, "") }
        }
        if (a.song.isBlank()) return app.player.current.value
        return VoiceAssistant.owned(app, "${a.artist} ${a.song}".trim()) ?: Song("ask-" + DupMatch.normalize("${a.artist} ${a.song}").hashCode(), a.song, a.artist.ifBlank { "Unknown Artist" }, "")
    }

    fun Catalog.Track.asResult() = SearchResult(vid = "", title = title, artist = artist, thumbnail = cover, durationSec = durationSec, source = "catalog")

    fun top(singer: String, limit: Int): List<Catalog.Track> =
        Catalog.findArtist(singer)?.let { Catalog.topTracks(it, limit) }.orEmpty().ifEmpty { Catalog.searchTracks(singer, limit).filter { Catalog.sameName(it.artist, singer) } }

    /** The name in the artist field, or in the title: many files have the channel as their singer. */
    fun bySinger(songs: List<Song>, singer: String): List<Song> {
        val who = NameGuess.person(singer)
        val names = (ArabArtists.find(singer)?.names.orEmpty() + singer).filter { it.length >= 4 }
        return songs.filter { s ->
            NameGuess.person(s.artist) == who || Catalog.sameName(s.artist, singer) || names.any { n -> ListPick.names(s.title, n) || ListPick.names(s.artist, n) }
        }
    }

    /** Songs on the phone by these singers that suit [mood], taking turns between the singers. */
    fun pick(app: AsMusicApp, singers: List<String>, mood: String, want: Int): List<Song> {
        val plays = app.library.playCounts.value
        val each = singers.map { bySinger(app.library.songs.value, it).sortedByDescending { s -> plays[s.id] ?: 0 }.distinctBy { s -> Dedupe.key(s) } }
        val pool = each.flatten().distinctBy { it.id }
        if (mood.isBlank() || pool.size <= want / 2 || !app.ai.isConfigured()) return ListPick.turns(each, want) { it.id }
        val shown = ListPick.turns(each, 100) { it.id }
        val reply = app.ai.chat(
            system = "Choose the songs that fit the description from a numbered list, using what you know about each song. Leave out the ones that don't fit; " +
                "spread the choice over the singers. Reply with ONLY the numbers, best order for listening, comma separated, at most $want.",
            user = "Description: $mood\n" + shown.mapIndexed { i, s -> "$i. ${s.artist} - ${s.title.take(60)}" }.joinToString("\n"),
            temperature = 0.3, maxTokens = 250
        )
        val chosen = Regex("\\d+").findAll(reply.orEmpty()).mapNotNull { shown.getOrNull(it.value.toIntOrNull() ?: -1) }.distinctBy { it.id }.take(want).toList()
        return chosen.ifEmpty { ListPick.turns(each, want) { it.id } }
    }
}
