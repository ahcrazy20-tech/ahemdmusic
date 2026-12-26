package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Replaces songs that were saved in weak sound with a better copy of the same recording.
 * The old file goes to Recently deleted; the song keeps its lists, heart, plays, cover and words.
 */
object Better {

    data class Job(val done: Int, val of: Int, val improved: Int, val title: String)

    private val _job = MutableStateFlow<Job?>(null)
    val job: StateFlow<Job?> = _job
    /** (improved, looked at) of the last finished run. */
    private val _last = MutableStateFlow<Pair<Int, Int>?>(null)
    val last: StateFlow<Pair<Int, Int>?> = _last
    @Volatile private var stop = false

    fun stop() { stop = true }

    private fun ext(s: Song) = s.path.substringAfterLast('.', "")

    /** Blocking the first time: reads the length of files not measured yet. */
    fun weak(library: Library): List<Song> = library.songs.value.filter { BetterRules.weak(ext(it), Dedupe.kbps(it)) }

    fun start(app: AsMusicApp, songs: List<Song>) {
        if (songs.isEmpty() || !_job.compareAndSet(null, Job(0, songs.size, 0, ""))) return
        stop = false
        kotlin.concurrent.thread(isDaemon = true, name = "better-copies") {
            var improved = 0
            var tried = 0
            try {
                for (s in songs) {
                    if (stop) break
                    _job.value = Job(tried, songs.size, improved, s.title)
                    if (app.prefs.wifiOnly.value && app.downloads.isMetered()) { CrashLog.note("better: stopped, not on Wi-Fi"); break }
                    if (runCatching { one(app, s) }.onFailure { CrashLog.note("better: ${it.javaClass.simpleName} ${it.message}") }.getOrDefault(false)) improved++
                    tried++
                }
            } finally { _last.value = improved to tried; _job.value = null }
        }
    }

    private fun one(app: AsMusicApp, s: Song): Boolean {
        val lib = app.library
        val ms = TripMix.durationMs(s, read = true)
        val vid = s.sourceVid?.ifBlank { null }
            ?: Catalog.toPlayable(Catalog.Track(s.title, s.artist, durationSec = (ms / 1000).toInt()), 12)?.vid?.ifBlank { null } ?: return false
        Resolver.quality = app.prefs.quality.value
        val r = Resolver.resolve(vid) ?: return false
        // a name the library doesn't take for a song until it is checked
        val tmp = File(lib.musicDir, "better-copy.tmp")
        try {
            val cancelled = { stop }
            (if (r.hls) HlsDownload.download(r.url, tmp, 3, cancelled, onProgress = {}) else ChunkedDownloader.download(r.url, tmp, r.referer, 3, cancelled) {}) ?: return false
            val got = Ringtone.durationMs(tmp.path)
            val kbps = if (got > 0) (tmp.length() * 8 / got).toInt() else 0
            if (!BetterRules.better(ext(s), Dedupe.kbps(s), ms, r.ext, kbps, got)) return false
            // never under the player's feet
            if (app.player.queue.value.any { it.id == s.id }) return false
            val fresh = lib.replaceFile(s, tmp, r.ext) ?: return false
            TripMix.forget(s.id)
            if (vid != s.sourceVid) AudioEdit.set(s.id, null)       // cut points belong to the old recording
            if (fresh.id != s.id) {
                runCatching { Artwork.file(s.id).takeIf { it.exists() }?.copyTo(Artwork.file(fresh.id), overwrite = true) }
                Lyrics.copy(s.id, fresh.id)
                AudioEdit.get(s.id)?.let { AudioEdit.set(fresh.id, it) }
            }
            Artwork.ensure(fresh)
            CrashLog.note("better: ${ext(s)} ${Dedupe.kbps(s)} to ${r.ext} $kbps kbps")
            return true
        } finally { tmp.delete() }
    }
}
