package com.ahmedsoliman.asmusic.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Reads Spotify playlists without a Spotify account in the app. Pure Kotlin + org.json
 * (no Android types) so it is unit-tested in CI. Network calls live in [SpotifyImport].
 *
 * Three sources:
 *  - a public link (playlist, album, single track, artist top songs) read from the
 *    embed page Spotify serves to every website ([parseEmbed]); playlists over 100
 *    songs are paged with the token that page carries ([parseApiPage]).
 *  - the "Download your data" file from Spotify's privacy page (a .zip, or one of the
 *    .json files inside it): every playlist incl. private ones, Liked Songs, and the
 *    songs played most ([ExportReader]).
 *  - plain text, one "Artist - Title" per line ([linesToTracks]).
 */
object SpotifyParse {

    data class Track(
        val title: String,
        val artist: String,
        val album: String = "",
        val durationSec: Int = 0,
        val uri: String = ""
    ) {
        val query: String get() = if (artist.isBlank()) title else "$artist - $title"
    }

    data class SpList(
        /** Stable key, so importing the same list again updates the same Tarab playlist. */
        val key: String,
        val name: String,
        val tracks: List<Track>,
        /** True when Spotify only showed part of the list (first 100 of a long playlist). */
        val partial: Boolean = false,
        val total: Int = tracks.size
    )

    // ------------------------------------------------------------------ links

    data class Link(val kind: String, val id: String)

    private val LINK = Regex("(?:open|play)\\.spotify\\.com/(?:intl-[a-z]{2}(?:-[A-Za-z]{2})?/)?(?:embed/)?(playlist|album|track|artist)/([A-Za-z0-9]{10,40})")
    private val URI = Regex("spotify:(playlist|album|track|artist):([A-Za-z0-9]{10,40})")
    private val SHORT = Regex("https?://(?:spotify\\.link|spoti\\.fi|spotify\\.app\\.link)/[A-Za-z0-9_\\-]+")

    /** open.spotify.com/…/playlist/ID?si=… or spotify:playlist:ID. Null for anything else. */
    fun parseLink(text: String): Link? {
        LINK.find(text)?.let { return Link(it.groupValues[1], it.groupValues[2]) }
        URI.find(text)?.let { return Link(it.groupValues[1], it.groupValues[2]) }
        return null
    }

    /** spotify.link/… or spoti.fi/… share links, which must be followed first. */
    fun shortLink(text: String): String? = SHORT.find(text)?.value

    fun looksLikeSpotify(text: String): Boolean =
        parseLink(text) != null || shortLink(text) != null

    // ------------------------------------------------------------- embed page

    data class Embed(val list: SpList, val token: String?)

