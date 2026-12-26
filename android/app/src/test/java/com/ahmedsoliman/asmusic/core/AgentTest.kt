package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.Acts.Act
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sentences are the ones that went wrong on the owner's phone on 2026-12-24. */
class AgentTest {
    @Test fun `an order with a question mark is still an order`() {
        assertTrue(Agent.wantsDoing("تقدر تعمل لي ميكس هادي ما بين اغاني عمرو دياب، تامر حسني، تامر عاشور، محمد حماقي؟"))
        assertTrue(Agent.wantsDoing("مستنيك تعمل القائمه"))
        assertTrue(Agent.wantsDoing("can you make a mix?"))
        assertFalse(Agent.wantsDoing("مين لحن تملي معاك؟"))
        assertFalse(Agent.wantsDoing("إيه أحسن ألبوم لمنير؟"))
    }

    @Test fun `what leans on the conversation is not read from its words alone`() {
        for (s in listOf("حمل لسيته الا عملتها لمحمد منير ولو موجوه حاجة منهم في المكتبه متحملهاش", "احفظ الليست دي وابدا شغلها", "مستنيك تعمل القائمه",
            "طرب رومانسي اصيل في اتنين ليست احذف واحدة منهم", "لا غلط قصدي التانية", "شغل نفس المطرب"))
            assertTrue(s, Agent.needsContext(s))
        for (s in listOf("شغل عمرو دياب", "علي الصوت", "اللي بعدها", "حمل تملي معاك")) assertFalse(s, Agent.needsContext(s))
    }

    @Test fun `it never deletes what this message didn't ask to delete`() {
        val del = Act("playlist_delete", list = "P1")
        assertTrue(Agent.allowed(del, "لا غلط في اتنين playlist بنفس الاسم احذف واحده"))
        assertTrue(Agent.allowed(del, "امسحها"))
        assertFalse(Agent.allowed(del, "اعمل لي لستة بأعشق أغاني من محمد منير واختار أكتر أغاني مشهورة"))
        assertFalse(Agent.allowed(del, "لا تنسى قيمة طلب وممسى أصيل"))
        assertFalse(Agent.allowed(del, "لا لا تمسح"))
        assertFalse(Agent.allowed(del, "متمسحهاش"))
    }

    @Test fun `deleting one of two lists is not about the song playing`() {
        val s = "طرب رومانسي اصيل في اتنين ليست في البلايليست احذف واحدة منهم"
        assertFalse(Agent.allowed(Act("playlist_remove", list = "طرب رومانسي اصيل"), s))
        assertTrue(Agent.allowed(Act("playlist_remove", list = "P1"), "شيل الأغنية دي من القايمة"))
        assertTrue(Agent.allowed(Act("playlist_remove", list = "P1", refs = listOf("S3")), "شيل تملي معاك من القايمة"))
    }

    @Test fun `nonsense takes nothing back`() {
        assertFalse(Agent.allowed(Act("undo"), "يدخل بيان بيسترال، ترسم جورج، ويقوم بمحطة بيان"))
        assertFalse(Agent.allowed(Act("undo"), "موسيقى"))
        assertTrue(Agent.allowed(Act("undo"), "رجّعها زي ما كانت"))
        assertTrue(Agent.allowed(Act("undo"), "لأ مش كده"))
    }

    @Test fun `the reply is read, with short names wherever they were put`() {
        val r = Agent.read("""{"meant":"شغل الأغنية التانية","sure":true,"actions":[{"do":"play","song":"S2"},{"do":"find_songs","artist":"منير"},{"do":"fly"}]}""")!!
        assertEquals(listOf(Act("play_songs", refs = listOf("S2")), Act("find_songs", artist = "منير")), r.acts)
        assertEquals("شغل الأغنية التانية", r.meant)
        assertEquals("مافهمتش", Agent.read("""ok {"sure":false,"say":"مافهمتش"}""")!!.say)
        assertNull(Agent.read("not json")); assertNull(Agent.read("{}"))
    }

    @Test fun `the singer they named is never swapped`() {
        val mine = listOf("Tamer Hosny", "عمرو دياب")
        val tamer = Act("play", artist = "Tamer Hosny")
        assertEquals("عمرو دياب", Agent.mixedUp(tamer, "شغل لي عمرو دياب.", listOf("عمرو دياب"))!!.let { ArabArtists.find(it)!!.ar })
        assertNull(Agent.mixedUp(Act("play", artist = "Amr Diab"), "شغل لي عمرو دياب.", mine))
        assertNull(Agent.mixedUp(tamer, "شغل حد زي عمرو دياب", mine))      // somebody like him
        assertNull(Agent.mixedUp(tamer, "شغل حاجة حلوة", mine))
        assertNull(Agent.mixedUp(tamer, "شغل عمرو دياب وتامر حسني", mine))
        assertNull(Agent.mixedUp(Act("playlist_make", artist = "x"), "عمرو دياب", mine))
    }

    @Test fun `what was heard comes back, and an empty result is noticed`() {
        assertEquals("شغل عمرو دياب", Agent.read("""{"heard":"شغل عمرو دياب","meant":"شغل عمرو دياب","actions":[{"do":"play","artist":"عمرو دياب"}]}""")!!.heard)
        assertTrue(Agent.failed("Found nothing for \"x\"")); assertFalse(Agent.failed("Playing عمرو دياب online"))
        assertTrue(Agent.hasName(Act("play_latest", artist = "منير"))); assertFalse(Agent.hasName(Act("volume", value = "up")))
    }

    @Test fun `the prompt stays small enough for the free minute limits`() {
        val s = Agent.system()
        println("agent prompt: ${s.length} letters")
        assertTrue("${s.length}", s.length < 11_000)
        (Acts.KNOWN.keys + Agent.LOOKS.keys).forEach { assertTrue(it, it in s) }
        val u = Agent.user(Agent.Now(playing = "x", lists = listOf("P1 \"أ\" (3 songs)"), lastList = "P1", talk = listOf("Them: أهلا")), listOf("find_songs(منير) = S1 شبابيك"), "شغلها")
        assertTrue(u.indexOf("LAST MESSAGE: شغلها") > u.indexOf("Conversation") && "S1 شبابيك" in u)
    }
}
