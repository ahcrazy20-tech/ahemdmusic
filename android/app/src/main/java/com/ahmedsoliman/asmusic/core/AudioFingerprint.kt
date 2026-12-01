package com.ahmedsoliman.asmusic.core

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Finds the **same recording** even when the file names, tags and bitrates differ —
 * name matching can't do that, so this listens to the audio itself.
 *
 * Three layers, cheapest first:
 *
 *  1. **Audio-only MD5** — hashes the audio frames while *skipping ID3 tags*, so the same
 *     download re-tagged twice (different title, different artwork) hashes identically.
 *     Costs a file read, no decoding.
 *  2. **Duration** — a candidate must be within ~2.5% of the same length. Cheap filter
 *     that removes almost every non-match before the expensive step.
 *  3. **Loudness envelope** — 60 seconds from the middle of the track are decoded to PCM
 *     and reduced to 120 RMS buckets, normalised. The same recording encoded at 128 and
 *     320 kbps still produces nearly the same shape, so a cosine similarity above ~0.93
 *     (checked at ±2 bucket shifts, in case one file has a longer silent intro) means
 *     "same song".
 *
 * Fingerprints are cached in `files/fingerprints.json`, keyed by file size, so a rescan
 * only decodes what is new.
 */
object AudioFingerprint {

    private const val BUCKETS = 120
    private const val WINDOW_SEC = 60
    private const val SIMILARITY = 0.93

    data class Print(val songId: String, val size: Long, val hash: String, val durationMs: Long, val env: FloatArray)

    private lateinit var cacheFile: File
    private val cache = HashMap<String, Print>()

    fun init(ctx: android.content.Context) {
        cacheFile = File(ctx.filesDir, "fingerprints.json")
    }

    // Each print holds a 120-point envelope, so this file grows with the library. It
    // used to be parsed on the main thread at every app start; now only when the
    // duplicate finder or the identifier first needs it.
    private val loaded: Boolean by lazy { load(); true }

    private fun load() {
        runCatching {
            if (!cacheFile.exists()) return@runCatching
            val arr = JSONArray(cacheFile.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val envArr = o.optJSONArray("env") ?: continue
                val env = FloatArray(envArr.length()) { envArr.optDouble(it, 0.0).toFloat() }
                val p = Print(
                    o.optString("id"), o.optLong("size"), o.optString("hash"),
                    o.optLong("dur"), env
                )
                cache[p.songId] = p
            }
        }
    }

