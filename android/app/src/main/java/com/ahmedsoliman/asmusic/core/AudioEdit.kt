package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONObject
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Non-destructive audio editor. Nothing in the music file changes: each song can
 * carry a start/end point (trim, silence removal) and a volume level, and the
 * player applies them while it plays. "Reset" brings the original back.
 */
object AudioEdit {

    data class Edit(val startMs: Long = 0L, val endMs: Long = 0L, val loudDb: Float? = null) {
        val trimmed get() = startMs > 0 || endMs > 0
    }

    data class Analysis(val durationMs: Long, val firstSoundMs: Long, val lastSoundMs: Long, val loudDb: Float?)

    /** Loudness every song is levelled to (RMS dBFS). Louder songs are turned down. */
    private const val TARGET_DB = -16f
    private const val SILENCE_DB = -50.0

    private var sp: SharedPreferences? = null
    private val cache = HashMap<String, Edit?>()

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("asmusic_edits", Context.MODE_PRIVATE)
    }

    fun get(id: String): Edit? = synchronized(cache) {
        cache.getOrPut(id) {
            sp?.getString(id, null)?.let { s ->
                runCatching {
                    val j = JSONObject(s)
                    Edit(
                        j.optLong("s", 0L), j.optLong("e", 0L),
                        if (j.has("l")) j.optDouble("l").toFloat() else null
                    )
                }.getOrNull()
            }
        }
    }

    fun set(id: String, e: Edit?) {
        synchronized(cache) { cache[id] = e }
        val ed = sp?.edit() ?: return
        if (e == null || (!e.trimmed && e.loudDb == null)) ed.remove(id)
        else ed.putString(id, JSONObject().apply {
            put("s", e.startMs); put("e", e.endMs); e.loudDb?.let { put("l", it.toDouble()) }
        }.toString())
        ed.apply()
    }

    fun levelledCount(): Int = sp?.all?.values?.count { (it as? String)?.contains("\"l\"") == true } ?: 0

    /** Volume multiplier for a levelled song, or null if it was never measured. */
    fun volumeFor(id: String): Float? = get(id)?.loudDb?.let { db ->
        10f.pow(((TARGET_DB - db).coerceIn(-14f, 0f)) / 20f).coerceIn(0.2f, 1f)
    }

    /** Blocking: trims the leading/trailing silence of one song. Returns the new edit. */
    fun autoTrim(song: Song): Edit? {
        val a = analyze(song.path) ?: return null
        val old = get(song.id) ?: Edit()
        val start = if (a.firstSoundMs >= 300) (a.firstSoundMs - 100).coerceAtLeast(0) else 0L
        val end = if (a.durationMs > 0 && a.durationMs - a.lastSoundMs >= 1000) a.lastSoundMs + 300 else 0L
        val e = old.copy(startMs = start, endMs = end, loudDb = a.loudDb ?: old.loudDb)
        set(song.id, e)
        return e
    }

    /** Blocking: measures one song's loudness so it plays at the same level as the rest. */
    fun level(song: Song): Edit? {
        val a = analyze(song.path, silence = false) ?: return null
        val e = (get(song.id) ?: Edit()).copy(loudDb = a.loudDb)
        set(song.id, e)
        return e
    }

    /**
     * Blocking: levels the whole library (and optionally trims silence). Songs that
     * were measured before are skipped, so a second run only does the new ones.
     */
    fun normalizeAll(
        songs: List<Song>,
        trimSilence: Boolean,
        cancelled: () -> Boolean,
        onProgress: (done: Int, total: Int) -> Unit
    ): Int {
        val todo = songs.filter { !it.id.startsWith("stream:") && (get(it.id)?.loudDb == null || trimSilence && get(it.id)?.trimmed != true) }
        var done = 0
        var changed = 0
        for (s in todo) {
            if (cancelled()) break
            val ok = runCatching { if (trimSilence) autoTrim(s) else level(s) }.getOrNull()
            if (ok != null) changed++
            done++
            onProgress(done, todo.size)
        }
        ReplayGain.forget()
        return changed
    }

    /**
     * Decodes parts of the file: the first and last 20 s for silence, and five
     * short slices across the song for loudness. Much faster than the whole file.
     */
    fun analyze(path: String, silence: Boolean = true): Analysis? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(path)
            val ti = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(ti)
            val fmt = ex.getTrackFormat(ti)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return null
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()

            val ranges = ArrayList<Pair<String, LongRange>>()
            val edge = 20_000_000L
            if (durUs <= 0) {
                ranges += "all" to (0L..60_000_000L)
            } else {
                if (silence) {
                    ranges += "lead" to (0L..minOf(edge, durUs))
                    ranges += "trail" to (maxOf(0L, durUs - edge)..durUs)
                }
                for (f in listOf(0.15, 0.3, 0.5, 0.7, 0.85)) {
                    val st = (durUs * f).toLong()
                    ranges += "loud" to (st..minOf(durUs, st + 6_000_000L))
                }
            }

            var firstSound = -1L
            var lastSound = -1L
            var energy = 0.0
            var frames = 0L
            var isFloat = false
            val info = MediaCodec.BufferInfo()

            for ((kind, r) in ranges) {
                ex.seekTo(r.first, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                c.flush()
                var inputDone = false
                var guard = 0
                while (guard++ < 100_000) {
                    if (!inputDone) {
                        val i = c.dequeueInputBuffer(5000)
                        if (i >= 0) {
                            val buf = c.getInputBuffer(i)
                            val n = if (buf != null) ex.readSampleData(buf, 0) else -1
                            val t = ex.sampleTime
                            if (n < 0 || t > r.last) {
                                c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                c.queueInputBuffer(i, 0, n, t, 0)
                                ex.advance()
                            }
                        }
                    }
                    val o = c.dequeueOutputBuffer(info, 5000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val of = c.outputFormat
                        isFloat = android.os.Build.VERSION.SDK_INT >= 24 &&
                            of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        if (info.size > 0 && info.presentationTimeUs >= r.first) {
                            val ob = c.getOutputBuffer(o)
                            if (ob != null) {
                                ob.position(info.offset)
                                ob.limit(info.offset + info.size)
                                val ms = meanSquare(ob.slice().order(ByteOrder.nativeOrder()), isFloat)
                                val db = if (ms <= 0.0) -120.0 else 10 * log10(ms)
                                val tMs = info.presentationTimeUs / 1000
                                if (db > SILENCE_DB) {
                                    when (kind) {
                                        "lead", "all" -> if (firstSound < 0) firstSound = tMs
                                        else -> {}
                                    }
                                    if (kind == "trail" || kind == "all") lastSound = tMs + 50
                                    if (kind == "loud" || kind == "all") { energy += ms; frames++ }
                                }
                            }
                        }
                        c.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            val loud = if (frames > 0) (10 * log10(energy / frames)).toFloat() else null
            val durMs = durUs / 1000
            return Analysis(
                durationMs = durMs,
                firstSoundMs = firstSound.coerceAtLeast(0L),
                lastSoundMs = if (lastSound > 0) lastSound.coerceAtMost(durMs.takeIf { it > 0 } ?: lastSound) else durMs,
                loudDb = loud
            )
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
        }
    }

    /**
     * Blocking: how loud the end of a song is, one value (linear RMS) per
     * [MixPlan.STEP_MS], covering [fromMs]..[toMs] of the file. Null if it can't be read.
     */
    fun levels(path: String, fromMs: Long, toMs: Long): FloatArray? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(path)
            val ti = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(ti)
            val fmt = ex.getTrackFormat(ti)
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME) ?: return null)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()
            val slots = ((toMs - fromMs) / MixPlan.STEP_MS).toInt().coerceIn(1, 1200)
            val sum = DoubleArray(slots); val count = IntArray(slots)
            var isFloat = false
            var inputDone = false
            val info = MediaCodec.BufferInfo()
            ex.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var guard = 0
            while (guard++ < 50_000) {
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val n = c.getInputBuffer(i)?.let { ex.readSampleData(it, 0) } ?: -1
                        if (n < 0 || ex.sampleTime > toMs * 1000) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                        } else { c.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = c.outputFormat
                    isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val at = ((info.presentationTimeUs / 1000 - fromMs) / MixPlan.STEP_MS).toInt()
                    val ob = if (info.size > 0 && info.presentationTimeUs / 1000 >= fromMs && at in 0 until slots) c.getOutputBuffer(o) else null
                    if (ob != null) {
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        sum[at] += meanSquare(ob.slice().order(ByteOrder.nativeOrder()), isFloat); count[at]++
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            if (count.none { it > 0 }) return null
            // a slice no packet started in is as loud as the one before it
            var last = 0f
            return FloatArray(slots) { i -> if (count[i] > 0) sqrt(sum[i] / count[i]).toFloat().also { last = it } else last }
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
        }
    }

    /** Mean square of the samples, scaled to 0..1 full scale. */
    private fun meanSquare(b: java.nio.ByteBuffer, isFloat: Boolean): Double {
        var sum = 0.0
        var n = 0
        if (isFloat) {
            val fb = b.asFloatBuffer()
            while (fb.hasRemaining()) { val v = fb.get().toDouble(); sum += v * v; n++ }
        } else {
            val sb = b.asShortBuffer()
            while (sb.hasRemaining()) { val v = sb.get() / 32768.0; sum += v * v; n++ }
        }
        return if (n == 0) 0.0 else sum / n
    }

    @Suppress("unused")
    private fun rmsDb(ms: Double) = 20 * log10(sqrt(ms).coerceAtLeast(1e-9))
}
