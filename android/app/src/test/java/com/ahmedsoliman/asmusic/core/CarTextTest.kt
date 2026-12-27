package com.ahmedsoliman.asmusic.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CarTextTest {
    @Before fun on() { Tr.arabic = true }
    @After fun off() { Tr.arabic = false }

    private fun ar(t: String, a: String) = CarText.title(t, a, true)
    private fun en(t: String, a: String) = CarText.title(t, a, false)

    /** The three rows of the user's own car photo (2026-12-27). */
    @Test fun `the rows of the photo`() {
        assertEquals("اتنين مجانين", ar("اتنين مجانين تامر حسني و ياسمينا العبد Etneen Magneen Tamer Hosny (feat. Yasmina El Abd Tamer Hosny)", "Tamer Hosny"))
        assertEquals("الكلام كله عادي تعالي", ar("الكلام كله عادي تعالي", "Ramy Sabry"))
        assertEquals("كفاياك أعذار", ar("Tamer Hosny Kefaiak a'azar تامر حسني كفاياك أعذار ڤيديو", "Tamer Hosny"))
        assertEquals("تامر حسني", CarText.singer("Tamer Hosny"))
    }

    @Test fun `english side when the app is english`() {
        assertEquals("Kefaiak a'azar", en("Tamer Hosny Kefaiak a'azar تامر حسني كفاياك أعذار ڤيديو", "Tamer Hosny"))
        assertEquals("Tamally Maak", en("Amr Diab - Tamally Maak | عمرو دياب - تملي معاك (Official Video)", "Amr Diab"))
    }

    @Test fun `separators and junk`() {
        assertEquals("تملي معاك", ar("Amr Diab - Tamally Maak | عمرو دياب - تملي معاك (Official Video)", "Amr Diab"))
        assertEquals("تملي معاك", ar("عمرو دياب - تملي معاك فيديو كليب حصريا", "عمرو دياب"))
        assertEquals("Ya Ana Ya La", ar("Ya Ana Ya La | Official Lyrics Video 4K", "Elissa"))
        assertEquals("نور العين (Remix)", ar("نور العين (Remix) [HD]", "Amr Diab"))
    }

    @Test fun `clean titles stay as they are`() {
        for ((t, a) in listOf(
            "سيرة الحب" to "أم كلثوم", "Ah W Noss" to "Nancy Ajram", "كلمات" to "ماجدة الرومي", "يا وردة" to "وردة",
            "وردة" to "وردة", "Ex حبيبي" to "ويجز", "3 دقات" to "Abu", "الأغنية" to "x", "Video Games" to "Lana Del Rey",
            "ليلة خميس" to "محمد عبده", "أنا وانت" to "Tamer Hosny"
        )) assertEquals(t, ar(t, a))
    }

    @Test fun `a title that is only noise keeps its words`() {
        assertEquals("Official Video", ar("Official Video", "Someone"))
        assertEquals("تامر حسني", ar("تامر حسني", "Tamer Hosny"))
    }

    @Test fun `singers in the language of the app`() {
        assertEquals("", CarText.singer("AS Music"))
        assertEquals("عمرو دياب، Someone New", CarText.singer("Amr Diab, Someone New"))
        Tr.arabic = false
        assertEquals("Amr Diab, Someone New", CarText.singer("Amr Diab, Someone New"))
    }

    @Test fun `a tapped row knows its folder`() {
        val id = CarIds.item("as_ar_Oka & Ortega: live", "stream:quran:7:114")
        assertEquals("as_ar_Oka & Ortega: live" to "stream:quran:7:114", CarIds.split(id))
        assertNull(CarIds.split("tamally"))
        assertNull(CarIds.split("in:99:short"))
        assertEquals("as_top" to true, CarIds.whole(CarIds.mix("as_top")))
        assertEquals("as_st_drive" to false, CarIds.whole(CarIds.play("as_st_drive")))
    }

    @Test fun `known reciters first`() {
        assertTrue(CarIds.reciterRank("محمود خليل الحصري") < CarIds.reciterRank("ماهر المعيقلي"))
        assertTrue(CarIds.reciterRank("مشاري العفاسي") < CarIds.reciterRank("إبراهيم الأخضر"))
    }
}
