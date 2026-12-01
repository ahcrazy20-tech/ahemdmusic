package com.ahmedsoliman.asmusic.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * "Artists you might like", built wide.
 *
 * Seeds are your own artists (plays, favourites, library, followed). For each one it
 * asks every similarity source the app can reach:
 *   - Deezer related artists (no key),
 *   - Last.fm similar artists (when the free key is set in Settings),
 *   - the built-in Arab artists map (same region and style) — the safety net for
 *     Arabic music, which catalogues cover thinly,
 *   - duets in your own library ("Tamer Ashour & X"),
 *   - the AI, when one is set up.
 * Then it walks one more step out from the best new finds (hop 2), and "Find more"
 * keeps walking further. [ArtistRanker] merges, de-duplicates (Arabic/English) and
 * ranks the lot. Answers are cached on disk for a week, so a refresh costs little.
 *
 * Everything here is blocking: call it from a background thread.
 */
object ArtistDiscovery {

    private const val TTL = 24L * 3600 * 1000
    private const val GRAPH_TTL = 7L * 24 * 3600 * 1000
    private const val PER_ROUND = 15
    private const val MAX_ROUNDS = 6

    private var file: File? = null
    private var graphFile: File? = null
    private var sp: android.content.SharedPreferences? = null

    private val _list = MutableStateFlow<List<ArtistRanker.Candidate>>(emptyList())
    val list: StateFlow<List<ArtistRanker.Candidate>> = _list
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy
    @Volatile private var builtAt = 0L

