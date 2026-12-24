package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListPickTest {
    @Test fun `all the singers that were named`() {
        assertEquals(listOf("عمرو دياب", "تامر حسني", "تامر عاشور", "محمد حماقي"), ListPick.singers("عمرو دياب، تامر حسني, تامر عاشور ومحمد حماقي"))
        assertEquals(listOf("Wust El Balad"), ListPick.singers("Wust El Balad"))
        assertEquals(1, ListPick.singers("Amr Diab, عمرو دياب").size)
        assertTrue(ListPick.singers("").isEmpty())
    }

    @Test fun `singers take turns`() {
        assertEquals(listOf(1, 10, 2, 11, 3), ListPick.turns(listOf(listOf(1, 2, 3, 4), listOf(10, 11)), 5) { it })
        assertEquals(listOf(1, 2), ListPick.turns(listOf(listOf(1), listOf(1, 2)), 9) { it })
    }

    @Test fun `the singer is found in a messy title`() {
        assertTrue(ListPick.names("ضى - محمد منير (من فيلم ضى)", "محمد منير"))
        assertTrue(!ListPick.names("محمد منيرة", "محمد منير"))
    }

    @Test fun `two lists of one name become one, and no song is lost`() {
        val (keep, gone) = ListPick.merge(listOf(Playlist("a", "طرب", listOf("9")), Playlist("b", "طرب", listOf("1", "2"))))!!
        assertEquals("b", keep.id); assertEquals(listOf("1", "2", "9"), keep.songIds); assertEquals(listOf("a"), gone.map { it.id })
        assertNull(ListPick.merge(listOf(Playlist("a", "x"))))
    }
}
