package com.ahmedsoliman.asmusic.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.FloatBuffer
import kotlin.concurrent.thread
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The DJ of the house: hears where the beats of the songs are ([BeatEar]), lays the songs on
 * each other bar for bar ([PartyPlan], [PartyDesk]) and saves the evening as one song of the
 * library. Also puts one singer over the music of another song. All of it on this phone; the
 * network that hears beats (10 MB) is fetched once.
 */
object Party {

    enum class Step { MODEL, LISTENING, MIXING }
    /** [mash] = one singer over another song's music, not a party. */
    data class Work(val step: Step, val progress: Float, val mash: Boolean, val title: String = "")
    /** One song of a finished party. */
    data class Row(val id: String, val title: String, val artist: String, val atMs: Long)
    data class Made(val id: String, val at: Long, val rows: List<Row>)
    /** Singer of [a] over the music of [b]: the files to play together, and how they were made. */
    data class Mash(val a: Song, val b: Song, val music: File, val voice: File, /** How loud the singer should be over this music. */ val level: Float,
        /** Cents. */ val key: Int, val later: Int, /** 1 = the singer keeps their speed. */ val speed: Double)

    private lateinit var app: AsMusicApp
    private val _work = MutableStateFlow<Work?>(null)
    val work: StateFlow<Work?> = _work
    private val _made = MutableStateFlow<List<Made>>(emptyList())
    /** The newest first. */
    val made: StateFlow<List<Made>> = _made
    val mash = MutableStateFlow<Mash?>(null)
    val problem = MutableStateFlow<String?>(null)
    /** Songs left out of the last party because nobody could dance to them. */
    val skipped = MutableStateFlow<List<String>>(emptyList())
    @Volatile private var stopped = false
    @Volatile private var loaded = false

    fun init(app: AsMusicApp) { this.app = app }

    private const val SHA = "1dbbac9e2410debf083d4002f2c2b12b61a42b3cde9b0f6fb27cc9e1b61e7517"
    // "Beat This!" (small) by JKU Linz, MIT licence
    private const val URL = "https://huggingface.co/jenila-ai/beat-this-small0-onnx/resolve/a1e1e4a99a55e167f4a7dc2df254ae404c2729ec/beat_this_small0.onnx"
    private fun modelFile() = File(app.filesDir, "beats/beat-1.onnx")
    fun hasModel() = modelFile().exists()

    private class Stopped : Exception()
    private class Say(m: String) : Exception(m)

    fun cancel() { stopped = true }

    /** Runs [job] on its own thread, one at a time, with the service holding the phone awake. False when busy. */
    private fun start(mash: Boolean, job: () -> Unit): Boolean {
        synchronized(this) { if (_work.value != null) return false; _work.value = Work(if (hasModel()) Step.LISTENING else Step.MODEL, 0f, mash) }
        stopped = false; problem.value = null
        StudioService.start(app)
        thread(name = "party", isDaemon = true) {
            try { job() } catch (_: Stopped) {} catch (t: Throwable) {
                CrashLog.note("party: ${t.javaClass.simpleName} ${t.message}")
                problem.value = when {
                    t is Say -> t.message
                    t is OutOfMemoryError -> "This phone doesn't have enough free memory for that right now"
                    t is java.io.IOException && app.library.musicDir.usableSpace < 100L * 1024 * 1024 -> "Not enough space on the phone"
                    else -> "Couldn't mix these songs"
                }
            } finally { _work.value = null }
        }
        return true
    }

    // ---------------------------------------------------------------- the party

    /** Lively songs the user likes, taking turns between singers; what "surprise me" plays. Blocking. */
    fun pick(count: Int): List<Song> {
        load()
        val mine = _made.value.map { it.id }.toHashSet()
        val plays = app.library.playCounts.value; val sounds = SongSense.all(); val moods = SoundSense.moods(sounds)
        val all = app.library.songs.value.filter { it.id !in mine }
        val lively = all.filter { moods[it.id] == SoundSense.Mood.LIVELY }
        val from = if (lively.size >= count) lively else lively + all.filter { moods[it.id] != SoundSense.Mood.LIVELY && moods[it.id] != SoundSense.Mood.CALM }
        val best = from.shuffled().sortedByDescending { kotlin.math.ln(1f + (plays[it.id] ?: 0)) + (sounds[it.id]?.energy ?: 0f) * 2 + Math.random().toFloat() * 1.5f }
        val turns = best.groupBy { it.artist }.values.flatMap { g -> g.mapIndexed { i, s -> i to s } }.sortedBy { it.first }.map { it.second }
        return turns.take(count)
    }

