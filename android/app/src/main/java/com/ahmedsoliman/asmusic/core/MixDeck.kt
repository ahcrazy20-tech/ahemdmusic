package com.ahmedsoliman.asmusic.core

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import kotlin.concurrent.thread

/** What the microphone heard during a song. */
class Take(
    /** 44.1 kHz mono. */
    val pcm: ShortArray,
    /** The place in the song (in frames, 44,100 a second) that belongs to the first sample. */
    val start: Long,
    val from: Long, val to: Long,
    /** One note per [PitchEar.HOP_MS], the first one at [start]. */
    val notes: ShortArray
)

/**
 * The studio's own player: music and voice are separate files here and are mixed while they
 * play, so either can be turned up or down at any moment. It can record the microphone in
 * time with the music and play a finished recording back into the mix. The main player isn't
 * touched, only paused by whoever opens a deck.
 */
class MixDeck(private val ctx: Context, private val music: String, private val voice: String? = null) {

    val mix = VoiceMix()

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing
    private val _position = MutableStateFlow(0L)
    /** What is being heard now, in ms. */
    val position: StateFlow<Long> = _position
    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration
    private val _ended = MutableStateFlow(false)
    val ended: StateFlow<Boolean> = _ended
    val failed = MutableStateFlow(false)

    private val lock = Object()
    @Volatile private var closed = false
    @Volatile private var want = false
    @Volatile private var jump = -1L
    @Volatile private var base = 0L          // song frame of the first frame since the last jump
    @Volatile private var track: AudioTrack? = null

