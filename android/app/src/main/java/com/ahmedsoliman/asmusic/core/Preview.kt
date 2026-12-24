package com.ahmedsoliman.asmusic.core

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A quick listen before you download: plays ~25 seconds from the middle of a song on
 * its own little player, so the music you were playing and its queue stay untouched
 * (it is paused while the preview runs and resumes after).
 */
object Preview {
    /** The id of the result being previewed, or null. */
    val playing = MutableStateFlow<String?>(null)
    /** "Finding…" / "Couldn't preview" for the row that was tapped. */
    val note = MutableStateFlow("")

    private var mp: MediaPlayer? = null
    private var job: Job? = null
    private var resumeMain = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + com.ahmedsoliman.asmusic.core.CrashLog.handler("Preview"))

    fun stop(player: PlayerController?) {
        job?.cancel()
        runCatching { mp?.stop() }
        runCatching { mp?.release() }
        mp = null
        playing.value = null
        if (resumeMain && player != null) { resumeMain = false; runCatching { player.toggle() } }
    }

    fun start(player: PlayerController, r: SearchResult) {
        val key = r.vid.ifBlank { r.title }
        if (playing.value == key) { stop(player); return }
        stop(player)
        playing.value = key
        note.value = "Finding…"
        job = scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                if (r.directUrl != null) Sources.resolveDirect(r.directUrl)
                else Resolver.resolveForStream(r.vid, budgetSec = 20)
            }
            if (resolved == null) {
                note.value = "Couldn't preview that one"; playing.value = null; return@launch
            }
            if (player.isPlaying.value) { resumeMain = true; player.toggle() }
            val m = MediaPlayer()
            mp = m
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    m.setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                    )
                    if (resolved.hls) m.setDataSource(HlsDownload.cached(resolved.url)!!.path)
                    else m.setDataSource(Net.sanitize(resolved.url))
                    m.prepare()
                    true
                }.getOrDefault(false)
            }
            if (!ok) { note.value = "Couldn't preview that one"; stop(player); return@launch }
            note.value = ""
            runCatching {
                val d = m.duration
                if (d > 90_000) m.seekTo((d * 0.35).toInt().coerceAtMost(d - 40_000))
                m.start()
            }
            var left = 25_000L
            while (left > 0 && playing.value == key && runCatching { m.isPlaying }.getOrDefault(false)) { delay(250); left -= 250 }
            if (playing.value == key) stop(player)
        }
    }
}
