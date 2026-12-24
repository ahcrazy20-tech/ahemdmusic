package com.ahmedsoliman.asmusic.core

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Turns the pieces of a song (see [Hls]) into one ordinary .m4a file. The sound itself is
 * copied untouched, nothing is encoded again.
 *
 * Just gluing the pieces together also plays, but then the player can't show the length or
 * jump inside the song. So the sound frames are taken out and written with a normal index.
 *
 * Two kinds of pieces exist: raw AAC with a small header on every frame (YouTube), and
 * fragmented mp4 with a separate header piece (SoundCloud). Pure, so it is tested.
 */
class M4aWriter(file: File) : Closeable {

    private val out = RandomAccessFile(file, "rw").apply { setLength(0) }
    private val sizes = Ints()
    private val durations = Ints()
    private val chunks = ArrayList<Long>()
    private val chunkSizes = Ints()
    private var mdatAt = 0L

    /** The "what kind of sound is this" box, and how many ticks make one second. */
    private var entry: ByteArray? = null
    private var timescale = 0
    private var defDuration = 0
    private var defSize = 0

    val seconds: Double get() = if (timescale == 0) 0.0 else durations.sum().toDouble() / timescale

    init {
        out.write(box("ftyp", "M4A ".toByteArray(), int(0), "M4A mp42isom".toByteArray()))
        mdatAt = out.filePointer
        out.write(int(1) + "mdat".toByteArray() + long(0))      // real size filled in at the end
    }

    /** The header piece of a fragmented mp4. */
    fun header(b: ByteArray) {
        val moov = find(b, 0, b.size, "moov") ?: bad("no moov")
        val mdhd = path(b, moov, "trak", "mdia", "mdhd") ?: bad("no mdhd")
        timescale = i32(b, mdhd.from + if (b[mdhd.from].toInt() == 1) 20 else 12)
        val stsd = path(b, moov, "trak", "mdia", "minf", "stbl", "stsd") ?: bad("no stsd")
        val e = stsd.from + 8
        if (name(b, e + 4) != "mp4a") bad("not plain AAC: ${name(b, e + 4)}")
        entry = b.copyOfRange(e, e + i32(b, e))
        path(b, moov, "mvex", "trex")?.let { defDuration = i32(b, it.from + 12); defSize = i32(b, it.from + 16) }
    }

    /** The next piece, in order. */
    fun part(b: ByteArray) {
        if (b.size >= 8 && name(b, 4).let { it == "styp" || it == "moof" || it == "sidx" || it == "emsg" || it == "prft" }) fragments(b)
        else adts(b)
    }

    // ------------------------------------------------------------- raw AAC

    private fun adts(b: ByteArray) {
        var p = 0
        val before = sizes.n
        while (p + 7 <= b.size) {
            if (b[p] == 'I'.code.toByte() && b[p + 1] == 'D'.code.toByte() && b[p + 2] == '3'.code.toByte()) {
                if (p + 10 > b.size) break
                // a tag holding only a timestamp sits in front of every piece
                p += 10 + ((b[p + 6].toInt() and 127 shl 21) or (b[p + 7].toInt() and 127 shl 14) or
                    (b[p + 8].toInt() and 127 shl 7) or (b[p + 9].toInt() and 127))
                continue
            }
            if (u8(b, p) != 0xFF || u8(b, p + 1) and 0xF6 != 0xF0) bad("lost the sound at $p of ${b.size}")
            val head = if (u8(b, p + 1) and 1 == 1) 7 else 9
            val len = (u8(b, p + 3) and 3 shl 11) or (u8(b, p + 4) shl 3) or (u8(b, p + 5) shr 5)
            if (len <= head || p + len > b.size) bad("cut frame")
            if (u8(b, p + 6) and 3 != 0) bad("several blocks in a frame")
            if (entry == null) {
                val type = (u8(b, p + 2) shr 6) + 1
                val rate = u8(b, p + 2) shr 2 and 15
                val ch = (u8(b, p + 2) and 1 shl 2) or (u8(b, p + 3) shr 6)
                timescale = RATES.getOrNull(rate) ?: bad("sample rate $rate")
                entry = aacEntry(byteArrayOf((type shl 3 or (rate shr 1)).toByte(), (rate and 1 shl 7 or (ch shl 3)).toByte()), ch, timescale)
            }
            frame(b, p + head, len - head, 1024, sizes.n == before)
            p += len
        }
        if (sizes.n == before) bad("no sound in a piece")
    }

