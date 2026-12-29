package com.ahmedsoliman.asmusic.core

import org.junit.Assert.*
import org.junit.Test

class UiRulesTest {
    @Test fun settings() {
        assertTrue(UiRules.matches("النَّوم مؤقت", "Sleep timer"))
        assertTrue(UiRules.matches("أندرويد أوتو", "Android Auto"))
        assertTrue(UiRules.matches("SOUND timer", "Sleep timer", "Sound"))
        assertFalse(UiRules.matches("backup", "Sleep timer"))
    }

    @Test fun scrubbing() {
        assertEquals(9000L, UiRules.preview(10L, 10000L, 9000f))
        assertEquals(10000L, UiRules.preview(10L, 10000L, 11000f))
        assertEquals(10L, UiRules.preview(10L, 0L, 500f))
    }
}
