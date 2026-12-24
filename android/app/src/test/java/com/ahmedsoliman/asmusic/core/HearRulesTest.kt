package com.ahmedsoliman.asmusic.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HearRulesTest {
    @Test fun `the vocabulary has the singer in Arabic too, once, and stays short`() {
        val v = HearRules.vocabulary(listOf("سفر"), listOf("Amr Diab", "عمرو دياب"), listOf("Tamally Maak (Official Video)") + (1..300).map { "Song number $it" })
        assertTrue("عمرو دياب" in v && "Amr Diab" in v && "سفر" in v && "Tamally Maak" in v)
        assertEquals(1, v.count { it == "عمرو دياب" })
        assertEquals(100, v.size)
    }

    @Test fun `the request carries the sound, the languages and the names`() {
        val o = JSONObject(HearRules.geminiBody("gemini-transcribe-1", "QUJD", true, listOf("أصالة")))
        val a = o.getJSONArray("input").getJSONObject(0)
        assertEquals("audio", a.getString("type")); assertEquals("QUJD", a.getString("data")); assertEquals("audio/wav", a.getString("mime_type"))
        assertFalse(o.getBoolean("store"))
        val c = o.getJSONObject("generation_config").getJSONObject("transcription_config")
        assertEquals("ar-EG", c.getJSONArray("language_codes").getString(0)); assertEquals("أصالة", c.getJSONArray("custom_vocabulary").getString(0))
        assertFalse(JSONObject(HearRules.geminiBody("m", "QUJD", true, listOf("x"), plain = true)).has("generation_config"))
    }

    @Test fun `answers are read`() {
        assertEquals("شغل تملي معاك", HearRules.fromGemini("""{"id":"1","status":"completed","steps":[{"type":"model_output","content":[{"type":"text","text":" شغل تملي\nمعاك "}]}]}"""))
        assertEquals("", HearRules.fromGemini("""{"status":"completed","steps":[]}"""))
        assertNull(HearRules.fromGemini("""{"error":{"code":429}}"""))
        assertNull(HearRules.fromGemini("<html>"))
        assertEquals("وقف", HearRules.fromWhisper("""{"text":" وقف "}"""))
        assertNull(HearRules.fromWhisper("""{"error":{}}"""))
    }

    @Test fun `what Whisper makes up from noise is not a request`() {
        assertEquals("", HearRules.fromWhisper("""{"text":"ترجمة نانسي قنقر"}"""))
        assertEquals("", HearRules.fromWhisper("""{"text":"اشتركوا في القناة"}"""))
        assertEquals("شغل نانسي عجرم", HearRules.fromWhisper("""{"text":"شغل نانسي عجرم"}"""))
        assertEquals("شكرا", HearRules.fromWhisper("""{"text":"شكرا"}"""))
    }

    @Test fun `of several guesses the one with a known name wins`() {
        assertEquals("شغل عمرو دياب", HearRules.bestGuess(listOf("شغل عمر دي اب", "شغل عمرو دياب")) { "عمرو دياب" in it })
        assertEquals("أول", HearRules.bestGuess(listOf("أول", "تاني")) { false })
        assertEquals("", HearRules.bestGuess(emptyList()) { true })
    }

    @Test fun `music in the room is not a request`() {
        for (t in listOf("موسيقى", "[موسيقى]", "(موسيقى هادئة)", "Music."))
            assertEquals(t, "", HearRules.fromGemini("""{"steps":[{"type":"model_output","content":[{"type":"text","text":"$t"}]}]}"""))
        assertEquals("شغل موسيقى هادية", HearRules.fromWhisper("""{"text":"شغل موسيقى هادية"}"""))
    }
}
