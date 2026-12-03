package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoKeepTest {
    private val day = 24L * 60 * 60 * 1000

    @Test fun firesOnThirdListenOnly() {
        var plays = emptyMap<String, List<Long>>()
        var kept = emptySet<String>()
        val fired = (1..5).map { i ->
            val (p, f) = AutoKeep.record(plays, kept, "v:a", i * 1000L, 3)
            plays = p; if (f) kept = kept + "v:a"; f
        }
        assertEquals(listOf(false, false, true, false, false), fired)
    }

    @Test fun oldListensExpire() {
        val plays = mapOf("v:a" to listOf(0L, 1000L))
        val (_, f) = AutoKeep.record(plays, emptySet(), "v:a", 40 * day, 3)
        assertFalse(f)
    }

    @Test fun otherKeysAreIndependent() {
        val plays = mapOf("v:a" to listOf(1L, 2L), "v:b" to listOf(3L))
        val (p, f) = AutoKeep.record(plays, emptySet(), "v:b", 10L, 3)
        assertFalse(f)
        assertEquals(2, p["v:a"]!!.size)
        assertEquals(2, p["v:b"]!!.size)
    }

    @Test fun keyPrefersVideoId() {
        assertEquals("v:abc", AutoKeep.key("abc", "X", "Y"))
        assertTrue(AutoKeep.key("", "Tamally Maak", "Amr Diab").startsWith("t:"))
        assertEquals(AutoKeep.key("", "Tamally Maak", "Amr Diab"), AutoKeep.key("", "tamally maak", "amr diab"))
    }

    @Test fun mapStaysBounded() {
        val plays = (0 until AutoKeep.MAX_ENTRIES + 50).associate { "v:$it" to listOf(it.toLong()) }
        val (p, _) = AutoKeep.record(plays, emptySet(), "v:new", 10_000L, 3)
        assertTrue(p.size <= AutoKeep.MAX_ENTRIES)
        assertTrue("v:new" in p)
    }
}
