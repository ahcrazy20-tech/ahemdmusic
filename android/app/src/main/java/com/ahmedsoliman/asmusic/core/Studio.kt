package com.ahmedsoliman.asmusic.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Tarab Studio: takes the singer's voice out of a song for real, with a trained network that
 * runs on this phone (nothing is uploaded). The network (30 MB) is fetched once. Every
 * prepared song gets a folder with `music.m4a`, `voice.m4a` and `melody.bin` (the tune the
 * singer sang, for the sing-along score). What the user recorded is kept in `Sung/`.
 *
 * Measured on five test songs with known answers: 11.5 dB for the voice and 16.8 dB for the
 * music; the small Spleeter model reached 8.1 and 13.0.
 */
object Studio {

    enum class Step { WAITING, MODEL, CUTTING }
    data class Job(val song: Song, val step: Step, val progress: Float, val leftSec: Int = -1)
    data class Stems(val music: File, val voice: File, val melody: ShortArray)
    data class Sung(val file: File, val title: String, val artist: String, val songId: String, val score: Int, val at: Long,
        /** Where in the song the recording begins, so the words can follow it. */ val fromMs: Long = 0L)

    private lateinit var app: AsMusicApp
    private lateinit var root: File
    private lateinit var sungDir: File

    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    /** The first one is being worked on. */
    val jobs: StateFlow<List<Job>> = _jobs
    private val _ready = MutableStateFlow<Set<String>>(emptySet())
    /** Ids of the songs whose voice and music are already apart. */
    val ready: StateFlow<Set<String>> = _ready
    private val _sung = MutableStateFlow<List<Sung>>(emptyList())
    val sung: StateFlow<List<Sung>> = _sung
    /** Why the last song failed, for the studio page. */
    val problem = MutableStateFlow<String?>(null)

    @Volatile private var cancelled = ""
    @Volatile private var loaded = false
    private var worker: Thread? = null

    fun init(app: AsMusicApp) {
        this.app = app
        root = File(app.getExternalFilesDir(null) ?: app.filesDir, "Studio")
        sungDir = File(app.getExternalFilesDir(null) ?: app.filesDir, "Sung")
    }

    /** Reads what is on the phone. Blocking, cheap; later calls do nothing. */
    @Synchronized
    fun load() {
        if (loaded) return
        root.mkdirs(); sungDir.mkdirs()
        File(root, ".nomedia").runCatching { createNewFile() }
        _ready.value = (root.listFiles() ?: emptyArray()).filter { File(it, "done").exists() }.mapNotNull { d -> runCatching { File(d, "done").readText() }.getOrNull() }.toSet()
        readSung()
        loaded = true
    }

