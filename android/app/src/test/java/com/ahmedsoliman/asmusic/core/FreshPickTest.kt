package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreshPickTest {

    data class S(val title: String, val artist: String = "Tamer Ashour", val vid: String = "")

    private val key: (S) -> DupMatch.Item = { DupMatch.Item("", it.title, it.artist, it.vid.ifBlank { null }) }

    private fun songs(from: Int, to: Int) = (from until to).map { S("Song number $it", vid = "v$it") }

    @Test fun takesTheFirstNWhenNothingIsOwned() {
        val r = FreshPick.fromList(3, songs(0, 10), { false }, key)
        assertEquals(listOf("v0", "v1", "v2"), r.picked.map { it.vid })
        assertEquals(0, r.skippedOwned)
        assertFalse(r.exhausted)
    }

    @Test fun skipsOwnedAndMovesToTheNext() {
        val owned = setOf("v0", "v1", "v3")
        val r = FreshPick.fromList(3, songs(0, 10), { it.vid in owned }, key)
        assertEquals(listOf("v2", "v4", "v5"), r.picked.map { it.vid })
        assertEquals(3, r.skippedOwned)
    }

    @Test fun secondTapOnTop25GetsTheNext25() {
        // the person already downloaded the first 25 top songs
        val owned = (0 until 25).map { "v$it" }.toSet()
        var pagesAsked = 0
        val r = FreshPick.pick(25, { it.vid in owned }, key) { p -> pagesAsked++; songs(p * 25, p * 25 + 25) }
        assertEquals((25 until 50).map { "v$it" }, r.picked.map { it.vid })
        assertEquals(25, r.skippedOwned)
        assertEquals(2, pagesAsked)
        assertFalse(r.exhausted)
    }

    @Test fun reportsExhaustedWhenEverythingIsOwned() {
        val all = songs(0, 30)
        val r = FreshPick.pick(25, { true }, key) { p -> if (p == 0) all.take(25) else if (p == 1) all.drop(25) else emptyList() }
        assertTrue(r.picked.isEmpty())
        assertTrue(r.exhausted)
        assertEquals(30, r.skippedOwned)
    }

    @Test fun repeatedPagesCountAsExhausted() {
        // some sources ignore the page number and return the same list again
        val r = FreshPick.pick(5, { it.vid in setOf("v0", "v1") }, key) { songs(0, 4) }
        assertEquals(listOf("v2", "v3"), r.picked.map { it.vid })
        assertTrue(r.exhausted)
    }

    @Test fun twoUploadsOfOneSongInTheListAreTakenOnce() {
        val list = listOf(
            S("Habbek Rezk (Official Video)", vid = "a"),
            S("Habbek Rezk | Lyrics", vid = "b"),
            S("Shabah El Nas", vid = "c")
        )
        val r = FreshPick.fromList(5, list, { false }, key)
        assertEquals(listOf("a", "c"), r.picked.map { it.vid })
    }

    @Test fun ownedCheckUsesBroadMatching() {
        val library = DupMatch.Index(listOf(DupMatch.Item("1", "حبك رزق", "تامر عاشور")))
        val list = listOf(S("Habbek Rezk", vid = "x"), S("Shabah El Nas", vid = "y"))
        val r = FreshPick.fromList(1, list, { library.find(key(it)) != null }, key)
        assertEquals(listOf("y"), r.picked.map { it.vid })
    }

    @Test fun stopsAtMaxPages() {
        var asked = 0
        val r = FreshPick.pick(10, { true }, key, maxPages = 3) { p -> asked++; songs(p * 5, p * 5 + 5) }
        assertEquals(3, asked)
        assertTrue(r.exhausted)
    }
}
