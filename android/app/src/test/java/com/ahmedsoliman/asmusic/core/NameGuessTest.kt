package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NameGuessTest {
    @Test fun `known names are left alone`() {
        assertNull(NameGuess.near("عمرو دياب", emptyList()))
        assertNull(NameGuess.near("Amr Diab", emptyList()))
        assertNull(NameGuess.near("فرقة مجهولة جدا", listOf("Amr Diab")))
        assertTrue(NameGuess.known("أحمد سعد", emptyList()))
    }

    @Test fun `one letter off a singer of theirs is fixed, anybody else is asked about`() {
        assertEquals("عمرو دياب", NameGuess.near("عمر دياب", listOf("Amr Diab"))!!.fixed)
        val g = NameGuess.near("عمر دياب", emptyList())!!
        assertNull(g.fixed); assertEquals("عمرو دياب", g.ask.first())
        assertEquals("تامر عاشور", NameGuess.near("تامر عشور", emptyList())!!.ask.first())
    }

    @Test fun `a singer in two alphabets is one person`() {
        assertEquals(NameGuess.person("Tamer Ashour"), NameGuess.person("تامر عاشور"))
    }

    @Test fun `the answer to did you mean`() {
        val o = listOf("تامر حسني", "تامر عاشور", "تامر عشري")
        assertEquals(0, NameGuess.pick("الأول", o)); assertEquals(1, NameGuess.pick("التاني.", o)); assertEquals(2, NameGuess.pick("تالت واحد", o))
        assertEquals(0, NameGuess.pick("حسني", o)); assertEquals(1, NameGuess.pick("قصدي تامر عاشور", o))
        assertEquals(-1, NameGuess.pick("تامر", o)); assertEquals(-1, NameGuess.pick("وقف", o))
        assertEquals(-1, NameGuess.pick("التالت", o.take(2)))
        assertEquals(1, NameGuess.pick("بتاعة عمرو دياب", listOf("حبيبي · Tamer Hosny", "حبيبي · Amr Diab")))
    }

    @Test fun learnsFromTheAnswer() {
        val notes = listOf("بحب الأغاني القديمة", NameGuess.lesson("عمر دياب", "عمرو دياب"), NameGuess.lesson("مروان", "مروان"))
        assertEquals("عمرو دياب", NameGuess.learned("عمر دياب", notes))
        assertEquals("said it was right", "مروان", NameGuess.learned("مروان", notes))
        assertEquals(null, NameGuess.learned("تامر عاشور", notes))
        assertEquals("the newest answer counts", "X", NameGuess.learned("عمر دياب", notes + NameGuess.lesson("عمر دياب", "X")))
    }
}
