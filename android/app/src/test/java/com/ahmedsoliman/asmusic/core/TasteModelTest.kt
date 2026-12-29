package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.TasteModel.Listen
import com.ahmedsoliman.asmusic.core.TasteModel.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteModelTest {
    @Test fun varietyKeepsAllTracks() {
        assertEquals(listOf("One","Two","One"), TasteModel.spread(listOf("One","One","Two"), 3) { it })
        assertEquals(listOf("One","One"), TasteModel.spread(listOf("One","One"), 2) { it })
    }

    @Test fun resultLabelsAndDailyMix() {
        val labels = ResultRules.unrequested("حفله", listOf("حفلة", "live"))
        assertFalse(ResultRules.matches("حفلة", labels))
        assertFalse(ResultRules.matches("Alive", labels))
        assertTrue(ResultRules.matches("Concert (Live)", labels))
        val items = listOf(Triple("1", "أغنية", "أحمد"), Triple("2", "اغنيه", "احمد"),
            Triple("3", "اغنيه", "محمد"), Triple("1", "other", "other"))
        assertEquals(listOf(items[0], items[2]), ResultRules.unique(items, { it.first }, { it.second }, { it.third }))
    }

    private val day = 86_400_000L
    private val now = 400 * day

    private fun l(title: String, artist: String, o: Outcome, daysAgo: Int = 1, hour: Int = 20) =
        Listen(TasteModel.songKey(title, artist), artist, title, now - daysAgo * day, hour, o)

    @Test fun weekdayNeedsTwoSeparateDays() {
        val first = l("song", "Artist", Outcome.COMPLETE, 7)
        val key = TasteModel.artistKey("Artist")
        assertFalse(key in TasteModel.build(listOf(first, first), emptyMap(), now).weekdayBoost)
        assertTrue(key in TasteModel.build(listOf(first, l("song", "Artist", Outcome.COMPLETE, 14)), emptyMap(), now).weekdayBoost)
    }

    @Test fun outcomes() {
        assertEquals(Outcome.SKIP, TasteModel.outcome(8_000, 240_000, false))
        assertEquals(Outcome.PARTIAL, TasteModel.outcome(90_000, 240_000, false))
        assertEquals(Outcome.COMPLETE, TasteModel.outcome(200_000, 240_000, false))
        assertEquals(Outcome.COMPLETE, TasteModel.outcome(230_000, 240_000, false))   // left in the outro
        assertEquals(Outcome.COMPLETE, TasteModel.outcome(5_000, 240_000, true))
        assertNull(TasteModel.outcome(500, 240_000, false))                            // never started
        assertEquals(Outcome.SKIP, TasteModel.outcome(20_000, 60_000, false))
        assertEquals(Outcome.PARTIAL, TasteModel.outcome(35_000, 90_000, false))          // past the skip window
    }

    @Test fun streamAndDownloadShareAKey() {
        assertEquals(
            TasteModel.songKey("Amr Diab - Tamally Maak (Official Video)", "Amr Diab"),
            TasteModel.songKey("Tamally Maak", "Amr Diab")
        )
    }

    @Test fun skipsLowerAndRepeatsRaiseAnArtist() {
        val ls = listOf(
            l("A1", "Loved", Outcome.COMPLETE, 1), l("A1", "Loved", Outcome.COMPLETE, 2), l("A1", "Loved", Outcome.COMPLETE, 3),
            l("B1", "Meh", Outcome.SKIP, 1), l("B2", "Meh", Outcome.SKIP, 1), l("B3", "Meh", Outcome.SKIP, 2), l("B4", "Meh", Outcome.SKIP, 2)
        )
        val p = TasteModel.build(ls, emptyMap(), now)
        assertTrue(p.artists[TasteModel.artistKey("Loved")]!! > 3.0)
        assertEquals(2, p.songs[TasteModel.songKey("A1", "Loved")]!!.repeats)
        assertTrue(p.avoided(TasteModel.artistKey("Meh")))
        assertFalse(p.avoided(TasteModel.artistKey("Loved")))
    }

    @Test fun aLikeProtectsAnArtistAndASong() {
        val ls = (1..5).map { l("S$it", "Meh", Outcome.SKIP) } + listOf(l("Fav", "Meh", Outcome.SKIP), l("Fav", "Meh", Outcome.SKIP))
        val fav = TasteModel.songKey("Fav", "Meh")
        val p = TasteModel.build(ls, mapOf(fav to "Meh"), now)
        assertFalse(p.avoided(TasteModel.artistKey("Meh")))
        assertFalse(p.burned(fav))
        assertTrue(p.burned(TasteModel.songKey("S1", "Meh")).not())       // one skip is not enough
    }

    @Test fun songSkippedTwiceIsBurned() {
        val p = TasteModel.build(listOf(l("X", "Y", Outcome.SKIP, 1), l("X", "Y", Outcome.SKIP, 3)), emptyMap(), now)
        assertTrue(p.burned(TasteModel.songKey("X", "Y")))
    }

    @Test fun oldListensFade() {
        val fresh = TasteModel.build(listOf(l("A", "Z", Outcome.COMPLETE, 1)), emptyMap(), now)
        val old = TasteModel.build(listOf(l("A", "Z", Outcome.COMPLETE, 200)), emptyMap(), now)
        assertTrue(fresh.artists[TasteModel.artistKey("Z")]!! > 10 * old.artists[TasteModel.artistKey("Z")]!!)
    }

    @Test fun timeOfDayLift() {
        val ls = (1..6).map { l("M$it", "Morning", Outcome.COMPLETE, it, hour = 8) } +
            (1..6).map { l("N$it", "Night", Outcome.COMPLETE, it, hour = 23) }
        val p = TasteModel.build(ls, emptyMap(), now)
        val morning = TasteModel.daypart(8)
        assertTrue(p.partLift(TasteModel.artistKey("Morning"), morning) > 1.3)
        assertTrue(p.partLift(TasteModel.artistKey("Night"), morning) < 0.8)
        val ranked = TasteModel.rerank(listOf("Night", "Morning"), p, morning, java.util.Random(1), jitter = 0.0,
            title = { "new song" }, artist = { it })
        assertEquals(listOf("Morning", "Night"), ranked)
    }

    @Test fun rerankDropsBurnedAndAvoided() {
        val ls = (1..5).map { l("B$it", "Meh", Outcome.SKIP) } + listOf(l("X", "Ok", Outcome.SKIP), l("X", "Ok", Outcome.SKIP, 2))
        val p = TasteModel.build(ls, emptyMap(), now)
        val items = listOf("Meh" to "New", "Ok" to "X", "Ok" to "Other", "Fresh" to "Hit")
        val out = TasteModel.rerank(items, p, 3, java.util.Random(1), title = { it.second }, artist = { it.first })
        assertEquals(setOf("Ok" to "Other", "Fresh" to "Hit"), out.toSet())
    }

    @Test fun steerMutesAfterTwoSkipsAndReseedsAfterThree() {
        val s1 = TasteModel.steer(listOf(l("1", "A", Outcome.COMPLETE), l("2", "B", Outcome.SKIP), l("3", "B", Outcome.SKIP)))
        assertEquals(setOf(TasteModel.artistKey("B")), s1.mutedArtists)
        assertNull(s1.reseedFrom)
        val s2 = TasteModel.steer(listOf(l("1", "A", Outcome.COMPLETE), l("2", "B", Outcome.SKIP), l("3", "C", Outcome.SKIP), l("4", "D", Outcome.SKIP)))
        assertEquals("1", s2.reseedFrom?.title)
        val s3 = TasteModel.steer(listOf(l("2", "B", Outcome.SKIP), l("3", "B", Outcome.SKIP), l("4", "B", Outcome.COMPLETE)))
        assertTrue(s3.mutedArtists.isEmpty())                              // finishing one forgives them
    }

    @Test fun digestNamesLovesAndSkips() {
        val ls = (1..3).map { l("A1", "Loved", Outcome.COMPLETE, it) } + (1..5).map { l("B$it", "Meh", Outcome.SKIP) }
        val d = TasteModel.digest(TasteModel.build(ls, emptyMap(), now), 3)
        assertTrue(d, d.contains("Loved"))
        assertTrue(d, d.contains("avoid): Meh"))
        assertEquals("", TasteModel.digest(TasteModel.EMPTY, 0))
    }
}