    // the id comes from a file name, which may hold anything
    private fun folder(id: String) = File(root, MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }.take(20))

    fun stems(id: String): Stems? {
        load()
        if (id !in _ready.value) return null
        val d = folder(id)
        val s = Stems(File(d, "music.m4a"), File(d, "voice.m4a"), runCatching { readMelody(File(d, "melody.bin")) }.getOrDefault(ShortArray(0)))
        return s.takeIf { it.music.exists() && it.voice.exists() }
    }

    fun forget(id: String) { load(); folder(id).deleteRecursively(); _ready.value = _ready.value - id }

    fun bytes(): Long = (root.listFiles() ?: emptyArray()).sumOf { d -> d.listFiles()?.sumOf { it.length() } ?: 0L }

    // ---------------------------------------------------------------- the queue

    /** Puts a song in the queue; the service keeps the phone from stopping the work. */
    fun prepare(song: Song) {
        load()
        if (song.id.startsWith("stream:") || song.id in _ready.value) return
        synchronized(this) {
            if (_jobs.value.any { it.song.id == song.id }) return
            problem.value = null
            _jobs.value = _jobs.value + Job(song, Step.WAITING, 0f)
            if (worker?.isAlive != true) worker = thread(name = "studio", isDaemon = true) { work() }
        }
        StudioService.start(app)
    }

    fun cancel(id: String) {
        cancelled = id
        synchronized(this) { if (_jobs.value.firstOrNull()?.song?.id != id) _jobs.value = _jobs.value.filter { it.song.id != id } }
    }

    fun cancelAll() { _jobs.value.reversed().forEach { cancel(it.song.id) } }

    private class Stopped : Exception()

    private fun work() {
        while (true) {
            val song = synchronized(this) { _jobs.value.firstOrNull()?.song ?: run { worker = null; return } }
            cancelled = ""
            try {
                cut(song)
                _ready.value = _ready.value + song.id
            } catch (_: Stopped) {
                folder(song.id).deleteRecursively()
            } catch (t: Throwable) {
                folder(song.id).deleteRecursively()
                CrashLog.note("studio: ${song.title} failed: ${t.javaClass.simpleName} ${t.message}")
                problem.value = when {
                    t is NoModel -> "Couldn't get the voice model. Check the internet and try again."
                    t is OutOfMemoryError -> "This phone doesn't have enough free memory for that right now"
                    t is java.io.IOException && root.usableSpace < 100L * 1024 * 1024 -> "Not enough space on the phone"
                    else -> "Couldn't separate this song"
                }
            }
            synchronized(this) { _jobs.value = _jobs.value.filter { it.song.id != song.id } }
        }
    }

    private fun show(song: Song, step: Step, p: Float, left: Int = -1) =
        synchronized(this) { _jobs.value = _jobs.value.map { if (it.song.id == song.id) Job(song, step, p, left) else it } }

    private fun cut(song: Song) {
        fun stop() = cancelled == song.id
        show(song, Step.MODEL, 0f)
        val file = model({ stop() }) { show(song, Step.MODEL, it) }
        if (stop()) throw Stopped()
        val dir = folder(song.id).also { it.deleteRecursively(); it.mkdirs() }
        val t0 = SystemClock.elapsedRealtime()
        show(song, Step.CUTTING, 0f)
        val notes = ArrayList<Short>()
        val ear = PitchEar { notes.add(it) }
        VoiceNet(app, file).use { net ->
            PcmReader(song.path).use { pcm ->
                M4aFile(File(dir, "music.m4a")).use { music ->
                    M4aFile(File(dir, "voice.m4a"), 128_000).use { voice ->
                        val total = (pcm.durationMs * StemCutter.RATE / 1000).coerceAtLeast(1)
                        var done = 0L
                        val cutter = StemCutter(net::run) { v, m, n ->
                            if (stop()) throw Stopped()
                            for (i in 0 until n) ear.push((v[2 * i] + v[2 * i + 1]) * 0.5f)
                            voice.write(v, n); music.write(m, n)
                            done += n
                            val p = (done.toFloat() / total).coerceIn(0f, 1f)
                            val spent = SystemClock.elapsedRealtime() - t0
                            show(song, Step.CUTTING, p, (spent * (1 - p) / p / 1000).toInt())
                        }
                        val block = FloatArray(8192 * 2)
                        while (true) { val n = pcm.read(block, 8192); if (n == 0) break; cutter.push(block, n) }
                        cutter.finish()
                        if (done < StemCutter.RATE) throw java.io.IOException("nothing to separate")
                        voice.finish(); music.finish()
                    }
                }
            }
        }
        writeMelody(File(dir, "melody.bin"), Melody.tidy(notes.toShortArray()))
        // written last: a folder without it is unfinished work
        File(dir, "done").writeText(song.id)
        CrashLog.note("studio: separated ${song.title} in ${(SystemClock.elapsedRealtime() - t0) / 1000}s")
    }

    private fun writeMelody(f: File, m: ShortArray) {
        val b = ByteBuffer.allocate(m.size * 2); m.forEach { b.putShort(it) }; f.writeBytes(b.array())
    }
    private fun readMelody(f: File): ShortArray { val b = ByteBuffer.wrap(f.readBytes()).asShortBuffer(); return ShortArray(b.remaining()) { b.get() } }

    // ---------------------------------------------------------------- the network

    private class NoModel : Exception("model unavailable")

    private const val MODEL_SHA = "229ad3bb96a037e89d8ed86732d6d3675856e6a07c3e3f02896eac01ec7ee4be"
    // "UVR MDX-NET 1" by the Ultimate Vocal Remover authors (MIT licence), from two places
    private val MODEL_URLS = listOf(
        "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/UVR_MDXNET_1_9703.onnx",
        "https://huggingface.co/LeeAeron/uvr_mdx-net/resolve/aec129801d2f6d8c44e27d1524991dddfb0988ab/UVR_MDXNET_1_9703.onnx"
    )

    private fun modelFile() = File(app.filesDir, "studio/voice-1.onnx")
    fun hasModel() = modelFile().exists()

    private fun model(stop: () -> Boolean, progress: (Float) -> Unit): File {
        val f = modelFile()
        if (f.exists()) return f
        val fresh = File(f.parentFile, "voice-new.onnx")
        for (u in MODEL_URLS) {
            if (stop()) throw Stopped()
            Net.download(u, fresh, isCancelled = stop, onProgress = progress) ?: continue
            // a file that isn't exactly the one we tested is never run
            if (sha(fresh) == MODEL_SHA && fresh.renameTo(f)) return f
            CrashLog.note("studio: wrong model file from $u"); fresh.delete()
        }
        if (stop()) throw Stopped()
        throw NoModel()
    }

    private fun sha(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; d.update(b, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    private class VoiceNet(ctx: Context, file: File) : Closeable {
        private val env = OrtEnvironment.getEnvironment()
        private val session: OrtSession
        private val input: FloatBuffer = ByteBuffer.allocateDirect(4 * StemCutter.BINS * StemCutter.FRAMES * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        private val output = FloatArray(4 * StemCutter.BINS * StemCutter.FRAMES)

        init {
            val mem = ActivityManager.MemoryInfo().also { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
            if (mem.availMem < 700L * 1024 * 1024) throw OutOfMemoryError("only ${mem.availMem shr 20} MB free")
            val o = OrtSession.SessionOptions()
            // the fast cores only; the slow ones would hold the others up
            o.setIntraOpNumThreads((Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4))
            // half the memory for a few percent of the speed
            o.setCPUArenaAllocator(false); o.setMemoryPatternOptimization(false)
            session = env.createSession(file.path, o)
        }

        fun run(spec: FloatArray): FloatArray {
            input.clear(); input.put(spec); input.flip()
            OnnxTensor.createTensor(env, input, longArrayOf(1, 4, StemCutter.BINS.toLong(), StemCutter.FRAMES.toLong())).use { t ->
                session.run(mapOf("input" to t)).use { r -> (r[0] as OnnxTensor).floatBuffer.get(output) }
            }
            return output
        }

        override fun close() { runCatching { session.close() } }
    }

    // ---------------------------------------------------------------- results

    /** Puts the song without its singer into the library, where it plays like any other (car, widgets…). */
    fun saveMusicOnly(song: Song): Boolean {
        val s = stems(song.id) ?: return false
        val name = TitleCleaner.safeFileName("${song.artist} - ${song.title} (${tr("Music only")})") + ".m4a"
        val target = File(app.library.musicDir, name)
        return runCatching {
            s.music.copyTo(target, overwrite = true)
            app.library.registerDownloaded(target, "${song.title} (${tr("Music only")})", song.artist, null, song.artworkUrl)
            true
        }.getOrElse { target.delete(); false }
    }

    fun newSungFile(): File { load(); return File(sungDir, "sung-${System.currentTimeMillis()}.m4a") }

    @Synchronized
    fun addSung(s: Sung) {
        _sung.value = listOf(s) + _sung.value
        writeSung()
    }

    @Synchronized
    fun deleteSung(s: Sung) { s.file.delete(); _sung.value = _sung.value - s; writeSung() }

    private fun sungIndex() = File(app.filesDir, "sung.json")

    private fun writeSung() = runCatching {
        val a = JSONArray()
        _sung.value.forEach { a.put(JSONObject().put("f", it.file.name).put("t", it.title).put("a", it.artist).put("s", it.songId).put("p", it.score).put("d", it.at).put("o", it.fromMs)) }
        AtomicFile.write(sungIndex(), a.toString())
    }

    private fun readSung() = runCatching {
        if (!sungIndex().exists()) return@runCatching
        val a = JSONArray(sungIndex().readText())
        _sung.value = (0 until a.length()).map { a.getJSONObject(it) }.map {
            Sung(File(sungDir, it.getString("f")), it.optString("t"), it.optString("a"), it.optString("s"), it.optInt("p", -1), it.optLong("d"), it.optLong("o"))
        }.filter { it.file.exists() }
    }
}
