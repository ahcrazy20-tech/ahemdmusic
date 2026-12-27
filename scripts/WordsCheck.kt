package com.ahmedsoliman.asmusic.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

// Lyrics.kt itself needs a phone; the timer only knows its lines
object Lyrics {
    data class Line(val atMs: Long, val text: String, val words: List<Long> = emptyList(), val endMs: Long = 0L)
}

/** The app's word timer without a phone, for words_check.py: network folder, 16 kHz mono f32 file, then sheets of "seconds|text". */
fun main(a: Array<String>) {
    val b = ByteBuffer.wrap(File(a[1]).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val pcm = FloatArray(b.remaining()).also { b.get(it) }
    WordNet(File(a[0]), 4).use { net ->
        val ear = WordEar(net, WordNet.pieces(File(a[0], WordNet.PIECES).readText()))
        val t0 = System.nanoTime()
        val e = WordEar.hearAll(net, pcm.size, { false }, {}) { x, y -> pcm.copyOfRange(x, y) }!!
        println("#heard in ${(System.nanoTime() - t0) / 1_000_000} ms")
        for (sheet in a.drop(2)) {
            val lines = File(sheet).readLines().map { val (s, x) = it.split("|", limit = 2); Lyrics.Line(if (s.isBlank()) -1 else (s.toDouble() * 1000).toLong(), x) }
            var sure = 0f; val t1 = System.nanoTime()
            val r = WordSheet.time(lines) { w -> ear.follow(e, w).also { sure = it.sure } }
            println("#sheet $sure ${(System.nanoTime() - t1) / 1_000_000}")
            r?.forEach { l -> println("${l.atMs / 1000.0}|${l.text}") }
        }
    }
}
