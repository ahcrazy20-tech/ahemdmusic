package com.ahmedsoliman.asmusic.core

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tanh

/**
 * How you react to music, not just what you played: every listen ends as a skip, a
 * partial listen or a complete one, songs you come back to count as repeats, hearts
 * count as likes, and the hour of each listen builds a time-of-day profile per artist.
 *
 * Pure Kotlin (no Android), so the rules are unit-tested; [TasteStore] records the
 * listens and keeps the current [Profile]. Recommendations (daily mix, For You, radio,
 * the AI prompts) rank their candidates with [score] / [rerank].
 */
object TasteModel {
    /** Preserve ranking except when a different artist can break a streak. */
    fun <T> spread(ranked: List<T>, limit: Int, artist: (T) -> String): List<T> {
        val pool = ranked.map { it to artistKey(artist(it)) }.toMutableList()
        val result = ArrayList<T>()
        var last = ""
        while (pool.isNotEmpty() && result.size < limit) {
            val i = if (last.isEmpty()) 0 else pool.indexOfFirst { it.second != last }.coerceAtLeast(0)
            val next = pool.removeAt(i)
            result.add(next.first)
            last = next.second
        }
        return result
    }


    enum class Outcome { SKIP, PARTIAL, COMPLETE }

    data class Listen(val key: String, val artist: String, val title: String, val at: Long, val hour: Int, val outcome: Outcome)

    /** Under this, leaving a song is a skip (unless most of a very short track played). */
    const val SKIP_MS = 30_000L
    /** Less than this never really started (a dead link, a double tap): no signal. */
    const val NO_SIGNAL_MS = 1_500L
    /** Listens fade with a ~5-week half-life: taste moves on. */
    const val DECAY_DAYS = 50.0
    /** Times of day: night 22–5, morning 5–11, afternoon 11–17, evening 17–22. */
    val PART_NAMES = listOf("late night", "morning", "afternoon", "evening")

    fun daypart(hour: Int): Int = when (hour) {
        in 5..10 -> 1
        in 11..16 -> 2
        in 17..21 -> 3
        else -> 0
    }

    /** Same key for the streamed and the downloaded copy of a song. */
    fun songKey(title: String, artist: String): String =
        "t:" + DupMatch.parse(title, artist).key + "|" + artistKey(artist)

    fun artistKey(artist: String): String = DupMatch.normalize(artist).replace(" ", "")

    /**
     * What one listen says. [endedNaturally] = the track played to its end on its own.
     * Null when the track barely started, which says nothing about taste.
     */
    fun outcome(listenedMs: Long, durationMs: Long, endedNaturally: Boolean): Outcome? {
        if (endedNaturally) return Outcome.COMPLETE
        if (listenedMs < NO_SIGNAL_MS) return null
        val frac = if (durationMs > 0) listenedMs.toDouble() / durationMs else 0.0
        return when {
            durationMs > 0 && (frac >= 0.8 || durationMs - listenedMs <= 15_000) -> Outcome.COMPLETE
            listenedMs < SKIP_MS && frac < 0.5 -> Outcome.SKIP
            else -> Outcome.PARTIAL
        }
    }

    data class SongTaste(val score: Double, val skips: Int, val completes: Int, val repeats: Int, val liked: Boolean)

    class Profile(
        val songs: Map<String, SongTaste>,
        /** artist key -> affinity (positive = loved, negative = skipped). */
        val artists: Map<String, Double>,
        val artistSkips: Map<String, Int>,
        val artistNames: Map<String, String>,
        /** artist key -> weight of real listens in each [daypart]. */
        val artistParts: Map<String, DoubleArray>,
        val globalParts: DoubleArray,
        val likedArtists: Set<String>,
        val weekdayBoost: Set<String> = emptySet()
    ) {
        /** A song you keep skipping: leave it out of suggestions. */
        fun burned(songKey: String): Boolean {
            val s = songs[songKey] ?: return false
            return !s.liked && s.skips >= 2 && s.skips > s.completes * 2
        }

        /** An artist you skip far more than you finish: stop suggesting them. */
        fun avoided(artistKey: String): Boolean =
            artistKey !in likedArtists && (artistSkips[artistKey] ?: 0) >= 4 && (artists[artistKey] ?: 0.0) <= -2.0

        /**
         * How much more than usual you play this artist at this time of day: 1 = no
         * difference, 2 = twice as often. Needs a few listens before it says anything.
         */
        fun partLift(artistKey: String, part: Int): Double {
            val a = artistParts[artistKey] ?: return 1.0
            val total = a.sum()
            val gTotal = globalParts.sum()
            if (total < 3.0 || gTotal <= 0.0) return 1.0
            val share = (a[part] + 0.5) / (total + 2.0)
            val gShare = (globalParts[part] + 0.5) / (gTotal + 2.0)
            return (share / gShare).coerceIn(0.5, 2.5)
        }

        val empty: Boolean get() = songs.isEmpty() && artists.isEmpty()
    }

