package com.ahmedsoliman.asmusic.core

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class HlsTest {
    private val base = "https://cdn.x/song/list.m3u8?sig=1"
    private fun res(n: String) = javaClass.getResourceAsStream("/hls/$n")?.use { it.readBytes() }
    private fun parts(name: (Int) -> String) = generateSequence(0) { it + 1 }.map { res(name(it)) }.takeWhile { it != null }.map { it!! }.toList()

    // ---- the list

    @Test fun readsPiecesAndHeader() {
        val p = Hls.parse("#EXTM3U\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-MAP:URI=\"i.mp4\"\n#EXTINF:10.5,\n0.m4s\n#EXTINF:4,\nhttps://b.y/1.m4s\n", base)!!
        assertEquals("https://cdn.x/song/i.mp4", p.init)
        assertEquals(listOf("https://cdn.x/song/0.m4s", "https://b.y/1.m4s"), p.parts)
        assertEquals(14.5, p.seconds, 0.001)
    }

    @Test fun refusesWhatItCannotSaveWhole() {
        val song = "#EXTINF:4,\n0.ts\n#EXT-X-ENDLIST"
        assertNull(Hls.parse("<html>", base))
        assertNull(Hls.parse("#EXTM3U\n#EXTINF:4,\n0.ts\n", base))                                    // live
        assertNull(Hls.parse("#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://k\"\n$song", base))   // protected
        assertNull(Hls.parse("#EXTM3U\n#EXTINF:4,\nhttp://plain.x/0.ts\n#EXT-X-ENDLIST", base))
        assertEquals(1, Hls.parse("#EXTM3U\n#EXT-X-KEY:METHOD=NONE\n$song", base)!!.parts.size)
    }

    @Test fun picksTheOriginalAtFullQuality() {
        fun m(id: Int, def: String) = "#EXT-X-MEDIA:URI=\"https://y/$id$def\",TYPE=AUDIO,GROUP-ID=\"$id\",NAME=\"a, b\",DEFAULT=$def"
        assertEquals("https://y/234YES", Hls.bestAudio(listOf("#EXTM3U", m(233, "YES"), m(234, "YES"), m(234, "NO")).joinToString("\n"), base))
        assertNull(Hls.bestAudio("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nv.m3u8", base))
    }

    // ---- the file

    private fun write(f: (M4aWriter) -> Unit): Pair<File, Double> {
        val out = File.createTempFile("tarab", ".m4a").apply { deleteOnExit() }
        val s = M4aWriter(out).use { w -> f(w); w.finish(); w.seconds }
        return out to s
    }

    private fun checkFile(f: File) {
        val b = f.readBytes()
        val names = ArrayList<String>()
        var p = 0
        while (p < b.size) {
            val n = java.nio.ByteBuffer.wrap(b).getInt(p).let { if (it == 1) java.nio.ByteBuffer.wrap(b).getLong(p + 8).toInt() else it }
            assertTrue(n >= 8)
            names += String(b, p + 4, 4); p += n
        }
        assertEquals(b.size, p)
        assertEquals(listOf("ftyp", "mdat", "moov"), names)
    }

    @Test fun joinsRawAac() {
        val pieces = parts { "a$it.aac" }
        assertTrue(pieces.size >= 3)
        val (f, s) = write { w -> pieces.forEach(w::part) }
        assertEquals(3.0, s, 0.15); checkFile(f)
    }

    @Test fun joinsFragmentedMp4() {
        val pieces = parts { "f$it.m4s" }
        assertTrue(pieces.size >= 3)
        val (f, s) = write { w -> w.header(res("init.mp4")!!); pieces.forEach(w::part) }
        assertEquals(3.0, s, 0.15); checkFile(f)
    }

    @Test(expected = IOException::class) fun cutPieceIsAnError() { write { it.part(res("a0.aac")!!.copyOf(200)) } }
    @Test(expected = IOException::class) fun errorPageIsAnError() { write { it.part("<html>sorry</html>".toByteArray()) } }

    // ---- the download

    private val site = mapOf(base to "f.m3u8") + (0..5).associate { "https://cdn.x/song/f$it.m4s" to "f$it.m4s" } + ("https://cdn.x/song/init.mp4" to "init.mp4")

    @Test fun downloadsAWholeSong() {
        val out = File.createTempFile("tarab", ".m4a").apply { delete(); deleteOnExit() }
        assertEquals(HlsDownload.download(base, out, 3, get = { u -> site[u]?.let(::res) }), out.length())
        checkFile(out)
    }

    @Test fun aMissingPieceLeavesNothingBehind() {
        val out = File.createTempFile("tarab", ".m4a").apply { delete() }
        assertNull(HlsDownload.download(base, out, 3, get = { u -> if (u.endsWith("f1.m4s")) null else site[u]?.let(::res) }))
        assertFalse(out.exists()); assertFalse(File(out.path + ".part").exists())
    }

    // ---- SoundCloud's versions

    private fun t(protocol: String, preset: String, snipped: Boolean = false) =
        """{"url":"https://a/$preset/stream/$protocol","preset":"$preset","snipped":$snipped,"format":{"protocol":"$protocol"}}"""
    private fun pick(vararg t: String) = SoundCloudPick.best(JSONArray("[${t.joinToString(",")}]"))

    @Test fun soundCloudTakesTheBestOpenVersion() {
        assertEquals("https://a/aac_160k/stream/hls", pick(t("hls", "aac_96k"), t("hls", "abr_sq"), t("hls", "aac_160k"), t("progressive", "mp3_0_0")))
        assertEquals("https://a/mp3_0_0/stream/progressive", pick(t("hls", "aac_96k"), t("progressive", "mp3_0_0")))
        assertNull(pick(t("ctr-encrypted-hls", "aac_160k"), t("hls", "aac_160k", snipped = true), t("hls", "abr_sq")))
        assertNull(SoundCloudPick.best(null))
        assertTrue(SoundCloudPick.inPieces("https://a/stream/hls?x=1"))
        assertFalse(SoundCloudPick.inPieces("https://a/stream/progressive"))
    }

    @Test fun findsTheSiteKeyHoweverItIsWritten() {
        val k = "a".repeat(32)
        for (s in listOf("""client_id:"$k"""", """"clientId":"$k"""", """client_id = "$k"""")) assertEquals(k, SoundCloudPick.clientId(s))
        assertNull(SoundCloudPick.clientId("nothing"))
    }
}
