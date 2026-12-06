package com.ahmedsoliman.asmusic.core

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Playlists and party queues as self-contained links: `tarab://list?n=NAME&d=DATA`,
 * where DATA is the compressed song list (title, artist, video id). No server: the
 * link (or its QR code) carries everything, and the receiving phone matches songs it
 * already has and can stream or download the rest.
 *
 * `kind` is "list" for a shared playlist, "party" for a party queue and "req" for a
 * guest's song request.
 */
object ShareLinks {

    data class Item(val title: String, val artist: String, val vid: String)
    data class Shared(val kind: String, val name: String, val items: List<Item>)

    const val MAX_QR = 40

    /** A link that opened the app, waiting for the UI to show it. */
    val pending = kotlinx.coroutines.flow.MutableStateFlow<Shared?>(null)

    fun encode(kind: String, name: String, items: List<Item>): String {
        val raw = items.joinToString("\n") { "${clean(it.title)}\t${clean(it.artist)}\t${it.vid}" }
        val d = Base64.encodeToString(deflate(raw.toByteArray()), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "tarab://$kind?n=${Uri.encode(name.take(60))}&d=$d"
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').trim()

    /** Finds a tarab:// link anywhere in a text (a pasted WhatsApp message works). */
    fun decode(text: String): Shared? = runCatching {
        val m = Regex("tarab://(list|party|req)\\?[^\\s]+").find(text) ?: return null
        val uri = Uri.parse(m.value)
        val kind = uri.host ?: "list"
        val name = uri.getQueryParameter("n").orEmpty()
        val d = uri.getQueryParameter("d") ?: return null
        val raw = String(inflate(Base64.decode(d, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)))
        val items = raw.split('\n').mapNotNull { line ->
            val p = line.split('\t')
            if (p.isEmpty() || p[0].isBlank()) null else Item(p[0], p.getOrElse(1) { "" }, p.getOrElse(2) { "" })
        }
        Shared(kind, name, items)
    }.getOrNull()

    fun fromSongs(songs: List<Song>) = songs.map { Item(it.title, it.artist, it.sourceVid.orEmpty()) }
    fun fromResults(rs: List<SearchResult>) = rs.map { Item(it.title, it.artist, it.vid) }

    /** Readable message with the link and the track list, for chat apps. */
    fun message(name: String, items: List<Item>, link: String): String = buildString {
        append("🎵 $name · ${items.size} songs\n")
        append("Open in Tarab: $link\n\n")
        items.take(50).forEachIndexed { i, it -> append("${i + 1}. ${it.artist} – ${it.title}\n") }
        if (items.size > 50) append("…and ${items.size - 50} more\n")
    }

    fun qr(text: String, size: Int = 900): Bitmap? = runCatching {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 2)
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val px = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) px[y * size + x] = if (m.get(x, y)) Color.BLACK else Color.WHITE
        Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }.getOrNull()

    /** Songs from a share: owned ones as library songs, the rest as playable results. */
    fun resolve(library: Library, items: List<Item>): Pair<List<Song>, List<SearchResult>> {
        val songs = library.songs.value
        val byVid = songs.filter { !it.sourceVid.isNullOrBlank() }.associateBy { it.sourceVid!! }
        val byKey = songs.associateBy { Dedupe.key(it) }
        val owned = ArrayList<Song>()
        val missing = ArrayList<SearchResult>()
        items.forEach { i ->
            val s = (if (i.vid.isNotBlank()) byVid[i.vid] else null) ?: byKey[Dedupe.key(i.title, i.artist)]
            if (s != null) owned.add(s) else missing.add(SearchResult(vid = i.vid, title = i.title, artist = i.artist, source = "Shared"))
        }
        return owned to missing
    }

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION); d.setInput(b); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end(); return out.toByteArray()
    }

    private fun inflate(b: ByteArray): ByteArray {
        val i = Inflater(); i.setInput(b)
        val out = ByteArrayOutputStream(); val buf = ByteArray(4096)
        var guard = 0
        while (!i.finished() && guard++ < 10_000) {
            val n = i.inflate(buf)
            if (n == 0 && (i.needsInput() || i.needsDictionary())) break
            out.write(buf, 0, n)
        }
        i.end(); return out.toByteArray()
    }
}
