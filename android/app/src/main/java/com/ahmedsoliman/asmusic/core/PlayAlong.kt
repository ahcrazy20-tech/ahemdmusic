package com.ahmedsoliman.asmusic.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer

/** What somebody with an instrument needs to know about a song: its chords, beat, tuning and maqam. Kept in `chords/`. */
object PlayAlong {
    class Sheet(val chords: List<Chords.Chord>, val bpm: Int, /** Beats in ms, every fourth from [one] opens a bar. */ val beats: IntArray, val one: Int, /** Cents above concert pitch. */ val off: Int,
        val maqam: Maqam.Kind?, val other: Maqam.Kind?, /** Its first note, 0 = C. */ val tonic: Int, val sure: Float, /** Heard from the singer alone, not from the whole sound. */ val fromVoice: Boolean)

    private lateinit var app: AsMusicApp
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version
    fun init(app: AsMusicApp) { this.app = app }
    private fun file(id: String) = File(app.filesDir, "chords/${Bench.hash(id)}.json")

    /** Touches the disk. */
    fun of(id: String): Sheet? {
        val f = file(id); if (!f.exists()) return null
        return runCatching {
            val o = JSONObject(f.readText()); val c = o.getJSONArray("c"); val b = o.getJSONArray("b")
            Sheet((0 until c.length()).map { c.getJSONArray(it) }.map { Chords.Chord(it.getInt(0), it.getInt(1), it.getInt(2), Chords.Kind.valueOf(it.getString(3))) },
                o.optInt("bpm"), IntArray(b.length()) { b.getInt(it) }, o.optInt("one"), o.optInt("off"),
                o.optString("m").ifEmpty { null }?.let { Maqam.Kind.valueOf(it) }, o.optString("m2").ifEmpty { null }?.let { Maqam.Kind.valueOf(it) }, o.optInt("t"), o.optDouble("s", 0.0).toFloat(), o.optBoolean("v"))
        }.getOrNull()
    }

    fun listen(song: Song) {
        if (song.id.startsWith("stream:")) return
        Bench.add(Bench.Kind.CHORDS, song.id, song.title) { d ->
            val net = d.net(File(app.filesDir, "chords/crema-1.onnx"), SHA, listOf(URL), "Getting the chord listener (3 MB, once only)")
            d.show("Listening for the beat", -1f)
            val known = Party.learn(song, d)
            d.show("Listening for the chords", 0f)
            val tags = tags(net, song, d)
            val chords = Chords.sheet(tags, known.beats?.at)
            d.show("Finding the maqam", -1f)
            val stems = Studio.stems(song.id)
            val voice = stems?.melody?.let { Maqam.ofMelody(it) }
            // without a beat nobody has looked at the notes yet
            var colour = known.colour; var end: FloatArray? = null
            if (voice == null || colour.isEmpty()) {
                val pcm = PcmLoad.mono(song.path, BeatEar.RATE, 8 * 60_000L, d::stop) ?: throw Bench.Stopped()
                if (colour.isEmpty()) colour = KeyFit.colour(pcm)
                if (pcm.size > 60 * BeatEar.RATE) end = KeyFit.colour(pcm.copyOfRange(pcm.size - 25 * BeatEar.RATE, pcm.size - 3 * BeatEar.RATE))
            }
            val m = voice ?: Maqam.ofSound(colour, end)
            d.check()
            val o = JSONObject().put("bpm", known.beats?.bpm?.let { Math.round(it).toInt() } ?: 0).put("one", known.beats?.one ?: 0).put("off", Chords.off(colour))
                .put("c", JSONArray().also { a -> chords.forEach { a.put(JSONArray().put(it.fromMs).put(it.toMs).put(it.root).put(it.kind.name)) } })
                .put("b", JSONArray().also { a -> known.beats?.at?.forEach { a.put(it.toInt()) } })
            if (m != null) o.put("m", m.kind.name).put("m2", m.other.name).put("t", m.note).put("s", m.sure.toDouble()).put("v", voice != null)
            AtomicFile.write(file(song.id), o.toString())
            _version.value++
        }
    }

    fun forget(id: String) { file(id).delete(); _version.value++ }

    /** The network hears a minute at a time, with a few seconds on both sides that aren't used. */
    private fun tags(net: File, song: Song, d: Bench.Desk): FloatArray {
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().also { it.setIntraOpNumThreads(NetFile.threads()); it.setCPUArenaAllocator(false); it.setMemoryPatternOptimization(false) }
        val out = ArrayList<FloatArray>(); val edge = 24; val step = 600           // in answers of the network
        env.createSession(net.path, opts).use { s ->
            PcmReader(song.path).use { r ->
                val total = (minOf(r.durationMs, LONGEST) * Chords.RATE / 1000).toInt(); val buf = FloatArray(8192 * 2)
                var pcm = FloatArray((step + 2 * edge) * Chords.HOP); var held = edge * Chords.HOP; var read = 0; var over = false
                while (!over) {
                    while (held < pcm.size) {
                        d.check()
                        val k = if (read >= total) 0 else r.read(buf, minOf(8192, pcm.size - held)); if (k == 0) { over = true; break }
                        for (i in 0 until k) pcm[held + i] = (buf[2 * i] + buf[2 * i + 1]) * 0.5f
                        held += k; read += k
                    }
                    if (over) pcm.fill(0f, held, pcm.size)
                    val t = OnnxTensor.createTensor(env, FloatBuffer.wrap(pcm), longArrayOf(1, pcm.size.toLong())).use { x ->
                        s.run(mapOf("audio" to x), setOf("chord_tag")).use { a -> (a[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } } }
                    }
                    val n = if (over) (held / Chords.HOP - edge).coerceIn(0, step + edge) else step
                    out += t.copyOfRange(edge * Chords.LABELS, minOf(t.size, (edge + n) * Chords.LABELS))
                    System.arraycopy(pcm, step * Chords.HOP, pcm, 0, 2 * edge * Chords.HOP); held = 2 * edge * Chords.HOP
                    d.show("Listening for the chords", (read.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f))
                }
            }
        }
        val all = FloatArray(out.sumOf { it.size }); var at = 0; out.forEach { it.copyInto(all, at); at += it.size }
        return all
    }

    private const val LONGEST = 40 * 60_000L
    // CREMA's chord network by Brian McFee and Juan Pablo Bello (BSD 2-Clause), converted by the Silly MIDI Tools project
    private const val SHA = "3222e641f23f668caabb48498d8d4db258216753af8d1da2753da002eb786c1e"
    private const val URL = "https://huggingface.co/thebluescreen/crema-chords-onnx/resolve/302ae89e3ed7753fc8da9cb08274aff446d8fe47/crema_chords.onnx"
}
