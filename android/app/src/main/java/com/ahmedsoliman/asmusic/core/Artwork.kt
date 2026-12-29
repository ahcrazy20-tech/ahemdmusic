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
    private val memory = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun trimMemory() = memory.evictAll()

    private fun decodeCover(f: File, edge: Int, preview: Boolean): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        opts.inSampleSize = CoverSizing.sample(opts.outWidth, opts.outHeight, edge)
        opts.inJustDecodeBounds = false
        if (preview) opts.inPreferredConfig = Bitmap.Config.RGB_565
        return BitmapFactory.decodeFile(f.absolutePath, opts)
    }

    // Stream compressed input through disk so a full source byte array and a
    // full-resolution bitmap are never held together. Publish only complete JPEGs.
    private fun storeCover(input: java.io.InputStream, id: String, quality: Int): Boolean {
        val source = File.createTempFile("cover-", ".tmp", dir)
        try {
            source.outputStream().use { input.copyTo(it) }
            val bitmap = decodeCover(source, 1536, false) ?: return false
            try {
                val target = File.createTempFile("encoded-", ".tmp", dir)
                try {
                    val ok = target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
                    return ok && target.length() >= 512 && target.renameTo(file(id))
                } finally { target.delete() }
            } finally { bitmap.recycle() }
        } finally { source.delete() }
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
        val bmp = runCatching { decodeCover(f, 1024, true) }.getOrNull() ?: return null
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
            c.inputStream.use { storeCover(it, songId, 88) }
        } catch (_: Throwable) {
            false
        } finally {
            c?.disconnect()
        }
    }

    /** Save a cover the user picked from the gallery. */
    fun saveFromUri(ctx: Context, songId: String, uri: android.net.Uri): Boolean = try {
        val saved = ctx.contentResolver.openInputStream(uri)?.use { storeCover(it, songId, 90) } == true
        if (!saved) false else {
            memory.remove(songId)
            missing.remove(songId)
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
