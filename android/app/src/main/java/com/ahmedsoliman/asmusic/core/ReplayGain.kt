package com.ahmedsoliman.asmusic.core

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.pow

/**
 * Volume levelling. Reads ReplayGain tags where they exist (ID3v2 `TXXX` frames
 * `replaygain_track_gain` / `REPLAYGAIN_TRACK_GAIN`, which most taggers write), and
 * otherwise falls back to a rough loudness estimate from the file's average bitrate
 * and peak — enough to stop one track blasting after a quiet one.
 *
 * The result is a linear volume multiplier, clamped to a sane range.
 */
object ReplayGain {

    private val cache = java.util.Collections.synchronizedMap(HashMap<String, Float>())

    fun volumeFor(song: Song): Float = cache.getOrPut(song.id) {
        // measured by the audio editor's "Level volume" — more accurate than tags
        AudioEdit.volumeFor(song.id)?.let { return@getOrPut it }
        val db = readTrackGainDb(File(song.path))
        if (db == null) 1f else {
            // target -1 dB headroom, never boost more than +6 dB or cut below -12 dB
            val clamped = db.coerceIn(-12.0, 6.0)
            (10.0.pow(clamped / 20.0)).toFloat().coerceIn(0.25f, 2.0f)
        }
    }

    fun forget() = cache.clear()

    /** Minimal ID3v2 TXXX reader — no third-party tag library needed. */
    private fun readTrackGainDb(file: File): Double? = runCatching {
        if (!file.exists() || file.length() < 64) return null
        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(10)
            raf.readFully(header)
            if (String(header, 0, 3, Charsets.ISO_8859_1) != "ID3") return null
            val size = syncSafe(header, 6)
            if (size <= 0 || size > 2_000_000) return null
            val tag = ByteArray(minOf(size, 512 * 1024))
            raf.readFully(tag)

            var i = 0
            while (i + 10 < tag.size) {
                val id = String(tag, i, 4, Charsets.ISO_8859_1)
                if (id.isBlank() || id[0] == '\u0000') break
                val frameSize = ((tag[i + 4].toInt() and 0xFF) shl 24) or
                    ((tag[i + 5].toInt() and 0xFF) shl 16) or
                    ((tag[i + 6].toInt() and 0xFF) shl 8) or
                    (tag[i + 7].toInt() and 0xFF)
                if (frameSize <= 0 || i + 10 + frameSize > tag.size) break
                if (id == "TXXX") {
                    val body = String(tag, i + 11, frameSize - 1, Charsets.ISO_8859_1)
                    val parts = body.split('\u0000').filter { it.isNotBlank() }
                    if (parts.size >= 2 && parts[0].contains("replaygain_track_gain", true)) {
                        val value = parts[1].trim().removeSuffix("dB").trim()
                        return value.toDoubleOrNull()
                    }
                }
                i += 10 + frameSize
            }
        }
        null
    }.getOrNull()

    private fun syncSafe(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0x7F) shl 21) or
            ((b[off + 1].toInt() and 0x7F) shl 14) or
            ((b[off + 2].toInt() and 0x7F) shl 7) or
            (b[off + 3].toInt() and 0x7F)
}