    /** Mixes [songs] into one, each heard for about [seconds] by itself. */
    fun make(songs: List<Song>, seconds: Int): Boolean = start(false) {
        skipped.value = emptyList()
        val out = ArrayList<String>(); val tracks = ArrayList<PartyPlan.Track>()
        val t0 = android.os.SystemClock.elapsedRealtime()
        ears { ear ->
            songs.forEachIndexed { i, s ->
                _work.value = Work(Step.LISTENING, i.toFloat() / songs.size, false, s.title)
                val k = runCatching { know(s, ear) }.onFailure { if (it is Stopped) throw it; CrashLog.note("party: ${s.title}: ${it.message}") }.getOrNull()
                if (k != null && PartyPlan.danceable(k.beats)) tracks += PartyPlan.Track(s.id, k.beats!!, k.loud, k.colour.takeIf { Studio.stems(s.id) != null })
                else out += s.title
            }
        }
        skipped.value = out
        if (tracks.size < 2) throw Say("I need at least two songs with a steady beat")
        val by = songs.associateBy { it.id }
        val parts = PartyPlan.plan(PartyPlan.order(tracks), seconds)
        _work.value = Work(Step.MIXING, 0f, false)
        // only a pair that the singer crosses needs the voices apart
        val apart = parts.flatMapIndexed { i, p -> if (p.into?.how == PartyPlan.How.SINGER) listOf(p.track.id, parts[i + 1].track.id) else emptyList() }.toSet()
        val desk = PartyDesk(parts) { t, ms ->
            val s = by.getValue(t.id); val st = if (t.id in apart) Studio.stems(t.id) else null
            if (st != null) StemTape(st.music.path, st.voice.path, ms) else SongTape(s.path, ms)
        }
        val day = java.text.SimpleDateFormat("d MMMM", java.util.Locale(if (Tr.arabic) "ar" else "en")).format(java.util.Date())
        val rows = parts.mapIndexed { i, p -> by.getValue(p.track.id).let { Row(it.id, it.title, it.artist, desk.starts[i]) } }
        val id = save("${tr("Tarab party")} $day", tr("Tarab DJ"), by.getValue(parts.first().track.id).artworkUrl) { file ->
            if (!desk.render({ stopped }, { _work.value = Work(Step.MIXING, it, false) }) { b, n -> file.write(b, n) }) throw Stopped()
        }
        synchronized(this) { load(); _made.value = listOf(Made(id, System.currentTimeMillis(), rows)) + _made.value; store() }
        CrashLog.note("party: ${parts.size} songs, ${(desk.lengthMs / 1000).toInt()}s of music (${parts.mapNotNull { it.into?.how }.groupingBy { it }.eachCount()}) in ${(android.os.SystemClock.elapsedRealtime() - t0) / 1000}s")
    }

    /** Writes a new song of the library and returns its id. */
    internal fun save(title: String, artist: String, art: String?, write: (M4aFile) -> Unit): String {
        val base = TitleCleaner.safeFileName("$artist - $title")
        val target = generateSequence(1) { it + 1 }.map { File(app.library.musicDir, if (it == 1) "$base.m4a" else "$base $it.m4a") }.first { !it.exists() }
        M4aFile(target).use { f -> write(f); f.finish() }
        app.library.registerDownloaded(target, if (target.nameWithoutExtension == base) title else title + target.nameWithoutExtension.removePrefix(base), artist, null, art)
        return Library.stableId(target.name)
    }

    /** Whether the DJ made this song himself. */
    fun mine(id: String): Boolean { load(); return _made.value.any { it.id == id } }

