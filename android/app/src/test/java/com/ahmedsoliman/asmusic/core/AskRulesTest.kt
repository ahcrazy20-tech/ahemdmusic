package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.AskRules.Ask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AskRulesTest {
    private fun p(s: String) = AskRules.parse(s)

    @Test fun `sleep timer in both languages`() {
        assertEquals(Ask.Sleep(30), p("وقف بعد نص ساعة"))
        assertEquals(Ask.Sleep(45), p("اقفل المزيكا بعد ٤٥ دقيقة"))
        assertEquals(Ask.Sleep(75), p("وقف بعد ساعة وربع"))
        assertEquals(Ask.Sleep(120), p("أنا هنام، اقفل بعد ساعتين"))
        assertEquals(Ask.Sleep(20), p("stop after 20 minutes"))
        assertEquals(Ask.SleepEndOfSong, p("وقف لما الأغنية تخلص"))
        assertEquals(Ask.SleepOff, p("الغي المؤقت"))
    }

    @Test fun `downloading`() {
        assertEquals(Ask.SaveCurrent, p("حملها"))
        assertEquals(Ask.SaveCurrent, p("حمل الأغنية دي"))
        assertEquals(Ask.SaveCurrent, p("download this"))
        assertEquals(Ask.Download("تملي معاك"), p("حمل تملي معاك"))
        assertEquals(Ask.Download("amr diab"), p("Download Amr Diab"))
    }

    @Test fun `playlists, the current song and taste`() {
        assertEquals(Ask.MakePlaylist("اغاني حزينه"), p("اعمل قايمة فيها أغاني حزينة"))
        assertEquals(Ask.MakePlaylist("the gym"), p("make a playlist for the gym"))
        assertEquals(Ask.WhatIsThis, p("إيه اسم الأغنية دي؟"))
        assertEquals(Ask.WhatIsThis, p("what's playing"))
        assertEquals(Ask.Similar, p("شغل حاجة زي دي"))
        assertEquals(Ask.MyTaste, p("إيه ذوقي؟"))
    }

    @Test fun `questions`() {
        assertTrue(p("مين أحسن مطرب في السبعينات؟") is Ask.Question)
        assertTrue(p("tell me about Umm Kulthum") is Ask.Question)
    }

    @Test fun `everything else is a play command`() {
        for (s in listOf("شغل عمرو دياب", "حاجة هادية", "اللي بعدها", "وقف", "play something upbeat", "أغاني قديمة", "")) {
            assertEquals(s, Ask.Command, p(s))
        }
        assertNull(AskRules.minutes("شغل حاجه"))
    }
}
