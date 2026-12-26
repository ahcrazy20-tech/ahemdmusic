package com.ahmedsoliman.asmusic.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * A timestamped log of what was played, which is what the old play *counters* could
 * never give: streaks, "this week", time-of-day habits and a year in review.
 *
 * Deliberately tiny — one line per play, capped at 12 000 entries (a year of use),
 * stored as JSON next to the library so a backup carries it too.
 */
object PlayHistory {

    private const val MAX = 12_000
    private lateinit var file: File
    private val entries = ArrayList<Entry>()

    /** [at] = when it started, [ms] = how long it was really heard (0 = from before that was measured). */
    data class Entry(val songId: String, val title: String, val artist: String, val at: Long, val ms: Long = 0L) {
        val online: Boolean get() = songId.startsWith("stream:")
    }

    /** Minutes really heard; plays from before listening time was measured count as 3.5 minutes. */
    fun minutes(list: List<Entry>): Int = (list.sumOf { if (it.ms > 0) it.ms else 210_000L } / 60_000L).toInt()

    data class Stats(
        val totalPlays: Int,
        val uniqueSongs: Int,
        val thisWeek: Int,
        val streakDays: Int,
        val topArtists: List<Pair<String, Int>>,
        val topSongs: List<Pair<String, Int>>,
        val peakHour: Int,
        val firstPlay: Long,
        val minutesEstimate: Int
    )

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "history.json")
        runCatching {
            if (!file.exists()) return@runCatching
            val arr = JSONArray(file.readText())
            entries.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                entries.add(
                    Entry(
                        o.optString("id"),
                        o.optString("t"),
                        o.optString("a"),
                        o.optLong("at"),
                        o.optLong("ms")
                    )
                )
            }
        }
    }

    @Synchronized
    fun note(song: Song, heardMs: Long = 0L) {
        if (!::file.isInitialized) return
        entries.add(Entry(song.id, song.title, song.artist, System.currentTimeMillis() - heardMs, heardMs))
        while (entries.size > MAX) entries.removeAt(0)
        persist()
    }

    /** The play noted last went on: [ms] is what was heard of it in all. */
    @Synchronized
    fun heard(songId: String, ms: Long, save: Boolean) {
        val last = entries.lastOrNull() ?: return
        if (last.songId != songId) return
        if (ms > last.ms) entries[entries.lastIndex] = last.copy(ms = ms)
        if (save) persist()
    }

    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "history-io").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /** Writing a 5 000-entry JSON array on the main thread was a visible stall. */
    private fun persist() {
        val snapshot = entries.toList()
        io.execute { writeNow(snapshot) }
    }

    private fun writeNow(snapshot: List<Entry>) = runCatching {
        val arr = JSONArray()
        snapshot.forEach {
            arr.put(
                JSONObject().put("id", it.songId).put("t", it.title)
                    .put("a", it.artist).put("at", it.at).apply { if (it.ms > 0) put("ms", it.ms) }
            )
        }
        AtomicFile.write(file, arr.toString())
    }

    @Synchronized
    fun all(): List<Entry> = entries.toList()

    @Synchronized
    fun stats(): Stats {
        val now = System.currentTimeMillis()
        val week = now - 7L * 24 * 3600 * 1000
        val byArtist = HashMap<String, Int>()
        val bySong = HashMap<String, Int>()
        val byHour = IntArray(24)
        val days = HashSet<Long>()

        entries.forEach { e ->
            if (e.artist.isNotBlank()) byArtist[e.artist] = (byArtist[e.artist] ?: 0) + 1
            val key = "${e.artist} — ${e.title}"
            bySong[key] = (bySong[key] ?: 0) + 1
            val c = Calendar.getInstance().apply { timeInMillis = e.at }
            byHour[c.get(Calendar.HOUR_OF_DAY)]++
            days.add(localDay(e.at))
        }

        // consecutive-day streak ending today or yesterday
        val today = localDay(now)
        var streak = 0
        var d = if (days.contains(today)) today else today - 1
        while (days.contains(d)) { streak++; d-- }

        return Stats(
            totalPlays = entries.size,
            uniqueSongs = entries.map { it.songId }.distinct().size,
            thisWeek = entries.count { it.at >= week },
            streakDays = streak,
            topArtists = byArtist.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value },
            topSongs = bySong.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value },
            peakHour = byHour.indices.maxByOrNull { byHour[it] } ?: 0,
            firstPlay = entries.firstOrNull()?.at ?: 0L,
            minutesEstimate = minutes(entries)
        )
    }

    /** Days change at midnight here, not in London. */
    private fun localDay(at: Long) = (at + java.util.TimeZone.getDefault().getOffset(at)) / (24L * 3600 * 1000)

    /** Compact text the model can reason about without blowing the token budget. */
    @Synchronized
    fun digest(): String {
        val s = stats()
        return buildString {
            append("plays=${s.totalPlays}, unique=${s.uniqueSongs}, thisWeek=${s.thisWeek}, ")
            append("streak=${s.streakDays}d, peakHour=${s.peakHour}h; ")
            append("topArtists=${s.topArtists.joinToString { "${it.first}(${it.second})" }}; ")
            append("recent=${entries.takeLast(12).joinToString { "${it.artist} - ${it.title}" }}")
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        persist()
    }
}
