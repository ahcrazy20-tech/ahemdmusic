package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.DataInputStream
import java.io.File
import kotlin.concurrent.thread

/**
 * Takes the band itself apart: after [Studio] has separated the singer, two more networks take
 * the drums and the bass out of the music. Measured on a test song with known answers: drums 7 dB,
 * bass 7 dB, the rest 9 dB. Files: `Studio/band-<song>/drums.m4a, bass.m4a, rest.m4a`; the voice
 * is the one the studio has.
 */
object Band {
    private lateinit var app: AsMusicApp
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version
    fun init(app: AsMusicApp) { this.app = app }
    private fun folder(id: String) = File(app.getExternalFilesDir(null) ?: app.filesDir, "Studio/band-${Bench.hash(id)}")

    /** Voice, drums, bass, the rest; null when the song isn't apart yet. Touches the disk. */
    fun of(id: String): List<File>? {
        val voice = Studio.stems(id)?.voice ?: return null
        return (listOf(voice) + listOf("drums", "bass", "rest").map { File(folder(id), "$it.m4a") }).takeIf { l -> l.all { it.exists() } && File(folder(id), "done").exists() }
    }

    fun split(song: Song) {
        if (song.id.startsWith("stream:")) return
        Bench.add(Bench.Kind.BAND, song.id, song.title) { d ->
            // the nets first: nothing is worse than ten minutes of work and then no connection
            val drums = d.net(File(app.filesDir, "studio/drums-1.onnx"), DRUMS_SHA, urls("kuielab_b_drums.onnx"), "Getting the drum listener (22 MB, once only)")
            val bass = d.net(File(app.filesDir, "studio/bass-1.onnx"), BASS_SHA, urls("kuielab_b_bass.onnx"), "Getting the bass listener (30 MB, once only)")
            if (Studio.stems(song.id) == null) {
                d.show("Taking the singer out first", 0f)
                Studio.prepare(song)
                while (Studio.stems(song.id) == null) {
                    if (d.stop()) { Studio.cancel(song.id); throw Bench.Stopped() }
                    val j = Studio.jobs.value.firstOrNull { it.song.id == song.id }
                    if (j == null && Studio.stems(song.id) == null) throw Bench.Say(Studio.problem.value ?: "Couldn't separate this song")
                    if (j != null) d.show("Taking the singer out first", j.progress)
                    Thread.sleep(400)
                }
            }
            val music = Studio.stems(song.id)!!.music
            val dir = folder(song.id).also { it.deleteRecursively(); it.mkdirs() }
            val left = File(dir, "left.pcm")
            try {
                // what the studio saved starts a moment late; without taking that out the new files would start later still
                Party.open(music.path, 0.0, Party.late).use { r ->
                    left.outputStream().buffered(1 shl 16).use { raw ->
                        cut(d, drums, StemCutter.Cut.DRUMS, File(dir, "drums.m4a"), r.durationMs * StemCutter.RATE / 1000, "Taking the drums out", r::read) { m, n ->
                            val b = ByteArray(n * 4)
                            for (i in 0 until n * 2) { val v = (m[i].coerceIn(-1f, 1f) * 32767).toInt(); b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte() }
                            raw.write(b)
                        }
                    }
                }
                DataInputStream(left.inputStream().buffered(1 shl 16)).use { raw ->
                    M4aFile(File(dir, "rest.m4a")).use { rest ->
                        val b = ByteArray(8192 * 4)
                        cut(d, bass, StemCutter.Cut.BASS, File(dir, "bass.m4a"), left.length() / 4, "Taking the bass out", { o, n ->
                            var k = 0; while (k < n * 4) { val g = raw.read(b, k, n * 4 - k); if (g < 0) break; k += g }
                            for (i in 0 until k / 2) o[i] = ((b[2 * i].toInt() and 255) or (b[2 * i + 1].toInt() shl 8)) / 32767f
                            k / 4
                        }) { m, n -> rest.write(m, n) }
                        rest.finish()
                    }
                }
                File(dir, "done").writeText(song.id)
            } catch (t: Throwable) { dir.deleteRecursively(); throw t } finally { left.delete() }
            _version.value++
        }
    }

    private fun cut(d: Bench.Desk, net: File, what: StemCutter.Cut, target: File, total: Long, text: String, read: (FloatArray, Int) -> Int, others: (FloatArray, Int) -> Unit) {
        d.show(text, 0f)
        CutNet(app, net, what).use { n -> M4aFile(target).use { f ->
            var done = 0L
            val c = StemCutter(what, n::run) { v, m, k ->
                d.check(); f.write(v, k); others(m, k); done += k
                d.show(text, (done.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f))
            }
            val buf = FloatArray(8192 * 2)
            while (true) { val k = read(buf, 8192); if (k == 0) break; c.push(buf, k) }
            c.finish(); f.finish()
        } }
    }

    fun forget(id: String) { folder(id).deleteRecursively(); _version.value++ }

