package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AiUseTest {

    @Test fun keepsTodayOnly() {
        val used = mapOf("gemini-3.8-flash" to 12, "openai/gpt-oss-120b" to 3)
        val text = AiUse.write("2026-12-26", used)
        assertEquals(used, AiUse.read(text, "2026-12-26"))
        assertEquals(emptyMap<String, Int>(), AiUse.read(text, "2026-12-27"))
        assertEquals(emptyMap<String, Int>(), AiUse.read("", "2026-12-27"))
    }

    @Test fun theDayIsCaliforniaS() {
        // 2026-12-26 07:59 UTC is still the 25th there
        assertEquals("2026-12-25", AiUse.today(1_798_271_940_000L))
        assertEquals("2026-12-26", AiUse.today(1_798_272_060_000L))
    }
}