    fun forget(m: Made) = synchronized(this) { _made.value = _made.value - m; store() }

    /** Reads the list of parties. Cheap; later calls do nothing. */
    @Synchronized
    fun load() {
        if (loaded) return
        loaded = true
        runCatching {
            val f = index(); if (!f.exists()) return
            val a = JSONArray(f.readText())
            _made.value = (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                val r = o.getJSONArray("r")
                Made(o.getString("id"), o.optLong("d"), (0 until r.length()).map { r.getJSONObject(it) }.map { Row(it.getString("id"), it.optString("t"), it.optString("a"), it.optLong("ms")) })
            }
        }
    }
    private fun index() = File(app.filesDir, "parties.json")
    private fun store() {
        val a = JSONArray()
        _made.value.take(50).forEach { m ->
            val r = JSONArray(); m.rows.forEach { r.put(JSONObject().put("id", it.id).put("t", it.title).put("a", it.artist).put("ms", it.atMs)) }
            a.put(JSONObject().put("id", m.id).put("d", m.at).put("r", r))
        }
        AtomicFile.write(index(), a.toString())
    }

    // ------------------------------------------------ one singer over another song

    /** Both songs must have been through the studio. [key] in cents and [later] in bars move the singer; null = find the best key. */
    fun over(a: Song, b: Song, key: Int?, later: Int): Boolean = start(true) {
        val sa = Studio.stems(a.id); val sb = Studio.stems(b.id)
        if (sa == null || sb == null) throw Say("These songs have to be separated first")
        lateinit var ka: Known; lateinit var kb: Known
        ears { ear ->
            _work.value = Work(Step.LISTENING, 0f, true, a.title); ka = know(a, ear)
            _work.value = Work(Step.LISTENING, 0.5f, true, b.title); kb = know(b, ear)
        }
        val ba = ka.beats; val bb = kb.beats
        if (ba == null || bb == null || !PartyPlan.danceable(ba) || !PartyPlan.danceable(bb)) throw Say("One of these songs has no steady beat, so they can't be laid on each other")
        val plan = MashPlan.make(ba, sa.melody, bb, sb.melody)
        val cents = key ?: KeyFit.shift(ka.colour, kb.colour).let { (it / 100f).roundToInt() * 100 }
        _work.value = Work(Step.MIXING, 0f, true)
        val dir = File(app.cacheDir, "mash").also { d -> d.mkdirs() }
        // the page may still be playing the last one
        dir.listFiles()?.filter { it.path != mash.value?.voice?.path }?.forEach { it.delete() }
        val voice = File(dir, "voice-${System.currentTimeMillis()}.m4a")
        val total = PcmReader(sb.music.path).use { it.durationMs }
        StemTape(null, sa.voice.path, 0.0).use { tape ->
            val r = 2.0.pow(cents / 1200.0); val rate = (StemCutter.RATE * r).roundToInt()
            val line = MashPlan.line(plan, ba, bb, later)
            // made longer or shorter first, then played at another speed: the pitch moves, the time doesn't
            val s = Stretch(tape) { o -> line(o * 1000.0 / rate) * PartyDesk.PER_MS }
            val back = Resampler(rate, StemCutter.RATE)
            M4aFile(voice, 160_000).use { f ->
                val buf = FloatArray(4096 * 2); val all = total * rate / 1000; var at = 0L
                while (at < all) {
                    if (stopped) throw Stopped()
                    s.read(buf, 4096); at += 4096
                    val x = back.push(buf, 4096); f.write(x, x.size / 2)
                    if (at / 4096 % 20 == 0L) _work.value = Work(Step.MIXING, (at.toFloat() / all).coerceAtMost(1f), true)
                }
                f.finish()
            }
        }
        val level = (kb.loud.average() / ka.loud.average().coerceAtLeast(0.01)).toFloat().coerceIn(0.4f, 1.6f)
        mash.value = Mash(a, b, sb.music, voice, level, cents, later, plan.speed)
    }