    private fun persist() = runCatching {
        loaded
        val arr = JSONArray()
        cache.values.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.songId).put("size", p.size).put("hash", p.hash)
                    .put("dur", p.durationMs)
                    .put("env", JSONArray().apply { p.env.forEach { put(it.toDouble()) } })
            )
        }
        cacheFile.writeText(arr.toString())
    }

    /** Blocking. Decodes only when the cache misses. */
    fun of(song: Song): Print? {
        loaded
        val f = File(song.path)
        if (!f.exists()) return null
        cache[song.id]?.let { if (it.size == f.length()) return it }

        val hash = audioHash(f) ?: return null
        val (durationMs, env) = envelope(f) ?: (0L to FloatArray(0))
        val p = Print(song.id, f.length(), hash, durationMs, env)
        cache[song.id] = p
        return p
    }

    /**
     * Groups songs that are the same recording. [onProgress] reports done/total so the
     * UI can show a bar — decoding a large library takes a while.
     */
    fun duplicateGroups(
        library: Library,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): List<List<Song>> {
        val songs = library.songs.value
        val prints = ArrayList<Pair<Song, Print>>(songs.size)
        songs.forEachIndexed { i, s ->
            of(s)?.let { prints.add(s to it) }
            onProgress(i + 1, songs.size)
        }
        persist()

        val used = HashSet<String>()
        val groups = ArrayList<List<Song>>()

        for ((songA, a) in prints) {
            if (!used.add(songA.id)) continue
            val group = ArrayList<Song>()
            group.add(songA)
            for ((songB, b) in prints) {
                if (songB.id in used) continue
                if (sameRecording(a, b)) {
                    group.add(songB)
                    used.add(songB.id)
                }
            }
            if (group.size > 1) groups.add(group)
        }
        return groups.sortedByDescending { it.size }
    }

    fun sameRecording(a: Print, b: Print): Boolean {
        if (a.hash.isNotEmpty() && a.hash == b.hash) return true          // identical audio
        if (a.durationMs <= 0 || b.durationMs <= 0) return false
        val diff = abs(a.durationMs - b.durationMs).toDouble() / max(a.durationMs, b.durationMs)
        if (diff > 0.025) return false                                    // different length
        if (a.env.isEmpty() || b.env.isEmpty()) return false
        return bestSimilarity(a.env, b.env) >= SIMILARITY
    }

    /** Cosine similarity, retried at small shifts so a longer intro doesn't break it. */
    private fun bestSimilarity(x: FloatArray, y: FloatArray): Double {
        var best = 0.0
        for (shift in -2..2) {
            var dot = 0.0
            var nx = 0.0
            var ny = 0.0
            for (i in x.indices) {
                val j = i + shift
                if (j < 0 || j >= y.size) continue
                dot += x[i] * y[j]
                nx += x[i] * x[i]
                ny += y[j] * y[j]
            }
            if (nx > 0 && ny > 0) best = max(best, dot / (sqrt(nx) * sqrt(ny)))
        }
        return best
    }

    // -------------------------------------------------------------- layer 1

    /** MD5 of the audio payload only — ID3v2 header and ID3v1 trailer are skipped. */
    private fun audioHash(file: File): String? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            var start = 0L
            val header = ByteArray(10)
            raf.readFully(header)
            if (String(header, 0, 3, Charsets.ISO_8859_1) == "ID3") {
                val size = ((header[6].toInt() and 0x7F) shl 21) or
                    ((header[7].toInt() and 0x7F) shl 14) or
                    ((header[8].toInt() and 0x7F) shl 7) or
                    (header[9].toInt() and 0x7F)
                start = 10L + size
            }
            var end = raf.length()
            if (end - start > 128) {
                raf.seek(end - 128)
                val tag = ByteArray(3)
                raf.readFully(tag)
                if (String(tag, Charsets.ISO_8859_1) == "TAG") end -= 128
            }
            if (end <= start) return null

            val md = MessageDigest.getInstance("MD5")
            raf.seek(start)
            val buf = ByteArray(256 * 1024)
            var remaining = end - start
            while (remaining > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n <= 0) break
                md.update(buf, 0, n)
                remaining -= n
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
    }.getOrNull()

    // -------------------------------------------------------------- layer 3

    /** Decodes a window from the middle of the file into [BUCKETS] RMS values. */
    private fun envelope(file: File): Pair<Long, FloatArray>? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(file.absolutePath)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) {
                    track = i; format = f; break
                }
            }
            if (track < 0 || format == null) return null
            val durationUs = runCatching { format.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
            val channels = runCatching { format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2)

            // middle window, so intros/outros don't dominate the shape
            val windowUs = WINDOW_SEC * 1_000_000L
            val startUs = if (durationUs > windowUs) (durationUs - windowUs) / 2 else 0L
            val endUs = if (durationUs > windowUs) startUs + windowUs else durationUs

            extractor.selectTrack(track)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()

            val span = (endUs - startUs).coerceAtLeast(1L)
            val sums = DoubleArray(BUCKETS)
            val counts = IntArray(BUCKETS)
            val info = MediaCodec.BufferInfo()
            var sawInput = false
            var guard = 0

            while (guard++ < 20000) {
                if (!sawInput) {
                    val inIndex = codec.dequeueInputBuffer(10000)
                    if (inIndex >= 0) {
                        val buf = codec.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(buf, 0)
                        val sampleTime = extractor.sampleTime
                        if (sampleSize < 0 || sampleTime > endUs) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            sawInput = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, sampleSize, sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 10000)
                if (outIndex >= 0) {
                    if (info.size > 0) {
                        val out = codec.getOutputBuffer(outIndex)!!
                        val bucket = (((info.presentationTimeUs - startUs).toDouble() / span) * BUCKETS)
                            .toInt().coerceIn(0, BUCKETS - 1)
                        var sum = 0.0
                        var n = 0
                        val step = 2 * channels * 8   // sample a slice, not every frame
                        var i = out.position()
                        val limit = out.limit() - 1
                        while (i < limit) {
                            val v = (out.get(i + 1).toInt() shl 8) or (out.get(i).toInt() and 0xFF)
                            val s = v.toShort().toDouble() / 32768.0
                            sum += s * s
                            n++
                            i += step
                        }
                        if (n > 0) {
                            sums[bucket] += sum / n
                            counts[bucket]++
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }

            val env = FloatArray(BUCKETS) { i ->
                if (counts[i] == 0) 0f else sqrt(sums[i] / counts[i]).toFloat()
            }
            val peak = env.maxOrNull() ?: 0f
            if (peak > 0f) for (i in env.indices) env[i] = env[i] / peak
            (durationUs / 1000) to env
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    fun clearCache() {
        loaded
        cache.clear()
        runCatching { if (::cacheFile.isInitialized) cacheFile.delete() }
    }
}
