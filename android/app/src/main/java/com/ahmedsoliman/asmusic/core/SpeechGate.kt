package com.ahmedsoliman.asmusic.core

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Decides from the loudness of the microphone when someone starts and stops talking, so the
 * recording ends by itself. Fed once per [FRAME_MS]. Pure, tested in SpeechGateTest.
 */
class SpeechGate(private val waitMs: Int = 7_000, private val pauseMs: Int = 1_200, private val mostMs: Int = 20_000) {

    enum class Step { GO_ON, STARTED, ENDED, SILENT }

    private var floor = -1.0
    private var time = 0
    private var loudRun = 0
    private var quiet = 0
    /** When the talking began (ms from the start), -1 = not yet. */
    var startedAt = -1; private set

    fun feed(rms: Double): Step {
        time += FRAME_MS
        // the room (and our own music, turned down): drops at once, climbs slowly, so words don't count as room
        floor = if (floor < 0) rms.coerceAtMost(FIRST_FLOOR) else if (rms < floor) rms else floor * 1.006 + 0.05
        if (startedAt < 0) {
            loudRun = if (rms > max(floor * 3, QUIETEST)) loudRun + 1 else max(0, loudRun - 1)
            if (loudRun >= 4) { startedAt = max(0, time - 4 * FRAME_MS); return Step.STARTED }
            return if (time >= waitMs) Step.SILENT else Step.GO_ON
        }
        // the end of a word is softer than its start
        quiet = if (rms > max(floor * 2, QUIETEST * 0.7)) 0 else quiet + FRAME_MS
        return if (quiet >= pauseMs || time - startedAt >= mostMs) Step.ENDED else Step.GO_ON
    }

    companion object {
        const val RATE = 16_000
        const val FRAME_MS = 30
        const val FRAME = RATE * FRAME_MS / 1000
        private const val QUIETEST = 220.0
        private const val FIRST_FLOOR = 400.0

        fun rms(s: ShortArray, n: Int): Double {
            if (n <= 0) return 0.0
            var sum = 0.0
            for (i in 0 until n) sum += s[i].toDouble() * s[i]
            return sqrt(sum / n)
        }

        /** 16-bit mono samples as a .wav file; every speech service reads it. */
        fun wav(pcm: ByteArray, rate: Int = RATE): ByteArray {
            val b = java.nio.ByteBuffer.allocate(44 + pcm.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray())
            b.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            b.put("data".toByteArray()).putInt(pcm.size).put(pcm)
            return b.array()
        }
    }
}
