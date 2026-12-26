package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONObject
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Listens to the library in the background and remembers how each song sounds ([SoundSense]):
 * 24 seconds from the middle of the file, once per song, all on this phone. Files:
 * `song_sense.json` (song id → sound). A song that can't be read is remembered as empty,
 * so it isn't tried at every start.
 */
object SongSense {

    private lateinit var file: File
    private val sounds: MutableMap<String, SoundSense.Sound> = ConcurrentHashMap()
    private val unreadable: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap())
    private val busy = AtomicBoolean(false)
    private val loaded: Boolean by lazy { load(); true }

    fun init(ctx: Context) { file = File(ctx.filesDir, "song_sense.json") }

    private fun load() {
        if (!::file.isInitialized || !file.exists()) return
        runCatching {
            val o = JSONObject(file.readText())
            o.keys().forEach { k -> SoundSense.read(o.optString(k))?.let { sounds[k] = it } ?: unreadable.add(k) }
        }.onFailure { CrashLog.note("song sense: load failed ${it.message}") }
    }

    @Synchronized
    private fun save() = runCatching {
        val o = JSONObject()
        sounds.forEach { (k, v) -> o.put(k, SoundSense.write(v)) }
        unreadable.forEach { o.put(it, "") }
        AtomicFile.write(file, o.toString())
    }

    fun all(): Map<String, SoundSense.Sound> { loaded; return HashMap(sounds) }
    fun of(id: String): SoundSense.Sound? { loaded; return sounds[id] }
    fun moods(): Map<String, SoundSense.Mood> = SoundSense.moods(all())

    /** " [7, 104bpm]" for the AI's list of songs, or nothing. */
    fun tag(id: String): String = of(id)?.let { " [${(it.energy * 10).toInt()}${if (it.bpm > 0) ", ${it.bpm}bpm" else ""}]" }.orEmpty()

    /** What to say when nothing is known yet; starts listening as well. */
    fun wait(app: com.ahmedsoliman.asmusic.AsMusicApp): String {
        loaded
        val left = app.library.songs.value.count { it.id !in sounds && it.id !in unreadable }
        if (left == 0) return "Nothing in your library sounds like that"
        learnAll(app.library)
        return "I'm still listening to your songs ($left left). Ask me again in a few minutes"
    }

    /** Blocking; does nothing for a song that is already known or isn't on the phone. */
    fun learnOne(s: Song) {
        loaded
        if (s.id in sounds || s.id.startsWith("stream:")) return
        runCatching { decode(s.path)?.let { SoundSense.listen(it) } }.getOrNull()?.let { sounds[s.id] = it; unreadable.remove(s.id); save() }
    }

    /** One quiet thread, a breath after each song, so nothing on the phone feels it. */
    fun learnAll(library: Library) {
        if (!busy.compareAndSet(false, true)) return
        thread(isDaemon = true, name = "song-sense", priority = Thread.MIN_PRIORITY) {
            try {
                loaded
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                val ids = library.songs.value.map { it.id }.toHashSet()
                val gone = sounds.keys.filter { it !in ids }
                // a rescan in progress can look like an empty library: only tidy up when it plainly isn't
                if (ids.isNotEmpty() && gone.size < sounds.size) gone.forEach { sounds.remove(it) }
                val todo = library.songs.value.filter { it.id !in sounds && it.id !in unreadable }
                if (todo.isEmpty()) return@thread
                val t0 = android.os.SystemClock.elapsedRealtime()
                var n = 0
                for (s in todo) {
                    if (!File(s.path).exists()) continue
                    val work = android.os.SystemClock.elapsedRealtime()
                    val snd = runCatching { decode(s.path)?.let { SoundSense.listen(it) } }.getOrNull()
                    if (snd != null) sounds[s.id] = snd else unreadable.add(s.id)
                    if (++n % 10 == 0) save()
                    val took = android.os.SystemClock.elapsedRealtime() - work
                    Thread.sleep((took * 2).coerceIn(100, 20_000))
                }
                save()
                CrashLog.note("song sense: listened to $n songs in ${(android.os.SystemClock.elapsedRealtime() - t0) / 1000}s")
            } catch (e: Throwable) {
                CrashLog.note("song sense stopped: ${e.javaClass.simpleName} ${e.message}")
            } finally {
                busy.set(false)
            }
        }
    }

    private const val SECONDS = 24

    /** [SECONDS] of the song from about its middle as mono samples at [SoundSense.RATE]. */
    private fun decode(path: String): FloatArray? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(path)
            val ti = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(ti)
            val fmt = ex.getTrackFormat(ti)
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            // past a long intro, but not so late that the ending is caught
            val from = (durUs * 0.4).toLong().coerceAtMost((durUs - SECONDS * 1_000_000L).coerceAtLeast(0L))
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME) ?: return null)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()
            ex.seekTo(from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            val out = FloatArray(SECONDS * SoundSense.RATE)
            var n = 0
            // averages the samples that fall into one slot of the lower rate
            var sum = 0f; var count = 0; var phase = 0.0
            var inputDone = false
            val info = MediaCodec.BufferInfo()
            var guard = 0
            while (n < out.size && guard++ < 50_000) {
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val size = c.getInputBuffer(i)?.let { ex.readSampleData(it, 0) } ?: -1
                        if (size < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { c.queueInputBuffer(i, 0, size, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = c.outputFormat
                    rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val ob = if (info.size > 0) c.getOutputBuffer(o) else null
                    if (ob != null && channels > 0 && rate > 0) {
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        val b = ob.slice().order(ByteOrder.nativeOrder())
                        val fb = if (isFloat) b.asFloatBuffer() else null
                        val sb = if (isFloat) null else b.asShortBuffer()
                        val frames = (fb?.remaining() ?: sb!!.remaining()) / channels
                        val step = SoundSense.RATE.toDouble() / rate
                        for (f in 0 until frames) {
                            var v = 0f
                            for (ch in 0 until channels) v += if (fb != null) fb.get() else sb!!.get() / 32768f
                            sum += v / channels; count++
                            phase += step
                            while (phase >= 1.0 && n < out.size) { out[n++] = sum / count; phase -= 1.0; if (phase < 1.0) { sum = 0f; count = 0 } }
                            if (n >= out.size) break
                        }
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return out.copyOf(n)
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
        }
    }
}
