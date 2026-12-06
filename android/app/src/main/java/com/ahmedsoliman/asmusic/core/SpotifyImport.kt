package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Spotify (and any song list) → Tarab: reads the list ([SpotifyParse]), finds each
 * song (library first, then search, scored by [TrackMatch]) and saves it as a Tarab
 * playlist. Importing the same Spotify list again fills the same playlist, so it
 * works as a "sync" too.
 */
object SpotifyImport {

    /** Text shared to Tarab from another app (Spotify's Share → Tarab); the importer opens with it. */
    val pendingText = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    data class Match(
        val track: SpotifyParse.Track,
        /** Already in the library: added to the playlist, nothing to download. */
        val songId: String? = null,
        val result: SearchResult? = null,
        val confidence: TrackMatch.Confidence = TrackMatch.Confidence.NONE,
        val include: Boolean = confidence != TrackMatch.Confidence.NONE
    ) {
        val found: Boolean get() = songId != null || result != null
    }

    // ------------------------------------------------------------------ reading

    /** A link or pasted text. Throws with a message the user can read. */
    fun readText(text: String): List<SpotifyParse.SpList> {
        val t = text.trim()
        if (SpotifyParse.looksLikeSpotify(t)) return listOf(readLink(t))
        val lines = Content.linesFrom(t)
        if (lines.isEmpty()) throw IllegalArgumentException("No songs found in that text.")
        return listOf(SpotifyParse.SpList("text:" + lines.joinToString("|").hashCode(), "Imported playlist", SpotifyParse.linesToTracks(lines)))
    }

    private fun readLink(text: String): SpotifyParse.SpList {
        val link = SpotifyParse.parseLink(text)
            ?: SpotifyParse.shortLink(text)?.let { runCatching { followShortLink(it) }.getOrNull() }
            ?: throw IllegalArgumentException("Couldn't open that Spotify link. Copy it again with Share → Copy link.")
        val html = Net.getString("https://open.spotify.com/embed/${link.kind}/${link.id}", 15000)
            ?: throw IllegalStateException("Spotify didn't answer. Check the connection and try again.")
        val embed = SpotifyParse.parseEmbed(html, link)
            ?: throw IllegalStateException("Couldn't read that ${link.kind}. It must be public; for private playlists use the Spotify data file.")
        var list = embed.list
        if (list.partial && link.kind == "playlist" && embed.token != null) {
            // past the first 100: page with the anonymous token the embed page carries
            val more = runCatching { pageRest(link.id, embed.token, list.tracks.size) }.getOrDefault(emptyList())
            if (more.isNotEmpty()) list = list.copy(tracks = (list.tracks + more).distinctBy { it.uri.ifBlank { it.query } }, partial = false)
        }
        CrashLog.note("spotify import: ${link.kind} ${list.tracks.size} tracks${if (list.partial) " (partial)" else ""}")
        return list
    }

    private fun pageRest(id: String, token: String, start: Int): List<SpotifyParse.Track> {
        val out = ArrayList<SpotifyParse.Track>()
        var offset = start
        while (offset < 5000) {
            val body = get(
                "https://api.spotify.com/v1/playlists/$id/tracks?offset=$offset&limit=100" +
                    "&fields=items(track(type,name,uri,duration_ms,artists(name),album(name))),next",
                mapOf("Authorization" to "Bearer $token")
            ) ?: break
            val (tracks, more) = SpotifyParse.parseApiPage(Net.parseObj(body) ?: break)
            out += tracks
            if (!more || tracks.isEmpty()) break
            offset += 100
        }
        return out
    }