    /** Saves the mix as a song of its own. Blocking. */
    fun keep(song: Song, files: List<File>, levels: FloatArray, around: Boolean, name: String, progress: (Float) -> Unit): Song? = runCatching {
        val id = Party.save("${song.title} (${tr(name)})", song.artist, song.artworkUrl) { f ->
            val mix = StageMix(files.size); levels.copyInto(mix.level); mix.around = around
            val r = ArrayList<PcmReader>()
            try {
                files.forEach { r += Party.open(it.path, 0.0, Party.late) }
                val b = Array(files.size) { FloatArray(4096 * 2) }; val o = FloatArray(4096 * 2); val total = (r[0].durationMs * StemCutter.RATE / 1000).coerceAtLeast(1); var at = 0L
                while (true) {
                    var most = 0
                    for (i in r.indices) { val k = r[i].read(b[i], 4096); b[i].fill(0f, k * 2, b[i].size); most = maxOf(most, k) }
                    if (most == 0) break
                    mix.run(b, most, o); f.write(o, most); at += most
                    progress((at.toFloat() / total).coerceIn(0f, 1f))
                }
            } finally { r.forEach { it.close() } }
        }
        runCatching { Artwork.file(song.id).takeIf { it.exists() }?.copyTo(Artwork.file(id), overwrite = true) }
        app.library.song(id)
    }.onFailure { CrashLog.note("band: ${it.javaClass.simpleName} ${it.message}") }.getOrNull()

    // the drum and bass networks of KUIELab's MDX-Net (MIT licence), as collected by the Ultimate Vocal Remover authors
    private const val DRUMS_SHA = "a6fecee758059b33ed99f6dabba297439b3e7cacfac4b1097bd324aff8052208"
    private const val BASS_SHA = "b4b7080fe501d0bece62076c5d4eda4d6590c5207ed78ec84a57bac0740a061d"
    private fun urls(name: String) = listOf(
        "https://huggingface.co/LeeAeron/uvr_mdx-net/resolve/aec129801d2f6d8c44e27d1524991dddfb0988ab/$name",
        "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/$name"
    )
}

/** Plays several files of the same song at once through a [StageMix]. The main player isn't touched, only paused by whoever opens a deck. */
class BandDeck(ctx: Context, private val files: List<String>) {
    val mix = StageMix(files.size)
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing
    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position
    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration
    val failed = MutableStateFlow(false)

    private val lock = Object()
    @Volatile private var closed = false
    @Volatile private var want = false
    @Volatile private var jump = -1L
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val onFocus = AudioManager.OnAudioFocusChangeListener { if (it < 0 && it != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) pause() }
    private val focus = if (Build.VERSION.SDK_INT >= 26) AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs).setOnAudioFocusChangeListener(onFocus).build() else null

    init {
        thread(name = "band-deck", isDaemon = true) {
            runCatching { loop() }.onFailure { CrashLog.note("band deck: ${it.javaClass.simpleName} ${it.message}"); failed.value = true; _playing.value = false }
        }
    }

    fun play() {
        if (closed || failed.value) return
        if (Build.VERSION.SDK_INT >= 26) audio.requestAudioFocus(focus!!)
        else @Suppress("DEPRECATION") audio.requestAudioFocus(onFocus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        want = true; _playing.value = true
        synchronized(lock) { lock.notifyAll() }
    }
    fun pause() { want = false; _playing.value = false }
    fun toggle() = if (_playing.value) pause() else play()
    fun seek(ms: Long) { jump = ms.coerceAtLeast(0); _position.value = jump; synchronized(lock) { lock.notifyAll() } }
    fun close() {
        if (closed) return
        closed = true; want = false
        synchronized(lock) { lock.notifyAll() }
        if (Build.VERSION.SDK_INT >= 26) audio.abandonAudioFocusRequest(focus!!)
        else @Suppress("DEPRECATION") audio.abandonAudioFocus(onFocus)
    }

    private fun loop() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
        val r = ArrayList<PcmReader>(); var out: AudioTrack? = null
        try {
            files.forEach { r += PcmReader(it) }
            _duration.value = r.maxOf { it.durationMs }
            val min = AudioTrack.getMinBufferSize(StemCutter.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val t = AudioTrack(
                attrs, AudioFormat.Builder().setSampleRate(StemCutter.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
                maxOf(min * 2, BLOCK * 4 * 6), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE
            )
            out = t
            val b = Array(files.size) { FloatArray(BLOCK * 2) }; val o = FloatArray(BLOCK * 2); val pcm = ShortArray(BLOCK * 2)
            var at = 0L; var base = 0L; var running = false
            fun heard() = base + (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
            while (!closed) {
                val j = jump
                if (j >= 0) {
                    t.pause(); t.flush(); running = false
                    r.forEach { it.seek(j) }
                    at = j * StemCutter.RATE / 1000; base = at
                    if (jump == j) jump = -1
                }
                if (!want) {
                    if (running) { t.pause(); running = false }
                    synchronized(lock) { if (!want && !closed && jump < 0) lock.wait(500) }
                    continue
                }
                var n = 0
                for (i in r.indices) { val k = r[i].read(b[i], BLOCK); b[i].fill(0f, k * 2, BLOCK * 2); n = maxOf(n, k) }
                if (n == 0) { want = false; _playing.value = false; jump = 0; continue }
                mix.run(b, n, o)
                for (i in 0 until n * 2) pcm[i] = (o[i] * 32767f).toInt().toShort()
                if (!running) { t.play(); running = true }
                var w = 0
                while (w < n * 2 && !closed) { val k = t.write(pcm, w, n * 2 - w); if (k <= 0) throw java.io.IOException("sound output $k"); w += k }
                at += n
                if (jump < 0) _position.value = heard() * 1000 / StemCutter.RATE
            }
        } finally { runCatching { out?.release() }; r.forEach { it.close() } }
    }
    private companion object { const val BLOCK = 1024 }
}
