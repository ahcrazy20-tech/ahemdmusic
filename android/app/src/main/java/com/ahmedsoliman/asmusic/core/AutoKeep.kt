package com.ahmedsoliman.asmusic.core

/**
 * "Keep what I keep playing": a song streamed online [threshold] times (each a real
 * listen of at least [MIN_LISTEN_MS], not a skip) is downloaded into the library by
 * itself. Off by default, because streaming and downloading are kept separate unless
 * the user asks otherwise. The counting rules live here, free of Android, so they are
 * unit-tested; [AutoKeepStore] persists the counts.
 */
object AutoKeep {

    const val MIN_LISTEN_MS = 30_000L
    /** Plays older than this no longer count: a song heard twice last year is not a favourite. */
    const val WINDOW_MS = 30L * 24 * 60 * 60 * 1000
    /** Bounded so the store never grows without end. */
    const val MAX_ENTRIES = 400

    /** Stable key for a streamed track: the video id when there is one, else title + artist. */
    fun key(vid: String, title: String, artist: String): String =
        vid.takeIf { it.isNotBlank() }?.let { "v:$it" }
            ?: ("t:" + DupMatch.normalize(title) + "|" + DupMatch.normalize(artist))

    /**
     * Records one listen of [key] at [now] in [plays] (key -> listen timestamps). Returns
     * the updated map and whether this listen reached [threshold] for the first time.
     * Once a key has fired it stays in [kept] and never fires again.
     */
    fun record(
        plays: Map<String, List<Long>>,
        kept: Set<String>,
        key: String,
        now: Long,
        threshold: Int
    ): Pair<Map<String, List<Long>>, Boolean> {
        val fresh = HashMap<String, List<Long>>()
        for ((k, v) in plays) {
            val live = v.filter { now - it in 0..WINDOW_MS }
            if (live.isNotEmpty()) fresh[k] = live
        }
        val mine = (fresh[key].orEmpty() + now).takeLast(maxOf(threshold, 1) + 2)
        fresh[key] = mine
        // drop the stalest keys when the map is full
        if (fresh.size > MAX_ENTRIES) {
            fresh.entries.sortedBy { it.value.last() }.take(fresh.size - MAX_ENTRIES).forEach { fresh.remove(it.key) }
        }
        val fire = threshold > 0 && key !in kept && mine.size >= threshold
        return fresh to fire
    }
}
