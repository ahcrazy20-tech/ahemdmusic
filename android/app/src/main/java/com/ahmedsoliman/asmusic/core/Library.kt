package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Port of the library half of MusicManager.swift: the on-disk song folder,
 * the sidecar metadata, playlists, favourites, play counts and the
 * "Recently Deleted" trash — all persisted as JSON next to the app data.
 */
class Library(private val ctx: Context) {

    val musicDir: File =
        (ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: File(ctx.filesDir, "Music"))
            .also { it.mkdirs() }

    val trashDir: File = File(ctx.filesDir, "Trash").also { it.mkdirs() }

    private val metaFile = File(ctx.filesDir, "library.json")
    private val playlistFile = File(ctx.filesDir, "playlists.json")

    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists

    private val _favorites = MutableStateFlow<Set<String>>(emptySet())
    val favorites: StateFlow<Set<String>> = _favorites

    private val _playCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val playCounts: StateFlow<Map<String, Int>> = _playCounts

    private val meta = HashMap<String, JSONObject>()   // songId -> {title, artist, vid, art, genre}

    companion object {
        private val AUDIO = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "webm", "mp4", "mpga")

        /** Port of `MusicManager.stableID(for:)`. */
        fun isAudio(fileName: String): Boolean =
            fileName.substringAfterLast('.', "").lowercase() in AUDIO

