package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryFindTest {
    private val lib = listOf(
        "Tamally Maak" to "Amr Diab", "Amr Diab - Nour El Ain (Official Video)" to "AS Music", "نسيني الدنيا" to "راغب علامة",
        "Habibi" to "Tamer Hosny", "Blinding Lights" to "The Weeknd"
    )
    private fun f(q: String) = LibraryFind.find(q, lib, { it.first }, { it.second })?.first

    @Test fun `finds a song across the two alphabets`() {
        assertEquals("Tamally Maak", f("عمرو دياب تملي معاك"))
        assertEquals("Tamally Maak", f("اغنية لعمرو دياب تملي معاك"))
        assertEquals("Tamally Maak", f("تملي معاك"))
        assertEquals("نسيني الدنيا", f("ragheb alama nasini el donya"))
        assertEquals("Amr Diab - Nour El Ain (Official Video)", f("نور العين"))
        assertEquals("Blinding Lights", f("blinding lights"))
    }

    @Test fun `a singer alone or another song is not a match`() {
        assertNull(f("عمرو دياب"))
        assertNull(f("عمرو دياب قمرين"))
        assertNull(f("تملي"  + " حماقي"))
        assertNull(f(""))
    }
}
