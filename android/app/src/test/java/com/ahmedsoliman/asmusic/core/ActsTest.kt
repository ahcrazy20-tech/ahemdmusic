package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.Acts.Act
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActsTest {
    private fun l(s: String) = Acts.local(s)

    @Test fun `sound and player`() {
        assertEquals(Act("volume", value = "up"), l("علّي الصوت شوية"))
        assertEquals(Act("volume", value = "down"), l("ممكن توطي الصوت؟"))
        assertEquals(Act("volume", n = 40.0), l("خلي الصوت على ٤٠"))
        assertEquals(Act("eq", value = "BASS"), l("زوّد البيز"))
        assertEquals(Act("repeat", value = "one"), l("كرر الأغنية دي"))
        assertEquals(Act("repeat", value = "off"), l("وقف التكرار"))
        assertEquals(Act("seek", value = "by", n = 30.0), l("قدّم 30 ثانية"))
        assertEquals(Act("seek", value = "by", n = -60.0), l("رجع دقيقة"))
        assertEquals(Act("pause"), l("وقف"))
        assertEquals(Act("next"), l("اللي بعدها"))
        assertEquals(Act("sleep", n = 30.0), l("اقفل بعد نص ساعة"))
        assertEquals(Act("karaoke"), l("شيل صوت المطرب"))
    }

    @Test fun `songs by how they sound`() {
        assertEquals(Act("play_sound", value = "calm"), l("شغل حاجة هادية"))
        assertEquals(Act("play_sound", value = "calm"), l("شغّل لي أغاني رايقة"))
        assertEquals(Act("play_sound", value = "lively"), l("هات حاجة فرفشة"))
        assertEquals(Act("play_sound", value = "run"), l("شغل أغاني للجري"))
        assertEquals(Act("play_sound", value = "like"), l("شغل حاجة من عندي زي دي"))
        assertEquals(Act("play_sound", value = "lively"), l("play something upbeat"))
        // these may be names of songs, so they are not settled here
        assertNull(l("شغل هادي"))
        assertNull(l("play calm"))
    }

    @Test fun `lists, favourites, singers`() {
        assertEquals(Act("like"), l("ضيفها في المفضلة"))
        assertEquals(Act("like", on = false), l("شيلها من المفضلة"))
        assertEquals(Act("playlist_add", list = "السواقه"), l("ضيف الأغنية دي في قايمة السواقة"))
        assertEquals(Act("play_playlist", list = "الجيم"), l("شغل قايمة الجيم"))
        assertEquals(Act("playlist_delete", list = "الجيم"), l("امسح قايمة الجيم"))
        assertEquals(Act("queue_next", song = "تملي معاك"), l("شغل تملي معاك بعد دي"))
        assertEquals(Act("follow", artist = "شيرين"), l("تابع شيرين"))
        assertEquals(Act("quran", value = "الكهف", artist = "المنشاوي"), l("شغل سورة الكهف بصوت المنشاوي"))
    }

    @Test fun `the newest song is asked for by date, not by the word`() {
        val tamer = Act("play_latest", artist = "تامر عاشور")
        for (s in listOf("شغل لي اخر اغنيه. لتامر عاشور مثلا.", "شغّل آخر أغنية لتامر عاشور", "قول له شغل لي اخر اغنيه لتامر عاشور", "عايز أحدث أغنية نزلت لتامر عاشور",
            "آخر أغنية تامر عاشور", "شغل أغنية تامر عاشور الجديدة", "هاتلي اخر حاجه عملها تامر عاشور"))
            assertEquals(s, tamer, l(s))
        assertEquals(Act("play_latest", artist = "لطيفه"), l("شغل اخر اغنيه للطيفه"))
        assertEquals(Act("play_latest", artist = "عمرو دياب", value = "album"), l("شغل اخر البوم لعمرو دياب"))
        assertEquals(Act("play_latest", artist = "شيرين", value = "all"), l("شغل احدث اغاني شيرين"))
        assertEquals(Act("play_latest", artist = "amr diab"), l("play the latest song by Amr Diab"))
        assertEquals(Act("play_latest", artist = "amr diab"), l("play Amr Diab's latest song"))
        assertNull(l("شغل اخر الليل"))
        assertEquals(Act("latest_info", artist = "تامر عاشور"), l("إيه آخر أغنية نزلت لتامر عاشور؟"))
        assertEquals(Act("latest_info", artist = "تامر عاشور"), l("آخر أغنية لتامر عاشور إيه؟"))
        assertEquals(Act("download_latest", artist = "تامر عاشور"), l("حمل آخر أغنية لتامر عاشور"))
    }

    @Test fun `pages and settings`() {
        assertEquals(Act("open", value = "settings"), l("افتح الإعدادات"))
        assertEquals(Act("open", value = "downloads"), l("وديني على التحميلات"))
        assertEquals(Act("theme", value = "dark"), l("خلي الوضع غامق"))
        assertEquals(Act("language", value = "en"), l("خلي اللغة انجليزي"))
        assertEquals(Act("undo"), l("رجّعها"))
    }

    @Test fun `songs and questions are not orders`() {
        for (s in listOf("شغل عمرو دياب", "تملي معاك", "افتح قلبك", "حمل تملي معاك", "مين أحسن مطرب؟", "play stop crying your heart out", "وقف الزمن يا حبيبي شوية", "شغل حاجة حزينة"))
            assertNull(s, l(s))
    }

    @Test fun `several requests in one sentence`() {
        val (first, rest) = Acts.several("شغل عمرو دياب، وعلّي البيز، واقفل بعد نص ساعة")!!
        assertEquals("شغل عمرو دياب", first)
        assertEquals(listOf(Act("eq", value = "BASS"), Act("sleep", n = 30.0)), rest)
        assertEquals(listOf("شغل عمرو دياب وعلي الحجار"), Acts.split("شغل عمرو دياب وعلي الحجار"))
        assertEquals(listOf(Act("repeat", value = "one")), Acts.several("turn up the bass and repeat this song")!!.second)
        // one request with a condition, and one the words can't settle
        assertNull(Acts.several("طيب حملها على في المكتبه بس شوف لو لو في اغنيه شبهها موجوده قول لي وما تحملهاش وراح شغلها من المكتبه"))
        assertNull(Acts.several("شغل عمرو دياب وخلي الجو هادي كده"))
    }

    @Test fun `yes, no, goodbye`() {
        assertEquals(true, Acts.answer("أيوه"))
        assertEquals(true, Acts.answer("yes"))
        assertEquals(false, Acts.answer("لا خلاص"))
        assertEquals(true, Acts.answer("أيوه، امسح"))
        assertEquals(false, Acts.answer("لأ، سيبها"))
        assertNull(Acts.answer("تمام شغل عمرو دياب"))
        assertNull(Acts.answer("شغل عمرو دياب"))
        assertTrue(Acts.isBye("خلاص شكرا"))
        assertFalse(Acts.isBye("شغل خلاص سماح"))
    }

    @Test fun `the plan of the AI is checked`() {
        val got = Acts.fromJson(
            "```json\n{\"actions\":[{\"do\":\"play\",\"artist\":\"عمرو دياب\"},{\"do\":\"format_phone\"},{\"do\":\"sleep\",\"n\":30},{\"do\":\"shuffle\",\"on\":false}]}\n```"
        )
        assertEquals(listOf(Act("play", artist = "عمرو دياب"), Act("sleep", n = 30.0), Act("shuffle", on = false)), got)
        assertNull(Acts.fromJson("sure, done!"))
        assertTrue(Acts.needsYes(Act("delete_song")) && !Acts.needsYes(Act("pause")))
    }

    @Test fun `the AI may ask back with full requests to choose from`() {
        val a = Acts.fromJson("""{"actions":[{"do":"clarify","value":"تقصد إيه؟","options":["شغل حبيبي","حمل حبيبي",""]}]}""")!!.single()
        assertEquals(listOf("شغل حبيبي", "حمل حبيبي"), a.options)
    }

    @Test fun aboutTheSong() {
        fun info(s: String) = Acts.local(s)?.takeIf { it.name == "song_info" }?.value
        assertEquals("composer", info("مين ملحن الأغنية دي؟"))
        assertEquals("composer", info("مين اللي لحن الأغنية دي"))
        assertEquals("composer", info("الأغنية دي ألحان مين؟"))
        assertEquals("writer", info("مين كتب الأغنية دي"))
        assertEquals("writer", info("كلمات مين؟"))
        assertEquals("arranger", info("الأغنية دي توزيع مين"))
        assertEquals("meaning", info("الأغنية دي بتتكلم عن إيه؟"))
        assertEquals("meaning", info("what is this song about?"))
        assertEquals("date", info("الأغنية دي نزلت إمتى"))
        assertEquals("all", info("معلومات عن الأغنية دي"))
        assertEquals("composer", info("who composed this song?"))
    }

    @Test fun songsOfAComposer() {
        assertEquals(Act("play_credits", artist = "عمرو مصطفي", value = "composer"), Acts.local("شغل أغاني ألحان عمرو مصطفى"))
        assertEquals(Act("play_credits", artist = "ايمن بهجت قمر", value = "writer"), Acts.local("شغلي أغاني من كلمات أيمن بهجت قمر"))
        assertEquals("play_credits", Acts.local("play songs composed by Amr Mostafa")?.name)
        // a plain singer is still a plain singer
        assertEquals(null, Acts.local("شغل أغاني عمرو دياب")?.takeIf { it.name == "play_credits" })
    }

    @Test fun partsAndQueue() {
        assertEquals("start", Acts.local("كرر الجزء ده من هنا")?.value)
        assertEquals("end", Acts.local("لحد هنا")?.takeIf { it.name == "repeat_part" }?.value)
        assertEquals("off", Acts.local("وقف تكرار الجزء")?.takeIf { it.name == "repeat_part" }?.value)
        assertEquals(Act("queue_save", list = "سهره"), Acts.local("احفظ الطابور في قايمة اسمها سهرة"))
        assertEquals(Act("queue_save"), Acts.local("احفظ الطابور"))
    }

    @Test fun countsSongs() {
        fun l(s: String) = Acts.local(s)
        assertEquals(Act("count_songs"), l("كم اغنية عندي"))
        assertEquals(Act("count_songs"), l("عندي كام أغنية؟"))
        assertEquals(Act("count_songs"), l("how many songs do I have"))
        assertEquals(Act("count_songs", artist = "عمرو دياب"), l("عندي كام اغنية لعمرو دياب"))
        assertEquals(Act("count_songs", artist = "عمرو دياب"), l("كم اغنية لعمرو دياب عندي"))
        assertEquals(null, l("كام سنة عمرو دياب"))
    }

    @Test fun singersOfAPlaylist() {
        assertEquals(listOf("عمرو دياب"), ListPick.asked("لعمرو دياب"))
        assertEquals(listOf("عمرو دياب"), ListPick.asked("اغاني عمرو دياب"))
        assertEquals(listOf("عمرو دياب", "تامر حسني"), ListPick.asked("لعمرو دياب وتامر حسني"))
        assertEquals(listOf("Wegz"), ListPick.asked("songs by Wegz"))
    }

    @Test fun `a whole new album can be downloaded`() {
        assertEquals(Acts.Act("download_latest", artist = "عمرو دياب", value = "album"), Acts.local("نزل اخر البوم لعمرو دياب"))
        assertEquals(Acts.Act("download_latest", artist = "عمرو دياب"), Acts.local("حمل اخر اغنيه لعمرو دياب"))
    }
}