        fun stableId(fileName: String): String =
            UUID.nameUUIDFromBytes(fileName.toByteArray()).toString()
    }

    init {
        loadMeta()
        loadPlaylists()
        rescan()
    }

    // ------------------------------------------------------------- scanning

    @Volatile private var lastScanAt = 0L

    /** Skips the scan when one just ran (the app start used to scan the folder twice). */
    fun rescanIfStale(maxAgeMs: Long = 10_000) {
        if (android.os.SystemClock.elapsedRealtime() - lastScanAt > maxAgeMs) rescan()
    }

    @Synchronized
    fun rescan() {
        val files = musicDir.listFiles()?.filter {
            it.isFile && it.extension.lowercase() in AUDIO && !it.name.endsWith(".part")
        } ?: emptyList()

        val list = files.map { f ->
            val id = stableId(f.name)
            val m = meta[id]
            val title = m?.optString("title")?.ifBlank { null }
            val artist = m?.optString("artist")?.ifBlank { null }
            // the regex-heavy cleaner only for files the app knows nothing about
            val fallback = if (title == null || artist == null) TitleCleaner.clean(f.nameWithoutExtension) else null
            Song(
                id = id,
                title = title ?: fallback!!.first,
                artist = artist ?: fallback!!.second,
                path = f.absolutePath,
                artworkUrl = m?.optString("art")?.ifBlank { null },
                sourceVid = m?.optString("vid")?.ifBlank { null },
                genre = m?.optString("genre")?.ifBlank { null },
                addedAt = f.lastModified(),
                sizeBytes = f.length()
            )
        }
        // lowercase once per song, not twice per comparison
        _songs.value = list.map { it to it.title.lowercase() }.sortedBy { it.second }.map { it.first }
        lastScanAt = android.os.SystemClock.elapsedRealtime()
    }

    // Search text and id lookup, rebuilt only when the song list changes.
    @Volatile private var searchIndex: Pair<List<Song>, Array<String>>? = null
    @Volatile private var idIndex: Pair<List<Song>, Map<String, Song>>? = null

    private fun searchTexts(list: List<Song>): Array<String> {
        searchIndex?.let { (l, t) -> if (l === list) return t }
        val t = Array(list.size) { DupMatch.normalize(list[it].title + " " + list[it].artist) }
        searchIndex = list to t
        return t
    }

    /**
     * Library search: every word typed must appear in the title or artist, in any
     * order, ignoring case, diacritics and Arabic letter forms (امال finds آمال).
     */
    fun sorted(mode: SortMode, query: String = ""): List<Song> {
        val all = songs.value
        val words = DupMatch.normalize(query).split(' ').filter { it.isNotBlank() }
        val base = if (words.isEmpty()) all else {
            val texts = searchTexts(all)
            all.filterIndexed { i, _ -> val t = texts[i]; words.all { t.contains(it) } }
        }
        return when (mode) {
            SortMode.TITLE -> base                      // the list is kept in title order
            SortMode.ARTIST -> base.map { it to it.artist.lowercase() }.sortedBy { it.second }.map { it.first }
            SortMode.RECENT -> base.sortedByDescending { it.addedAt }
            SortMode.MOST_PLAYED -> { val c = _playCounts.value; base.sortedByDescending { c[it.id] ?: 0 } }
        }
    }

    fun song(id: String): Song? {
        val list = songs.value
        idIndex?.let { (l, m) -> if (l === list) return m[id] }
        val m = list.associateBy { it.id }
        idIndex = list to m
        return m[id]
    }

    fun artists(): List<Pair<String, Int>> =
        songs.value.groupBy { it.artist }.map { it.key to it.value.size }.sortedByDescending { it.second }

    // ------------------------------------------------------------- metadata

    @Synchronized
    fun registerDownloaded(file: File, title: String, artist: String, vid: String?, art: String?) {
        val id = stableId(file.name)
        val o = JSONObject()
        o.put("title", title)
        o.put("artist", artist)
        if (vid != null) o.put("vid", vid)
        if (art != null) o.put("art", art)
        meta[id] = o
        saveMeta()
        rescan()
    }

    @Synchronized
    fun setSongInfo(song: Song, title: String, artist: String, genre: String? = null) {
        val o = meta[song.id] ?: JSONObject()
        o.put("title", title.trim().ifBlank { song.title })
        o.put("artist", artist.trim().ifBlank { song.artist })
        meta[song.id] = o
        if (!genre.isNullOrBlank()) o.put("genre", genre.trim())
        saveMeta()
        rescan()
    }

    /** Extra tags written by the auto-tagger and the manual editor. */
    @Synchronized
    fun setSongExtra(
        song: Song,
        album: String? = null,
        year: String? = null,
        genre: String? = null,
        artist: String? = null,
        title: String? = null
    ) {
        val o = meta[song.id] ?: JSONObject()
        album?.let { o.put("album", it) }
        year?.let { o.put("year", it) }
        genre?.let { o.put("genre", it) }
        artist?.let { o.put("artist", it) }
        title?.let { o.put("title", it) }
        meta[song.id] = o
        saveMeta()
        rescan()
    }

    /** One stored tag field, or null when the song has none (album, year…). */
    @Synchronized
    fun tag(songId: String, field: String): String? =
        meta[songId]?.optString(field, "")?.ifBlank { null }

    /**
     * Write many tag changes with a single save and a single rescan. Each map holds
     * field -> value; a null value removes the field (used by undo).
     */
    @Synchronized
    fun applyTags(changes: Map<String, Map<String, String?>>) {
        if (changes.isEmpty()) return
        changes.forEach { (id, fields) ->
            val o = meta[id] ?: JSONObject()
            fields.forEach { (k, v) -> if (v == null) o.remove(k) else o.put(k, v) }
            meta[id] = o
        }
        saveMeta()
        rescan()
    }

    @Synchronized
    fun toggleFavorite(song: Song) {
        val s = _favorites.value.toMutableSet()
        if (!s.add(song.id)) s.remove(song.id)
        _favorites.value = s
        TasteStore.invalidate()
        saveMeta()
    }

    fun isFavorite(song: Song) = _favorites.value.contains(song.id)

    /** Tarab Sync: adds favourites found on another device. */
    @Synchronized
    fun addFavorites(ids: Collection<String>) {
        val s = _favorites.value.toMutableSet()
        if (!s.addAll(ids)) return
        _favorites.value = s
        saveMeta()
    }

    /** Tarab Sync: keeps the higher play count of the two devices. */
    @Synchronized
    fun mergePlayCounts(counts: Map<String, Int>) {
        val m = _playCounts.value.toMutableMap()
        var changed = false
        counts.forEach { (id, c) -> if (c > (m[id] ?: 0)) { m[id] = c; changed = true } }
        if (!changed) return
        _playCounts.value = m
        saveMeta()
    }

    @Synchronized
    fun notePlayed(song: Song, heardMs: Long = 0L) {
        PlayHistory.note(song, heardMs)
        val m = _playCounts.value.toMutableMap()
        m[song.id] = (m[song.id] ?: 0) + 1
        _playCounts.value = m
        saveMeta()
    }

    // ---------------------------------------------------------------- trash

    @Synchronized
    fun deleteSong(song: Song, permanently: Boolean = false, dismiss: Boolean = true) {
        if (dismiss) Dismissed.add(song.title, song.artist, song.sourceVid)
        val f = File(song.path)
        if (permanently) {
            f.delete()
        } else {
            val dest = File(trashDir, f.name)
            if (dest.exists()) dest.delete()
            // The music folder is on external storage and Trash is internal, so a
            // rename usually fails across the two; copy first so "Recently deleted"
            // really can restore it instead of the file being lost.
            if (!f.renameTo(dest)) {
                runCatching { f.copyTo(dest, overwrite = true) }
                f.delete()
            }
        }
        _playlists.value = _playlists.value.map { p -> p.copy(songIds = p.songIds - song.id) }
        savePlaylists()
        rescan()
    }

    /**
     * Copies every audio file under a folder the user picked (system folder picker, so
     * no storage permission is needed) into the library. Files already present by name
     * are skipped. Blocking: call on a background thread. Returns (imported, skipped).
     */
    fun importFolder(ctx: android.content.Context, tree: android.net.Uri, onProgress: (Int) -> Unit = {}): Pair<Int, Int> {
        val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, tree) ?: return 0 to 0
        var imported = 0
        var skipped = 0
        fun walk(dir: androidx.documentfile.provider.DocumentFile, depth: Int) {
            if (depth > 6) return
            dir.listFiles().forEach { f ->
                if (f.isDirectory) { walk(f, depth + 1); return@forEach }
                val name = f.name ?: return@forEach
                if (name.substringAfterLast('.', "").lowercase() !in AUDIO) return@forEach
                val dest = File(musicDir, name)
                if (dest.exists()) { skipped++; return@forEach }
                val ok = runCatching {
                    ctx.contentResolver.openInputStream(f.uri)?.use { input ->
                        dest.outputStream().use { input.copyTo(it) }
                    } != null
                }.getOrDefault(false)
                if (ok) { imported++; onProgress(imported) } else dest.delete()
            }
        }
        walk(root, 0)
        rescan()
        return imported to skipped
    }

    fun trashed(): List<File> =
        trashDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()

    @Synchronized
    fun restoreTrashed(file: File) {
        val dest = File(musicDir, file.name)
        if (!file.renameTo(dest)) file.copyTo(dest, overwrite = true).also { file.delete() }
        rescan()
    }

    /**
     * Puts [fresh] in the place of a song's file; the old file goes to the trash. Another
     * extension means another id, so everything kept by id moves along. null = left as it was.
     */
    @Synchronized
    fun replaceFile(song: Song, fresh: File, ext: String): Song? {
        val was = File(song.path)
        val dest = File(musicDir, was.nameWithoutExtension + "." + ext.lowercase())
        if (!was.exists() || dest != was && dest.exists()) return null
        val bin = File(trashDir, was.name)
        val time = was.lastModified()
        val safe = runCatching { was.copyTo(bin, overwrite = true).length() == was.length() }.getOrDefault(false)
        if (!safe) { bin.delete(); return null }
        if (!fresh.renameTo(dest)) return null
        if (dest != was) was.delete()
        dest.setLastModified(time)                  // it is not a new song
        val id = stableId(dest.name)
        if (id != song.id) {
            // the old tags stay too: the old file may come back from the trash
            meta[id] = JSONObject((meta[song.id] ?: JSONObject()).toString())
                .put("title", song.title).put("artist", song.artist)
            if (song.id in _favorites.value) _favorites.value = _favorites.value - song.id + id
            _playCounts.value[song.id]?.let { n -> _playCounts.value = _playCounts.value - song.id + (id to n) }
            _playlists.value = _playlists.value.map { p -> p.copy(songIds = p.songIds.map { if (it == song.id) id else it }) }
            saveMeta()
            savePlaylists()
        }
        rescan()
        return song(id)
    }

    fun emptyTrash() {
        trashed().forEach { it.delete() }
    }

    /** Port of the duplicate finder in LibraryDoctor.swift (size + title match). */
    fun duplicates(): List<List<Song>> =
        songs.value.groupBy { "${it.title.lowercase().trim()}|${it.sizeBytes / 1024}" }
            .values.filter { it.size > 1 }.toList()

    // ------------------------------------------------------------ playlists

    @Synchronized
    fun createPlaylist(name: String): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim().ifBlank { "New Playlist" })
        _playlists.value = _playlists.value + p
        savePlaylists()
        return p
    }

    @Synchronized
    fun deletePlaylist(p: Playlist) {
        _playlists.value = _playlists.value.filterNot { it.id == p.id }
        savePlaylists()
    }

    @Synchronized
    fun renamePlaylist(p: Playlist, name: String) {
        _playlists.value = _playlists.value.map { if (it.id == p.id) it.copy(name = name.trim()) else it }
        savePlaylists()
    }

    @Synchronized
    fun addToPlaylist(song: Song, p: Playlist) {
        _playlists.value = _playlists.value.map {
            if (it.id == p.id && !it.songIds.contains(song.id)) it.copy(songIds = it.songIds + song.id) else it
        }
        savePlaylists()
    }

    @Synchronized
    fun removeFromPlaylist(songId: String, p: Playlist) {
        _playlists.value = _playlists.value.map {
            if (it.id == p.id) it.copy(songIds = it.songIds - songId) else it
        }
        savePlaylists()
    }

    /** Replace a playlist's songs in one go (artist playlists are re-synced this way). */
    @Synchronized
    fun setPlaylistSongs(p: Playlist, ids: List<String>) {
        _playlists.value = _playlists.value.map { if (it.id == p.id) it.copy(songIds = ids.distinct()) else it }
        savePlaylists()
    }

    fun playlist(id: String): Playlist? = _playlists.value.firstOrNull { it.id == id }

    fun songsOf(p: Playlist): List<Song> = p.songIds.mapNotNull { id -> song(id) }

    // ----------------------------------------------------------- persistence

    @Synchronized
    private fun loadMeta() {
        meta.clear()
        val txt = runCatching { metaFile.takeIf { it.exists() }?.readText() }.getOrNull() ?: return
        val root = runCatching { JSONObject(txt) }.getOrNull() ?: return
        val songsObj = root.optJSONObject("songs") ?: JSONObject()
        songsObj.keys().forEach { k -> songsObj.optJSONObject(k)?.let { meta[k] = it } }
        _favorites.value = root.optJSONArray("favorites")?.let { a ->
            (0 until a.length()).mapNotNull { a.optString(it, null) }.toSet()
        } ?: emptySet()
        val counts = root.optJSONObject("plays") ?: JSONObject()
        _playCounts.value = counts.keys().asSequence().associateWith { counts.optInt(it, 0) }
    }

    private val metaIo = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "library-io").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /** Serialises on the caller's thread is fine; the disk write is not. */
    @Synchronized
    private fun saveMeta() {
        val text = metaText()
        metaIo.execute { runCatching { AtomicFile.write(metaFile, text) } }
    }

    /** The whole library.json as it is in memory right now (backups read this). */
    @Synchronized
    fun metaSnapshot(): JSONObject = JSONObject(metaText())

    /**
     * Restores the tags, favourites and play counts of a backup into memory *and* disk.
     * The old restore only overwrote library.json, which the next favourite or play
     * then overwrote again with the in-memory copy, so restored tags never stuck.
     * Returns how many songs got their tags back.
     */
    @Synchronized
    fun restoreMeta(root: JSONObject): Int {
        var n = 0
        root.optJSONObject("songs")?.let { songsObj ->
            songsObj.keys().forEach { k -> songsObj.optJSONObject(k)?.let { meta[k] = it; n++ } }
        }
        root.optJSONArray("favorites")?.let { a ->
            _favorites.value = _favorites.value + (0 until a.length()).mapNotNull { a.optString(it, null) }
        }
        root.optJSONObject("plays")?.let { c ->
            val m = _playCounts.value.toMutableMap()
            c.keys().forEach { k -> val v = c.optInt(k, 0); if (v > (m[k] ?: 0)) m[k] = v }
            _playCounts.value = m
        }
        saveMeta()
        rescan()
        return n
    }

    private fun metaText(): String {
        val root = JSONObject()
        val songsObj = JSONObject()
        meta.forEach { (k, v) -> songsObj.put(k, v) }
        root.put("songs", songsObj)
        root.put("favorites", JSONArray(_favorites.value.toList()))
        val counts = JSONObject()
        _playCounts.value.forEach { (k, v) -> counts.put(k, v) }
        root.put("plays", counts)
        return root.toString()
    }

    @Synchronized
    private fun loadPlaylists() {
        val txt = runCatching { playlistFile.takeIf { it.exists() }?.readText() }.getOrNull() ?: return
        val arr = runCatching { JSONArray(txt) }.getOrNull() ?: return
        _playlists.value = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val ids = o.optJSONArray("songIds")
            Playlist(
                id = o.optString("id", UUID.randomUUID().toString()),
                name = o.optString("name", "Playlist"),
                songIds = if (ids == null) emptyList()
                else (0 until ids.length()).mapNotNull { ids.optString(it, null) }
            )
        }
    }

    @Synchronized
    private fun savePlaylists() {
        val arr = JSONArray()
        _playlists.value.forEach { p ->
            val o = JSONObject()
            o.put("id", p.id)
            o.put("name", p.name)
            o.put("songIds", JSONArray(p.songIds))
            arr.put(o)
        }
        val text = arr.toString()
        metaIo.execute { runCatching { AtomicFile.write(playlistFile, text) } }
    }
}
