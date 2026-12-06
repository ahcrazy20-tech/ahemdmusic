package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTextTest {

    @Test fun signedStreamLinksLoseTheirQuery() {
        val line = "stream: https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1&ip=41.33.1.2&sig=AB12 won in 820ms"
        val out = ReportText.redact(line)
        assertEquals("stream: https://rr3---sn-abc.googlevideo.com/videoplayback?… won in 820ms", out)
        assertFalse(out.contains("41.33.1.2"))
    }

    @Test fun keysAndEmailsAreBlanked() {
        val out = ReportText.redact("key AIzaSyD-1234567890abcdefghijklmnopqrstuvwx sent by someone@example.com")
        assertFalse(out.contains("AIzaSy"))
        assertFalse(out.contains("someone@example.com"))
        assertTrue(out.contains("[key]") && out.contains("[email]"))
    }

    @Test fun ordinaryLogLinesAreUntouched() {
        val line = "[2026-12-06 08:00:01] · startup 412 ms (library 120) · https://cnv.cx/extract"
        assertEquals(line, ReportText.redact(line))
    }

    @Test fun trimKeepsWholeNewestLines() {
        val log = (1..100).joinToString("\n") { "line $it" }
        val out = ReportText.trimTail(log, 40)
        assertTrue(out.length <= 40)
        assertTrue(out.endsWith("line 100"))
        assertTrue(out.lines().all { it.startsWith("line ") })
    }

    @Test fun shortLogIsNotTrimmed() {
        assertEquals("a\nb", ReportText.trimTail("a\nb", 100))
    }

    @Test fun exitReasonsReadLikeWords() {
        assertEquals("FROZE (ANR: not responding)", ReportText.exitReasonLabel(6))
        assertEquals("killed: phone low on memory", ReportText.exitReasonLabel(3))
        assertEquals("stopped (unknown reason)", ReportText.exitReasonLabel(999))
    }

    @Test fun onlyRealProblemsAreLogged() {
        assertTrue(ReportText.exitIsProblem(6))   // ANR
        assertTrue(ReportText.exitIsProblem(5))   // native crash
        assertTrue(ReportText.exitIsProblem(9))   // battery saver kill
        assertFalse(ReportText.exitIsProblem(10)) // user swiped / force stop
        assertFalse(ReportText.exitIsProblem(16)) // app update
    }

    @Test fun tallyCountsEachProblemOnce() {
        val log = """
            [t] CRASH on thread "main"
            [t] exit: CRASH at 2026-12-06
            [t] exit: CRASH (native) at 2026-12-06
            [t] · UI STALL 2400ms at:
            [t] exit: FROZE (ANR: not responding) at 2026-12-06
            [t] exit: killed: phone low on memory at 2026-12-06
            [t] · CAUGHT in player (app kept running): java.io.IOException
        """.trimIndent()
        assertEquals(ReportText.Tally(crashes = 2, freezes = 2, kills = 1, caught = 1), ReportText.tally(log))
    }
}