    /** spotify.link / spoti.fi → the open.spotify.com link it stands for. */
    private fun followShortLink(url: String): SpotifyParse.Link? {
        var current = url
        repeat(6) {
            val c = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10000; readTimeout = 10000
                setRequestProperty("User-Agent", Net.MOBILE_UA)
            }
            try {
                val loc = c.getHeaderField("Location")
                if (c.responseCode in 300..399 && loc != null) {
                    SpotifyParse.parseLink(loc)?.let { return it }
                    current = URL(URL(current), loc).toString()
                } else {
                    // Branch.io pages put the target in the markup
                    val body = runCatching { c.inputStream.bufferedReader().use { it.readText() } }.getOrNull() ?: return null
                    return SpotifyParse.parseLink(body)
                }
            } finally { runCatching { c.disconnect() } }
        }
        return null
    }

    private fun get(url: String, headers: Map<String, String>): String? {
        var c: HttpURLConnection? = null
        return try {
            c = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000; readTimeout = 12000
                setRequestProperty("User-Agent", Net.MOBILE_UA)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
        } catch (_: Throwable) { null } finally { runCatching { c?.disconnect() } }
    }

    /** The Spotify data file: the .zip from the e-mail, or one .json out of it. */
    fun readExport(ctx: Context, uri: Uri): List<SpotifyParse.SpList> {
        val reader = SpotifyParse.ExportReader()
        val name = runCatching {
            ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull().orEmpty()
        val head = ctx.contentResolver.openInputStream(uri)?.use { s -> ByteArray(2).also { s.read(it) } }
            ?: throw IllegalStateException("Couldn't open that file.")
        if (head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
            ctx.contentResolver.openInputStream(uri)?.use { SpotifyParse.readZip(it, reader) }
        } else {
            val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            reader.add(name.ifBlank { "Playlist1.json" }.let { if (it.lowercase().endsWith(".json")) it else "$it.json" }, text)
        }
        val lists = reader.result()
        if (lists.isEmpty()) throw IllegalArgumentException(
            "No playlists in that file. Pick the .zip Spotify e-mailed you (my_spotify_data.zip) or Playlist1.json from inside it."
        )
        return lists
    }

    // ----------------------------------------------------------------- matching

    /**
     * Finds every track. Library songs are used as they are; the rest are searched
     * ("Artist - Title", then "Title Artist" when the first try is unsure). Runs on the
     * caller's thread with a small pool; [cancel] stops it early.
     */
    fun match(
        library: Library,
        tracks: List<SpotifyParse.Track>,
        cancel: AtomicBoolean,
        onProgress: (done: Int, total: Int) -> Unit
    ): List<Match> {
        val index = DupMatch.Index(library.songs.value.map {
            DupMatch.Item(it.id, it.title, it.artist, it.sourceVid, (TripMix.durationMs(it) / 1000).toInt())
        })
        val done = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = tracks.map { t ->
                Callable {
                    val m = if (cancel.get()) Match(t) else runCatching { matchOne(index, t) }.getOrElse { Match(t) }
                    onProgress(done.incrementAndGet(), tracks.size)
                    m
                }
            }
            return pool.invokeAll(jobs).mapIndexed { i, f -> runCatching { f.get() }.getOrElse { Match(tracks[i]) } }
        } finally { pool.shutdownNow() }
    }

    private fun matchOne(index: DupMatch.Index, t: SpotifyParse.Track): Match {
        index.find(DupMatch.Item("", t.title, t.artist, null, t.durationSec))?.let {
            return Match(t, songId = it.item.id, confidence = TrackMatch.Confidence.SURE)
        }
        val first = SearchEngine.search(t.query, budgetSec = 8)
        var pick = TrackMatch.best(t.title, t.artist, t.durationSec, first.take(10))
        if (pick.confidence != TrackMatch.Confidence.SURE && t.artist.isNotBlank()) {
            val again = SearchEngine.search("${t.title} ${t.artist.substringBefore(',')}", budgetSec = 8)
            val p2 = TrackMatch.best(t.title, t.artist, t.durationSec, again.take(10))
            if (p2.score > pick.score) pick = p2
        }
        return Match(t, result = pick.result, confidence = pick.confidence)
    }

    // ------------------------------------------------------------------ saving

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("asmusic_spotify_import", Context.MODE_PRIVATE)

    /** The Tarab playlist made from this Spotify list last time, if it still exists. */
    fun existingPlaylist(ctx: Context, library: Library, list: SpotifyParse.SpList): Playlist? =
        prefs(ctx).getString(list.key, null)?.let { library.playlist(it) }

    /**
     * Library songs go into the playlist now; the rest are downloaded into it.
     * Returns (playlist, added now, queued).
     */
    fun save(ctx: Context, library: Library, downloads: DownloadCenter, list: SpotifyParse.SpList, matches: List<Match>): Triple<Playlist, Int, Int> {
        val pl = existingPlaylist(ctx, library, list)
            ?: library.createPlaylist(list.name).also { prefs(ctx).edit().putString(list.key, it.id).apply() }
        val chosen = matches.filter { it.include && it.found }
        val owned = chosen.mapNotNull { it.songId }
        val current = library.playlist(pl.id) ?: pl
        val ids = (current.songIds + owned).distinct()
        if (ids.size != current.songIds.size) library.setPlaylistSongs(current, ids)
        val toFetch = chosen.mapNotNull { it.result }
        val (queued, _) = if (toFetch.isEmpty()) 0 to 0 else downloads.enqueueAll(toFetch, pl.id)
        return Triple(library.playlist(pl.id) ?: pl, ids.size - current.songIds.size, queued)
    }

    /** What to stream right now: library songs can't be mixed in, so only search results. */
    fun streamable(matches: List<Match>): List<SearchResult> = matches.filter { it.include }.mapNotNull { it.result }
}