    // ------------------------------------------------------- fragmented mp4

    private fun fragments(b: ByteArray) {
        if (entry == null) bad("header piece missing")
        val before = sizes.n
        var p = 0
        while (p + 8 <= b.size) {
            val n = i32(b, p)
            if (n < 8 || p + n > b.size) bad("cut piece")
            if (name(b, p + 4) == "moof") {
                val traf = find(b, p + 8, p + n, "traf") ?: bad("no traf")
                val tfhd = find(b, traf.from, traf.to, "tfhd") ?: bad("no tfhd")
                val tf = i32(b, tfhd.from)
                var q = tfhd.from + 8
                if (tf and 1 != 0) q += 8          // absolute base: only meaningful in one long file
                if (tf and 2 != 0) q += 4
                val dur = if (tf and 8 != 0) i32(b, q).also { q += 4 } else defDuration
                val size = if (tf and 16 != 0) i32(b, q) else defSize
                var data = p + n + 8               // right after the mdat header, unless trun says otherwise
                each(b, traf.from, traf.to) { nm, from, _ ->
                    if (nm != "trun") return@each
                    val f = i32(b, from)
                    val count = i32(b, from + 4)
                    var r = from + 8
                    if (f and 1 != 0) { data = p + i32(b, r); r += 4 }
                    if (f and 4 != 0) r += 4
                    for (i in 0 until count) {
                        val d = if (f and 0x100 != 0) i32(b, r).also { r += 4 } else dur
                        val s = if (f and 0x200 != 0) i32(b, r).also { r += 4 } else size
                        if (f and 0x400 != 0) r += 4
                        if (f and 0x800 != 0) r += 4
                        if (s <= 0 || data < 0 || data + s > b.size) bad("cut frame")
                        frame(b, data, s, d, i == 0)
                        data += s
                    }
                }
            }
            p += n
        }
        if (sizes.n == before) bad("no sound in a piece")
    }

    // ------------------------------------------------------------- the file

    private fun frame(b: ByteArray, at: Int, len: Int, duration: Int, startsChunk: Boolean) {
        // about a second per chunk, so a jump lands close
        if (startsChunk || chunkSizes.last() >= 43) { chunks.add(out.filePointer); chunkSizes.add(0) }
        chunkSizes.bump()
        out.write(b, at, len)
        sizes.add(len)
        durations.add(duration)
    }

    /** Writes the index. Without this the file does not open. */
    fun finish() {
        val e = entry ?: bad("nothing written")
        val end = out.filePointer
        out.seek(mdatAt + 8)
        out.writeLong(end - mdatAt)
        out.seek(end)

        val total = durations.sum()
        val stts = runs(durations.toList().iterator())
        val stsc = ArrayList<Int>()
        var runsOf = 0
        for (i in 0 until chunkSizes.n) if (i == 0 || chunkSizes[i] != chunkSizes[i - 1]) { stsc += listOf(i + 1, chunkSizes[i], 1); runsOf++ }

        val stbl = box("stbl",
            box("stsd", int(0), int(1), e),
            box("stts", int(0), int(stts.size / 2), ints(stts)),
            box("stsc", int(0), int(runsOf), ints(stsc)),
            box("stsz", int(0), int(0), int(sizes.n), ints(sizes.toList())),
            box("co64", int(0), int(chunks.size), bytes { chunks.forEach { writeLong(it) } }))
        val matrix = ints(listOf(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000))
        val v1 = int(0x01000000)
        val times = long(0) + long(0)
        out.write(box("moov",
            box("mvhd", v1, times, int(timescale), long(total), int(0x10000), int(0x01000000), long(0), matrix, ByteArray(24), int(2)),
            box("trak",
                box("tkhd", int(0x01000007), times, int(1), int(0), long(total), long(0), int(0), int(0x01000000), matrix, long(0)),
                box("mdia",
                    box("mdhd", v1, times, int(timescale), long(total), int(0x55C40000)),
                    box("hdlr", int(0), int(0), "soun".toByteArray(), ByteArray(12), "Sound\u0000".toByteArray()),
                    box("minf",
                        box("smhd", int(0), int(0)),
                        box("dinf", box("dref", int(0), int(1), box("url ", int(1)))),
                        stbl)))))
    }

