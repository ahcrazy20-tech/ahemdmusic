package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.CommandWords.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class CommandWordsTest {
    @Test fun dialectRequests() {
        assertEquals(Kind.NEXT, p("يا طرب فوتها").kind)
        assertEquals(Kind.PREVIOUS, p("اللي قبل دي").kind)
        assertEquals("calm, relaxed, soft", p("أبغى شي رايق").mood)
        assertEquals("", p("أبغى شي رايق").artist)
        assertEquals("محمد عبده", p("يا طرب حط لي محمد عبده").query)
        assertEquals("عمرو دياب", p("عايزة أسمع عمرو دياب").query)
    }

    private fun p(s: String) = CommandWords.parse(s)

    @Test fun `a song by name is a search for just the name`() {
        val c = p("عايزك تشغل لي أغنية لعمرو دياب تملي معاك")
        assertEquals(Kind.SEARCH, c.kind)
        assertEquals("لعمرو دياب تملي معاك", c.query)
        assertEquals("تملي معاك", p("شغل تملي معاك").query)
        // "حب" inside a word is not the romantic mood
        assertEquals("حبيبي يا نور العين", p("شغّل حبيبي يا نور العين").query)
        assertEquals("amr diab", p("Play some Amr Diab songs").query)
    }

    @Test fun `moods and eras`() {
        assertEquals("calm, relaxed, soft", p("شغل حاجة هادية").mood)
        assertEquals("energetic, upbeat, workout", p("play something upbeat").mood)
        val c = p("أغاني عمرو دياب القديمة")
        assertEquals("old" to "عمرو دياب", c.era to c.artist)
    }

    @Test fun `player buttons`() {
        assertEquals(Kind.NEXT, p("اللي بعدها").kind)
        assertEquals(Kind.PAUSE, p("وقف").kind)
        assertEquals(Kind.RESUME, p("كمل").kind)
        assertEquals(Kind.FAVOURITES, p("شغل المفضلة").kind)
        assertEquals(Kind.SHUFFLE, p("شغل أغاني").kind)
    }

    @Test fun `the full stop of the speech service is not part of the name`() {
        assertEquals("عمرو دياب", CommandWords.parse("شغل لي عمرو دياب.").query)
        assertEquals("عمرو دياب", CommandWords.parse("شغلي عمرو دياب؟").query)
    }
}
