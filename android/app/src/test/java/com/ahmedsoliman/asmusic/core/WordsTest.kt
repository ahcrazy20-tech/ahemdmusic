package com.ahmedsoliman.asmusic.core

import org.junit.Assert.*
import org.junit.Test

class WordsTest {
    private fun line(at: Long, t: String) = Lyrics.Line(at, t)

    @Test fun `spelling differences are the same word`() {
        assertEquals(WordMatch.fold("أحلى"), WordMatch.fold("احلي"))
        assertEquals("قمر", WordMatch.clean("«قَمَر»،"))
        assertTrue(WordMatch.alike(WordMatch.fold("حبيبي"), WordMatch.fold("حبيبى")) > 0.9f)
        assertTrue(WordMatch.alike(WordMatch.fold("حبيبي"), WordMatch.fold("القطار")) < 0.4f)
    }

    @Test fun `only arabic sheets are followed`() {
        assertTrue(WordSheet.arabic(listOf(line(0, "يا طير يا طاير على اطراف الدنيا"))))
        assertFalse(WordSheet.arabic(listOf(line(0, "one two three four five six seven"))))
    }

    /** Eight made-up words, one a second, from 10 s on. */
    private val sheet = listOf(line(9_000, "واحد اتنين تلاته اربعه"), line(13_000, "خمسه سته سبعه تمنيه"))
    private fun heard(sure: Float) = { w: List<String> -> WordEar.Found(LongArray(w.size) { 10_000L + it * 1000 }, sure, emptyList(), emptyMap()) }

    // a word lights up a tenth of a second early, which looks right to the eye
    @Test fun `each word gets its time and a wrong song is refused`() {
        val t = WordSheet.time(sheet, heard(0.8f))!!
        assertEquals(2, t.size)
        assertEquals(listOf(9_900L, 10_900L, 11_900L, 12_900L), t[0].words)
        assertEquals(13_900L, t[1].words[0]); assertEquals(t[1].atMs, t[1].words[0])
        assertNull(WordSheet.time(sheet, heard(0.1f)))
    }

    @Test fun `words fill one after the other`() {
        val l = WordSheet.time(sheet, heard(0.8f))!![0]
        assertEquals(0f, WordSheet.lit(l, 9_000, null), 0f)
        assertEquals(1.5f, WordSheet.lit(l, 11_400, null), 0.01f)
        assertEquals(4f, WordSheet.lit(l, 20_000, null), 0f)
        // without times of its own a line is spread over the time until the next
        val plain = line(1000, "واحد اتنين تلاته")
        val half = WordSheet.lit(plain, 3000, 5000)
        assertTrue("$half", half > 1f && half < 2f); assertEquals(3f, WordSheet.lit(plain, 5000, 5000), 0.01f)
    }

    @Test fun `saved and read back the same`() {
        val t = WordSheet.time(sheet, heard(0.8f))!!
        val file = WordSheet.write(t, "the sheet")
        assertTrue(WordSheet.belongs(file, "the sheet")); assertFalse(WordSheet.belongs(file, "an edited sheet"))
        val row = file.lines()[1]
        val back = WordSheet.read(t[0].atMs, row.substringAfter(']'))
        assertEquals(t[0].words, back.words); assertEquals(t[0].text, back.text)
        assertEquals("no times here", WordSheet.read(5, " no times here ").text)
        assertEquals(t[0].words.map { it - 500 }, t[0].moved(-500).words)
    }
}
