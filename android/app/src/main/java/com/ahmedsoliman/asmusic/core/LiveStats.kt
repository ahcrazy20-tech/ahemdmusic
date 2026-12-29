package com.ahmedsoliman.asmusic.core

import java.util.Calendar

/**
 * Listening time today / this week, minutes per day for the last 7 days and the
 * moods you lean on. Built from the play history: each play counts until the
 * song ends or the next one starts, whichever comes first.
 */
object LiveStats {

    data class Day(val label: String, val minutes: Int, val isToday: Boolean)
    data class Snapshot(
        val todayMin: Int,
        val weekMin: Int,
        val lastWeekMin: Int,
        val days: List<Day>,
        val moods: List<Pair<String, Int>>,
        val topArtistsWeek: List<Pair<String, Int>>,
        val hours: IntArray,
        val monthMin: Int, val monthPlays: Int, val monthTracks: Int,
        val playsToday: Int
    )

    private val durations = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun durationOf(library: Library, id: String): Long {
        durations[id]?.let { return it }
        val path = library.song(id)?.path ?: return 0L
        val d = runCatching { Ringtone.durationMs(path) }.getOrDefault(0L)
        durations[id] = d
        return d
    }

    fun moodOf(title: String, artist: String, hour: Int, sound: SoundSense.Mood? = null): String {
        // what the song sounds like beats any word in its name
        when (sound) { SoundSense.Mood.LIVELY -> return "Energy"; SoundSense.Mood.CALM -> return "Calm"; else -> {} }
        val t = "$title $artist".lowercase()
        return when {
            Smart.ENERGY.any { t.contains(it) } -> "Energy"
            Smart.NIGHT.any { t.contains(it) } -> "Feelings"
            Smart.CALM.any { t.contains(it) } -> "Calm"
            hour in 5..10 -> "Morning"
            hour >= 22 || hour <= 3 -> "Late night"
            hour in 16..19 -> "Drive time"
            else -> "Everyday"
        }
    }

    private fun startOfDay(daysAgo: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, -daysAgo)
    }.timeInMillis

    /** Blocking (reads song lengths): call off the main thread. */
    fun build(library: Library): Snapshot {
        val now = System.currentTimeMillis()
        val month = startOfDay(Calendar.getInstance().get(Calendar.DAY_OF_MONTH) - 1)
        val from = minOf(month, startOfDay(13))
        val all = PlayHistory.all().sortedBy { it.at }
        val recent = all.filter { it.at >= from }
        val listened = LongArray(recent.size)
        for ((i, e) in recent.withIndex()) {
            val next = recent.getOrNull(i + 1)?.at ?: now
            val gap = (next - e.at).coerceAtLeast(0L)
            if (e.ms > 0) { listened[i] = e.ms; continue }          // measured, no guessing
            val dur = durationOf(library, e.songId).takeIf { it > 0 } ?: 210_000L
            listened[i] = minOf(gap, dur, 15 * 60_000L)
        }
        fun minutesBetween(a: Long, b: Long) =
            (recent.indices.filter { recent[it].at in a until b }.sumOf { listened[it] } / 60_000L).toInt()

        val today0 = startOfDay(0)
        val labels = java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault())
        val days = (6 downTo 0).map { ago ->
            val a = startOfDay(ago)
            val b = if (ago == 0) now + 1 else startOfDay(ago - 1)
            Day(labels.format(java.util.Date(a)), minutesBetween(a, b), ago == 0)
        }
        val week0 = startOfDay(6)
        val moods = HashMap<String, Long>()
        val artists = HashMap<String, Long>()
        val hours = IntArray(24)
        val bySound = SongSense.moods()
        val cal = Calendar.getInstance()
        for ((i, e) in recent.withIndex()) {
            if (e.at < week0) continue
            cal.timeInMillis = e.at
            val h = cal.get(Calendar.HOUR_OF_DAY)
            moods.merge(moodOf(e.title, e.artist, h, bySound[e.songId]), listened[i], Long::plus)
            if (e.artist.isNotBlank() && e.artist != TagFixer.UNKNOWN) artists.merge(e.artist, listened[i], Long::plus)
            hours[h] += (listened[i] / 60_000L).toInt()
        }
        return Snapshot(
            monthMin = minutesBetween(month, now + 1),
            monthPlays = recent.count { it.at in month..now },
            monthTracks = recent.filter { it.at in month..now }.map { it.songId }.distinct().size,
            todayMin = minutesBetween(today0, now + 1),
            weekMin = minutesBetween(week0, now + 1),
            lastWeekMin = minutesBetween(startOfDay(13), week0),
            days = days,
            moods = moods.entries.sortedByDescending { it.value }.map { it.key to (it.value / 60_000L).toInt() }.filter { it.second > 0 },
            topArtistsWeek = artists.entries.sortedByDescending { it.value }.take(5).map { it.key to (it.value / 60_000L).toInt() },
            hours = hours,
            playsToday = recent.count { it.at >= today0 }
        )
    }
}
