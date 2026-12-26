package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.content.SharedPreferences

/**
 * Smart driving timer: a queue that fills the trip. Tell it 30 minutes and it
 * picks road songs (what you play on the move, favourites, most played) whose
 * lengths add up to about 30 minutes, so the music ends when you arrive.
 */
object TripMix {

    val LENGTHS = listOf(15, 30, 45, 60, 90)
    private const val GUESS_MS = 210_000L
    private var sp: SharedPreferences? = null

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("asmusic_durs", Context.MODE_PRIVATE)
    }

    /** Cached length; never opens a file unless [read] is true. */
    fun durationMs(s: Song, read: Boolean = false): Long {
        sp?.getLong(s.id, 0L)?.takeIf { it > 0 }?.let { return it }
        if (!read) return 0L
        val d = runCatching { Ringtone.durationMs(s.path) }.getOrDefault(0L)
        if (d > 0) sp?.edit()?.putLong(s.id, d)?.apply()
        return d
    }

    /** The file behind this id changed. */
    fun forget(id: String) { sp?.edit()?.remove(id)?.apply() }

    /** Background: measures songs not measured yet so trips are exact later (app open). */
    fun warm(library: Library, max: Int = 400) {
        var n = 0
        for (s in library.songs.value) {
            if (n >= max) break
            if (durationMs(s) == 0L) { durationMs(s, read = true); n++ }
        }
    }

    /** Builds the queue. Fast: uses cached lengths (or a 3.5 min guess) only. */
    fun build(library: Library, minutes: Int): List<Song> {
        val all = library.songs.value
        if (all.isEmpty()) return emptyList()
        val target = minutes * 60_000L
        val counts = library.playCounts.value
        val favs = library.favorites.value
        val road = runCatching { Smart.all(library).firstOrNull { it.key == "drive" }?.songs }.getOrNull().orEmpty().map { it.id }.toSet()
        val score = all.associate { s ->
            s.id to ((if (s.id in road) 5.0 else 0.0) + (if (s.id in favs) 3.0 else 0.0) +
                kotlin.math.ln(1.0 + (counts[s.id] ?: 0)) + Math.random() * 2.5)
        }
        val pool = all.sortedByDescending { score[it.id] ?: 0.0 }
        fun len(s: Song) = durationMs(s).takeIf { it > 0 } ?: GUESS_MS

        val picked = ArrayList<Song>()
        var total = 0L
        for (s in pool) {
            if (total >= target - 45_000L) break
            val d = len(s)
            if (total + d <= target + 60_000L) { picked += s; total += d }
        }
        // close the last gap with the song whose length fits it best
        val gap = target - total
        if (gap > 90_000L) {
            pool.filter { it !in picked }.minByOrNull { kotlin.math.abs(len(it) - gap) }
                ?.takeIf { kotlin.math.abs(len(it) - gap) < gap }?.let { picked += it }
        }
        return picked.shuffled()
    }

    fun totalMs(songs: List<Song>) = songs.sumOf { durationMs(it).takeIf { d -> d > 0 } ?: GUESS_MS }
}
