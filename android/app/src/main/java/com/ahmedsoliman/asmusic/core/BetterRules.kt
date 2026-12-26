package com.ahmedsoliman.asmusic.core

/** Which files sound weak, and when a new download really is the better one. Pure, tested in BetterRulesTest. */
object BetterRules {

    private val LOSSLESS = setOf("flac", "wav", "alac", "aiff", "ape")
    /** Opus sounds as good as an mp3 of twice its size. */
    private val THRIFTY = setOf("opus", "webm", "ogg")

    fun weak(ext: String, kbps: Int): Boolean {
        val e = ext.lowercase()
        return kbps > 0 && e !in LOSSLESS && kbps < if (e in THRIFTY) 64 else 110
    }

    private fun worth(ext: String, kbps: Int) = if (ext.lowercase() in THRIFTY) kbps * 1.6 else kbps.toDouble()

    /** The same recording (its length says so) and clearly more sound in it. */
    fun better(oldExt: String, oldKbps: Int, oldMs: Long, newExt: String, newKbps: Int, newMs: Long): Boolean =
        oldMs > 0 && newMs > 0 && kotlin.math.abs(oldMs - newMs) <= 5_000 && worth(newExt, newKbps) > worth(oldExt, oldKbps) * 1.15
}
