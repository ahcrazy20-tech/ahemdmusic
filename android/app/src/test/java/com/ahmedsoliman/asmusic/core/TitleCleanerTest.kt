package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TitleCleanerTest {

    @Test fun splitsArtistDashTitle() {
        assertEquals("Tamally Maak" to "Amr Diab", TitleCleaner.clean("Amr Diab - Tamally Maak (Official Video)"))
    }

    @Test fun keepsFeatAndRemixBrackets() {
        val (t, _) = TitleCleaner.clean("Wegz - Dorak Gai (feat. Marwan Pablo) [Official Audio]")
        assertEquals("Dorak Gai (feat. Marwan Pablo)", t)
        assertEquals("Habibi (Remix)", TitleCleaner.clean("Habibi (Remix)", "Amr Diab").first)
    }

    @Test fun removesArabicJunk() {
        assertEquals("تملي معاك" to "عمرو دياب", TitleCleaner.clean("عمرو دياب - تملي معاك فيديو كليب"))
    }

    @Test fun usesArtistHintWithoutDash() {
        assertEquals("Ya Ana Ya La" to "Elissa", TitleCleaner.clean("Ya Ana Ya La | Lyrics", "Elissa - Topic"))
        assertEquals("AS Music", TitleCleaner.clean("Ya Ana Ya La").second)
    }

    @Test fun safeFileNameStripsIllegalCharacters() {
        val n = TitleCleaner.safeFileName("AC/DC: Back <in> Black?")
        assertFalse(n.any { it in "/\\:*?\"<>|" })
        assertEquals("track", TitleCleaner.safeFileName("   "))
        assertEquals(120, TitleCleaner.safeFileName("x".repeat(500)).length)
    }

    @Test fun ensureExtDoesNotDoubleIt() {
        assertEquals("a.mp3", TitleCleaner.ensureExt("a.mp3", "mp3"))
        assertEquals("a.m4a", TitleCleaner.ensureExt("a", "m4a"))
    }
}
