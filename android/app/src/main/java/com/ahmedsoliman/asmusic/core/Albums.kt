package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.media.MediaMetadataRetriever
import org.json.JSONObject
import java.io.File

/**
 * Album names read from each file's own tags (ID3 / MP4 atoms), for the Library's
 * Albums view. Reading a tag opens the file, so results are cached in
 * `files/albums.json` keyed by song id + file size; only new files are read.
 */
object Albums {

    private lateinit var cacheFile: File

    /** Album fixed by the tag fixer wins over the file's own tag. */
    var override: (String) -> String? = { null }
    private val cache = HashMap<String, Pair<Long, String>>()

    fun init(ctx: Context) {
        cacheFile = File(ctx.filesDir, "albums.json")
    }

    // read on first use (Albums screen), not on the main thread at every start
    private val loaded: Boolean by lazy { load(); true }

    private fun load() {
        runCatching {
            if (!cacheFile.exists()) return@runCatching
            val o = JSONObject(cacheFile.readText())
            o.keys().forEach { k ->
                val v = o.optJSONObject(k) ?: return@forEach
                cache[k] = v.optLong("size") to v.optString("album")
            }
        }
    }

    /** Blocking: call on a background thread. Songs without an album tag land in "Singles". */
    @Synchronized
    fun groups(songs: List<Song>): List<Pair<String, List<Song>>> {
        loaded
        var changed = false
        val byAlbum = LinkedHashMap<String, MutableList<Song>>()
        songs.forEach { s ->
            val f = File(s.path)
            val size = f.length()
            val known = cache[s.id]
            val tagged = runCatching { override(s.id) }.getOrNull()
            val album = if (!tagged.isNullOrBlank()) tagged else if (known != null && known.first == size) known.second else {
                changed = true
                read(f).also { cache[s.id] = size to it }
            }
            byAlbum.getOrPut(album.ifBlank { SINGLES }) { mutableListOf() }.add(s)
        }
        if (changed) persist()
        return byAlbum.entries
            .map { it.key to it.value.toList() }
            .sortedWith(compareBy<Pair<String, List<Song>>> { it.first == SINGLES }.thenByDescending { it.second.size })
    }

    private fun read(f: File): String {
        if (!f.exists()) return ""
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.absolutePath)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        } finally {
            runCatching { r.release() }
        }
    }

    private fun persist() = runCatching {
        if (!::cacheFile.isInitialized) return@runCatching
        val o = JSONObject()
        cache.forEach { (k, v) -> o.put(k, JSONObject().put("size", v.first).put("album", v.second)) }
        cacheFile.writeText(o.toString())
    }

    const val SINGLES = "Singles (no album tag)"
}
