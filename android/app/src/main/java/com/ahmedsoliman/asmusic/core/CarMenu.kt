package com.ahmedsoliman.asmusic.core

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.R
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * What the car shows and what a tap there plays. Four tabs (the car hides a fifth behind
 * "More"): Home, Playlists, Singers, Library. A driver has a second to look, so stations,
 * trips and "shuffle" start with one tap, and every list opens with its own shuffle row.
 *
 * Everything here blocks (files, sometimes the web): never call it on the main thread.
 */
class CarMenu(private val app: AsMusicApp) {

    /** What a tap means. Carried out on the main thread by [run]. */
    sealed interface Plan {
        class Songs(val songs: List<Song>, val at: Int, val fromMs: Long = 0L) : Plan
        class Online(val results: List<SearchResult>, val at: Int, val radio: Boolean) : Plan
        data object Resume : Plan
    }

    private val lib get() = app.library

    /** The lists as the car was shown them: a shuffled station must play the way it was listed. */
    private val servedSongs = lru<List<Song>>()
    private val servedOnline = lru<List<SearchResult>>()

    private fun <T> lru(): MutableMap<String, T> = Collections.synchronizedMap(object : LinkedHashMap<String, T>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, T>?) = size > 60
    })

    // ---------------------------------------------------------------- the pages

    fun children(parent: String): List<MediaItem> = when {
        parent == ROOT -> listOf(
            tab(HOME, "Home", R.drawable.ic_car_home, GRID, GRID),
            tab(PLAYLISTS, "Playlists", R.drawable.ic_car_lists, GRID, GRID),
            tab(SINGERS, "Artists", R.drawable.ic_car_singers, GRID, LIST),
            tab(LIBRARY, "Library", R.drawable.ic_car_library, GRID, LIST)
        )
        parent == HOME -> home()
        parent == PLAYLISTS -> playlists()
        parent == SINGERS -> singers().map { singerRow(it) }
        parent == LIBRARY -> library()
        parent == ALBUMS -> Albums.groups(lib.songs.value).filter { it.second.size > 1 }.take(120).map { (name, songs) ->
            folder(ALBUM + name, tr(name), subtitle = CarText.singer(songs.first().artist), art = CarArt.list(app, songs, "album"))
        }
        parent == RADIO -> RADIOS.map { (id, name, sign) -> folder(RADIO_OF + id, tr(name), art = CarArt.sign(app, sign, 1)) }
        parent == RECITERS -> Content.reciters().sortedBy { CarIds.reciterRank(it.name) }.take(150).map {
            folder(RECITER + it.id, it.name, tr("${it.surahs.size} surahs"), CarArt.sign(app, "book", 3))
        }
        parent.startsWith(RADIO_OF) || parent.startsWith(RECITER) || parent == NEW || parent == MIX ->
            online(parent).also { servedOnline[parent] = it }.map { onlineRow(parent, it) }
        else -> songRows(parent)
    }

    private fun home(): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val songs = lib.songs.value
        val now = app.player.current.value
        val start = tr("Start here")
        val resumeTitle = now?.let { CarText.of(it.title, it.artist).title } ?: tr("Resume")
        out += action(
            CarIds.RESUME, resumeTitle, if (now != null) tr("Resume") else null,
            now?.takeIf { lib.song(it.id) != null }?.let { CarArt.song(app, it) } ?: CarArt.sign(app, "play", 0), start
        )
        if (songs.isNotEmpty()) {
            out += action(CarIds.mix(SONGS), tr("Shuffle all"), tr("${songs.size} songs"), CarArt.sign(app, "shuffle", 1), start)
            if (lib.favorites.value.isNotEmpty())
                out += action(CarIds.mix(FAVS), tr("Favourites"), tr("Shuffle"), CarArt.sign(app, "heart", 4), start)
            out += folder(RECENT, tr("Recently played"), art = CarArt.sign(app, "recent", 3), group = start)

            val stations = tr("Stations")
            for (s in STATIONS) if (s.id != "now" || TasteStore.count() >= 20)
                out += action(CarIds.play(STATION + s.id), tr(s.name), null, CarArt.sign(app, s.sign, s.seed), stations)
        }
        if (mix().isNotEmpty()) out += action(CarIds.play(MIX), tr("Your daily mix"), tr("Online"), CarArt.sign(app, "sparkles", 0), tr("New for you"))
        if (fresh().isNotEmpty()) out += action(CarIds.play(NEW), tr("New releases"), tr("From singers you follow"), CarArt.sign(app, "new", 2), tr("New for you"))
        if (songs.size >= 8) for (m in TRIPS)
            out += action(CarIds.play("${STATION}trip$m"), tr("$m-min trip"), null, CarArt.number(app, m, m / 20), tr("Music for the whole trip"))
        lib.playlists.value.filter { p -> p.songIds.any { lib.song(it) != null } }.takeLast(4).reversed()
            .forEach { out += playlistRow(it, tr("Your playlists")) }
        singers().take(8).forEach { out += singerRow(it, tr("Singers you play most")) }
        val live = tr("Radio and Quran")
        out += folder(RECITERS, tr("Quran recitations"), art = CarArt.sign(app, "book", 3), group = live, inside = LIST)
        out += folder("${RADIO_OF}quran", tr("Quran radio"), art = CarArt.sign(app, "radio", 6), group = live)
        out += folder("${RADIO_OF}egypt", tr("Egyptian radio"), art = CarArt.sign(app, "radio", 5), group = live)
        out += folder(RADIO, tr("More radio"), art = CarArt.sign(app, "globe", 1), group = live)
        return out
    }

    private fun playlists(): List<MediaItem> {
        val mine = lib.playlists.value.filter { p -> p.songIds.any { lib.song(it) != null } }
        val made = Smart.all(lib).filter { it.key != "long" && it.songs.isNotEmpty() }
        made.forEach { servedSongs[SMART + it.key] = it.songs }
        val group = tr("Made by Tarab")
        return mine.map { playlistRow(it, tr("Your playlists")) } + made.map { l ->
            val (sign, seed) = SMART_SIGN[l.key] ?: ("lists" to 0)
            folder(SMART + l.key, tr(l.name), tr("${l.songs.size} songs"), CarArt.sign(app, sign, seed), group)
        }
    }

    private fun library(): List<MediaItem> {
        val group = tr("Library")
        return listOf(
            folder(RECENT, tr("Recently played"), art = CarArt.sign(app, "recent", 3), group = group),
            folder(ADDED, tr("Just added"), art = CarArt.sign(app, "new", 2), group = group),
            folder(FAVS, tr("Favourites"), art = CarArt.sign(app, "heart", 4), group = group),
            folder(TOP, tr("On repeat"), art = CarArt.sign(app, "repeat", 0), group = group),
            folder(ALBUMS, tr("Albums"), art = CarArt.sign(app, "album", 5), group = group)
        ) + songRows(SONGS, tr("All songs"))
    }

    /** A list of songs, opened by a row that shuffles it. */
    private fun songRows(parent: String, group: String? = null): List<MediaItem> {
        val songs = songs(parent)
        servedSongs[parent] = songs
        val out = ArrayList<MediaItem>()
        if (songs.size > 2) out += action(CarIds.mix(parent), tr("Shuffle"), tr("${songs.size} songs"), CarArt.sign(app, "shuffle", 1), group)
        songs.take(MAX_ROWS).mapTo(out) { songRow(parent, it, group) }
        if (parent.startsWith(SINGER)) {
            val name = parent.removePrefix(SINGER)
            out += action(CarIds.play(MORE + name), tr("More online"), CarText.singer(name), CarArt.sign(app, "globe", 1), group)
        }
        return out
    }

    // ------------------------------------------------------------- what is in a list

    private fun songs(parent: String): List<Song> {
        val all = lib.songs.value
        val counts = lib.playCounts.value
        return when {
            parent == SONGS -> lib.sorted(app.prefs.sort.value)
            parent == FAVS -> lib.favorites.value.let { f -> all.filter { it.id in f } }
            parent == TOP -> all.filter { (counts[it.id] ?: 0) > 0 }.sortedByDescending { counts[it.id] ?: 0 }.take(50)
            parent == ADDED -> all.sortedByDescending { it.addedAt }.take(50)
            parent == RECENT -> PlayHistory.all().asReversed().mapNotNull { lib.song(it.songId) }.distinctBy { it.id }.take(40)
            parent.startsWith(PLAYLIST) -> lib.playlist(parent.removePrefix(PLAYLIST))?.let { lib.songsOf(it) }.orEmpty()
            parent.startsWith(SMART) -> Smart.all(lib).firstOrNull { it.key == parent.removePrefix(SMART) }?.songs.orEmpty()
            parent.startsWith(ALBUM) -> Albums.groups(all).firstOrNull { it.first == parent.removePrefix(ALBUM) }?.second.orEmpty()
            parent.startsWith(STATION) -> station(parent.removePrefix(STATION))
            parent.startsWith(SINGER) -> {
                val who = NameGuess.person(parent.removePrefix(SINGER))
                // one spelling is looked up once, not once per song
                val same = HashMap<String, Boolean>()
                all.filter { s -> same.getOrPut(s.artist) { NameGuess.person(s.artist) == who } }.sortedByDescending { counts[it.id] ?: 0 }
            }
            else -> emptyList()
        }
    }

    private fun mix() = ForYou.feed.value?.sections?.firstOrNull { it.id == "mix" }?.items.orEmpty()
    private fun fresh() = app.follow.feed.value.map { it.result }

    private fun online(parent: String): List<SearchResult> = when {
        parent == MIX -> mix()
        parent == NEW -> fresh()
        parent.startsWith(MORE) -> parent.removePrefix(MORE).let { name ->
            val names = (ArabArtists.find(name)?.names.orEmpty() + name).distinct()
            val q = ArabArtists.find(name)?.ar ?: name
            fun theirs(l: List<SearchResult>) = l.filter { r -> names.any { LibraryFind.within(it, "${r.artist} ${r.title}") } }
            SearchEngine.searchFast(q, budgetSec = 8) { theirs(it).size >= 6 }.let { theirs(it) }
        }
        parent.startsWith(RADIO_OF) -> when (parent.removePrefix(RADIO_OF)) {
            "quran" -> Content.radio("", "quran")
            "egypt" -> Content.radio("", "", "EG")
            "saudi" -> Content.radio("", "", "SA")
            "news" -> Content.radio("", "news")
            else -> Content.radio("", "arabic")
        }
        parent.startsWith(RECITER) -> Content.reciters().firstOrNull { it.id.toString() == parent.removePrefix(RECITER) }
            ?.let { r -> r.surahs.map { Content.surahResult(r, it) } }.orEmpty()
        else -> emptyList()
    }

    /**
     * A station starts from what is on the phone, so it works without a signal. For a mood
     * the AI may choose the songs, but the driver waits four seconds for it at most.
     */
    private fun station(id: String): List<Song> {
        val all = lib.songs.value
        if (all.isEmpty()) return emptyList()
        id.removePrefix("trip").toIntOrNull()?.let { return TripMix.build(lib, it) }
        fun smart(vararg keys: String) = Smart.all(lib).let { l -> keys.firstNotNullOfOrNull { k -> l.firstOrNull { it.key == k }?.songs?.takeIf { it.size >= 5 } } }
        val own = when (id) {
            "now" -> ForYou.rightNow(lib, 40)
            "chill" -> smart("calm", "night", "morning")
            "hype" -> smart("lively", "gym", "run")
            "arabic" -> all.filter { s -> s.title.any { it in '\u0600'..'\u06FF' } || ArabArtists.find(s.artist) != null }.shuffled().take(40)
            "forgotten" -> ForYou.forgotten(lib, 40).takeIf { it.size >= 5 } ?: smart("redis", "never")
            else -> smart("drive", "most")
        }.orEmpty()
        val chosen = STATIONS.firstOrNull { it.id == id }?.mood?.takeIf { app.ai.isConfigured() && own.size < 5 }?.let { mood ->
            val job = ai.submit<List<Song>> { Smart.dj(mood, lib, app.ai) }
            runCatching { job.get(4, TimeUnit.SECONDS) }.getOrNull()
        }
        return chosen?.ifEmpty { null } ?: own.ifEmpty { all.shuffled().take(40) }
    }

    private class Singer(val name: String, val songs: List<Song>)

    /** Singers by how much they are played; both spellings of a name are one person. */
    private fun singers(): List<Singer> {
        val counts = lib.playCounts.value
        return lib.songs.value.groupBy { it.artist }.filterKeys { CarText.singer(it).isNotEmpty() && !TagFixer.suspicious(it) }
            .entries.groupBy { NameGuess.person(it.key) }.values
            .map { same -> Singer(same.maxBy { it.value.size }.key, same.flatMap { it.value }) }
            .sortedByDescending { s -> s.songs.sumOf { (counts[it.id] ?: 0) } * 2 + s.songs.size }
            .take(100)
    }

    fun topSingers(n: Int): List<String> = singers().take(n).map { it.name }

    // -------------------------------------------------------------------- search

    /** Songs on the phone first, then online ones. Remembered as one list, so a tap plays on. */
    fun search(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val parent = FOUND + q.take(60)
        val mine = owned(q)
        val singer = singers().firstOrNull { s -> LibraryFind.within(q, "${s.name} ${ArabArtists.find(s.name)?.names.orEmpty().joinToString(" ")}") }
        val lists = lib.playlists.value.filter { LibraryFind.within(q, it.name) && it.songIds.isNotEmpty() }
        val web = runCatching { SearchEngine.searchFast(q, budgetSec = 8) { it.size >= 8 } }.getOrDefault(emptyList()).take(15)
        servedSongs[parent] = mine
        servedOnline[parent] = web
        val here = tr("In your library")
        return listOfNotNull(singer?.let { singerRow(it, here) }) + lists.take(3).map { playlistRow(it, here) } +
            mine.map { songRow(parent, it, here) } + web.map { onlineRow(parent, it, tr("Online")) }
    }

    private fun owned(q: String): List<Song> {
        val all = lib.songs.value
        val named = LibraryFind.findAll(q, all, { it.title }, { it.artist })
        val typed = lib.sorted(SortMode.TITLE, q)
        val theirs = AgentTools.bySinger(all, q)
        return (named + typed + theirs).distinctBy { it.id }.take(30)
    }

    // ----------------------------------------------------------------------- taps

    /** What a tapped row plays; null when it isn't one of ours or nothing was found. */
    fun plan(mediaId: String): Plan? {
        if (mediaId == CarIds.RESUME) return Plan.Resume
        CarIds.whole(mediaId)?.let { (parent, shuffled) ->
            if (parent == MIX || parent == NEW || parent.startsWith(MORE))
                return online(parent).takeIf { it.isNotEmpty() }?.let { Plan.Online(it, 0, radio = true) }
            // a station is made anew at every tap; other lists play as they were shown
            val songs = (if (parent.startsWith(STATION)) null else servedSongs[parent]) ?: songs(parent)
            return songs.takeIf { it.isNotEmpty() }?.let { Plan.Songs(if (shuffled) it.shuffled() else it, 0) }
        }
        val (parent, id) = CarIds.split(mediaId) ?: return lib.song(mediaId)?.let { s -> Plan.Songs(listOf(s) + alike(s), 0) }
        val song = lib.song(id)
        if (song != null) {
            // the car may keep an old page on screen after the app was restarted: make the list again
            val list = (servedSongs[parent] ?: songs(parent)).filter { lib.song(it.id) != null }
            val at = list.indexOfFirst { it.id == id }
            return if (at >= 0 && list.size > 1) Plan.Songs(list, at) else Plan.Songs(listOf(song) + alike(song), 0)
        }
        val web = servedOnline[parent] ?: if (parent.startsWith(FOUND)) search(parent.removePrefix(FOUND)).let { servedOnline[parent].orEmpty() } else online(parent)
        val at = web.indexOfFirst { streamIdOf(it) == id }
        if (at < 0) return null
        // a surah must not run on into songs
        return Plan.Online(web, at, radio = !parent.startsWith(RECITER))
    }

    /** One song alone would end in silence: more of the same singer, then the rest. */
    private fun alike(s: Song): List<Song> {
        val (same, other) = lib.songs.value.filter { it.id != s.id }.partition { it.artist == s.artist }
        return same.shuffled() + other.shuffled().take(60)
    }

    /** "Play Amr Diab on Tarab", said to the car. */
    fun spoken(words: String): Plan? {
        val q = words.trim()
        // only "play music": what suits this hour
        if (q.isEmpty()) return (ForYou.rightNow(lib, 40).ifEmpty { lib.songs.value.shuffled() }).takeIf { it.isNotEmpty() }?.let { Plan.Songs(it, 0) } ?: Plan.Resume
        lib.playlists.value.firstOrNull { DupMatch.normalize(it.name) == DupMatch.normalize(q) }?.let { p ->
            lib.songsOf(p).takeIf { it.isNotEmpty() }?.let { return Plan.Songs(it, 0) }
        }
        VoiceAssistant.owned(app, q)?.let { return Plan.Songs(listOf(it) + alike(it), 0) }
        val said = runCatching { VoiceAssistant.parse(q, app.ai) }.getOrNull()
        if (said != null) {
            if (said.kind == CommandWords.Kind.FAVOURITES) songs(FAVS).takeIf { it.isNotEmpty() }?.let { return Plan.Songs(it.shuffled(), 0) }
            if (said.kind == CommandWords.Kind.SHUFFLE) lib.songs.value.takeIf { it.isNotEmpty() }?.let { return Plan.Songs(it.shuffled(), 0) }
            if (said.artist.isNotBlank()) AgentTools.bySinger(lib.songs.value, said.artist).takeIf { it.isNotEmpty() }?.let { return Plan.Songs(it.shuffled(), 0) }
            if (said.mood.isNotBlank() && said.artist.isBlank()) Smart.dj(said.mood, lib, app.ai).takeIf { it.isNotEmpty() }?.let { return Plan.Songs(it, 0) }
        }
        val find = said?.query?.ifBlank { null } ?: said?.artist?.ifBlank { null } ?: q
        VoiceAssistant.owned(app, find)?.let { return Plan.Songs(listOf(it) + alike(it), 0) }
        return SearchEngine.searchFast(find, budgetSec = 10) { it.size >= 4 }.takeIf { it.isNotEmpty() }?.let { Plan.Online(it, 0, radio = true) }
    }

    /** Main thread. Through the app's own player calls, so its queue, radio and repeat know about it. */
    fun run(p: Plan) {
        when (p) {
            is Plan.Songs -> {
                app.player.play(p.songs, p.at)
                if (p.fromMs > 0) app.player.seekTo(p.fromMs)
            }
            is Plan.Online -> { app.player.setRadioMode(p.radio); app.player.playOnline(p.results, p.at) }
            Plan.Resume -> app.player.resumeForCar()
        }
    }

    // ------------------------------------------------------------------------ rows

    private fun singerRow(s: Singer, group: String? = null) =
        folder(SINGER + s.name, CarText.singer(s.name), tr(if (s.songs.size == 1) "1 song" else "${s.songs.size} songs"), CarArt.singer(app, s.name), group)

    private fun playlistRow(p: Playlist, group: String): MediaItem {
        val songs = lib.songsOf(p)
        val minutes = (TripMix.totalMs(songs) / 60_000L).toInt()
        val length = if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
        // a list of one singer looks like that singer
        val one = songs.map { NameGuess.person(it.artist) }.distinct().size == 1 && CarText.singer(songs[0].artist).isNotEmpty()
        return folder(
            PLAYLIST + p.id, ArabArtists.shown(p.name), tr(if (songs.size == 1) "1 song" else "${songs.size} songs") + " · " + tr(length),
            if (one) CarArt.singer(app, songs[0].artist) else CarArt.list(app, songs, "lists"), group
        )
    }

    fun songRow(parent: String, s: Song, group: String? = null): MediaItem {
        val t = CarText.of(s.title, s.artist)
        return row(CarIds.item(parent, s.id), t.title, t.artist, CarArt.song(app, s), group)
    }

    private fun onlineRow(parent: String, r: SearchResult, group: String? = null): MediaItem {
        val sign = if (parent.startsWith(RECITER)) "book" else if (parent.startsWith(RADIO_OF)) "radio" else "globe"
        val music = sign == "globe"
        val t = if (music) CarText.of(r.title, r.artist) else CarText.Line(r.title, if (sign == "radio") "" else r.artist)     // a station's "singer" is a country code
        return row(CarIds.item(parent, streamIdOf(r)), t.title, t.artist, CarArt.online(app, r, sign), group)
    }

    /** A plain item for apps that add songs to the queue themselves. */
    fun playable(s: Song): MediaItem = songRow(SONGS, s).buildUpon().setMediaId(s.id).setUri(Uri.fromFile(File(s.path))).build()

    private fun row(id: String, title: String, artist: String, art: Uri, group: String?): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setArtist(artist.ifBlank { null }).setIsBrowsable(false).setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setArtworkUri(art).setExtras(hints(group)).build()
    ).build()

    private fun action(id: String, title: String, subtitle: String?, art: Uri, group: String? = null): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setDisplayTitle(title).setTitle(title).setSubtitle(subtitle).setIsBrowsable(false).setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST).setArtworkUri(art).setExtras(hints(group)).build()
    ).build()

    private fun folder(id: String, title: String, subtitle: String? = null, art: Uri, group: String? = null, inside: Int = GRID): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setDisplayTitle(title).setTitle(title).setSubtitle(subtitle).setIsBrowsable(true).setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).setArtworkUri(art)
            .setExtras(hints(group).apply { putInt(FOLDERS_AS, inside); putInt(SONGS_AS, LIST) }).build()
    ).build()

    /** Tabs take a white sign without a ground: the car paints it, and a filled picture becomes a white square. */
    private fun tab(id: String, name: String, icon: Int, folders: Int, songs: Int): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setDisplayTitle(tr(name)).setTitle(tr(name)).setIsBrowsable(true).setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            .setArtworkUri(Uri.parse("android.resource://${app.packageName}/drawable/${app.resources.getResourceEntryName(icon)}"))
            .setExtras(hints(null).apply { putInt(FOLDERS_AS, folders); putInt(SONGS_AS, songs) }).build()
    ).build()

    private fun hints(group: String?) = Bundle().apply { if (group != null) putString(GROUP, group) }

    private class Station(val id: String, val name: String, val sign: String, val seed: Int, val mood: String? = null)

    companion object {
        const val ROOT = "as_root"
        const val HOME = "as_home"
        const val PLAYLISTS = "as_playlists"
        const val SINGERS = "as_artists"
        const val LIBRARY = "as_library"
        const val SONGS = "as_songs"
        private const val FAVS = "as_favs"
        private const val TOP = "as_top"
        private const val ADDED = "as_added"
        private const val RECENT = "as_recent"
        private const val ALBUMS = "as_albums"
        private const val MIX = "as_mix"
        private const val NEW = "as_new"
        private const val RADIO = "as_radio"
        private const val RECITERS = "as_reciters"
        private const val PLAYLIST = "as_pl_"
        private const val SMART = "as_sm_"
        private const val ALBUM = "as_al_"
        private const val SINGER = "as_ar_"
        private const val STATION = "as_st_"
        private const val MORE = "as_mo_"
        private const val RADIO_OF = "as_rd_"
        private const val RECITER = "as_qr_"
        private const val FOUND = "as_find_"

        /** The car cuts a page at about 250 KB anyway; "shuffle" and "next" still use the whole list. */
        private const val MAX_ROWS = 300

        const val GRID = 2
        const val LIST = 1
        const val FOLDERS_AS = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        const val SONGS_AS = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val GROUP = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT"

        private val TRIPS = listOf(20, 45, 90)
        private val STATIONS = listOf(
            Station("drive", "Drive", "drive", 1),
            Station("now", "Right now", "sparkles", 0),
            Station("chill", "Chill", "moon", 4, "calm, relaxed, mellow"),
            Station("hype", "Hype", "bolt", 2, "high energy, upbeat, sing-along"),
            Station("arabic", "Arabic", "star", 5),
            Station("forgotten", "Forgotten favourites", "recent", 3)
        )
        private val SMART_SIGN = mapOf(
            "recent" to ("new" to 2), "most" to ("repeat" to 0), "loved" to ("heart" to 4), "never" to ("star" to 5),
            "redis" to ("recent" to 3), "calm" to ("moon" to 4), "night" to ("moon" to 0), "lively" to ("bolt" to 2),
            "gym" to ("bolt" to 5), "run" to ("bolt" to 6), "morning" to ("star" to 2), "drive" to ("drive" to 1)
        )
        private val RADIOS = listOf(
            Triple("egypt", "Egyptian radio", "radio"), Triple("arabic", "Arabic radio", "radio"), Triple("saudi", "Saudi radio", "radio"),
            Triple("quran", "Quran radio", "book"), Triple("news", "News", "globe")
        )
        private val ai = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r, "car-station").apply { isDaemon = true } }
    }
}
