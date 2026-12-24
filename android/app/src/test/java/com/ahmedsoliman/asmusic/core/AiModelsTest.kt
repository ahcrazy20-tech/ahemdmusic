package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiModelsTest {
    @Test fun `only models that can chat are offered, known free ones first`() {
        val got = AiModels.chatModels(listOf(
            "models/gemini-2.5-flash", "models/gemini-3.8-flash", "models/gemini-3.8-flash-tts", "models/gemini-3.8-live",
            "models/gemini-nano-banana-2.1", "models/gemini-embedding-2", "models/veo-3.1", "models/gemini-helium"
        ))
        assertEquals(listOf("gemini-helium", "gemini-3.8-flash", "gemini-2.5-flash"), got)
    }

    @Test fun `automatic starts with the newest the key can use`() {
        assertEquals("gemini-helium", AiModels.order(AiModels.AUTO, emptyList(), emptySet()).first())
        assertEquals("gemini-3.8-flash", AiModels.order(AiModels.AUTO, listOf("gemini-3.8-flash", "gemini-2.5-flash"), emptySet()).first())
        // none of the names this version knows exist any more: use what there is
        assertEquals("gemini-9-neon", AiModels.order(AiModels.AUTO, listOf("gemini-9-neon"), emptySet()).first())
    }

    @Test fun `a picked model goes first and a failed one last`() {
        assertEquals("gemini-3.6-flash", AiModels.order("gemini-3.6-flash", emptyList(), emptySet()).first())
        val o = AiModels.order(AiModels.AUTO, emptyList(), setOf("gemini-helium"))
        assertEquals("gemini-4-hydrogen", o.first())
        assertEquals("gemini-helium", o.last())
    }

    @Test fun `retired models rest longest`() {
        assertTrue(AiModels.restMs(404) > AiModels.restMs(429) && AiModels.restMs(429) > AiModels.restMs(500))
        assertEquals("Gemini 4 Hydrogen", AiModels.label("gemini-4-hydrogen"))
    }

    @Test fun `a pasted key loses everything that is not part of it`() {
        assertEquals("AQ.Ab8_x-Y", AiModels.cleanKey("\u200F AQ.Ab8_\nx-Y\u202C "))
    }

    @Test fun `Groq offers only its chat models, the strongest first`() {
        val got = AiModels.groqChatModels(listOf("whisper-large-v3", "openai/gpt-oss-20b", "openai/gpt-oss-safeguard-20b", "new/model-9", "openai/gpt-oss-120b"))
        assertEquals(listOf("openai/gpt-oss-120b", "openai/gpt-oss-20b", "new/model-9"), got)
        assertEquals("none", AiModels.groqEffort("qwen/qwen3.8-27b"))
    }

    @Test fun `strong Gemini models are kept for questions, unless picked`() {
        assertTrue(AiModels.scarce("gemini-helium", AiModels.AUTO))
        assertTrue(!AiModels.scarce("gemini-3.5-flash-lite", AiModels.AUTO))
        assertTrue(!AiModels.scarce("gemini-helium", "gemini-helium"))
        assertTrue(!AiModels.scarce("openai/gpt-oss-120b", AiModels.AUTO))
    }
}
