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

    /** Arabic-aware normalisation: diacritics, tatweel, alef/ya/ta-marbuta variants. */
    fun normalize(text: String): String {
        var t = text.lowercase()
        t = t.replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")   // harakat + tatweel
        t = t.replace(Regex("[أإآٱ]"), "ا")
        t = t.replace('ى', 'ي').replace('ة', 'ه').replace('ؤ', 'و').replace('ئ', 'ي')
        t = t.replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        return t.trim().replace(Regex("\\s+"), " ")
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

    /**
     * The copy worth keeping: biggest file wins (higher bitrate), then the one that
     * already has artwork, then the oldest (the original download).
     */
    fun best(group: List<Song>): Song = group.maxWithOrNull(
        compareBy<Song> { it.sizeBytes }
            .thenBy { if (Artwork.file(it.id).exists()) 1 else 0 }
            .thenByDescending { it.addedAt }
    ) ?: group.first()

    /** Deletes every copy except the best one. Returns how many were removed. */
    fun removeDuplicates(library: Library): Int {
        var removed = 0
        groups(library).forEach { group ->
            val keep = best(group)
            group.filter { it.id != keep.id }.forEach {
                library.deleteSong(it)          // goes to Recently Deleted, not gone forever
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
            "   $mark · ${File(s.path).name.take(46)} · ${humanSize(s.sizeBytes)}"
        }
    }
}
