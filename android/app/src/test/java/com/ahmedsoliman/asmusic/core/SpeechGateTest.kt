package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechGateTest {
    /** Feeds [parts] (loudness to ms) and returns the last step with the time it came. */
    private fun run(gate: SpeechGate, vararg parts: Pair<Double, Int>): Pair<SpeechGate.Step, Int> {
        var t = 0
        for ((loud, ms) in parts) repeat(ms / SpeechGate.FRAME_MS) { i ->
            t += SpeechGate.FRAME_MS
            val s = gate.feed(loud * (if (i % 3 == 0) 0.8 else 1.1))
            if (s == SpeechGate.Step.ENDED || s == SpeechGate.Step.SILENT) return s to t
        }
        return SpeechGate.Step.GO_ON to t
    }

    @Test fun `ends about a second after the last word`() {
        val g = SpeechGate()
        val (s, t) = run(g, 60.0 to 900, 2500.0 to 1500, 60.0 to 600, 2000.0 to 900, 60.0 to 3000)
        assertEquals(SpeechGate.Step.ENDED, s)
        assertTrue("$t", t in 4900..5300)
        assertTrue("${g.startedAt}", g.startedAt in 850..1000)
    }

    @Test fun `talking at once is heard too`() {
        val (s, _) = run(SpeechGate(), 2500.0 to 1200, 80.0 to 3000)
        assertEquals(SpeechGate.Step.ENDED, s)
    }

    @Test fun `music in the background is not someone talking`() {
        assertEquals(SpeechGate.Step.SILENT, run(SpeechGate(), 380.0 to 9000).first)
        assertEquals(SpeechGate.Step.ENDED, run(SpeechGate(), 380.0 to 1500, 3000.0 to 1500, 380.0 to 3000).first)
    }

    @Test fun `nobody talks, and nobody stops`() {
        assertEquals(SpeechGate.Step.SILENT to 7020, run(SpeechGate(), 40.0 to 9000))
        val (s, t) = run(SpeechGate(), 40.0 to 300, 3000.0 to 60_000)
        assertEquals(SpeechGate.Step.ENDED, s)
        assertTrue("$t", t <= 20_500)
    }

    @Test fun `the wav header says what is inside`() {
        val w = SpeechGate.wav(ByteArray(320))
        assertEquals(364, w.size)
        assertEquals("RIFF", String(w, 0, 4)); assertEquals("WAVEfmt ", String(w, 8, 8)); assertEquals("data", String(w, 36, 4))
        assertEquals(16_000, (w[24].toInt() and 0xff) or ((w[25].toInt() and 0xff) shl 8))
    }
}