    override fun close() = out.close()

    // ------------------------------------------------------------- helpers

    private class Span(val from: Int, val to: Int)

    private inline fun each(b: ByteArray, from: Int, to: Int, f: (String, Int, Int) -> Unit) {
        var p = from
        while (p + 8 <= to) {
            val n = i32(b, p)
            if (n < 8 || p + n > to) return
            f(name(b, p + 4), p + 8, p + n)
            p += n
        }
    }

    private fun find(b: ByteArray, from: Int, to: Int, want: String): Span? {
        each(b, from, to) { nm, f, t -> if (nm == want) return Span(f, t) }
        return null
    }

    private fun path(b: ByteArray, top: Span, vararg names: String): Span? =
        names.fold(top as Span?) { s, n -> s?.let { find(b, it.from, it.to, n) } }

    private fun u8(b: ByteArray, p: Int) = b[p].toInt() and 255
    private fun i32(b: ByteArray, p: Int): Int {
        if (p < 0 || p + 4 > b.size) bad("cut box")
        return (u8(b, p) shl 24) or (u8(b, p + 1) shl 16) or (u8(b, p + 2) shl 8) or u8(b, p + 3)
    }
    private fun name(b: ByteArray, p: Int) = if (p + 4 <= b.size) String(b, p, 4, Charsets.ISO_8859_1) else ""
    private fun bad(why: String): Nothing = throw java.io.IOException("m4a: $why")

    private fun bytes(f: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).f() }.toByteArray()
    private fun int(v: Int) = bytes { writeInt(v) }
    private fun long(v: Long) = bytes { writeLong(v) }
    private fun ints(v: List<Int>) = bytes { v.forEach { writeInt(it) } }
    private fun box(name: String, vararg inside: ByteArray) = bytes {
        writeInt(8 + inside.sumOf { it.size }); write(name.toByteArray()); inside.forEach { write(it) }
    }

    /** 1024,1024,1024,900 → 3,1024,1,900 */
    private fun runs(v: Iterator<Int>): List<Int> {
        val r = ArrayList<Int>()
        for (x in v) if (r.isNotEmpty() && r.last() == x) r[r.size - 2]++ else { r.add(1); r.add(x) }
        return r
    }

    private fun aacEntry(config: ByteArray, channels: Int, rate: Int): ByteArray {
        fun d(tag: Int, vararg inside: ByteArray) = byteArrayOf(tag.toByte(), inside.sumOf { it.size }.toByte()) + inside.fold(ByteArray(0)) { a, x -> a + x }
        val esds = box("esds", int(0), d(3, byteArrayOf(0, 1, 0),
            d(4, byteArrayOf(0x40, 0x15, 0, 0, 0), int(0), int(0), d(5, config)),
            d(6, byteArrayOf(2))))
        return box("mp4a", ByteArray(6), byteArrayOf(0, 1), long(0),
            byteArrayOf(0, channels.toByte(), 0, 16), int(0), bytes { writeShort(rate.coerceAtMost(65535)); writeShort(0) }, esds)
    }

    /** A growing int list without boxing: an hour of music is 155,000 frames. */
    private class Ints {
        private var a = IntArray(1024)
        var n = 0; private set
        operator fun get(i: Int) = a[i]
        fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
        fun last() = if (n == 0) 0 else a[n - 1]
        fun bump() { a[n - 1]++ }
        fun sum(): Long { var s = 0L; for (i in 0 until n) s += a[i]; return s }
        fun toList(): List<Int> = a.copyOf(n).asList()
    }

    private companion object {
        val RATES = listOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
    }
}
