package com.ahmedsoliman.asmusic.core

import kotlin.math.abs

/**
 * Picks the upload that really is the wanted song out of search results: same title,
 * same singer, about the same length, and not a live / remix / cover / slowed version
 * unless that version was asked for. Pure Kotlin on top of [DupMatch], unit-tested.
 */
object TrackMatch {

    enum class Confidence { SURE, MAYBE, NONE }

    data class Pick(val result: SearchResult?, val score: Double, val confidence: Confidence)

    const val SURE = 0.80
    const val MAYBE = 0.55

    /**
     * 0..~1.3. Title similarity is the base; the singer, the length and the version
     * move it up or down. [rank] is the position in the search results (0 = first).
     */
    fun score(title: String, artist: String, durationSec: Int, c: SearchResult, rank: Int = 0): Double {
        val want = DupMatch.parse(title, artist)
        val got = DupMatch.parse(c.title, c.artist)
        var s = DupMatch.similarity(want, got)
        // "Artist - Title" uploads by a channel: compare with the singer taken out too
        if (artist.isNotBlank()) {
            val singers = artist.split(',', '&', '،').map { DupMatch.normalize(it) }.filter { it.length >= 2 }
            var bare = DupMatch.normalize(c.title)
            singers.forEach { bare = bare.replace(it, " ") }
            val alt = DupMatch.similarity(want, DupMatch.parse(bare, c.artist))
            if (alt > s) s = alt
        }

        val inTitle = artist.isNotBlank() && artist.split(',', '&', '،').any { a ->
            val n = DupMatch.normalize(a).replace(" ", "")
            n.length >= 3 && DupMatch.normalize(c.title + " " + c.artist).replace(" ", "").contains(n)
        }
        s += when {
            inTitle -> 0.20
            else -> when (DupMatch.artistFit(want, got)) {
                DupMatch.ArtistFit.SAME -> 0.20
                DupMatch.ArtistFit.UNKNOWN -> 0.0
                DupMatch.ArtistFit.DIFFERENT -> if (artist.isBlank()) 0.0 else -0.25
            }
        }

        if (durationSec > 0 && c.durationSec > 0) {
            val d = abs(durationSec - c.durationSec)
            s += when {
                d <= 3 -> 0.15
                d <= 10 -> 0.08
                d <= 25 -> 0.0
                d <= 60 -> -0.25
                else -> -0.6          // a 1-hour mix or a 30 s teaser
            }
        } else if (c.durationSec in 1..44 || c.durationSec > 20 * 60) s -= 0.4

        // a different recording of the song
        val extra = got.versions - want.versions
        val missing = want.versions - got.versions
        if (extra.isNotEmpty()) s -= 0.45
        if (missing.isNotEmpty()) s -= 0.2

        s -= minOf(rank, 10) * 0.01
        return s
    }

    /** The best candidate, or a NONE pick when nothing is close enough. */
    fun best(title: String, artist: String, durationSec: Int, candidates: List<SearchResult>): Pick {
        var bestR: SearchResult? = null
        var bestS = Double.NEGATIVE_INFINITY
        candidates.forEachIndexed { i, c ->
            val sc = score(title, artist, durationSec, c, i)
            if (sc > bestS) { bestS = sc; bestR = c }
        }
        if (bestR == null) return Pick(null, 0.0, Confidence.NONE)
        val conf = when {
            bestS >= SURE -> Confidence.SURE
            bestS >= MAYBE -> Confidence.MAYBE
            else -> Confidence.NONE
        }
        return Pick(if (conf == Confidence.NONE) null else bestR, bestS, conf)
    }
}