    /** Saves what the page plays now as a song. Blocking; false when it failed. */
    fun keep(m: Mash, voice: Float, music: Float, progress: (Float) -> Unit): Boolean = runCatching {
        save("${m.a.title} × ${m.b.title}", m.a.artist, m.a.artworkUrl) { f ->
            PcmReader(m.music.path).use { a -> PcmReader(m.voice.path).use { b ->
                val x = FloatArray(8192); val y = FloatArray(8192); val total = (a.durationMs * PartyDesk.PER_MS).coerceAtLeast(1.0); var at = 0L
                while (true) {
                    val n = a.read(x, 4096); if (n == 0) break
                    val k = b.read(y, n); y.fill(0f, k * 2, n * 2)
                    for (i in 0 until n * 2) x[i] = VoiceMix.soft(x[i] * music + y[i] * voice)
                    f.write(x, n); at += n; progress((at / total).toFloat().coerceAtMost(1f))
                }
            } }
        }
        true
    }.onFailure { CrashLog.note("mash: ${it.javaClass.simpleName} ${it.message}") }.getOrDefault(false)

    // ---------------------------------------------------------------- what is known about a song

    /** [beats] null = no beat was found. */
    internal class Known(val beats: BeatEar.Beats?, val loud: FloatArray, /** [KeyFit.colour] */ val colour: FloatArray)

    /** Opens the network only when a song needs it. */
    private class Ears(private val file: () -> File) : Closeable {
        private var net: BeatNet? = null
        fun get(): BeatNet = net ?: BeatNet(file()).also { net = it }
        override fun close() { net?.close() }
    }
    private fun ears(use: (Ears) -> Unit) = Ears {
        val mash = _work.value?.mash == true
        NetFile.get(modelFile(), SHA, listOf(URL), { stopped }) { _work.value = Work(Step.MODEL, it, mash) }
            ?: if (stopped) throw Stopped() else throw Say("Couldn't get the beat listener. Check the internet and try again.")
    }.use(use)

    private fun know(song: Song, ears: Ears, stop: () -> Boolean = { stopped }, mine: Boolean = true): Known {
        val f = File(app.filesDir, "beats/${song.id.replace(Regex("[^A-Za-z0-9-]"), "_")}.bin")
        if (f.exists()) runCatching { return DataInputStream(f.inputStream().buffered()).use { d ->
            val n = d.readInt()
            if (n == 0) Known(null, FloatArray(0), FloatArray(0))
            else Known(BeatEar.Beats(DoubleArray(n) { d.readFloat().toDouble() }, d.readInt(), d.readDouble(), d.readFloat()), FloatArray(d.readInt()) { d.readFloat() }, FloatArray(d.readInt()) { d.readFloat() })
        } }
        f.parentFile?.mkdirs()
        val net = ears.get(); val was = _work.value.takeIf { mine }
        if (was != null) _work.value = was.copy(step = Step.LISTENING, title = song.title)
        val pcm = PcmLoad.mono(song.path, BeatEar.RATE, LONGEST, stop) ?: throw Stopped()
        val b = BeatEar.listen(pcm, net, stop)
        if (stop()) throw Stopped()
        val loud = b?.let { BeatEar.loud(pcm, it) } ?: FloatArray(0); val colour = if (b == null) FloatArray(0) else KeyFit.colour(pcm)
        DataOutputStream(f.outputStream().buffered()).use { d ->
            d.writeInt(b?.at?.size ?: 0)
            if (b != null) { b.at.forEach { d.writeFloat(it.toFloat()) }; d.writeInt(b.one); d.writeDouble(b.bpm); d.writeFloat(b.steady); d.writeInt(loud.size); loud.forEach { d.writeFloat(it) }; d.writeInt(colour.size); colour.forEach { d.writeFloat(it) } }
        }
        return Known(b, loud, colour)
    }
    /** Beats and notes of a song for the other pages of the studio. */
    internal fun learn(song: Song, d: Bench.Desk): Known = try {
        Ears { d.net(modelFile(), SHA, listOf(URL), "Getting the beat listener (once only)") }.use { know(song, it, d::stop, false) }
    } catch (_: Stopped) { throw Bench.Stopped() }
    private const val LONGEST = 8 * 60_000L

