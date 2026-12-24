package com.ahmedsoliman.asmusic.core

import org.json.JSONObject

/**
 * Keyless music catalogues used for tagging, suggestions and new-release checks.
 *
 * Deezer's public API is the main source (fast, generous rate limit, real release
 * dates, "related artists"); iTunes Search is the fallback for tracks. Nothing here
 * plays audio: a catalogue hit is turned into a playable result by searching for it
 * with [SearchEngine] ([toPlayable]).
 */
object Catalog {

    data class Track(
        val title: String,
        val artist: String,
        val album: String? = null,
        val cover: String? = null,
        val durationSec: Int = 0,
        val year: String? = null,
        val genre: String? = null
    )

    data class Artist(val id: Long, val name: String, val picture: String?, val fans: Int)

    data class Release(
        val id: Long,
        val title: String,
        val type: String,          // single / album / ep
        val date: String,          // yyyy-MM-dd
        val cover: String?
    )

    /** A release together with who sings it. */
    data class Album(val release: Release, val artist: String)

    private const val DZ = "https://api.deezer.com"

    // ------------------------------------------------------------- matching

    fun words(s: String): Set<String> =
        Dedupe.normalize(s).split(' ').filter { it.length > 1 }.toSet()

    /** Share of the shorter title's words found in the other. */
    fun overlap(a: String, b: String): Double {
        val x = words(a)
        val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return x.intersect(y).size.toDouble() / minOf(x.size, y.size)
    }

    fun sameName(a: String, b: String): Boolean {
        val x = Dedupe.normalize(a).replace(" ", "")
        val y = Dedupe.normalize(b).replace(" ", "")
        if (x.isEmpty() || y.isEmpty()) return false
        return x == y || (minOf(x.length, y.length) >= 4 && (x.contains(y) || y.contains(x)))
    }

    // ---------------------------------------------------------------- tracks

    fun searchTracks(query: String, limit: Int = 5): List<Track> {
        val dz = searchDeezer(query, limit)
        if (dz.isNotEmpty()) return dz
        return searchItunes(query, limit)
    }

