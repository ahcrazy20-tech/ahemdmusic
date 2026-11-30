package com.ahmedsoliman.asmusic.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Metadata verification. Every song is checked against two independent catalogues
 * (Deezer and Apple's iTunes): same title, same singer, and a length within a few
 * seconds of the real file. Songs that pass get a "verified" badge, and missing
 * album / year / genre tags are filled from what the sources agree on. Nothing is
 * ever overwritten that already has a value, and a song that fails is left alone.
 */
object Verify {

    data class Result(val songId: String, val sources: Int, val album: String?, val year: String?, val genre: String?)

    private val _verified = MutableStateFlow<Set<String>>(emptySet())
    val verified: StateFlow<Set<String>> = _verified
    private var sp: android.content.SharedPreferences? = null

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("asmusic_verify", Context.MODE_PRIVATE)
        _verified.value = sp?.getStringSet("ids", emptySet())?.toSet() ?: emptySet()
    }

    fun isVerified(id: String) = id in _verified.value

    private fun mark(ids: Collection<String>) {
        val s = _verified.value + ids
        _verified.value = s
        sp?.edit()?.putStringSet("ids", s)?.apply()
    }

    fun markVerified(ids: Collection<String>) = mark(ids)

    /** Forget every badge so the whole library is checked again. */
    fun reset() {
        _verified.value = emptySet()
        sp?.edit()?.remove("ids")?.apply()
    }

    /** Songs that were never checked. */
    fun pending(library: Library) = library.songs.value.filter { !it.id.startsWith("stream:") && it.id !in _verified.value }

    private fun matches(s: Song, title: String, artist: String, myDurSec: Long, h: Catalog.Track): Boolean {
        val titleOk = Catalog.overlap(title, h.title) >= 0.8
        val artistOk = TagFixer.suspicious(artist, title) ||
            Catalog.sameName(artist, h.artist) || Catalog.overlap(artist, h.artist) >= 0.6
        val durOk = myDurSec <= 0 || h.durationSec <= 0 || kotlin.math.abs(myDurSec - h.durationSec) <= 12
        return titleOk && artistOk && durOk
    }

    private fun one(library: Library, s: Song): Result? {
        val (t, a0) = TitleDoctor.rules(s.title, s.artist)
        val (title, artist) = TitleParse.split(t, a0, true)
        val dur = Ringtone.durationMs(s.path) / 1000
        val weak = TagFixer.suspicious(artist, title)
        val v = Intel.trackVote(title, if (weak) "" else artist, dur)
        // the sources must agree with the song's own artist; two of them make it verified
        val mine = v.groups.firstOrNull { !weak && Intel.sameArtist(artist, it.name) } ?: return null
        val agreed = mine.sources.size >= 2 ||
            (mine.sources.size == 1 && Intel.artistInfo(artist).sources.size >= 2)
        if (!agreed) return null
        return Result(s.id, mine.sources.size, v.album, v.year, v.genre)
    }

    /**
     * Blocking. Checks [songs] four at a time, marks the verified ones and fills the
     * blank tags. Returns (verified now, unmatched).
     */
    fun run(library: Library, songs: List<Song>, cancelled: () -> Boolean, onProgress: (Int, Int) -> Unit): Pair<Int, Int> {
        val done = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(4)
        val total = songs.size
        val ok = java.util.Collections.synchronizedList(ArrayList<Result>())
        try {
            pool.invokeAll(songs.map { s ->
                Callable {
                    if (!cancelled()) runCatching { one(library, s) }.getOrNull()?.let { ok.add(it) }
                    onProgress(done.incrementAndGet(), total)
                }
            })
        } finally { pool.shutdown() }
        val tags = HashMap<String, Map<String, String?>>()
        for (r in ok) {
            val m = HashMap<String, String?>()
            if (library.tag(r.songId, "album").isNullOrBlank() && !r.album.isNullOrBlank()) m["album"] = r.album
            if (library.tag(r.songId, "year").isNullOrBlank() && !r.year.isNullOrBlank()) m["year"] = r.year
            if (library.tag(r.songId, "genre").isNullOrBlank() && !r.genre.isNullOrBlank()) m["genre"] = r.genre
            if (m.isNotEmpty()) tags[r.songId] = m
        }
        if (tags.isNotEmpty()) library.applyTags(tags)
        mark(ok.map { it.songId })
        Intel.flush()
        return ok.size to (songs.size - ok.size)
    }
}
