package com.ahmedsoliman.asmusic.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecideTest {
    private fun answer(choice: String, sure: Double, several: Double = 0.02) =
        """{"answers":{"action":{"type":"choice","choice":"$choice","probabilities":{},"confidence":$sure},"several":{"type":"noul","noul":$several,"confidence":0.9}}}"""

    @Test fun `every option is something the app can do`() {
        val settings = Acts.SETTINGS.map { it.substringBefore(' ') }.toSet()
        for (a in Decide.acts) {
            assertTrue(a.name, a.name in Acts.KNOWN)
            if (a.name == "setting") assertTrue(a.value, a.value in settings)
            if (a.name == "open") assertTrue(a.value, a.value in Acts.pages)
            assertFalse(a.name, Acts.needsYes(a))       // a guess must never delete
        }
        assertTrue(Decide.size in 2..255)
    }

    @Test fun `only a sure and single wish is carried out`() {
        assertEquals(Acts.Act("next"), Decide.read(answer("next", 0.95))!!.act)
        assertEquals(Acts.Act("setting", value = "gapless", on = false), Decide.read(answer("gapless_off", 0.9))!!.act)
        assertNull(Decide.read(answer("next", 0.6))!!.act)
        assertNull(Decide.read(answer("next", 0.95, several = 0.7))!!.act)
        assertNull(Decide.read(answer("named", 0.99))!!.act)
        assertNull(Decide.read("""{"error":{"code":429}}"""))
    }

    @Test fun `names and numbers go to the writing model straight away`() {
        assertFalse(Decide.worthAsking("شغل تملي معاك"))
        assertFalse(Decide.worthAsking("حمّل آخر حاجة لأنغام"))
        assertFalse(Decide.worthAsking("خلي الصوت ٧٠"))
        assertTrue(Decide.worthAsking("الأغنية دي مش عاجباني"))
        assertTrue(Decide.worthAsking("مش سامع كويس"))
    }

    @Test fun `the request fits the rules of the service`() {
        val q = JSONObject(Decide.body("قال \"حاجة\"", "")).getJSONObject("questions")
        val c = q.getJSONObject("action").getJSONObject("criteria")
        assertTrue(c.length() == Decide.size && c.has("other"))
        assertEquals("noul", q.getJSONObject("several").getString("type"))
    }
}
