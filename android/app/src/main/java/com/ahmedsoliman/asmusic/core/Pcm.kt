package com.ahmedsoliman.asmusic.core

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Any song file as plain sound: 44.1 kHz stereo, asked for in blocks. Used by the studio,
 * the sing-along player and the status video. Not for the main player. One thread at a time.
 */
class PcmReader(path: String) : Closeable {
    private val ex = MediaExtractor()
    private val codec: MediaCodec
    private var channels: Int
    private var rate: Int
    private var isFloat = false
    private var resampler: Resampler
    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var ended = false
    private var ready = FloatArray(0); private var at = 0       // decoded, not handed out yet
    private var skipBeforeUs = 0L
    val durationMs: Long

    init {
        var c: MediaCodec? = null
        try {
            ex.setDataSource(path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw IOException("no sound in this file")
            ex.selectTrack(track)
            val f = ex.getTrackFormat(track)
            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            durationMs = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) / 1000 else 0L
            resampler = Resampler(rate, StemCutter.RATE)
            c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
            c.configure(f, null, null, 0)
            c.start()
            codec = c
        } catch (t: Throwable) {
            runCatching { c?.release() }; ex.release(); throw t
        }
    }

    fun seek(ms: Long) {
        ex.seekTo(ms * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        codec.flush()
        skipBeforeUs = ms * 1000
        resampler = Resampler(rate, StemCutter.RATE)
        ready = FloatArray(0); at = 0; inputDone = false; ended = false
    }

    /** Fills [out] with up to [frames] stereo frames; fewer only at the end of the song, then 0. */
    fun read(out: FloatArray, frames: Int): Int {
        var n = 0
        while (n < frames) {
            val left = (ready.size - at) / 2
            if (left == 0) { if (!more()) break else continue }
            val k = minOf(left, frames - n)
            System.arraycopy(ready, at, out, n * 2, k * 2)
            at += k * 2; n += k
        }
        return n
    }

    private fun more(): Boolean {
        var idle = 0
        while (!ended) {
            // hand over everything the decoder has room for, so it never waits for us
            while (!inputDone) {
                val i = codec.dequeueInputBuffer(0)
                if (i < 0) break
                else {
                    val size = codec.getInputBuffer(i)?.let { ex.readSampleData(it, 0) } ?: -1
                    if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                    else { codec.queueInputBuffer(i, 0, size, ex.sampleTime, 0); ex.advance() }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                val r = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                // some files announce half the rate they really have (HE-AAC)
                if (r != rate) { rate = r; resampler = Resampler(rate, StemCutter.RATE) }
                isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            } else if (o >= 0) {
                idle = 0
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
                val stereo = if (info.size > 0) stereo(codec.getOutputBuffer(o)!!) else FloatArray(0)
                codec.releaseOutputBuffer(o, false)
                if (stereo.isNotEmpty()) {
                    ready = resampler.push(stereo, stereo.size / 2); at = 0
                    if (ready.isNotEmpty()) return true
                }
            } else if (++idle > 1000) throw IOException("the decoder stopped answering")
        }
        return false
    }

    private fun stereo(b: ByteBuffer): FloatArray {
        b.position(info.offset); b.limit(info.offset + info.size)
        val s = b.slice().order(ByteOrder.nativeOrder())
        val width = if (isFloat) 4 else 2
        val frames = info.size / width / channels
        // after a jump the decoder starts a little early: drop what lies before the wanted moment
        val drop = (((skipBeforeUs - info.presentationTimeUs).coerceAtLeast(0) * rate) / 1_000_000).coerceAtMost(frames.toLong()).toInt()
        val out = FloatArray((frames - drop) * 2)
        val right = if (channels > 1) 1 else 0
        if (isFloat) {
            val f = s.asFloatBuffer()
            for (i in drop until frames) { out[(i - drop) * 2] = f.get(i * channels); out[(i - drop) * 2 + 1] = f.get(i * channels + right) }
        } else {
            val f = s.asShortBuffer()
            for (i in drop until frames) { out[(i - drop) * 2] = f.get(i * channels) / 32768f; out[(i - drop) * 2 + 1] = f.get(i * channels + right) / 32768f }
        }
        return out
    }

    override fun close() { runCatching { codec.stop() }; runCatching { codec.release() }; runCatching { ex.release() } }
}

/** Turns 44.1 kHz stereo sound into AAC; [sink] gets each finished packet. */
class AacEncoder(bitrate: Int, private val onFormat: (MediaFormat) -> Unit, private val sink: (ByteBuffer, MediaCodec.BufferInfo) -> Unit) : Closeable {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val info = MediaCodec.BufferInfo()
    private var frames = 0L

    init {
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, StemCutter.RATE, 2)
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    fun write(pcm: FloatArray, count: Int) {
        var at = 0
        while (at < count) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
                val b = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                b.clear()
                val n = minOf(count - at, b.remaining() / 4)
                val s = b.asShortBuffer()
                for (k in at * 2 until (at + n) * 2) s.put((pcm[k].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                codec.queueInputBuffer(i, 0, n * 4, frames * 1_000_000 / StemCutter.RATE, 0)
                at += n; frames += n
            }
            drain(0)
        }
    }

    fun finish() {
        var tries = 0
        while (true) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) { codec.queueInputBuffer(i, 0, 0, frames * 1_000_000 / StemCutter.RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
            drain(0)
            if (++tries > 500) throw IOException("the encoder stopped answering")
        }
        tries = 0
        while (!drain(10_000)) if (++tries > 500) throw IOException("the encoder never finished")
    }

    private fun drain(waitUs: Long): Boolean {
        while (true) {
            val o = codec.dequeueOutputBuffer(info, waitUs)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) onFormat(codec.outputFormat)
            else if (o >= 0) {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val b = codec.getOutputBuffer(o)!!
                    b.position(info.offset); b.limit(info.offset + info.size)
                    sink(b, info)
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
            } else return false
        }
    }

    override fun close() { runCatching { codec.stop() }; runCatching { codec.release() } }
}

/** A new .m4a file, written block by block. It appears under its name only when [finish] is done. */
class M4aFile(private val target: File, bitrate: Int = 192_000) : Closeable {
    private val part = File(target.parentFile, target.name + ".part")
    private val mux = MediaMuxer(part.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track = -1
    private var last = -1L
    private val enc = AacEncoder(bitrate, { f -> track = mux.addTrack(f); mux.start() }) { b, i ->
        if (track >= 0 && i.presentationTimeUs > last) { last = i.presentationTimeUs; mux.writeSampleData(track, b, i) }
    }

    fun write(pcm: FloatArray, frames: Int) = enc.write(pcm, frames)

    fun finish() {
        enc.finish(); mux.stop()
        target.delete()
        if (!part.renameTo(target)) throw IOException("couldn't save ${target.name}")
    }

    override fun close() { enc.close(); runCatching { mux.release() }; part.delete() }
}
