package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Collections
import org.json.JSONObject

/**
 * Real cover art instead of gradient tiles.
 *
 * Three sources, cheapest first:
 *  1. artwork embedded in the file (ID3 APIC) — free and offline;
 *  2. the thumbnail captured when the song was downloaded;
 *  3. the iTunes Search API (keyless, no signup, https) matched on "artist title".
 *
 * Results are cached as JPEGs in `files/art/<songId>.jpg` and in a small in-memory
 * LRU, so scrolling the library never touches the disk twice.
 */
object Artwork {

    private lateinit var dir: File
    private val memory = LruCache<String, Bitmap>(12 * 1024 * 1024).let { _ ->
        object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        }
    }
    // a Discover screen asks for dozens of covers at once: three workers, not one thread each
    private val pool = java.util.concurrent.Executors.newFixedThreadPool(3) { r ->
        Thread(r, "artwork").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private val inFlight = Collections.synchronizedSet(mutableSetOf<String>())
    private val missing = Collections.synchronizedSet(mutableSetOf<String>())

    /** Bumped whenever a new image lands, so Compose can recompose. */
    /** Compose-observable: bumping it recomposes every artwork on screen. */
    private val versionState = androidx.compose.runtime.mutableIntStateOf(0)
    val version: Int get() = versionState.intValue

    /** Told (on a worker thread) which song's cover just became available. */
    @Volatile var onLoaded: ((String) -> Unit)? = null

    private fun notifyLoaded(id: String) { runCatching { onLoaded?.invoke(id) } }

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "art").also { it.mkdirs() }
    }

    fun file(songId: String): File = File(dir, "$songId.jpg")

    /**
     * Memory-cache only — safe to call from composition. Decoding a JPEG from disk here
     * was blocking the UI thread on every row that scrolled into view, which is what made
     * the app freeze for a moment; disk work now happens in [load].
     */
    fun cached(songId: String): Bitmap? = memory.get(songId)

    /** Blocking disk decode — call from a background thread only. */
    fun load(songId: String): Bitmap? {
        memory.get(songId)?.let { return it }
        val f = file(songId)
        if (!f.exists() || f.length() < 512) return null
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            if (f.length() > 180_000) inSampleSize = 2     // big covers: half size is plenty for cards
        }
        val bmp = runCatching { BitmapFactory.decodeFile(f.absolutePath, opts) }.getOrNull()
            ?: return null
        memory.put(songId, bmp)
        return bmp
    }

    /**
     * Makes sure art exists for a song. Safe to call from any thread; it returns
     * immediately and does the work once per song.
     */
    fun ensure(song: Song, allowNetwork: Boolean = true) {
        if (cached(song.id) != null || song.id in missing || !inFlight.add(song.id)) return
        pool.execute {
            try {
                // maybe it is already on disk from a previous run
                if (load(song.id) != null) { versionState.intValue++; notifyLoaded(song.id); return@execute }
                val ok = extractEmbedded(song) ||
                    (allowNetwork && downloadTo(song.artworkUrl, song.id)) ||
                    (allowNetwork && fetchFromItunes(song))
                if (ok) {
                    memory.remove(song.id)
                    load(song.id)
                    versionState.intValue++
                    notifyLoaded(song.id)
                } else {
                    missing.add(song.id)
                }
            } catch (_: Throwable) {
                missing.add(song.id)
            } finally {
                inFlight.remove(song.id)
            }
        }
    }

    /** ID3 APIC / embedded picture. */
    private fun extractEmbedded(song: Song): Boolean {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(song.path)
            val bytes = r.embeddedPicture ?: return false
            file(song.id).writeBytes(bytes)
            true
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { r.release() }
        }
    }

    /** Keyless cover lookup — iTunes Search, upscaled from 100px to 600px. */
    private fun fetchFromItunes(song: Song): Boolean {
        val term = URLEncoder.encode("${song.artist} ${song.title}".take(90), "UTF-8")
        val url = "https://itunes.apple.com/search?term=$term&entity=song&limit=1"
        val body = Net.getString(url, 12000) ?: return false
        val art = runCatching {
            JSONObject(body).optJSONArray("results")?.optJSONObject(0)?.optString("artworkUrl100", "")
        }.getOrNull().orEmpty()
        if (art.isBlank()) return false
        return downloadTo(art.replace("100x100bb", "600x600bb"), song.id)
    }

    private fun downloadTo(url: String?, songId: String): Boolean {
        if (url.isNullOrBlank()) return false
        var c: HttpURLConnection? = null
        return try {
            c = URL(Net.sanitize(url)).openConnection() as HttpURLConnection
            c.connectTimeout = 12000
            c.readTimeout = 12000
            c.setRequestProperty("User-Agent", Net.MOBILE_UA)
            if (c.responseCode !in 200..299) return false
            val bytes = c.inputStream.use { it.readBytes() }
            if (bytes.size < 1024) return false
            // Re-encode to keep the cache small and uniform.
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
            file(songId).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            true
        } catch (_: Throwable) {
            false
        } finally {
            c?.disconnect()
        }
    }

    /** Save a cover the user picked from the gallery. */
    fun saveFromUri(ctx: Context, songId: String, uri: android.net.Uri): Boolean = try {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        if (bmp == null) false else {
            forget(songId)
            file(songId).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            versionState.intValue++
            true
        }
    } catch (_: Throwable) {
        false
    }

    /** Called by the tag editor when the user wants a fresh lookup. */
    fun forget(songId: String) {
        memory.remove(songId)
        missing.remove(songId)
        runCatching { file(songId).delete() }
        versionState.intValue++
    }
}
