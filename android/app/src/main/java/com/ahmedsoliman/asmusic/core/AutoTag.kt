package com.ahmedsoliman.asmusic.core

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Auto-tagging: after a download lands, ask the keyless iTunes Search API for the
 * real album, year and genre, and clean up the artist/title when the filename was
 * a mess ("Official Video 4K HD"). Artwork is handled separately by [Artwork].
 *
 * Anything uncertain is left alone — a wrong tag is worse than a missing one, so a
 * match only counts when the title's first words actually line up.
 */
object AutoTag {

    fun enrich(library: Library, song: Song): Boolean {
        val term = URLEncoder.encode("${song.artist} ${song.title}".take(90), "UTF-8")
        val body = Net.getString(
            "https://itunes.apple.com/search?term=$term&entity=song&limit=1", 12000
        ) ?: return false
        val hit = runCatching {
            JSONObject(body).optJSONArray("results")?.optJSONObject(0)
        }.getOrNull() ?: return false

        val theirTitle = hit.optString("trackName", "")
        val theirArtist = hit.optString("artistName", "")
        if (theirTitle.isBlank() || theirArtist.isBlank()) return false
        if (!plausible(song.title, theirTitle)) return false

        library.setSongExtra(
            song,
            album = hit.optString("collectionName", "").ifBlank { null },
            year = hit.optString("releaseDate", "").take(4).ifBlank { null },
            genre = hit.optString("primaryGenreName", "").ifBlank { null },
            artist = theirArtist.ifBlank { null },
            title = theirTitle.ifBlank { null }
        )
        return true
    }

    /** Guard against confident nonsense: require real word overlap. */
    private fun plausible(mine: String, theirs: String): Boolean {
        fun words(s: String) = s.lowercase()
            .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .split(' ').filter { it.length > 2 }.toSet()
        val a = words(mine)
        val b = words(theirs)
        if (a.isEmpty() || b.isEmpty()) return false
        val overlap = a.intersect(b).size.toDouble() / minOf(a.size, b.size)
        return overlap >= 0.5
    }
}
