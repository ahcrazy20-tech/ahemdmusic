package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BetterRulesTest {

    @Test fun weak() {
        assertTrue(BetterRules.weak("mp3", 64))
        assertTrue(BetterRules.weak("M4A", 96))
        assertFalse(BetterRules.weak("m4a", 129))
        assertFalse(BetterRules.weak("opus", 90))
        assertTrue(BetterRules.weak("opus", 48))
        assertFalse(BetterRules.weak("flac", 90))
        assertFalse("length unknown", BetterRules.weak("mp3", 0))
    }

    @Test fun better() {
        assertTrue(BetterRules.better("mp3", 64, 240_000, "m4a", 129, 241_500))
        assertFalse("hardly more", BetterRules.better("mp3", 100, 240_000, "m4a", 112, 240_000))
        assertFalse("another recording", BetterRules.better("mp3", 64, 240_000, "m4a", 129, 260_000))
        assertFalse("not measured", BetterRules.better("mp3", 64, 240_000, "m4a", 129, 0))
        assertTrue(BetterRules.better("mp3", 96, 240_000, "webm", 120, 240_000))
    }
}
