package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Tarab Sync: keeps playlists, favourites and play counts the same on several
 * phones without a Tarab server. Both phones point at ONE file the user keeps in
 * Google Drive (or any cloud folder that shows up in Android's file picker).
 * Each sync reads that file, merges it with this phone and writes it back.
 *
 * Songs are matched by title + artist (or their YouTube id), because the two
 * phones can have the same song under different file names. Songs that are on the
 * other phone but not here can be downloaded in one tap.
 */
object Sync {

    data class Missing(val title: String, val artist: String, val vid: String)
    data class Result(
        val ok: Boolean,
        val message: String,
        val playlistsAdded: Int = 0,
        val favsAdded: Int = 0,
        val missing: List<Missing> = emptyList()
    )

    val last = MutableStateFlow<Result?>(null)
    val busy = MutableStateFlow(false)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("asmusic_sync", Context.MODE_PRIVATE)

    fun uri(ctx: Context): Uri? = sp(ctx).getString("uri", null)?.let { Uri.parse(it) }
    fun lastSync(ctx: Context): Long = sp(ctx).getLong("last", 0L)
    fun deviceName(): String = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()

    /** Remembers the file the user picked and keeps permission to it across restarts. */
    fun link(ctx: Context, uri: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        sp(ctx).edit().putString("uri", uri.toString()).apply()
    }

    fun unlink(ctx: Context) {
        uri(ctx)?.let { u ->
            runCatching {
                ctx.contentResolver.releasePersistableUriPermission(
                    u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
        sp(ctx).edit().remove("uri").remove("last").apply()
        last.value = null
    }

    fun key(title: String, artist: String): String =
        (title.lowercase().filter { it.isLetterOrDigit() } + "|" + artist.lowercase().filter { it.isLetterOrDigit() })

    private fun key(s: Song) = key(s.title, s.artist)

    /** Runs a sync if one is linked and the last one is over an hour old (app open). */
    fun syncIfDue(ctx: Context, library: Library) {
        if (uri(ctx) == null) return
        if (System.currentTimeMillis() - lastSync(ctx) < 3600_000L) return
        runCatching { sync(ctx, library) }
    }

    /** Blocking: read, merge, write. */
    @Synchronized
    fun sync(ctx: Context, library: Library): Result {
        val u = uri(ctx) ?: return Result(false, "Pick a sync file first").also { last.value = it }
        busy.value = true
        try {
            val text = runCatching {
                ctx.contentResolver.openInputStream(u)?.use { it.bufferedReader().readText() }
            }.getOrElse {
                return Result(false, "Can't open the sync file. Pick it again.").also { last.value = it }
            } ?: ""
            val remote = runCatching { if (text.isBlank()) JSONObject() else JSONObject(text) }.getOrNull()
                ?: return Result(false, "That file isn't a Tarab sync file").also { last.value = it }
            if (remote.has("app") && remote.optString("kind") != "sync") {
                return Result(false, "That file isn't a Tarab sync file").also { last.value = it }
            }

            val songs = library.songs.value
            val byKey = HashMap<String, Song>()
            val byVid = HashMap<String, Song>()
            songs.forEach { s -> byKey.putIfAbsent(key(s), s); s.sourceVid?.takeIf { it.isNotBlank() }?.let { byVid.putIfAbsent(it, s) } }

            // ---- catalogue: every song either phone has
            data class Entry(val t: String, val a: String, val v: String)
            val catalogue = LinkedHashMap<String, Entry>()
            remote.optJSONArray("songs")?.let { a ->
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val k = o.optString("k").ifBlank { key(o.optString("t"), o.optString("a")) }
                    catalogue[k] = Entry(o.optString("t"), o.optString("a"), o.optString("v"))
                }
            }
            songs.forEach { s ->
                val k = key(s)
                val old = catalogue[k]
                catalogue[k] = Entry(s.title, s.artist, s.sourceVid?.takeIf { it.isNotBlank() } ?: old?.v ?: "")
            }
            fun local(k: String): Song? = byKey[k] ?: catalogue[k]?.v?.takeIf { it.isNotBlank() }?.let { byVid[it] }

            // ---- favourites (union)
            val favKeys = LinkedHashSet<String>()
            remote.optJSONArray("favorites")?.let { a -> for (i in 0 until a.length()) favKeys += a.optString(i) }
            val favsBefore = library.favorites.value
            val localFavs = favsBefore.mapNotNull { id -> library.song(id) }.map { key(it) }
            favKeys += localFavs
            val newFavIds = favKeys.mapNotNull { local(it)?.id }.filter { it !in favsBefore }
            library.addFavorites(newFavIds)

            // ---- play counts (max)
            val plays = HashMap<String, Int>()
            remote.optJSONObject("plays")?.let { o -> o.keys().forEach { k -> plays[k] = o.optInt(k, 0) } }
            library.playCounts.value.forEach { (id, c) ->
                library.song(id)?.let { s -> val k = key(s); if (c > (plays[k] ?: 0)) plays[k] = c }
            }
            library.mergePlayCounts(plays.mapNotNull { (k, c) -> local(k)?.let { it.id to c } }.toMap())

            // ---- playlists (matched by name, songs unioned in order)
            val merged = LinkedHashMap<String, Pair<String, MutableList<String>>>()
            remote.optJSONArray("playlists")?.let { a ->
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    if (name.isBlank()) continue
                    val ks = o.optJSONArray("keys")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList()
                    merged[name.lowercase()] = name to ks.toMutableList()
                }
            }
            var added = 0
            library.playlists.value.forEach { p ->
                val ks = library.songsOf(p).map { key(it) }
                val slot = merged.getOrPut(p.name.trim().lowercase()) { p.name.trim() to mutableListOf() }
                ks.forEach { if (it !in slot.second) slot.second += it }
            }
            merged.values.forEach { (name, ks) ->
                val ids = ks.mapNotNull { local(it)?.id }.distinct()
                val existing = library.playlists.value.firstOrNull { it.name.trim().equals(name, true) }
                if (existing == null) {
                    if (ids.isEmpty() && ks.isEmpty()) return@forEach
                    val p = library.createPlaylist(name)
                    library.setPlaylistSongs(p, ids)
                    added++
                } else {
                    val union = (existing.songIds + ids).distinct()
                    if (union != existing.songIds) library.setPlaylistSongs(existing, union)
                }
            }

            // ---- write back
            val now = System.currentTimeMillis()
            val devices = remote.optJSONObject("devices") ?: JSONObject()
            devices.put(deviceName(), now)
            val out = JSONObject()
                .put("app", "Tarab").put("kind", "sync").put("version", 1).put("updated", now)
                .put("devices", devices)
                .put("songs", JSONArray(catalogue.map { (k, e) -> JSONObject().put("k", k).put("t", e.t).put("a", e.a).put("v", e.v) }))
                .put("favorites", JSONArray(favKeys.toList()))
                .put("plays", JSONObject(plays as Map<*, *>))
                .put("playlists", JSONArray(merged.values.map { (n, ks) -> JSONObject().put("name", n).put("keys", JSONArray(ks)) }))
            val wrote = runCatching {
                val os = runCatching { ctx.contentResolver.openOutputStream(u, "wt") }.getOrNull()
                    ?: ctx.contentResolver.openOutputStream(u, "w")
                os?.use { it.write(out.toString().toByteArray()) } != null
            }.getOrDefault(false)
            if (!wrote) return Result(false, "Couldn't write the sync file").also { last.value = it }

            val missing = catalogue.filter { (k, _) -> local(k) == null }
                .map { (_, e) -> Missing(e.t, e.a, e.v) }
                .filter { it.title.isNotBlank() }
            sp(ctx).edit().putLong("last", now).apply()
            val others = devices.keys().asSequence().filter { it != deviceName() }.count()
            val msg = buildString {
                append("Synced")
                if (others > 0) append(" with $others other device" + if (others > 1) "s" else "")
                if (added > 0) append(" · $added new playlists")
                if (newFavIds.isNotEmpty()) append(" · ${newFavIds.size} favourites")
            }
            return Result(true, msg, added, newFavIds.size, missing).also { last.value = it }
        } finally {
            busy.value = false
        }
    }

    /** Blocking: turns songs missing on this phone into downloads. */
    fun toDownloads(missing: List<Missing>): List<SearchResult> = missing.mapNotNull { m ->
        if (m.vid.isNotBlank() && !m.vid.contains("/")) SearchResult(m.vid, m.title, m.artist)
        else runCatching { Catalog.toPlayable(Catalog.Track(m.title, m.artist)) }.getOrNull()
    }
}