    /** A recording played into the mix; [nudge] moves it, in ms (minus = earlier). */
    @Volatile var take: Take? = null
        set(v) { level = v?.let { t -> VoiceMix.levelFor(FloatArray(t.pcm.size) { t.pcm[it] / 32768f }) } ?: 1f; field = v }
    @Volatile var nudge = 0
    @Volatile private var level = 1f

    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val onFocus = AudioManager.OnAudioFocusChangeListener { if (it < 0 && it != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK && !recording) pause() }
    private val focus = if (Build.VERSION.SDK_INT >= 26) AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs).setOnAudioFocusChangeListener(onFocus).build() else null

    private val worker = thread(name = "mix-deck", isDaemon = true) {
        runCatching { loop() }.onFailure { CrashLog.note("mix deck: ${it.javaClass.simpleName} ${it.message}"); failed.value = true; _playing.value = false }
    }

    fun play() {
        if (closed) return
        if (Build.VERSION.SDK_INT >= 26) audio.requestAudioFocus(focus!!)
        else @Suppress("DEPRECATION") audio.requestAudioFocus(onFocus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        if (_ended.value) { _ended.value = false; jump = 0 }
        want = true; _playing.value = true
        synchronized(lock) { lock.notifyAll() }
    }

    fun pause() { want = false; _playing.value = false }
    fun toggle() = if (_playing.value) pause() else play()
    fun seek(ms: Long) { jump = ms.coerceAtLeast(0); _ended.value = false; _position.value = jump; synchronized(lock) { lock.notifyAll() } }

    fun close() {
        if (closed) return
        closed = true; want = false; recording = false
        synchronized(lock) { lock.notifyAll() }
        if (Build.VERSION.SDK_INT >= 26) audio.abandonAudioFocusRequest(focus!!)
        else @Suppress("DEPRECATION") audio.abandonAudioFocus(onFocus)
    }

    private fun loop() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
        val a = PcmReader(music)
        var b: PcmReader? = null
        var out: AudioTrack? = null
        try {
            b = voice?.let { PcmReader(it) }
            _duration.value = a.durationMs
            val min = AudioTrack.getMinBufferSize(StemCutter.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val t = AudioTrack(
                attrs,
                AudioFormat.Builder().setSampleRate(StemCutter.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
                maxOf(min * 2, BLOCK * 4 * 4), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE
            )
            out = t; track = t
            val m = FloatArray(BLOCK * 2); val v = FloatArray(BLOCK * 2); val s = FloatArray(BLOCK)
            val o = FloatArray(BLOCK * 2); val pcm = ShortArray(BLOCK * 2)
            var at = 0L                                          // song frame that is mixed next
            var running = false
            fun heard() = base + (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
            fun show() { if (jump < 0) _position.value = heard() * 1000 / StemCutter.RATE }
            while (!closed) {
                val j = jump
                if (j >= 0) {
                    t.pause(); t.flush(); running = false
                    a.seek(j); b?.seek(j)
                    at = j * StemCutter.RATE / 1000; base = at
                    if (jump == j) jump = -1
                }
                if (!want) {
                    if (running) { t.pause(); running = false; show() }
                    synchronized(lock) { if (!want && !closed && jump < 0) lock.wait(500) }
                    continue
                }
                val n = a.read(m, BLOCK)
                if (n == 0) {
                    // let the last seconds be heard before saying it is over
                    if (!running) t.play()
                    val over = android.os.SystemClock.elapsedRealtime() + ((at - heard()) * 1000 / StemCutter.RATE).coerceIn(0, 3000)
                    t.stop()
                    while (jump < 0 && want && !closed) {
                        val left = over - android.os.SystemClock.elapsedRealtime()
                        if (left <= 0) break
                        _position.value = at * 1000 / StemCutter.RATE - left
                        Thread.sleep(minOf(left, 50))
                    }
                    if (jump < 0 && want) { want = false; _playing.value = false; _ended.value = true }
                    t.flush(); running = false; base = at
                    if (jump < 0) { a.seek(0); b?.seek(0) }
                    continue
                }
                if (b != null) { val k = b.read(v, n); java.util.Arrays.fill(v, k * 2, BLOCK * 2, 0f) }
                val tk = take
                if (tk != null) {
                    val first = at - tk.start - nudge * StemCutter.RATE / 1000
                    for (i in 0 until n) { val p = first + i; s[i] = if (p >= 0 && p < tk.pcm.size) tk.pcm[p.toInt()] / 32768f else 0f }
                } else s.fill(0f)
                mix.run(m, if (b != null) v else null, s, level, n, o)
                for (i in 0 until n * 2) pcm[i] = (o[i] * 32767f).toInt().toShort()
                if (!running) { t.play(); running = true }
                var w = 0
                while (w < n * 2 && !closed) { val k = t.write(pcm, w, n * 2 - w); if (k <= 0) throw java.io.IOException("sound output $k"); w += k }
                at += n
                show()
            }
        } finally {
            track = null
            runCatching { out?.release() }
            a.close(); b?.close()
        }
    }

    // ------------------------------------------------------------- microphone

    @Volatile private var recording = false
    private var ear: Thread? = null
    private var result: Take? = null
    @Volatile private var recStart = 0L
    private val heardNotes = ShortArray(64 * 1024)
    @Volatile private var heardCount = 0

    /** The note sung at melody frame [frame], 0 = none, -1 = not heard yet. */
    fun sungAt(frame: Int): Int {
        val i = frame - Math.floorDiv(recStart, 1024L).toInt()
        return if (i < 0) 0 else if (i >= heardCount) -1 else heardNotes[i].toInt()
    }

    /** Starts the song from where it stands and the microphone with it. False when the microphone is taken. */
    @SuppressLint("MissingPermission")
    fun record(fromMs: Long): Boolean {
        val min = AudioRecord.getMinBufferSize(StemCutter.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        // this source comes without the "call quality" cleaning, which eats held notes
        val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, StemCutter.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, 16 * 1024)) }.getOrNull()
        if (rec?.state != AudioRecord.STATE_INITIALIZED) { rec?.release(); return false }
        runCatching { rec.startRecording() }
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { rec.release(); return false }
        seek(fromMs)
        val from = fromMs * StemCutter.RATE / 1000
        recStart = from; heardCount = 0; result = null; recording = true
        ear = thread(name = "mix-mic", isDaemon = true) {
            var pcm = ShortArray(StemCutter.RATE * 60); var n = 0
            val pitch = PitchEar { if (heardCount < heardNotes.size) heardNotes[heardCount++] = it }
            val block = ShortArray(1024)
            val inAt = AudioTimestamp(); val outAt = AudioTimestamp()
            val starts = ArrayList<Long>()
            try {
                while (recording) {
                    val k = rec.read(block, 0, block.size)
                    if (k <= 0) break
                    if (n + k > pcm.size) pcm = pcm.copyOf(pcm.size + StemCutter.RATE * 60)
                    System.arraycopy(block, 0, pcm, n, k); n += k
                    for (i in 0 until k) pitch.push(block[i] / 32768f)
                    val t = track ?: continue
                    if (t.playState != AudioTrack.PLAYSTATE_PLAYING || jump >= 0) continue
                    // roughly: what plays now belongs to what was just recorded…
                    val rough = base + (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) - n
                    // …exactly: both devices tell when a given frame passed the speaker and the microphone
                    val fine = if (rec.getTimestamp(inAt, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && t.getTimestamp(outAt) && outAt.framePosition > StemCutter.RATE / 2)
                        base + outAt.framePosition - inAt.framePosition - (outAt.nanoTime - inAt.nanoTime) * StemCutter.RATE / 1_000_000_000L else null
                    // some phones report nonsense; then the rough one is better
                    val s = if (fine != null && kotlin.math.abs(fine - rough) < StemCutter.RATE) fine else rough
                    if (starts.size < 400) { starts.add(s); recStart = starts.sorted()[starts.size / 2] }
                }
            } catch (t: Throwable) {
                CrashLog.note("microphone: ${t.javaClass.simpleName} ${t.message}")
            } finally {
                runCatching { rec.stop() }; rec.release()
            }
            val to = minOf(base + (track?.playbackHeadPosition ?: 0), recStart + n)
            result = Take(pcm.copyOf(n), recStart, from, maxOf(to, from), heardNotes.copyOf(heardCount))
        }
        play()
        return true
    }

    /** Stops song and microphone. Blocking for a moment. */
    fun finishRecording(): Take? {
        if (ear == null) return null
        recording = false
        ear?.join(3000); ear = null
        pause()
        return result
    }

    /** Writes the mix as it would play now, from [Take.from] to [Take.to]. Blocking. */
    fun render(target: File, take: Take, progress: (Float) -> Unit) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val m = VoiceMix().also { it.voice = mix.voice; it.music = mix.music; it.guide = mix.guide; it.echo = mix.echo }
        val a = PcmReader(music)
        try {
            val b = voice?.takeIf { m.guide > 0f }?.let { PcmReader(it) }
            try {
                M4aFile(target).use { f ->
                    val ms = take.from * 1000 / StemCutter.RATE
                    a.seek(ms); b?.seek(ms)
                    var at = take.from
                    // the last second fades out: they rarely stop on the last note
                    val tail = StemCutter.RATE.toLong()
                    val mu = FloatArray(BLOCK * 2); val vo = FloatArray(BLOCK * 2); val s = FloatArray(BLOCK); val o = FloatArray(BLOCK * 2)
                    while (at < take.to) {
                        val n = a.read(mu, minOf(BLOCK.toLong(), take.to - at).toInt())
                        if (n == 0) break
                        if (b != null) { val k = b.read(vo, n); java.util.Arrays.fill(vo, k * 2, BLOCK * 2, 0f) }
                        val first = at - take.start - nudge * StemCutter.RATE / 1000
                        for (i in 0 until n) { val p = first + i; s[i] = if (p >= 0 && p < take.pcm.size) take.pcm[p.toInt()] / 32768f else 0f }
                        m.run(mu, if (b != null) vo else null, s, level, n, o)
                        if (take.to - at < tail + BLOCK) for (i in 0 until n) { val g = ((take.to - at - i).toFloat() / tail).coerceIn(0f, 1f); o[2 * i] *= g; o[2 * i + 1] *= g }
                        f.write(o, n)
                        at += n
                        progress(((at - take.from).toFloat() / (take.to - take.from)).coerceIn(0f, 1f))
                    }
                    f.finish()
                    CrashLog.note("studio: mixed ${(take.to - take.from) / StemCutter.RATE}s in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
                }
            } finally { b?.close() }
        } finally { a.close() }
    }

    companion object {
        private const val BLOCK = 1024

        /** Without headphones the microphone records the music as well. */
        fun headphones(ctx: Context): Boolean =
            (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type in setOf(
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_USB_HEADSET, 26 /* TYPE_BLE_HEADSET, Android 12 */
                )
            }
    }
}