    private class N(val name: String, val pic: String?)
    private class Cached(val at: Long, val list: List<N>)
    private val graph = ConcurrentHashMap<String, Cached>()
    private val pics = ConcurrentHashMap<String, String>()
    @Volatile private var graphDirty = false

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "discover_artists.json")
        graphFile = File(ctx.filesDir, "artist_graph.json")
        sp = ctx.getSharedPreferences("asmusic_discover", Context.MODE_PRIVATE)
        // read off the main thread: the graph file can be a few hundred KB
        kotlin.concurrent.thread(isDaemon = true, name = "discover-load") {
            runCatching { loadList() }
            runCatching { loadGraph() }
        }
    }

    fun stale(): Boolean = builtAt < System.currentTimeMillis() - TTL
    fun rounds(): Int = sp?.getInt("rounds", 1) ?: 1
    fun canGoDeeper(): Boolean = rounds() < MAX_ROUNDS

    // ------------------------------------------------------------- sources

    // Deezer allows ~50 calls / 5 s: keep well under it with several threads at once
    private val dzLock = Any()
    private var dzLast = 0L
    private fun <T> deezer(block: () -> T): T {
        synchronized(dzLock) {
            val wait = 130 - (System.currentTimeMillis() - dzLast)
            if (wait > 0) Thread.sleep(wait)
            dzLast = System.currentTimeMillis()
        }
        return block()
    }

    /** The spelling a Latin-script catalogue is most likely to know. */
    fun lookupName(name: String): String {
        ArabArtists.find(name)?.let { return it.en }
        if (!ArabArtists.hasArabic(name)) return name
        return Intel.cachedInfo(name)?.aliases?.firstOrNull { it.isNotBlank() && !ArabArtists.hasArabic(it) } ?: name
    }

    private fun cached(key: String, fetch: () -> List<N>?): List<N> {
        graph[key]?.let { if (it.at > System.currentTimeMillis() - GRAPH_TTL) return it.list }
        val got = runCatching(fetch).getOrNull() ?: return graph[key]?.list.orEmpty()   // offline: keep the old answer
        graph[key] = Cached(System.currentTimeMillis(), got)
        graphDirty = true
        return got
    }

    private fun deezerSimilar(name: String): List<N> = cached("dz|" + ArabArtists.key(name)) {
        val a = deezer { Catalog.findArtist(lookupName(name)) } ?: return@cached emptyList()
        a.picture?.let { pics[ArabArtists.key(name)] = it }
        deezer { Catalog.related(a, 25) }.map { N(it.name, it.picture) }
    }

    private fun lastfmSimilar(name: String): List<N> {
        val k = Intel.key(Intel.KeyKind.LASTFM)
        if (k.isBlank()) return emptyList()
        return cached("lf|" + ArabArtists.key(name)) {
            val o = Net.getJson(
                "https://ws.audioscrobbler.com/2.0/?method=artist.getsimilar&autocorrect=1&limit=30&artist=" +
                    Net.enc(lookupName(name)) + "&api_key=" + Net.enc(k) + "&format=json", 10000
            ) ?: return@cached null
            val arr = o.optJSONObject("similarartists")?.optJSONArray("artist") ?: return@cached emptyList()
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() } }
                .map { N(it, null) }
        }
    }

    private fun mapSimilar(name: String): List<N> =
        ArabArtists.find(name)?.let { e -> ArabArtists.neighbours(e).take(30).map { N(it.en, null) } }.orEmpty()

    private val SPLIT = Regex("(?i)\\s+(?:feat\\.?|ft\\.?|featuring|x|with|&|and|و|مع)\\s+|\\s*[,&/+]\\s*")

    private fun duetEdges(library: Library, seedKeys: Set<String>): List<ArtistRanker.Edge> {
        val out = ArrayList<ArtistRanker.Edge>()
        library.songs.value.forEach { s ->
            val parts = s.artist.split(SPLIT).map { it.trim() }.filter { it.length >= 2 && !DupMatch.isWeakArtist(it) }
            if (parts.size < 2) return@forEach
            val seeds = parts.filter { ArtistRanker.canon(it) in seedKeys }
            seeds.forEach { from -> parts.filter { it != from }.forEach { to -> out.add(ArtistRanker.Edge(from, to, null, "Duet")) } }
        }
        return out
    }

    private fun aiEdges(ai: AiCore, seeds: List<String>): List<ArtistRanker.Edge> {
        val reply = ai.chat(
            system = "You recommend music artists. For the listener's favourite artists, name 30 OTHER real " +
                "artists with a similar style, language and region (include lesser-known ones, not only stars). " +
                "For each, say which favourite it is most like. Reply ONLY as JSON: [{\"name\":\"…\",\"like\":\"…\"}]",
            user = seeds.joinToString(", "),
            temperature = 0.7,
            maxTokens = 900
        ) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(reply.substring(reply.indexOf('['), reply.lastIndexOf(']') + 1))
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapIndexedNotNull { i, o ->
                val n = o.optString("name").trim().takeIf { it.isNotBlank() && it.length < 60 } ?: return@mapIndexedNotNull null
                val like = o.optString("like").trim()
                val from = seeds.firstOrNull { Catalog.sameName(it, like) } ?: seeds.first()
                ArtistRanker.Edge(from, n, null, "AI", pos = i / 3)
            }
        }.getOrDefault(emptyList())
    }

    // -------------------------------------------------------------- build

    private val running = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun aliasesOf(name: String): Collection<String> =
        Intel.cachedInfo(name)?.let { it.aliases + it.name } ?: emptyList()

    /** Blocking. [deeper] adds one more round of walking out from the best finds. */
    fun refresh(library: Library, ai: AiCore?, follow: Follow?, force: Boolean = false, deeper: Boolean = false) {
        if (!force && !deeper && !stale()) return
        if (!running.compareAndSet(false, true)) return
        val pool = Executors.newFixedThreadPool(4)
        try {
            if (deeper) sp?.edit()?.putInt("rounds", (rounds() + 1).coerceAtMost(MAX_ROUNDS))?.apply()
            _busy.value = "Reading your taste…"
            val taste = ForYou.tasteScores(library, 40)
                .filter { (n, _) -> !DupMatch.isWeakArtist(n) && n.length >= 2 }
            val followed = follow?.artists().orEmpty()
            val top = taste.firstOrNull()?.second ?: 1.0
            val seeds = (taste.map { ArtistRanker.Seed(it.first, it.second) } +
                followed.map { ArtistRanker.Seed(it, top * 0.5) })
                .distinctBy { ArtistRanker.canon(it.name, ::aliasesOf) }
            if (seeds.isEmpty()) return

            // everything you already know never comes back as a suggestion
            val exclude = HashSet<String>()
            (library.songs.value.map { it.artist }.distinct().flatMap { a -> listOf(a) + a.split(SPLIT) } + followed + Dismissed.artists())
                .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                .forEach { exclude.addAll(ArtistRanker.keysOf(it, ::aliasesOf)) }
            val seedKeys = seeds.map { ArtistRanker.canon(it.name, ::aliasesOf) }.toHashSet()

            val edges = java.util.Collections.synchronizedList(ArrayList<ArtistRanker.Edge>())
            fun fetchFrom(names: List<String>, hop: Int) {
                pool.invokeAll(names.map { n ->
                    Callable {
                        deezerSimilar(n).forEachIndexed { i, x -> edges.add(ArtistRanker.Edge(n, x.name, x.pic, "Deezer", i, hop)) }
                        lastfmSimilar(n).forEachIndexed { i, x -> edges.add(ArtistRanker.Edge(n, x.name, null, "Last.fm", i, hop)) }
                    }
                }).forEach { runCatching { it.get() } }
            }

            val hop1 = seeds.take(18).map { it.name }
            _busy.value = "Asking Deezer and Last.fm about ${hop1.take(3).joinToString(", ")}…"
            fetchFrom(hop1, 1)
            seeds.forEach { s -> mapSimilar(s.name).forEachIndexed { i, x -> edges.add(ArtistRanker.Edge(s.name, x.name, null, "Map", i, 1)) } }
            edges.addAll(duetEdges(library, seedKeys))
            if (ai != null && ai.isConfigured()) {
                _busy.value = "Asking the AI…"
                runCatching { edges.addAll(aiEdges(ai, seeds.take(10).map { it.name })) }
            }

            var ranked = ArtistRanker.rank(seeds, edges.toList(), exclude, ::aliasesOf)
            publish(ranked)
            val expanded = HashSet(seedKeys)
            repeat(rounds()) { r ->
                val next = ranked.filter { it.key !in expanded }.take(PER_ROUND)
                if (next.isEmpty()) return@repeat
                _busy.value = "Going further: artists like ${next.take(2).joinToString(", ") { it.name }}…"
                expanded.addAll(next.map { it.key })
                fetchFrom(next.map { it.name }, r + 2)
                ranked = ArtistRanker.rank(seeds, edges.toList(), exclude, ::aliasesOf)
                publish(ranked)
            }
            builtAt = System.currentTimeMillis()
            saveList(ranked)
        } catch (t: Throwable) {
            CrashLog.note("artist discovery failed: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            pool.shutdown()
            running.set(false)
            _busy.value = null
            if (graphDirty) runCatching { saveGraph() }
        }
    }

    private fun publish(ranked: List<ArtistRanker.Candidate>) {
        _list.value = ranked.map { c -> if (c.picture == null) pics[c.key]?.let { c.copy(picture = it) } ?: c else c }
    }

    /** A photo for a suggestion that came without one (map / AI / Last.fm). Blocking, cached. */
    fun picture(name: String): String? {
        val k = ArabArtists.key(name)
        pics[k]?.let { return it }
        val p = runCatching { deezer { Catalog.findArtist(lookupName(name)) }?.picture }.getOrNull() ?: return null
        pics[k] = p
        graphDirty = true
        return p
    }

    fun notInterested(name: String) {
        Dismissed.addArtist(name)
        val keys = ArtistRanker.keysOf(name, ::aliasesOf)
        _list.value = _list.value.filterNot { it.key in keys || ArabArtists.key(it.name) in keys }
        runCatching { saveList(_list.value) }
    }

    // ---------------------------------------------------- songs from them

    /** One or two top songs of each artist that you don't own yet, ready to stream. Blocking. */
    fun songsFrom(
        artists: List<ArtistRanker.Candidate>,
        owned: ForYou.Owned,
        perArtist: Int = 1,
        onProgress: (Int) -> Unit = {}
    ): List<SearchResult> {
        val pool = Executors.newFixedThreadPool(4)
        val done = java.util.concurrent.atomic.AtomicInteger()
        try {
            return pool.invokeAll(artists.map { c ->
                Callable {
                    val out = ArrayList<SearchResult>()
                    val a = runCatching { deezer { Catalog.findArtist(lookupName(c.name)) } }.getOrNull()
                    if (a != null) {
                        for (t in runCatching { deezer { Catalog.topTracks(a, 6) } }.getOrDefault(emptyList())) {
                            if (owned.has(t.title, t.artist)) continue
                            Catalog.toPlayable(t)?.takeIf { !owned.has(it) }?.let { out.add(it) }
                            if (out.size >= perArtist) break
                        }
                    }
                    if (out.isEmpty()) {
                        runCatching { SearchEngine.search(c.name, budgetSec = 8) }.getOrDefault(emptyList())
                            .filter { (it.durationSec == 0 || it.durationSec in 90..600) && !owned.has(it) }
                            .take(perArtist).forEach { out.add(it) }
                    }
                    onProgress(done.incrementAndGet())
                    out
                }
            }).flatMap { runCatching { it.get() }.getOrDefault(emptyList()) }.distinctBy { it.vid.ifBlank { it.title } }
        } finally {
            pool.shutdown()
        }
    }

    // --------------------------------------------------------- persistence

    private fun loadList() {
        val f = file ?: return
        if (!f.exists()) return
        val o = JSONObject(f.readText())
        builtAt = o.optLong("at")
        val arr = o.optJSONArray("list") ?: return
        fun strs(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }
        _list.value = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { c ->
            ArtistRanker.Candidate(
                key = c.optString("k"), name = c.optString("n"), alt = c.optString("alt").ifBlank { null },
                picture = c.optString("p").ifBlank { null }, score = c.optDouble("s", 0.0),
                because = strs(c.optJSONArray("b")), via = c.optString("via").ifBlank { null },
                sources = strs(c.optJSONArray("src")).toSet(),
                region = runCatching { ArabArtists.Region.valueOf(c.optString("r")) }.getOrNull(),
                tags = strs(c.optJSONArray("tg")).toSet(), arabic = c.optBoolean("ar")
            )
        }
    }

    private fun saveList(list: List<ArtistRanker.Candidate>) {
        val f = file ?: return
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(
                JSONObject().put("k", c.key).put("n", c.name).put("alt", c.alt ?: "").put("p", c.picture ?: "")
                    .put("s", c.score).put("b", JSONArray(c.because)).put("via", c.via ?: "")
                    .put("src", JSONArray(c.sources.toList())).put("r", c.region?.name ?: "")
                    .put("tg", JSONArray(c.tags.toList())).put("ar", c.arabic)
            )
        }
        AtomicFile.write(f, JSONObject().put("at", builtAt).put("list", arr).toString())
    }

    private fun loadGraph() {
        val f = graphFile ?: return
        if (!f.exists()) return
        val o = JSONObject(f.readText())
        o.optJSONObject("g")?.let { g ->
            g.keys().forEach { k ->
                val v = g.optJSONObject(k) ?: return@forEach
                val l = v.optJSONArray("l") ?: JSONArray()
                graph.putIfAbsent(k, Cached(v.optLong("t"), (0 until l.length()).mapNotNull { l.optJSONArray(it) }.map {
                    N(it.optString(0), it.optString(1).ifBlank { null })
                }))
            }
        }
        o.optJSONObject("p")?.let { p -> p.keys().forEach { k -> pics.putIfAbsent(k, p.optString(k)) } }
    }

    @Synchronized private fun saveGraph() {
        val f = graphFile ?: return
        val cutoff = System.currentTimeMillis() - 4 * GRAPH_TTL
        val g = JSONObject()
        graph.forEach { (k, v) ->
            if (v.at < cutoff) return@forEach
            g.put(k, JSONObject().put("t", v.at).put("l", JSONArray().apply { v.list.forEach { put(JSONArray().put(it.name).put(it.pic ?: "")) } }))
        }
        val p = JSONObject()
        pics.forEach { (k, v) -> p.put(k, v) }
        AtomicFile.write(f, JSONObject().put("g", g).put("p", p).toString())
        graphDirty = false
    }
}