    fun searchDeezer(query: String, limit: Int = 5): List<Track> =
        runCatching {
            val o = Net.getJson("$DZ/search?q=${Net.enc(query.take(100))}&limit=$limit", 10000)
            val arr = o?.optJSONArray("data") ?: return@runCatching emptyList()
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { dzTrack(it) } }
        }.getOrDefault(emptyList())

    fun searchItunes(query: String, limit: Int = 5): List<Track> =
        runCatching {
            val o = Net.getJson(
                "https://itunes.apple.com/search?term=${Net.enc(query.take(90))}&entity=song&limit=$limit", 10000
            )
            val arr = o?.optJSONArray("results") ?: return@runCatching emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val t = arr.optJSONObject(i) ?: return@mapNotNull null
                val title = t.optString("trackName").ifBlank { return@mapNotNull null }
                Track(
                    title = title,
                    artist = t.optString("artistName"),
                    album = t.optString("collectionName").ifBlank { null },
                    cover = t.optString("artworkUrl100").ifBlank { null }?.replace("100x100", "400x400"),
                    durationSec = (t.optLong("trackTimeMillis") / 1000).toInt(),
                    year = t.optString("releaseDate").take(4).ifBlank { null },
                    genre = t.optString("primaryGenreName").ifBlank { null }
                )
            }
        }.getOrDefault(emptyList())

    private fun dzTrack(t: JSONObject): Track? {
        val title = t.optString("title").ifBlank { return null }
        val album = t.optJSONObject("album")
        return Track(
            title = t.optString("title_short").ifBlank { title },
            artist = t.optJSONObject("artist")?.optString("name").orEmpty(),
            album = album?.optString("title")?.ifBlank { null },
            cover = album?.optString("cover_medium")?.ifBlank { null },
            durationSec = t.optInt("duration")
        )
    }

    // --------------------------------------------------------------- artists

    private val artistCache = HashMap<String, Artist?>()

    /** The catalogue's artist for a name, only when the names really match. */
    fun findArtist(asked: String): Artist? {
        // Deezer files Arab singers under their Latin name; the Arabic one finds a near-empty
        // double or somebody else ("محمد حماقي" gives Tamer Hosny)
        val name = ArabArtists.find(asked)?.en ?: asked
        val key = Dedupe.normalize(name)
        if (key.isBlank()) return null
        synchronized(artistCache) { if (artistCache.containsKey(key)) return artistCache[key] }
        val found = runCatching {
            val arr = Net.getJson("$DZ/search/artist?q=${Net.enc(name.take(80))}&limit=5", 10000)
                ?.optJSONArray("data") ?: return@runCatching null
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .map { dzArtist(it) }
                .firstOrNull { sameName(it.name, name) }
        }.getOrNull()
        synchronized(artistCache) { artistCache[key] = found }
        return found
    }

    /** Singers for a search box, best match first. */
    fun searchArtists(query: String, limit: Int = 8): List<Artist> = runCatching {
        val arr = Net.getJson("$DZ/search/artist?q=${Net.enc(query.take(80))}&limit=$limit", 10000)?.optJSONArray("data")
            ?: return@runCatching emptyList()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> dzArtist(o) } }
            .filter { it.id > 0 && it.name.isNotBlank() }
            // the catalogue holds many empty name-alikes; real singers have listeners
            .filterIndexed { i, a -> i == 0 || a.fans >= 50 }
            .distinctBy { Dedupe.normalize(it.name) }
    }.getOrDefault(emptyList())

    fun searchAlbums(query: String, limit: Int = 12): List<Album> = runCatching {
        val arr = Net.getJson("$DZ/search/album?q=${Net.enc(query.take(80))}&limit=$limit", 10000)?.optJSONArray("data")
            ?: return@runCatching emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.optInt("nb_tracks", 2) < 2) return@mapNotNull null            // singles are already among the songs
            val title = o.optString("title").ifBlank { return@mapNotNull null }
            Album(
                Release(o.optLong("id"), title, o.optString("record_type", "album"), "", o.optString("cover_medium").ifBlank { null }),
                o.optJSONObject("artist")?.optString("name").orEmpty()
            )
        }.distinctBy { it.release.id }
    }.getOrDefault(emptyList())

    private fun dzArtist(o: JSONObject) = Artist(
        id = o.optLong("id"),
        name = o.optString("name"),
        picture = o.optString("picture_xl").ifBlank { null } ?: o.optString("picture_big").ifBlank { null } ?: o.optString("picture_medium").ifBlank { null },
        fans = o.optInt("nb_fan")
    )

    /** Most popular first; [index] pages deeper ("the next 50"). */
    fun topTracks(artist: Artist, limit: Int = 8, index: Int = 0): List<Track> = runCatching {
        val arr = Net.getJson("$DZ/artist/${artist.id}/top?limit=$limit&index=$index", 10000)?.optJSONArray("data")
            ?: return@runCatching emptyList()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> dzTrack(o) } }
    }.getOrDefault(emptyList())

    fun related(artist: Artist, limit: Int = 8): List<Artist> = runCatching {
        val arr = Net.getJson("$DZ/artist/${artist.id}/related?limit=$limit", 10000)?.optJSONArray("data")
            ?: return@runCatching emptyList()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> dzArtist(o) } }
    }.getOrDefault(emptyList())

    /** Newest releases first. */
    fun releases(artist: Artist, limit: Int = 12): List<Release> = runCatching {
        val arr = Net.getJson("$DZ/artist/${artist.id}/albums?limit=$limit", 10000)?.optJSONArray("data")
            ?: return@runCatching emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Release(
                id = o.optLong("id"),
                title = o.optString("title"),
                type = o.optString("record_type", "album"),
                date = o.optString("release_date"),
                cover = o.optString("cover_medium").ifBlank { null }
            )
        }.sortedByDescending { it.date }
    }.getOrDefault(emptyList())

    fun albumTracks(release: Release, limit: Int = 4): List<Track> = runCatching {
        val arr = Net.getJson("$DZ/album/${release.id}/tracks?limit=$limit", 10000)?.optJSONArray("data")
            ?: return@runCatching emptyList()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> dzTrack(o) } }
            .map { it.copy(album = release.title, cover = it.cover ?: release.cover, year = release.date.take(4)) }
    }.getOrDefault(emptyList())

    // ---------------------------------------------------------------- newest

    private val newestCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Newest.Drop>>>()

    /**
     * A singer's newest songs, newest first. iTunes first: of the free catalogues it knows Arab
     * singers best (finds them by their Arabic name, dates every song). Deezer when it is silent.
     */
    fun newest(singer: String): List<Newest.Drop> {
        val known = ArabArtists.find(singer)
        val key = known?.id ?: Dedupe.normalize(singer)
        newestCache[key]?.let { (at, list) -> if (System.currentTimeMillis() - at < 60 * 60_000L) return list }
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val list = Newest.pick(itunesSongs(known?.en ?: singer), today, known != null)
            .ifEmpty { Newest.pick(deezerNewest(singer), today, known != null) }
        if (list.isNotEmpty()) newestCache[key] = System.currentTimeMillis() to list
        CrashLog.note("newest: ${list.size} songs, top ${list.firstOrNull()?.date}")
        return list
    }

    private fun itunesSongs(name: String): List<Newest.Drop> = runCatching {
        val found = Net.getJson("https://itunes.apple.com/search?term=${Net.enc(name.take(80))}&entity=musicArtist&limit=1&country=eg", 10000)
        val id = found?.optJSONArray("results")?.optJSONObject(0)?.optLong("artistId") ?: return@runCatching emptyList()
        // 200, because one concert album alone can fill a shorter list
        val arr = Net.getJson("https://itunes.apple.com/lookup?id=$id&entity=song&sort=recent&limit=200&country=eg", 12000)
            ?.optJSONArray("results") ?: return@runCatching emptyList()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { it.optString("wrapperType") == "track" }.map { o ->
            Newest.Drop(
                title = o.optString("trackName"), artist = o.optString("artistName"), album = o.optString("collectionName"),
                date = o.optString("releaseDate").take(10), trackNo = o.optInt("trackNumber", 1), trackCount = o.optInt("trackCount", 1),
                lead = o.optLong("artistId") == id, durationSec = (o.optLong("trackTimeMillis") / 1000).toInt(),
                cover = o.optString("artworkUrl100").ifBlank { null }?.replace("100x100", "400x400")
            )
        }
    }.getOrDefault(emptyList())

    private fun deezerNewest(singer: String): List<Newest.Drop> {
        val a = findArtist(singer) ?: return emptyList()
        return releases(a, 100).take(8).flatMap { r ->
            val tracks = albumTracks(r, 30)
            tracks.mapIndexed { i, t ->
                Newest.Drop(t.title, t.artist, r.title, r.date, i + 1, tracks.size, sameName(t.artist, a.name), t.durationSec, t.cover)
            }
        }
    }

    // -------------------------------------------------------------- playable

    /**
     * Find a streamable copy of a catalogue track. The search result must still be the
     * same song (title words line up), and the catalogue cover replaces the thumbnail.
     */
    fun toPlayable(t: Track, budgetSec: Long = 8): SearchResult? {
        val hits = runCatching { SearchEngine.search("${t.artist} ${t.title}", budgetSec) }
            .getOrDefault(emptyList())
            .filter { r -> (r.vid.isNotBlank() || r.directUrl != null) && (r.durationSec == 0 || r.durationSec in 60..900) }
        // the studio recording when there is one, not a concert or a remix of it
        val hit = TrackMatch.best(t.title, t.artist, t.durationSec, hits).result
            ?: hits.firstOrNull { r -> overlap(t.title, r.title) >= 0.5 }
            ?: return null
        return hit.copy(title = t.title, artist = t.artist, thumbnail = t.cover ?: hit.thumbnail)
    }
}