    private val NEXT_DATA = Regex("<script[^>]*id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL)

    /** The embed page of a playlist / album / track / artist. Null if nothing could be read. */
    fun parseEmbed(html: String, link: Link): Embed? {
        val json = NEXT_DATA.find(html)?.groupValues?.get(1)?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (json != null) {
            val token = findString(json, "accessToken", 0)
            val entity = json.optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("state")
                ?.optJSONObject("data")?.optJSONObject("entity") ?: findWith(json, "trackList", 0)
            if (entity != null) {
                val name = entity.optString("name").ifBlank { entity.optString("title") }.ifBlank { "Spotify ${link.kind}" }
                val list = entity.optJSONArray("trackList")
                val tracks = ArrayList<Track>()
                if (list != null) {
                    for (i in 0 until list.length()) {
                        val o = list.optJSONObject(i) ?: continue
                        if (o.optString("uri").startsWith("spotify:episode")) continue
                        val t = clean(o.optString("title"))
                        if (t.isBlank()) continue
                        tracks.add(Track(t, artistsOf(o).ifBlank { clean(o.optString("subtitle")) }, "", msToSec(o.optLong("duration")), o.optString("uri")))
                    }
                } else if (link.kind == "track") {
                    val t = clean(entity.optString("name").ifBlank { entity.optString("title") })
                    if (t.isNotBlank()) tracks.add(Track(t, artistsOf(entity).ifBlank { clean(entity.optString("subtitle")) }, "",
                        msToSec(entity.optLong("duration")), entity.optString("uri")))
                }
                if (tracks.isNotEmpty()) {
                    val partial = link.kind == "playlist" && tracks.size >= 100
                    return Embed(SpList("${link.kind}:${link.id}", clean(name), tracks.distinct(), partial), token)
                }
            }
        }
        // older page shape: "title":"…","subtitle":"…" pairs in the markup
        val pairs = Regex("\"title\":\"([^\"]{1,160})\",\"subtitle\":\"([^\"]{0,160})\"").findAll(html)
            .map { Track(unescape(it.groupValues[1]), unescape(it.groupValues[2])) }
            .filter { it.title.isNotBlank() }.distinct().toList()
        if (pairs.isEmpty()) return null
        val name = Regex("<title>([^<]{1,160})</title>").find(html)?.groupValues?.get(1)
            ?.replace(Regex("\\s*[|-]\\s*Spotify.*$"), "")?.let { unescape(it) }?.ifBlank { null } ?: "Spotify ${link.kind}"
        return Embed(SpList("${link.kind}:${link.id}", name, pairs, link.kind == "playlist" && pairs.size >= 100), null)
    }

    /** One page of api.spotify.com/v1/playlists/{id}/tracks. Returns tracks and whether there is more. */
    fun parseApiPage(json: JSONObject): Pair<List<Track>, Boolean> {
        val items = json.optJSONArray("items") ?: return emptyList<Track>() to false
        val out = ArrayList<Track>()
        for (i in 0 until items.length()) {
            val t = items.optJSONObject(i)?.optJSONObject("track") ?: continue
            if (t.optString("type") == "episode") continue
            val name = clean(t.optString("name"))
            if (name.isBlank()) continue
            val artists = t.optJSONArray("artists")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.ifBlank { null } } }.orEmpty()
            out.add(Track(name, artists.joinToString(", "), t.optJSONObject("album")?.optString("name").orEmpty(), msToSec(t.optLong("duration_ms")), t.optString("uri")))
        }
        val more = !json.isNull("next") && json.optString("next").startsWith("http")
        return out to more
    }

    // ---------------------------------------------------------- data export

    /**
     * Feed it every .json file of a Spotify data export (or the .zip with [readZip]).
     * Playlist*.json → one list per playlist, YourLibrary.json → "Liked Songs",
     * StreamingHistory / Streaming_History_Audio → "Most played on Spotify".
     */
    class ExportReader {
        private val lists = LinkedHashMap<String, SpList>()
        private val plays = HashMap<String, Long>()          // "artist\u0000title" -> ms played
        private val playCount = HashMap<String, Int>()
        var filesRead = 0; private set

        fun add(fileName: String, text: String) {
            val base = fileName.substringAfterLast('/').lowercase()
            if (!base.endsWith(".json")) return
            val trimmed = text.trimStart('﻿', ' ', '\n', '\r', '\t')
            runCatching {
                if (trimmed.startsWith("[")) history(JSONArray(trimmed))
                else {
                    val o = JSONObject(trimmed)
                    when {
                        o.has("playlists") -> playlists(o.getJSONArray("playlists"))
                        o.has("tracks") && base.contains("library") -> liked(o.getJSONArray("tracks"))
                        else -> return
                    }
                }
                filesRead++
            }
        }

        private fun playlists(arr: JSONArray) {
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val name = p.optString("name").ifBlank { "Spotify playlist ${i + 1}" }
                val items = p.optJSONArray("items") ?: JSONArray()
                val tracks = ArrayList<Track>()
                for (j in 0 until items.length()) {
                    val it = items.optJSONObject(j) ?: continue
                    val t = it.optJSONObject("track")
                    if (t != null) {
                        val title = clean(t.optString("trackName"))
                        if (title.isNotBlank()) tracks.add(Track(title, clean(t.optString("artistName")), t.optString("albumName"), 0, t.optString("trackUri")))
                        continue
                    }
                    // files the user added from their phone: only a file name is known
                    it.optJSONObject("localTrack")?.optString("uri")?.let { uri ->
                        val raw = java.net.URLDecoder.decode(uri.removePrefix("spotify:local:").replace("+", " "), "UTF-8")
                        val parts = raw.split(':')
                        val artist = parts.getOrNull(0).orEmpty(); val title = parts.getOrNull(2).orEmpty().ifBlank { parts.getOrNull(1).orEmpty() }
                        if (title.isNotBlank()) tracks.add(Track(clean(title), clean(artist)))
                    }
                }
                if (tracks.isEmpty()) continue
                var key = "export:" + name.lowercase().trim()
                var n = 2
                while (lists.containsKey(key)) key = "export:" + name.lowercase().trim() + "#" + n++
                lists[key] = SpList(key, name, tracks.distinctBy { it.uri.ifBlank { it.query.lowercase() } })
            }
        }

        private fun liked(arr: JSONArray) {
            val tracks = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val title = clean(o.optString("track"))
                if (title.isBlank()) null else Track(title, clean(o.optString("artist")), o.optString("album"), 0, o.optString("uri"))
            }
            if (tracks.isNotEmpty()) lists["export:liked"] = SpList("export:liked", "Liked Songs (Spotify)", tracks)
        }

        private fun history(arr: JSONArray) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("master_metadata_track_name").ifBlank { o.optString("trackName") }
                val artist = o.optString("master_metadata_album_artist_name").ifBlank { o.optString("artistName") }
                val ms = if (o.has("ms_played")) o.optLong("ms_played") else o.optLong("msPlayed")
                if (title.isBlank() || title == "null" || ms < 30_000) continue      // skips and podcasts
                val k = clean(artist) + "\u0000" + clean(title)
                plays[k] = (plays[k] ?: 0L) + ms
                playCount[k] = (playCount[k] ?: 0) + 1
            }
        }

        /** Every list found, playlists first, then Liked Songs, then most played (top 100). */
        fun result(): List<SpList> {
            val out = ArrayList<SpList>()
            out += lists.values.filter { it.key != "export:liked" }
            lists["export:liked"]?.let { out += it }
            if (plays.isNotEmpty()) {
                val top = plays.entries.filter { (playCount[it.key] ?: 0) >= 2 }
                    .sortedByDescending { it.value }.take(100)
                    .map { e -> val (a, t) = e.key.split('\u0000'); Track(t, a) }
                if (top.isNotEmpty()) out += SpList("export:most-played", "Most played on Spotify", top)
            }
            return out
        }
    }

    /** Reads every .json inside a Spotify export .zip (nested folders included). */
    fun readZip(input: InputStream, reader: ExportReader, maxEntryBytes: Long = 60L * 1024 * 1024) {
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val name = e.name
                if (!e.isDirectory && name.lowercase().endsWith(".json") && isUseful(name) && (e.size <= 0 || e.size <= maxEntryBytes)) {
                    val bytes = zip.readBytes()
                    if (bytes.size <= maxEntryBytes) reader.add(name, String(bytes, Charsets.UTF_8))
                }
                zip.closeEntry()
            }
        }
    }

    /** Only the files that hold songs: the rest of an export (ads, search queries…) is skipped. */
    fun isUseful(path: String): Boolean {
        val b = path.substringAfterLast('/').lowercase()
        return b.startsWith("playlist") || b.startsWith("yourlibrary") || b.startsWith("streaminghistory") ||
            b.startsWith("streaming_history_audio")
    }

    // ------------------------------------------------------------ plain text

    /** "Artist - Title" lines into tracks; a line without a dash is searched as it is. */
    fun linesToTracks(lines: List<String>): List<Track> = lines.map { line ->
        val m = Regex("^(.+?)\\s+[-–—]\\s+(.+)$").find(line)
        if (m != null) Track(m.groupValues[2].trim(), m.groupValues[1].trim()) else Track(line.trim(), "")
    }

    // ---------------------------------------------------------------- helpers

    private fun artistsOf(o: JSONObject): String {
        val a = o.optJSONArray("artists") ?: return ""
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.ifBlank { null } }.joinToString(", ")
    }

    private fun clean(s: String): String =
        s.replace(' ', ' ').replace(Regex("\\s+"), " ").trim().let { if (it == "null") "" else it }

    private fun unescape(s: String): String = clean(
        s.replace("\\u0026", "&").replace("\\\"", "\"").replace("&amp;", "&").replace("&#x27;", "'").replace("&#39;", "'").replace("&quot;", "\"")
    )

    private fun msToSec(ms: Long): Int = if (ms <= 0) 0 else ((ms + 500) / 1000).toInt()

    private fun findString(o: Any?, key: String, depth: Int): String? {
        if (depth > 12) return null
        when (o) {
            is JSONObject -> {
                o.optString(key).takeIf { o.has(key) && it.length > 20 }?.let { return it }
                for (k in o.keys()) findString(o.opt(k), key, depth + 1)?.let { return it }
            }
            is JSONArray -> for (i in 0 until minOf(o.length(), 50)) findString(o.opt(i), key, depth + 1)?.let { return it }
        }
        return null
    }

    private fun findWith(o: Any?, key: String, depth: Int): JSONObject? {
        if (depth > 12) return null
        when (o) {
            is JSONObject -> {
                if (o.optJSONArray(key) != null) return o
                for (k in o.keys()) findWith(o.opt(k), key, depth + 1)?.let { return it }
            }
            is JSONArray -> for (i in 0 until minOf(o.length(), 50)) findWith(o.opt(i), key, depth + 1)?.let { return it }
        }
        return null
    }
}
