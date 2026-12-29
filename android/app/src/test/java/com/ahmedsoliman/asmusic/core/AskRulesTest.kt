package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.AskRules.Ask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AskRulesTest {
    @Test fun dialectAndCombinedDurations() {
        assertEquals(Ask.Sleep(75), p("طفي بعد ساعة و١٥ دقيقة"))
        assertEquals(Ask.Sleep(130), p("وقف بعد ساعتين و ١٠ دقايق"))
        assertEquals(Ask.Sleep(30), p("سكر بعد نصف ساعة"))
        assertEquals(Ask.Sleep(90), p("اقفل بعد ساعة و نص"))
        assertEquals(Ask.Sleep(85), p("stop after 1 hour and 25 minutes"))
        assertEquals(Ask.WhatIsThis, p("وش اسم هالأغنية؟"))
        assertEquals(Ask.Similar, p("أبي شي مثل هذي"))
    }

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
        assertEquals(Ask.SaveCurrent(), p("حملها"))
        assertEquals(Ask.SaveCurrent(), p("حمل الأغنية دي"))
        assertEquals(Ask.SaveCurrent(), p("download this"))
        assertEquals(Ask.Download("تملي معاك"), p("حمل تملي معاك"))
        assertEquals(Ask.Download("amr diab"), p("Download Amr Diab"))
    }

    @Test fun `downloading with conditions`() {
        val checkAndPlay = AskRules.How(check = true, play = true)
        // word for word what was said to the app
        assertEquals(Ask.SaveCurrent(checkAndPlay), p("طيب حملها على في المكتبه بس شوف لو لو في اغنيه شبهها موجوده قول لي وما تحملهاش وراح شغلها من المكتبه"))
        assertEquals(Ask.SaveCurrent(checkAndPlay), p("شوف لو موجودة عندي شغلها ولو مش موجودة حملها"))
        assertEquals(Ask.SaveCurrent(AskRules.How(check = true)), p("ممكن تحملها لو مش عندي"))
        assertEquals(Ask.SaveCurrent(AskRules.How(anyway = true)), p("نزلها برضه"))
        assertEquals(Ask.SaveCurrent(checkAndPlay), p("ok, download it but if I already have it play that"))
        assertEquals(Ask.Download("تملي معاك", AskRules.How(check = true)), p("حمل تملي معاك بس شوف لو موجودة الأول"))
        assertEquals(Ask.Download("تملي معاك", AskRules.How(play = true)), p("حمل أغنية تملي معاك وشغلها"))
        assertEquals(Ask.Download("it ain't me"), p("download it ain't me"))
        assertEquals(Ask.Similar, p("نزل حاجة زي دي"))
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
