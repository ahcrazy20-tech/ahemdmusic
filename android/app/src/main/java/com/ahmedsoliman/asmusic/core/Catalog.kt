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
    fun findArtist(name: String): Artist? {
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

    // -------------------------------------------------------------- playable

    /**
     * Find a streamable copy of a catalogue track. The search result must still be the
     * same song (title words line up), and the catalogue cover replaces the thumbnail.
     */
    fun toPlayable(t: Track, budgetSec: Long = 8): SearchResult? {
        val hits = runCatching { SearchEngine.search("${t.artist} ${t.title}", budgetSec) }
            .getOrDefault(emptyList())
        val hit = hits.firstOrNull { r ->
            (r.vid.isNotBlank() || r.directUrl != null) &&
                overlap(t.title, r.title) >= 0.5 &&
                (r.durationSec == 0 || r.durationSec in 60..900)
        } ?: return null
        return hit.copy(title = t.title, artist = t.artist, thumbnail = t.cover ?: hit.thumbnail)
    }
}
