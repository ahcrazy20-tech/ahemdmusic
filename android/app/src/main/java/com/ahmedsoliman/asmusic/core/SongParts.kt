package com.ahmedsoliman.asmusic.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer

/** The parts of a song ([SongMap]), found once and kept in `parts/`. */
object SongParts {
    private lateinit var app: AsMusicApp
    private val known = java.util.concurrent.ConcurrentHashMap<String, List<SongMap.Part>>()
    private val _version = MutableStateFlow(0)
    /** Changes when a song was cut into its parts. */
    val version: StateFlow<Int> = _version

    fun init(app: AsMusicApp) { this.app = app }

    private fun file(id: String) = File(app.filesDir, "parts/${Bench.hash(id)}.json")
    private fun model() = File(app.filesDir, "parts/tags-1.onnx")
    fun hasModel() = model().exists()

    /** null = not listened to yet; empty = the song has no parts to speak of. Reads a small file the first time. */
    fun of(id: String): List<SongMap.Part>? {
        known[id]?.let { return it }
        val f = file(id); if (!f.exists()) return null
        return runCatching {
            val a = JSONArray(f.readText())
            (0 until a.length()).map { a.getJSONArray(it) }.map { SongMap.Part(SongMap.Kind.valueOf(it.getString(0)), it.getInt(1), it.getInt(2), it.getInt(3)) }
        }.getOrNull()?.also { known[id] = it }
    }

    fun find(song: Song, quiet: Boolean = false) {
        if (song.id.startsWith("stream:") || of(song.id) != null) return
        Bench.add(Bench.Kind.PARTS, song.id, song.title, quiet) { listen(song, it) }
    }

    /** Listens to the song now, as a part of the work at [d]. */
    internal fun listen(song: Song, d: Bench.Desk): List<SongMap.Part> {
        of(song.id)?.let { return it }
        val net = d.net(model(), SHA, listOf(URL), "Getting the listener (6 MB, once only)")
        val text = "Finding the parts of the song"
        d.show(text, 0f)
        val parts = TagNet(net).use { n ->
            PcmReader(song.path).use { r ->
                val ear = TagEar(n); val slow = Resampler(StemCutter.RATE, TagEar.RATE)
                val buf = FloatArray(8192 * 2); val total = (r.durationMs * StemCutter.RATE / 1000).coerceAtLeast(1); var read = 0L
                while (true) {
                    d.check()
                    val k = r.read(buf, 8192); if (k == 0) break
                    read += k
                    val s = slow.push(buf, k)
                    ear.push(FloatArray(s.size / 2) { (s[2 * it] + s[2 * it + 1]) * 0.5f })
                    if (read / 8192 % 60 == 0L) d.show(text, (read.toFloat() / total).coerceIn(0f, 1f))
                }
                SongMap.parts(ear.finish())
            }
        }
        val a = JSONArray(); parts.forEach { a.put(JSONArray().put(it.kind.name).put(it.from).put(it.to).put(it.number)) }
        AtomicFile.write(file(song.id), a.toString())
        known[song.id] = parts; _version.value++
        return parts
    }

    /** A long song that starts playing is listened to by itself, once the user has used the parts before. */
    fun playing(song: Song, durationMs: Long) {
        if (durationMs >= LONG_MS && hasModel() && !app.prefs.saver.value && !Party.mine(song.id)) find(song, quiet = true)
    }

    /** What a part is called: the first words sung in it when the lyrics know their time, otherwise its kind. */
    fun name(p: SongMap.Part): String = when (p.kind) {
        SongMap.Kind.INTRO -> "Introduction"; SongMap.Kind.SUNG -> "Verse ${p.number}"; SongMap.Kind.MUSIC -> "Music"
        SongMap.Kind.CLAP -> "Applause"; SongMap.Kind.TALK -> "Talking"; SongMap.Kind.END -> "Ending"
    }
    fun words(p: SongMap.Part, lines: List<Lyrics.Line>): String =
        if (p.kind != SongMap.Kind.SUNG) "" else lines.firstOrNull { it.atMs >= p.from * 1000L - 2500 && it.atMs < p.to * 1000L && it.text.isNotBlank() }?.text.orEmpty()

    private class TagNet(file: File) : TagEar.Net, Closeable {
        private val env = OrtEnvironment.getEnvironment()
        private val session: OrtSession = OrtSession.SessionOptions().let { o ->
            o.setIntraOpNumThreads(NetFile.threads()); o.setCPUArenaAllocator(false); o.setMemoryPatternOptimization(false)
            env.createSession(file.path, o)
        }
        override fun look(pictures: FloatArray, count: Int): FloatArray =
            OnnxTensor.createTensor(env, FloatBuffer.wrap(pictures, 0, count * TagEar.BANDS * TagEar.WIDTH), longArrayOf(count.toLong(), TagEar.BANDS.toLong(), TagEar.WIDTH.toLong())).use { x ->
                session.run(mapOf("feats" to x)).use { r -> (r[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } } }
            }
        override fun close() { runCatching { session.close() } }
    }

    private const val LONG_MS = 8 * 60_000L
    // "CED-tiny" by Heinrich Dinkel and others (Apache 2.0), as packed by the sherpa-onnx project
    private const val SHA = "73aa22e783115f6a4ae169b36089907e07d0fd44795595eddea9c1bfc74cc945"
    private const val URL = "https://huggingface.co/k2-fsa/sherpa-onnx-ced-tiny-audio-tagging-2024-04-19/resolve/efe3a5cfad74e56598d855d055006903adc00e38/model.int8.onnx"
}
