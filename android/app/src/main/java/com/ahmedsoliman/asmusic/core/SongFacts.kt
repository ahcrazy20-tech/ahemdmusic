package com.ahmedsoliman.asmusic.core

import android.content.Context
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What is known about a song: lyricist, composer, arranger, album, release date, and its words.
 * Read from the text under the official uploads ([Credits]); album and year from iTunes when
 * that says nothing. Kept in `song_facts.json`, so each song is looked up once. Also the
 * singer's life from Wikipedia ([bio], `bios.json`). Blocking calls: off the main thread.
 */
object SongFacts {

    data class Facts(
        val title: String, val artist: String, val sheet: Credits.Sheet, val genre: String = "",
        /** What the song is about, written by the AI once and kept. */
        val meaning: String = "", val at: Long = 0L
    ) {
        val known get() = sheet.people.isNotEmpty() || sheet.album.isNotEmpty() || sheet.date.isNotEmpty()
    }

    private var file: File? = null
    private var bioFile: File? = null
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "facts-io").apply { isDaemon = true } }
    private val all = java.util.concurrent.ConcurrentHashMap<String, Facts>()
    private val loaded: Boolean by lazy { read(); true }

    /** Goes up whenever something new was learned. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "song_facts.json"); bioFile = File(ctx.filesDir, "bios.json")
        kotlin.concurrent.thread(isDaemon = true, name = "facts-load") { loaded }
    }

    private fun key(title: String, artist: String) = TasteModel.songKey(title, artist)

    fun cached(title: String, artist: String): Facts? = if (loaded) all[key(title, artist)] else null

    /** The video a song came from, for a library song and for one being streamed. */
    fun vidOf(s: Song): String = s.sourceVid.orEmpty().ifEmpty { s.id.removePrefix("stream:").takeIf { it != s.id && VID.matches(it) }.orEmpty() }
    private val VID = Regex("[\\w-]{11}")

    /** null = nothing was found (or no connection). An empty answer is asked again after three days. */
    fun of(s: Song, durationMs: Long = 0L): Facts? {
        val old = cached(s.title, s.artist)
        if (old != null && (old.sheet.people.isNotEmpty() || System.currentTimeMillis() - old.at < AGAIN_MS)) return old.takeIf { it.known }
        look(s, durationMs, deep = true)
        return cached(s.title, s.artist)?.takeIf { it.known }
    }

    /**
     * The words of a song, when the label wrote them under the video. [deep] = also look at other
     * uploads of it; without that only the video it came from is read (one request).
     */
    fun words(s: Song, durationMs: Long, deep: Boolean): String? = look(s, durationMs, deep)?.words?.ifEmpty { null }

    @Synchronized
    private fun look(s: Song, durationMs: Long, deep: Boolean): Credits.Sheet? {
        if (!loaded || DupMatch.parse(s.title, s.artist).key.length < 2) return null
        val own = vidOf(s)
        var sheet = Credits.Sheet()
        var heard = false          // did anybody answer at all?
        fun full() = Credits.Role.WRITER in sheet.people && Credits.Role.COMPOSER in sheet.people && sheet.words.isNotEmpty()
        fun take(vid: String) { describe(vid)?.let { heard = true; sheet = sheet.plus(Credits.read(it)) } }
        if (own.isNotEmpty()) take(own)
        if (!full() && deep) {
            val who = if (DupMatch.isWeakArtist(s.artist)) "" else s.artist
            val sec = (durationMs / 1000).toInt()
            // the clip is often longer or shorter than the song: its length says little here
            fun same(l: List<SearchResult>, exact: Boolean) = l.filter { it.vid != own && it.vid.isNotBlank() }
                .map { it to TrackMatch.score(s.title, who, if (exact) sec else 0, it) }.filter { it.second >= TrackMatch.SURE }
                .sortedByDescending { it.second }.map { it.first.vid }
            val clips = runCatching { SearchEngine.videos("$who ${s.title}".trim()) }.getOrDefault(emptyList())
            if (clips.isNotEmpty()) heard = true
            for (v in same(clips.take(12), exact = false).take(3)) { if (full()) break; take(v) }
            // the catalogue entry knows the album and the day it came out
            if (sheet.album.isEmpty() || sheet.date.isEmpty() || Credits.Role.COMPOSER !in sheet.people)
                same(runCatching { DeviceExtractor.searchSongs("$who ${s.title}".trim()) }.getOrDefault(emptyList()).take(5), exact = true).firstOrNull()?.let { take(it) }
        }
        val old = all[key(s.title, s.artist)]
        var genre = old?.genre.orEmpty()
        if (deep && (sheet.album.isEmpty() || sheet.date.isEmpty() || genre.isEmpty())) {
            Catalog.searchItunes("${s.artist} ${s.title}", 5).firstOrNull { Catalog.overlap(it.title, s.title) >= 0.6 && (Catalog.sameName(it.artist, s.artist) || NameGuess.person(it.artist) == NameGuess.person(s.artist)) }?.let { t ->
                heard = true
                genre = t.genre.orEmpty()
                sheet = sheet.plus(Credits.Sheet(album = t.album.orEmpty().removeSuffix(" - Single"), date = t.year.orEmpty()))
            }
        }
        if (!heard) return null
        old?.let { sheet = sheet.plus(it.sheet) }
        // the words have their own place ([Lyrics]); a quick look doesn't count as having searched
        val f = Facts(s.title, s.artist, sheet.copy(words = ""), genre, old?.meaning.orEmpty(), if (deep) System.currentTimeMillis() else old?.at ?: 0L)
        if (f.known || deep) put(f)
        return sheet
    }

    /** The text under a video. */
    private fun describe(vid: String): String? {
        val body = JSONObject().put("videoId", vid).put("context", JSONObject().put("client", JSONObject()
            .put("clientName", "WEB").put("clientVersion", "2.20250101.00.00").put("hl", "ar").put("gl", "EG"))).toString()
        val root = Net.postJson("https://www.youtube.com/youtubei/v1/next?prettyPrint=false", body, 12000, "https://www.youtube.com/") ?: return null
        return find(root, "attributedDescription")?.optString("content") ?: ""
    }

    private fun find(node: Any?, name: String): JSONObject? {
        when (node) {
            is JSONObject -> { node.optJSONObject(name)?.let { return it }; for (k in node.keys()) find(node.opt(k), name)?.let { return it } }
            is JSONArray -> for (i in 0 until node.length()) find(node.opt(i), name)?.let { return it }
        }
        return null
    }

    // ---------------------------------------------------------------- answers

    /** The library songs this person wrote, composed or arranged (of the songs looked up so far). */
    fun by(name: String, songs: List<Song>, role: Credits.Role? = null): List<Song> = songs.filter { s ->
        cached(s.title, s.artist)?.sheet?.people.orEmpty().any { (r, l) -> (role == null || r == role) && l.any { it.isSame(name) } }
    }

    /** Everything known, in one line, for the AI. */
    fun line(f: Facts): String = buildString {
        append('"').append(f.title).append("\" by ").append(f.artist)
        f.sheet.people.forEach { (r, l) -> append("; ").append(r.label.lowercase()).append(' ').append(l.joinToString(", ") { it.show(true) }) }
        if (f.sheet.album.isNotEmpty()) append("; album ").append(f.sheet.album)
        if (f.sheet.date.isNotEmpty()) append("; released ").append(f.sheet.date)
        if (f.sheet.label.isNotEmpty()) append("; label ").append(f.sheet.label)
        if (f.genre.isNotEmpty()) append("; genre ").append(f.genre)
    }

    /** What the song talks about, from its own words. null = no words, no AI or no answer. */
    fun meaning(app: AsMusicApp, s: Song): String? {
        cached(s.title, s.artist)?.meaning?.ifEmpty { null }?.let { return it }
        if (!app.ai.isConfigured()) return null
        val words = Lyrics.fetch(s, if (app.player.current.value?.id == s.id) app.player.duration.value else TripMix.durationMs(s))?.joinToString("\n") { it.text }?.take(3000)?.ifBlank { null } ?: return null
        val arabic = Tr.arabic
        val reply = app.ai.chat(
            system = "You explain songs to a listener. From the lyrics given, say in ${if (arabic) "simple Egyptian Arabic" else "simple English"} what the song is about, " +
                "who is talking to whom, and the feeling, in 3 or 4 short sentences. Explain one hard or nice expression if there is one. Plain text. Use only the lyrics; " +
                "do not quote more than a few words and do not invent stories about the singer.",
            user = "\"${s.title}\" by ${s.artist}\n$words", temperature = 0.4, maxTokens = 400, strong = true
        )?.trim()?.ifEmpty { null } ?: return null
        put((cached(s.title, s.artist) ?: Facts(s.title, s.artist, Credits.Sheet())).copy(meaning = reply))
        return reply
    }

    // ----------------------------------------------------------- whole library

    /** (done, of how many) while the library is being read, null otherwise. */
    private val _job = MutableStateFlow<Pair<Int, Int>?>(null)
    val job: StateFlow<Pair<Int, Int>?> = _job
    @Volatile private var stop = false

    fun stopAll() { stop = true }

    /** Looks up every song that isn't known yet, slowly enough not to annoy the servers. */
    fun learnAll(songs: List<Song>) {
        if (!_job.compareAndSet(null, 0 to 0)) return
        stop = false
        kotlin.concurrent.thread(isDaemon = true, name = "facts-all") {
            try {
                val todo = songs.filter { s -> cached(s.title, s.artist).let { it == null || !it.known && System.currentTimeMillis() - it.at > AGAIN_MS } }
                var silent = 0
                for ((i, s) in todo.withIndex()) {
                    if (stop) break
                    _job.value = i to todo.size
                    val r = runCatching { look(s, TripMix.durationMs(s), deep = true) }.getOrNull()
                    // several times nothing at all: no connection, or they had enough of us
                    silent = if (r == null) silent + 1 else 0
                    if (silent >= 4) { CrashLog.note("facts: no answer 4 times, stopped at $i of ${todo.size}"); break }
                    Thread.sleep(2500)
                }
            } catch (e: Throwable) {
                CrashLog.note("facts: ${e.javaClass.simpleName} ${e.message}")
            } finally { _job.value = null }
        }
    }

    // ----------------------------------------------------------------- singer

    data class Bio(val title: String, val text: String, val url: String)

    @Volatile private var bios: JSONObject? = null

    /** The singer's life in a few sentences, from Wikipedia, in the language of the app when there is one. */
    fun bio(name: String): Bio? {
        val known = ArabArtists.find(name)
        val lang = if (Tr.arabic) "ar" else "en"
        val k = "$lang:" + (known?.id ?: DupMatch.normalize(name))
        val store = synchronized(io) { bios ?: (runCatching { JSONObject(bioFile!!.readText()) }.getOrNull() ?: JSONObject()).also { bios = it } }
        synchronized(store) { store.optJSONObject(k) }?.let { o ->
            if (System.currentTimeMillis() - o.optLong("at") < 60L * 86_400_000) return o.optString("text").ifEmpty { null }?.let { Bio(o.optString("title"), it, o.optString("url")) }
        }
        val names = (listOf(name) + known?.names.orEmpty()).distinct()
        var answered = false
        for (l in listOf(lang, if (lang == "ar") "en" else "ar")) {
            val q = names.firstOrNull { ArabArtists.hasArabic(it) == (l == "ar") } ?: name
            val root = Net.getString("https://$l.wikipedia.org/w/api.php?action=query&format=json&redirects=1&generator=search&gsrsearch=${Net.enc(q)}" +
                "&gsrlimit=6&prop=extracts%7Cdescription%7Cpageprops&exintro=1&explaintext=1&exlimit=max", 12000, headers = mapOf("User-Agent" to "Tarab/4.0 (Android music player)"))?.let { Net.parseObj(it) } ?: continue
            answered = true
            val pages = root.optJSONObject("query")?.optJSONObject("pages") ?: continue
            val list = pages.keys().asSequence().mapNotNull { pages.optJSONObject(it) }.sortedBy { it.optInt("index", 99) }.map {
                BioPick.Page(it.optString("title"), it.optString("description"), it.optString("extract"), it.optJSONObject("pageprops")?.has("disambiguation") == true)
            }.toList()
            val p = BioPick.pick(names, list) ?: continue
            val b = Bio(p.title, BioPick.shorten(p.text), "https://$l.wikipedia.org/wiki/" + Net.enc(p.title.replace(' ', '_')).replace("%2F", "/"))
            keep(store, k, b); return b
        }
        if (answered) keep(store, k, Bio("", "", ""))
        return null
    }

    /** Everything the page of [b] says, for a story about the singer. Null without an answer. */
    fun page(b: Bio): String? {
        val lang = b.url.substringAfter("https://").substringBefore('.')
        val pages = Net.getString("https://$lang.wikipedia.org/w/api.php?action=query&format=json&redirects=1&prop=extracts&explaintext=1&titles=${Net.enc(b.title)}",
            15000, headers = mapOf("User-Agent" to "Tarab/4.0 (Android music player)"))?.let { Net.parseObj(it) }?.optJSONObject("query")?.optJSONObject("pages") ?: return null
        return pages.keys().asSequence().mapNotNull { pages.optJSONObject(it) }.firstOrNull()?.optString("extract")?.ifBlank { null }
    }

    /** What Wikipedia says about anything, for the AI; Google's own web search isn't in the free plan. */
    fun wiki(topic: String): String {
        val l = if (ArabArtists.hasArabic(topic)) "ar" else "en"
        val pages = Net.getString("https://$l.wikipedia.org/w/api.php?action=query&format=json&redirects=1&generator=search&gsrsearch=${Net.enc(topic)}" +
            "&gsrlimit=3&prop=extracts&exintro=1&explaintext=1&exlimit=max", 7000, headers = mapOf("User-Agent" to "Tarab/4.0 (Android music player)"))
            ?.let { Net.parseObj(it) }?.optJSONObject("query")?.optJSONObject("pages") ?: return "nothing found"
        return pages.keys().asSequence().mapNotNull { pages.optJSONObject(it) }.sortedBy { it.optInt("index", 99) }
            .filter { it.optString("extract").isNotBlank() }.take(2).joinToString("\n") { "${it.optString("title")}: ${BioPick.shorten(it.optString("extract"), 600)}" }.ifEmpty { "nothing found" }
    }

    private fun keep(store: JSONObject, k: String, b: Bio) {
        val text = synchronized(store) { store.put(k, JSONObject().put("title", b.title).put("text", b.text).put("url", b.url).put("at", System.currentTimeMillis())); store.toString() }
        val f = bioFile ?: return
        io.execute { runCatching { AtomicFile.write(f, text) } }
    }

    // ------------------------------------------------------------------- disk

    private fun put(f: Facts) {
        all[key(f.title, f.artist)] = f
        _version.value++
        // the whole file is written again each time: several changes at once share one write
        if (dirty.compareAndSet(false, true)) io.execute { Thread.sleep(400); dirty.set(false); write() }
    }
    private val dirty = java.util.concurrent.atomic.AtomicBoolean()

    private fun write() {
        val out = file ?: return
        runCatching {
            val root = JSONObject()
            all.forEach { (k, f) ->
                val people = JSONObject()
                f.sheet.people.forEach { (r, l) -> people.put(r.name, JSONArray().also { a -> l.forEach { p -> a.put(JSONArray().put(p.latin).put(p.arabic)) } }) }
                root.put(k, JSONObject().put("t", f.title).put("a", f.artist).put("p", people).put("al", f.sheet.album).put("d", f.sheet.date)
                    .put("l", f.sheet.label).put("g", f.genre).put("m", f.meaning).put("at", f.at))
            }
            AtomicFile.write(out, root.toString())
        }.onFailure { CrashLog.note("facts not saved: ${it.message}") }
    }

    private fun read() {
        val root = runCatching { JSONObject(file!!.readText()) }.getOrNull() ?: return
        root.keys().forEach { k ->
            runCatching {
                val o = root.getJSONObject(k)
                val people = LinkedHashMap<Credits.Role, List<Credits.Person>>()
                o.getJSONObject("p").let { p -> Credits.Role.entries.forEach { r -> p.optJSONArray(r.name)?.let { a -> people[r] = (0 until a.length()).map { a.getJSONArray(it).let { x -> Credits.Person(x.getString(0), x.getString(1)) } } } } }
                all[k] = Facts(o.getString("t"), o.getString("a"), Credits.Sheet(people, o.optString("al"), o.optString("d"), o.optString("l")), o.optString("g"), o.optString("m"), o.optLong("at"))
            }
        }
    }

    private const val AGAIN_MS = 3L * 86_400_000
}