    val EMPTY = Profile(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), DoubleArray(4), emptySet())

    /**
     * Builds the profile from [listens] and the songs you hearted ([likes]: song key ->
     * artist name). Recent listens weigh more ([DECAY_DAYS]).
     */
    fun build(listens: List<Listen>, likes: Map<String, String>, now: Long): Profile {
        val songScore = HashMap<String, Double>()
        val skips = HashMap<String, Int>()
        val completes = HashMap<String, Int>()
        val completeDays = HashMap<String, HashSet<Long>>()
        val songArtist = HashMap<String, String>()
        val artists = HashMap<String, Double>()
        val artistSkips = HashMap<String, Int>()
        val names = HashMap<String, String>()
        val parts = HashMap<String, DoubleArray>()
        val global = DoubleArray(4)

        val calendar = java.util.Calendar.getInstance()
        calendar.timeInMillis = now
        val weekday = calendar.get(java.util.Calendar.DAY_OF_WEEK)
        val sameDays = HashMap<String, MutableSet<Int>>()
        for (l in listens) {
            val ak = artistKey(l.artist)
            val w = exp(-((now - l.at).coerceAtLeast(0L) / 86_400_000.0) / DECAY_DAYS)
            if (ak.isNotBlank()) { names.putIfAbsent(ak, l.artist.trim()); songArtist[l.key] = ak }
            when (l.outcome) {
                Outcome.COMPLETE -> {
                    if (ak.isNotBlank() && now - l.at in 1L..90L * 86_400_000L) {
                        calendar.timeInMillis = l.at
                        if (calendar.get(java.util.Calendar.DAY_OF_WEEK) == weekday)
                            sameDays.getOrPut(ak) { mutableSetOf() }.add(calendar.get(java.util.Calendar.DAY_OF_YEAR))
                    }
                    songScore.merge(l.key, 1.0 * w, Double::plus)
                    completes.merge(l.key, 1, Int::plus)
                    completeDays.getOrPut(l.key) { HashSet() }.add(l.at / 86_400_000L)
                    if (ak.isNotBlank()) artists.merge(ak, 1.0 * w, Double::plus)
                }
                Outcome.PARTIAL -> {
                    songScore.merge(l.key, 0.3 * w, Double::plus)
                    if (ak.isNotBlank()) artists.merge(ak, 0.3 * w, Double::plus)
                }
                Outcome.SKIP -> {
                    songScore.merge(l.key, -1.0 * w, Double::plus)
                    skips.merge(l.key, 1, Int::plus)
                    if (ak.isNotBlank()) {
                        artists.merge(ak, -0.6 * w, Double::plus)
                        artistSkips.merge(ak, 1, Int::plus)
                    }
                }
            }
            if (l.outcome != Outcome.SKIP && ak.isNotBlank()) {
                val p = daypart(l.hour)
                parts.getOrPut(ak) { DoubleArray(4) }[p] += w
                global[p] += w
            }
        }

        // Repeats: finished again on other days. Coming back is the strongest "I love this".
        val repeats = HashMap<String, Int>()
        completeDays.forEach { (k, days) ->
            val r = days.size - 1
            if (r > 0) {
                repeats[k] = r
                songScore.merge(k, 0.6 * r, Double::plus)
                songArtist[k]?.let { artists.merge(it, 0.4 * r, Double::plus) }
            }
        }

        val likedArtists = HashSet<String>()
        likes.forEach { (k, artist) ->
            songScore.merge(k, 4.0, Double::plus)
            val ak = artistKey(artist)
            if (ak.isNotBlank()) {
                artists.merge(ak, 2.0, Double::plus)
                likedArtists.add(ak)
                names.putIfAbsent(ak, artist.trim())
            }
        }

        val keys = songScore.keys + likes.keys
        val songs = keys.associateWith { k ->
            SongTaste(songScore[k] ?: 0.0, skips[k] ?: 0, completes[k] ?: 0, repeats[k] ?: 0, k in likes)
        }
        return Profile(songs, artists, artistSkips, names, parts, global, likedArtists, sameDays.filterValues { it.size >= 2 }.keys.toSet())
    }

    /**
     * One number for a candidate: artist affinity, the song's own history and how well
     * the artist fits [part] of the day. Unknown songs from unknown artists score 0.
     */
    fun score(p: Profile, songKey: String, artistKey: String, part: Int): Double {
        val a = p.artists[artistKey] ?: 0.0
        val s = p.songs[songKey]?.score ?: 0.0
        return 2.0 * tanh(a / 6.0) + tanh(s / 3.0) + 0.8 * ln(p.partLift(artistKey, part)) + (if (artistKey in p.weekdayBoost) 0.35 else 0.0)
    }

    /**
     * Drops songs you keep skipping and artists you avoid, then orders the rest by
     * [score] plus a little [jitter] (seeded, so a daily mix stays the same all day).
     */
    fun <T> rerank(
        items: List<T>,
        p: Profile,
        part: Int,
        random: java.util.Random,
        jitter: Double = 0.6,
        title: (T) -> String,
        artist: (T) -> String
    ): List<T> {
        if (p.empty) return items
        return items.mapNotNull { it ->
            val sk = songKey(title(it), artist(it))
            val ak = artistKey(artist(it))
            if (p.burned(sk) || p.avoided(ak)) null
            else it to score(p, sk, ak, part) + random.nextDouble() * jitter
        }.sortedByDescending { it.second }.map { it.first }
    }

    /**
     * Fast learning inside one radio session, from its listens in order: an artist
     * skipped twice is muted for the rest of the session, and three skips in a row
     * means the station drifted, so it should re-seed from the last song you finished.
     */
    data class Steer(val mutedArtists: Set<String>, val reseedFrom: Listen?)

    fun steer(session: List<Listen>): Steer {
        val skipsBy = HashMap<String, Int>()
        val muted = HashSet<String>()
        session.forEach { l ->
            val ak = artistKey(l.artist)
            if (l.outcome == Outcome.SKIP && ak.isNotBlank()) {
                if (skipsBy.merge(ak, 1, Int::plus)!! >= 2) muted.add(ak)
            } else if (l.outcome == Outcome.COMPLETE) {
                muted.remove(ak); skipsBy.remove(ak)
            }
        }
        val tail = session.takeLastWhile { it.outcome == Outcome.SKIP }
        val reseed = if (tail.size >= 3) session.lastOrNull { it.outcome == Outcome.COMPLETE } else null
        return Steer(muted, reseed)
    }

    /** A short text the AI can use: what you love, what you skip, what fits this hour. */
    fun digest(p: Profile, part: Int, limit: Int = 6): String {
        if (p.empty) return ""
        fun name(k: String) = p.artistNames[k] ?: k
        val loved = p.artists.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(limit).map { name(it.key) }
        val skipped = p.artists.keys.filter { p.avoided(it) }.take(limit).map { name(it) }
        val now = p.artistParts.entries
            .filter { it.value.sum() >= 3.0 && p.partLift(it.key, part) >= 1.3 }
            .sortedByDescending { it.value[part] }.take(limit).map { name(it.key) }
        val onRepeat = p.songs.entries.filter { it.value.repeats >= 2 || it.value.liked }
            .sortedByDescending { it.value.score }.take(limit)
            .map { it.key.removePrefix("t:").substringBefore('|') }
        return buildList {
            if (loved.isNotEmpty()) add("finishes and replays most: ${loved.joinToString(", ")}")
            if (onRepeat.isNotEmpty()) add("songs on repeat/liked: ${onRepeat.joinToString(", ")}")
            if (now.isNotEmpty()) add("usually plays in the ${PART_NAMES[part]}: ${now.joinToString(", ")}")
            if (skipped.isNotEmpty()) add("keeps skipping (avoid): ${skipped.joinToString(", ")}")
        }.joinToString("; ")
    }

}
