package com.ahmedsoliman.asmusic.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class TrTest {
    @Before fun on() {
        Tr.reset()
        Tr.arabic = true
        Tr.source = {
            sequenceOf(
                "Home|الرئيسية", "{} songs|{} أغنية", "Removed {}|اتشال {}",
                "Removed {} duplicate files|اتمسح {} ملف مكرر", "Finding {}…|بدور على {}…",
                "the starter pack|باقة البداية", "{} min|{} دقيقة", "Saved|اتحفظت", "Try again|جرب تاني",
                "{} new|{} جديد", "{} updated|{} اتحدثت"
            )
        }
    }
    @After fun off() { Tr.arabic = false; Tr.source = { emptySequence() }; Tr.reset() }

    @Test fun `exact and templates`() {
        assertEquals("الرئيسية", tr("Home"))
        assertEquals(" الرئيسية", tr(" Home"))
        assertEquals("12 أغنية", tr("12 songs"))
        assertEquals("اتمسح 3 ملف مكرر", tr("Removed 3 duplicate files"))
        assertEquals("اتشال server", tr("Removed server"))
    }

    @Test fun `joined parts are translated one by one`() {
        assertEquals("12 أغنية · 40 دقيقة", tr("12 songs · 40 min"))
        assertEquals("Amr Diab · 3 أغنية", tr("Amr Diab · 3 songs"))
        assertEquals("اتحفظت. جرب تاني", tr("Saved. Try again"))
        assertEquals("2 جديد، 5 اتحدثت", tr("2 new, 5 updated"))
    }

    @Test fun `our own words inside a sentence are translated, names are not`() {
        assertEquals("بدور على باقة البداية…", tr("Finding the starter pack…"))
        assertEquals("بدور على Home…", tr("Finding Home…"))
    }

    @Test fun `unknown, Arabic and English mode stay as they are`() {
        assertEquals("Something nobody translated", tr("Something nobody translated"))
        assertEquals("تملي معاك", tr("تملي معاك"))
        assertEquals("3:41", tr("3:41"))
        Tr.arabic = false
        assertEquals("Home", tr("Home"))
    }

    /** Every line of the real dictionary has both sides and the same number of `{}`. */
    @Test fun `the shipped dictionary is well formed`() {
        val f = listOf("src/main/res/raw/ar.txt", "app/src/main/res/raw/ar.txt").map(::File).first { it.exists() }
        val seen = HashSet<String>()
        f.readLines().filter { it.isNotBlank() }.forEach { l ->
            val p = l.split('|')
            assertEquals(l, 2, p.size)
            assertTrue(l, p[0].isNotBlank() && p[1].isNotBlank())
            assertEquals(l, p[0].split("{}").size, p[1].split("{}").size)
            assertTrue("twice: $l", seen.add(p[0]))
        }
    }
}
