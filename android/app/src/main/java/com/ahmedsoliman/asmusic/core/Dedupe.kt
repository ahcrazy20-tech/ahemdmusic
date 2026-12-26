package com.ahmedsoliman.asmusic.core

import java.io.File

/**
 * Duplicate handling, in two places where it matters:
 *
 *  · **In the library** — find copies of the same song even when the names differ
 *    ("Official Video", different source, Arabic spelling variants) and delete the
 *    extras, keeping the best copy.
 *  · **Before downloading** — check the queue *and* the library first, so importing a
 *    50-track playlist doesn't re-download the 30 songs you already own.
 *
 * The old check compared lowercase title + file size, which only caught byte-identical
 * files from the same source — almost never the real case.
 */
object Dedupe {

    // kept ready: these run for every song in the library, sometimes while a page is drawn
    private val MARKS = Regex("[\\u064B-\\u065F\\u0670\\u0640]")   // harakat + tatweel
    private val ALEFS = Regex("[أإآٱ]")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

    /** Arabic-aware normalisation: diacritics, tatweel, alef/ya/ta-marbuta variants. */
    fun normalize(text: String): String {
        var t = text.lowercase()
        t = t.replace(MARKS, "")
        t = t.replace(ALEFS, "ا")
        t = t.replace('ى', 'ي').replace('ة', 'ه').replace('ؤ', 'و').replace('ئ', 'ي')
        return t.replace(NON_WORD, " ").trim()
    }

    /** The identity of a song, independent of junk words and source. */
    fun key(title: String, artist: String): String {
        val (t, a) = TitleDoctor.rules(title, artist)
        val nt = normalize(t)
        val na = normalize(a)
        // artist is a weak signal (often "AS Music" or the uploader), so the title leads
        return if (nt.length >= 6) nt else "$na $nt".trim()
    }

    fun key(song: Song): String = key(song.title, song.artist)

    /** Groups of two or more copies of the same song. */
    fun groups(library: Library): List<List<Song>> =
        library.songs.value
            .groupBy { key(it) }
            .values
            .filter { it.size > 1 }
            .sortedByDescending { it.size }

    private val LOSSLESS = setOf("flac", "wav", "alac", "aiff", "ape")

    fun isLossless(s: Song) = s.path.substringAfterLast('.', "").lowercase() in LOSSLESS

    /** Average bitrate in kbps from file size and length; 0 when the length is unknown. */
    fun kbps(s: Song): Int {
        val ms = TripMix.durationMs(s, read = true)
        return if (ms > 0) ((s.sizeBytes * 8) / ms).toInt() else 0
    }

    /** "FLAC · 912 kbps · 24 MB" */
    fun quality(s: Song): String {
        val ext = s.path.substringAfterLast('.', "").uppercase().ifBlank { "?" }
        val k = kbps(s)
        return buildString {
            append(ext)
            if (k > 0) append(" · $k kbps")
            append(" · ${humanSize(s.sizeBytes)}")
        }
    }

    /**
     * The copy worth keeping: lossless beats lossy, then the higher bitrate, then a
     * verified one, then one with artwork, then the oldest (the original download).
     */
    fun best(group: List<Song>): Song = group.maxWithOrNull(
        compareBy<Song> { if (isLossless(it)) 1 else 0 }
            .thenBy { kbps(it) / 16 }          // within ~16 kbps counts as the same quality
            .thenBy { if (Verify.isVerified(it.id)) 1 else 0 }
            .thenBy { if (Artwork.file(it.id).exists()) 1 else 0 }
            .thenBy { it.sizeBytes }
            .thenByDescending { it.addedAt }
    ) ?: group.first()

    /** Deletes every copy except the best one. Returns how many were removed. */
    fun removeDuplicates(library: Library): Int {
        var removed = 0
        groups(library).forEach { group ->
            val keep = best(group)
            group.filter { it.id != keep.id }.forEach {
                library.deleteSong(it, dismiss = false)          // goes to Recently Deleted, not gone forever
                removed++
            }
        }
        return removed
    }

    /** How much space the extra copies are using. */
    fun wastedBytes(library: Library): Long =
        groups(library).sumOf { g -> g.sumOf { it.sizeBytes } - best(g).sizeBytes }

    // ------------------------------------------------------ before downloading

    /**
     * Is this search result already in the library? Matches on the source video id
     * first (exact), then on the normalised title, then on a strong word overlap so
     * "Tamer Ashour - Habbek Rezk" finds "تامر عاشور حبك رزق (Official Video)".
     */
    fun existing(library: Library, title: String, artist: String, vid: String?): Song? {
        val songs = library.songs.value
        if (songs.isEmpty()) return null

        if (!vid.isNullOrBlank()) {
            songs.firstOrNull { it.sourceVid == vid }?.let { return it }
        }

        val k = key(title, artist)
        songs.firstOrNull { key(it) == k }?.let { return it }

        val words = k.split(' ').filter { it.length > 2 }
        if (words.size < 2) return null
        return songs.firstOrNull { s ->
            val hay = key(s)
            val hits = words.count { hay.contains(it) }
            hits >= maxOf(2, (words.size * 0.75).toInt())
        }
    }

    fun humanSize(bytes: Long): String = when {
        bytes >= 1_073_741_824 -> "%.1f GB".format(bytes / 1_073_741_824.0)
        bytes >= 1_048_576 -> "%.0f MB".format(bytes / 1_048_576.0)
        else -> "%.0f KB".format(bytes / 1024.0)
    }

    fun describe(group: List<Song>): String {
        val keep = best(group)
        return group.joinToString("\n") { s ->
            val mark = if (s.id == keep.id) "✓ keep" else "✕ delete"
            "   $mark · ${File(s.path).name.take(40)} · ${quality(s)}"
        }
    }
}
