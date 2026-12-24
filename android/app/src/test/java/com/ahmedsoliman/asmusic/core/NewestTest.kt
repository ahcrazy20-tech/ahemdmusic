package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.Newest.Drop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The lists are what iTunes answered on 2026-12-24. */
class NewestTest {
    private fun d(date: String, artist: String, title: String, lead: Boolean = true, album: String = "$title - Single", no: Int = 1, of: Int = 1) =
        Drop(title, artist, album, date, no, of, lead)
    private fun top(vararg l: Drop) = Newest.pick(l.toList(), "2026-12-24", true).map { it.shortTitle }

    @Test fun `machine-made remixes are not a singer's new song`() = assertEquals(
        listOf("Etneen Magnen", "Et7ama Feya"),
        top(
            d("2026-08-05", "Tamer Hosny", "Et7ama Feya"), d("2026-11-30", "Tamer Hosny", "Ya Baaeed (Acoustic Remix) [feat. Hak Camel]"),
            d("2026-10-28", "Tamer Hosny", "Kol Al Lahgat (House Remix) [feat. Hak Camel]"), d("2026-10-16", "Tamer Hosny & Yasmina El-Abd", "Etneen Magnen")
        )
    )

    @Test fun `concerts and namesakes are left out, real duets stay`() {
        assertEquals(listOf("بحكيلك"), top(
            d("2026-11-08", "Ramy Sabry", "اسمعيني (Live)"), d("2026-12-10", "Ramy Sabry", "يمكن خير", album = "حفلة 20 سنة رامي صبري"), d("2026-05-01", "Ramy Sabry", "بحكيلك")
        ))
        assertEquals(listOf("Betmoun"), top(d("2026-12-13", "Eduardo Corea & Elissa", "Te Vas y No Volveras", lead = false), d("2026-06-01", "Elissa", "Betmoun")))
        assertEquals(listOf("Madri Khyal Wmar"), top(d("2026-12-20", "Ahlam", "Последняя Любовь"), d("2026-12-08", "Ahlam", "Madri Khyal Wmar")))
        assertEquals(listOf("ليله ورا ليله", "Bezaf"), top(d("2026-04-07", "Saad Lamjarred", "Bezaf"), d("2026-07-01", "Ramy Gamal & Saad Lamjarred", "ليله ورا ليله", lead = false)))
    }

    @Test fun `not out yet, albums, dates`() {
        assertEquals(listOf("Now"), top(d("2027-01-05", "Wegz", "Later"), d("2026-12-14", "Wegz", "Now (feat. X)")))
        val a = listOf(d("2026-07-20", "Tamer Ashour", "Gada3", album = "Merayt El Hob", no = 2, of = 5), d("2026-07-20", "Tamer Ashour", "Nzelt", album = "Merayt El Hob", no = 1, of = 5), d("2026-09-01", "Tamer Ashour", "Solo"))
        assertEquals(listOf("Nzelt", "Gada3"), Newest.album(Newest.pick(a, "2026-12-24", true)).map { it.title })
        assertEquals("20/7/2026", a[0].day)
    }

    @Test fun `singer in a question`() {
        assertEquals("تامر عاشور", Newest.singerIn("هو تامر عاشور نزل ألبوم السنة دي؟"))
        assertNull(Newest.singerIn("مين أحسن مطرب في مصر؟"))
    }
}
