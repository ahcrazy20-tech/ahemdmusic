package com.ahmedsoliman.asmusic.core

import android.content.Context

/**
 * One playlist per singer, kept in sync: running it again adds new songs to the
 * playlist it made last time instead of creating a duplicate (the artist -> playlist
 * id link is remembered). Playlists the user renamed keep their new name.
 */
object ArtistPlaylists {

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("asmusic_artist_pl", Context.MODE_PRIVATE)

    private fun key(artist: String) = Dedupe.normalize(artist).replace(" ", "")

    fun groups(library: Library): Map<String, List<Song>> =
        library.songs.value
            .filter { !TagFixer.suspicious(it.artist) }
            .groupBy { it.artist.trim() }

    /** Create or refresh the playlist for one artist; returns it. */
    fun sync(ctx: Context, library: Library, artist: String): Playlist? {
        val songs = library.songs.value.filter { key(it.artist) == key(artist) }
        if (songs.isEmpty()) return null
        val p = prefs(ctx)
        val k = key(artist)
        val existing = p.getString(k, null)?.let { library.playlist(it) }
        val pl = existing ?: library.createPlaylist(artist.trim()).also { p.edit().putString(k, it.id).apply() }
        val ids = (pl.songIds.filter { id -> library.song(id) != null } + songs.sortedBy { it.title.lowercase() }.map { it.id })
        library.setPlaylistSongs(pl, ids)
        return library.playlist(pl.id)
    }

    /** Every artist with at least [minSongs] songs. Returns (created, updated). */
    fun syncAll(ctx: Context, library: Library, minSongs: Int = 2): Pair<Int, Int> {
        var created = 0
        var updated = 0
        val p = prefs(ctx)
        groups(library).filter { it.value.size >= minSongs }.keys.forEach { artist ->
            val had = p.getString(key(artist), null)?.let { library.playlist(it) } != null
            if (sync(ctx, library, artist) != null) { if (had) updated++ else created++ }
        }
        return created to updated
    }
}
