package com.ahmedsoliman.asmusic.core

import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * An episode about a singer ([StoryPlan]): the facts from Wikipedia, the words from the AI when
 * there is a key (otherwise the page's own sentences), the voice of this phone, and the user's own
 * songs in between. Saved in the library like a song.
 */
object Story {
    /** [text] = what is said, to read along; [url] = the page it comes from. */
    data class Made(val id: String, val singer: String, val text: String, val url: String, val at: Long)

    private lateinit var app: AsMusicApp
    private val _made = MutableStateFlow<List<Made>>(emptyList())
    /** The newest first. */
    val made: StateFlow<List<Made>> = _made
    private var loaded = false
    fun init(app: AsMusicApp) { this.app = app }
    private fun index() = File(app.filesDir, "stories.json")

    @Synchronized fun load() {
        if (loaded) return
        loaded = true
        runCatching {
            val a = JSONArray(index().takeIf { it.exists() }?.readText() ?: return)
            _made.value = (0 until a.length()).map { a.getJSONObject(it) }.map { Made(it.getString("id"), it.getString("s"), it.optString("t"), it.optString("u"), it.optLong("at")) }
        }
    }
    @Synchronized private fun add(m: Made) {
        load(); _made.value = listOf(m) + _made.value
        val a = JSONArray(); _made.value.forEach { a.put(JSONObject().put("id", it.id).put("s", it.singer).put("t", it.text).put("u", it.url).put("at", it.at)) }
        AtomicFile.write(index(), a.toString())
    }
    fun mine(id: String): Boolean { load(); return _made.value.any { it.id == id } }

    /** The songs on the phone an episode about [singer] can play from. */
    fun songs(singer: String): List<Song> {
        val counts = app.library.playCounts.value
        return AgentTools.bySinger(app.library.songs.value, singer).filter { !Party.mine(it.id) && !mine(it.id) }.sortedByDescending { counts[it.id] ?: 0 }
    }

    fun make(singer: String) = Bench.add(Bench.Kind.STORY, singer, singer) { d ->
        d.show("Reading about the singer", -1f)
        val songs = songs(singer).take(5)
        if (songs.isEmpty()) throw Bench.Say("There is no song by this singer on the phone")
        val bio = SongFacts.bio(singer) ?: throw Bench.Say("Couldn't find a page about this singer")
        val text = StoryPlan.tidy(SongFacts.page(bio) ?: throw Bench.Say("Couldn't read the page about this singer. Check the internet and try again."))
        d.check()
        val titles = songs.map { it.title }
        val arabic = Tr.arabic || ArabArtists.hasArabic(text)
        d.show("Writing the episode", -1f)
        val beats = (if (app.ai.isConfigured()) StoryPlan.ask(text, singer, titles, arabic).let { (s, u) -> app.ai.chat(s, u, 0.5, 2600, strong = true) }?.let { StoryPlan.read(it, text, songs.size) } else null)
            ?: StoryPlan.plain(text, singer, titles)
        if (beats.isEmpty()) throw Bench.Say("The page about this singer is too short for a story")
        d.check()
        val dir = File(app.cacheDir, "story").also { it.deleteRecursively(); it.mkdirs() }
        try {
            val said = Speaker(ArabArtists.hasArabic(beats[0].say)).use { v ->
                beats.mapIndexed { i, b -> d.check(); d.show("Recording the voice", i.toFloat() / beats.size); File(dir, "$i.wav").also { v.say(b.say, it) } }
            }
            val heard = beats.map { it.song }.filter { it >= 0 }
            // a song is best known by the moment the singer comes in; without it, somewhere in the first third
            val starts = heard.associateWith { i ->
                val s = songs[i]
                val parts = try { SongParts.listen(s, d) } catch (e: Bench.Stopped) { throw e } catch (e: Exception) { CrashLog.note("story: parts ${e.message}"); emptyList() }
                val long = PcmReader(s.path).use { it.durationMs }
                (parts.firstOrNull { it.kind == SongMap.Kind.SUNG }?.let { it.from * 1000L - 800 } ?: (long * 3 / 10)).coerceIn(0, (long - StoryPlan.CLIP).coerceAtLeast(0))
            }
            d.show("Putting the episode together", 0f)
            val voices = said.map { f -> val p = PcmLoad.mono(f.path, 16000, 10 * 60_000L)!!; (p.size / 16L) to level(p, 0.11f) }
            val pieces = StoryPlan.lay(voices.map { it.first }, beats.map { it.song })
            val total = pieces.maxOf { it.to } + 300
            val id = Party.save("${tr("The story of")} $singer", singer, songs[0].artworkUrl) { out -> mix(pieces, total, said, voices.map { it.second }, songs, starts, d, out) }
            runCatching { Artwork.file(songs[0].id).takeIf { it.exists() }?.copyTo(Artwork.file(id), overwrite = true) }
            add(Made(id, singer, beats.joinToString("\n\n") { it.say }, bio.url, System.currentTimeMillis()))
        } finally { dir.deleteRecursively() }
    }

    /** How much louder [pcm] has to be so that voice and songs, all recorded differently, sit at the same loudness. Silence doesn't count. */
    private fun level(pcm: FloatArray, want: Float): Float {
        var sum = 0.0; var n = 0
        for (x in pcm) if (x > 0.01f || x < -0.01f) { sum += x * x; n++ }
        return if (n == 0) 1f else (want / sqrt(sum / n).toFloat()).coerceIn(0.2f, 5f)
    }

    private fun mix(pieces: List<StoryPlan.Piece>, totalMs: Long, said: List<File>, loud: List<Float>, songs: List<Song>, starts: Map<Int, Long>, d: Bench.Desk, out: M4aFile) {
        class Open(val p: StoryPlan.Piece, val r: PcmReader, val gain: Float)
        val open = ArrayList<Open>(); val left = pieces.sortedBy { it.from }.toMutableList()
        val block = 1024; val b = FloatArray(block * 2); val o = FloatArray(block * 2); var at = 0L; val total = totalMs * StemCutter.RATE / 1000
        try {
            while (at < total) {
                d.check(); o.fill(0f)
                val now = at * 1000 / StemCutter.RATE
                while (left.isNotEmpty() && left[0].from <= now) {
                    val p = left.removeAt(0)
                    if (p.voice) open += Open(p, PcmReader(said[p.index].path), loud[p.index])
                    else {
                        val s = songs[p.index]; val from = starts[p.index] ?: 0
                        val g = PcmReader(s.path).use { r -> r.seek(from); val t = FloatArray(StemCutter.RATE * 2 * 12); val n = r.read(t, StemCutter.RATE * 12); level(t.copyOf(n * 2), 0.12f) }
                        open += Open(p, PcmReader(s.path).also { it.seek(from) }, g.coerceAtMost(2f))
                    }
                }
                val it = open.iterator()
                while (it.hasNext()) {
                    val x = it.next(); val n = x.r.read(b, block)
                    val g0 = x.p.gain(now - x.p.from) * x.gain; val g1 = x.p.gain(now + 23 - x.p.from) * x.gain
                    for (i in 0 until n) { val g = g0 + (g1 - g0) * i / block; o[2 * i] += b[2 * i] * g; o[2 * i + 1] += b[2 * i + 1] * g }
                    if (n < block || (!x.p.voice && now >= x.p.to)) { x.r.close(); it.remove() }
                }
                for (i in o.indices) o[i] = VoiceMix.soft(o[i])
                out.write(o, block); at += block
                if (at / block % 200 == 0L) d.show("Putting the episode together", at.toFloat() / total)
            }
        } finally { open.forEach { it.r.close() } }
    }

    /** The phone's own voice, writing into files. */
    private class Speaker(arabic: Boolean) : Closeable {
        private val tts: TextToSpeech
        @Volatile private var done: CountDownLatch? = null
        @Volatile private var failed = false
        init {
            val up = CountDownLatch(1); var ok = false
            tts = TextToSpeech(app) { ok = it == TextToSpeech.SUCCESS; up.countDown() }
            if (!up.await(20, TimeUnit.SECONDS) || !ok) { tts.shutdown(); throw Bench.Say("This phone has no voice to read with. Install one in the phone's settings under Text-to-speech") }
            val lang = if (arabic) Locale("ar") else Locale.US
            if (tts.setLanguage(lang) < TextToSpeech.LANG_AVAILABLE) { tts.shutdown(); throw Bench.Say("This phone has no voice for this language. Install one in the phone's settings under Text-to-speech") }
            // the best of the voices that are on the phone
            runCatching {
                tts.voices.orEmpty().filter { it.locale.language == lang.language && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                    .maxByOrNull { it.quality }?.takeIf { it.quality > (tts.voice?.quality ?: 0) }?.let { tts.voice = it }
            }
            tts.setSpeechRate(0.96f)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { done?.countDown() }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { failed = true; done?.countDown() }
            })
        }
        fun say(text: String, to: File) {
            val l = CountDownLatch(1); done = l; failed = false
            val r = tts.synthesizeToFile(text.take(TextToSpeech.getMaxSpeechInputLength() - 1), Bundle(), to, to.name)
            if (r != TextToSpeech.SUCCESS || !l.await(120, TimeUnit.SECONDS) || failed || to.length() < 1000) throw Bench.Say("The phone's voice couldn't read the story")
        }
        override fun close() { runCatching { tts.shutdown() } }
    }
}