    private class BeatNet(file: File) : BeatEar.Net, Closeable {
        private val env = OrtEnvironment.getEnvironment()
        private val session: OrtSession = OrtSession.SessionOptions().let { o ->
            o.setIntraOpNumThreads(NetFile.threads()); o.setCPUArenaAllocator(false); o.setMemoryPatternOptimization(false)
            env.createSession(file.path, o)
        }
        override fun look(picture: FloatArray): Pair<FloatArray, FloatArray> =
            OnnxTensor.createTensor(env, FloatBuffer.wrap(picture), longArrayOf(1, BeatEar.WINDOW.toLong(), BeatEar.BANDS.toLong())).use { x ->
                session.run(mapOf("input_spectrogram" to x)).use { r -> read(r[0]) to read(r[1]) }
            }
        private fun read(t: Any?): FloatArray = (t as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } }
        override fun close() { runCatching { session.close() } }
    }

    // ---------------------------------------------------------------- songs as tapes

    internal fun open(path: String, fromMs: Double, late: Int = 0): PcmReader {
        val r = PcmReader(path)
        try {
            var skip = (fromMs * PartyDesk.PER_MS).toLong() + late
            // only these say exactly where they landed after a jump; the others are played up to the place
            if (File(path).extension.lowercase() in setOf("m4a", "mp4") && fromMs > 2000) {
                val to = fromMs.toLong(); r.seek(to); skip -= to * StemCutter.RATE / 1000
            }
            val b = FloatArray(8192)
            while (skip > 0) { val n = r.read(b, minOf(4096L, skip).toInt()); if (n == 0) break; skip -= n }
            return r
        } catch (t: Throwable) { r.close(); throw t }
    }

    private class SongTape(path: String, fromMs: Double) : Tape, Closeable {
        private val r = open(path, fromMs)
        override val channels = 2
        override fun read(out: FloatArray, frames: Int) = r.read(out, frames)
        override fun close() = r.close()
    }

    /** Music and singer side by side, or the singer alone. What the studio saved starts a moment late; that is taken out here. */
    private class StemTape(music: String?, voice: String, fromMs: Double) : Tape, Closeable {
        private val a = music?.let { open(it, fromMs, late) }
        private val b = try { open(voice, fromMs, late) } catch (t: Throwable) { a?.close(); throw t }
        private var x = FloatArray(8192); private var y = FloatArray(8192)
        override val channels = if (a == null) 2 else 4
        override fun read(out: FloatArray, frames: Int): Int {
            val m = a ?: return b.read(out, frames)
            if (x.size < frames * 2) { x = FloatArray(frames * 2); y = FloatArray(frames * 2) }
            val n = m.read(x, frames); val k = b.read(y, n); y.fill(0f, k * 2, n * 2)
            for (i in 0 until n) { out[4 * i] = x[2 * i]; out[4 * i + 1] = x[2 * i + 1]; out[4 * i + 2] = y[2 * i]; out[4 * i + 3] = y[2 * i + 1] }
            return n
        }
        override fun close() { a?.close(); b.close() }
    }

    /** Frames by which this phone's AAC encoder delays what it writes (about 40 ms on most): measured once with a click. */
    internal val late: Int by lazy {
        runCatching {
            val f = File(app.cacheDir, "click.m4a"); val n = StemCutter.RATE / 2; val at = n / 2
            M4aFile(f).use { m -> m.write(FloatArray(n * 2).also { for (i in 0 until 32) { it[(at + i) * 2] = 0.9f; it[(at + i) * 2 + 1] = 0.9f } }, n); m.finish() }
            val back = FloatArray(n * 4); val k = PcmReader(f.path).use { it.read(back, n * 2) }; f.delete()
            var sum = 0.0; var mid = 0.0
            for (i in 0 until k) { val e = (back[2 * i] * back[2 * i]).toDouble().pow(2); sum += e; mid += e * i }
            (mid / sum - at - 16).roundToInt().also { CrashLog.note("the encoder is $it frames late") }.takeIf { it in 0..8000 }
        }.getOrNull() ?: 0
    }
}
