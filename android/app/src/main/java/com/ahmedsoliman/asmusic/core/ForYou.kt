package com.ahmedsoliman.asmusic.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.exp

/**
 * "For you": suggestions built from what you actually play.
 *
 * Taste = recent plays (decaying over ~3 weeks), play counts, favourites and, for a
 * new install, simply who fills the library. From the top artists it builds:
 *  - a daily mix (changes every day; the AI adds picks when it is set up),
 *  - "Because you play X": their best songs you don't own yet,
 *  - artists you might like (catalogue "related artists", or the AI for names the
 *    catalogue doesn't know, which is common for Arabic script) and a taste of each.
 *
 * Every item is a normal playable search result, so tapping streams it and ↓
 * downloads it. The result is cached on disk and refreshed every 12 hours.
 */
object ForYou {

    data class Section(val id: String, val title: String, val subtitle: String, val items: List<SearchResult>)
    data class ArtistCard(val name: String, val picture: String?, val because: String)
    data class Feed(val at: Long, val sections: List<Section>, val artists: List<ArtistCard>)

    private const val TTL = 12L * 3600 * 1000
    private lateinit var file: File

    private val _feed = MutableStateFlow<Feed?>(null)
    val feed: StateFlow<Feed?> = _feed
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "foryou.json")
        runCatching { if (file.exists()) _feed.value = fromJson(JSONObject(file.readText())) }
    }

    fun stale(): Boolean = (_feed.value?.at ?: 0L) < System.currentTimeMillis() - TTL

    // ----------------------------------------------------------------- taste

    /** Artists ranked by how much you listen to them, best first. */
    fun tasteArtists(library: Library, limit: Int = 6): List<String> = tasteScores(library, limit).map { it.first }

    /** [tasteArtists] with the weight of each (higher = played more). */
    fun tasteScores(library: Library, limit: Int = 6): List<Pair<String, Double>> {
        val score = HashMap<String, Double>()
        val display = HashMap<String, String>()
        fun add(name: String?, w: Double) {
            val n = name?.trim().orEmpty()
            if (n.isBlank() || TagFixer.suspicious(n)) return
            val k = Dedupe.normalize(n).replace(" ", "")
            score[k] = (score[k] ?: 0.0) + w
            if (k !in display) display[k] = n
        }
        val now = System.currentTimeMillis()
        val byId = library.songs.value.associateBy { it.id }
        PlayHistory.all().forEach { e ->
            val ageDays = (now - e.at) / 86_400_000.0
            add(byId[e.songId]?.artist ?: e.artist, exp(-ageDays / 21.0))
        }
        library.playCounts.value.forEach { (id, n) -> add(byId[id]?.artist, n * 0.3) }
        library.favorites.value.forEach { id -> add(byId[id]?.artist, 3.0) }
        library.songs.value.forEach { add(it.artist, 0.15) }
        // how you react, not just what played: finishes, replays and hearts raise an
        // artist, skips lower them (streams count here too, unlike the play log)
        val taste = runCatching { TasteStore.profile() }.getOrNull()
        taste?.artists?.forEach { (k, v) -> add(taste.artistNames[k], v * 0.8) }
        taste?.let { t -> display.forEach { (k, name) -> if (t.avoided(TasteModel.artistKey(name))) score.remove(k) } }
        return score.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(limit).mapNotNull { e -> display[e.key]?.let { it to e.value } }
    }

    /** Songs you loved (favourite or played 3+ times) but haven't played for over a month. */
    fun forgotten(library: Library, limit: Int = 24): List<Song> {
        val now = System.currentTimeMillis()
        val last = HashMap<String, Long>()
        PlayHistory.all().forEach { e -> if (e.at > (last[e.songId] ?: 0L)) last[e.songId] = e.at }
        val counts = library.playCounts.value
        val favs = library.favorites.value
        val day = now / 86_400_000L
        return library.songs.value.filter { s ->
            val loved = s.id in favs || (counts[s.id] ?: 0) >= 3
            loved && now - (last[s.id] ?: 0L) > 30L * 86_400_000L
        }.sortedByDescending { (counts[it.id] ?: 0) + if (it.id in favs) 5 else 0 }
            .take(limit * 2).shuffled(java.util.Random(day)).take(limit)
    }

    /**
     * Your songs for this time of day: artists you play more at this hour, songs you
     * finish, replay and like; songs you keep skipping are left out. Empty until the
     * taste model has heard enough (about 20 listens).
     */
    fun rightNow(library: Library, limit: Int = 24): List<Song> {
        if (TasteStore.count() < 20) return emptyList()
        val p = TasteStore.profile()
        val part = TasteStore.partNow()
        val rnd = java.util.Random(System.currentTimeMillis() / 3_600_000L)   // same within the hour
        return TasteModel.rerank(library.songs.value, p, part, rnd, jitter = 0.8, title = { it.title }, artist = { it.artist })
            .take(limit)
    }

    /** Downloaded at least three days ago and never played once. */
    fun neverPlayed(library: Library, limit: Int = 24): List<Song> {
        val now = System.currentTimeMillis()
        val counts = library.playCounts.value
        val played = PlayHistory.all().map { it.songId }.toHashSet()
        return library.songs.value.filter { s ->
            s.addedAt in 1 until now - 3L * 86_400_000L && (counts[s.id] ?: 0) == 0 && s.id !in played
        }.shuffled(java.util.Random(now / 86_400_000L)).take(limit)
    }

    /**
     * Top artists that are certainly singers: either several of your songs carry the
     * name, or the music catalogue knows it. Blocking (may look names up).
     */
    fun confirmedArtists(library: Library, limit: Int = 6): List<String> {
        val counts = library.songs.value.groupingBy { Dedupe.normalize(it.artist).replace(" ", "") }.eachCount()
        return tasteArtists(library, limit * 2).filter { name ->
            (counts[Dedupe.normalize(name).replace(" ", "")] ?: 0) >= 2 || Catalog.findArtist(name) != null
        }.take(limit)
    }

    /** True when the library already has this song. */
    /**
     * Everything the person already has: library songs plus downloads in the queue. A
     * candidate counts as owned by source video id, by normalised title + artist, by the
     * same words in another order, or by a near-identical title under the same artist
     * (also under its Arabic/English alias spellings once the sources have been asked).
     */
    class Owned(
        library: Library,
        extra: List<Pair<String, String>> = emptyList(),
        extraVids: Collection<String> = emptyList(),
        includeDismissed: Boolean = true
    ) {
        private val songs = library.songs.value
        private val vids = (songs.mapNotNull { it.sourceVid } + extraVids + (if (includeDismissed) Dismissed.vids() else emptyList())).filter { it.isNotBlank() }.toHashSet()
        private val prepped = (songs.map { it.title to it.artist } + extra + (if (includeDismissed) Dismissed.pairs() else emptyList())).map { prep(it.first, it.second) }
        private val keys = prepped.map { it.key }.toHashSet()
        private val titles = prepped.map { it.title }.filter { it.length >= 4 }.toHashSet()
        private val tokens = prepped.map { tokenKey(it.title) }.filter { it.contains(' ') }.toHashSet()
        private val byArtist: Map<String, List<Set<String>>> = prepped.groupBy({ it.artistKey }, { Catalog.words(it.title) })

        private class Prep(val key: String, val title: String, val artistKey: String)

        private companion object {
            // title cleaning is regex-heavy; the same song is looked at on every rebuild
            val cache = java.util.concurrent.ConcurrentHashMap<String, Prep>()

            fun prep(title: String, artist: String): Prep = cache.getOrPut("$title\u0000$artist") {
                val (rt, ra) = TitleDoctor.rules(title, artist)
                val nt = Dedupe.normalize(rt)
                val na = Dedupe.normalize(ra)
                Prep(if (nt.length >= 6) nt else "$na $nt".trim(), nt, Intel.nameKey(artist))
            }
        }

        private fun tokenKey(t: String) = t.split(' ').filter { it.isNotBlank() }.sorted().joinToString(" ")

        fun has(title: String, artist: String): Boolean {
            val pr = prep(title, artist)
            if (pr.key in keys) return true
            val t = pr.title
            if (t.length >= 4 && t in titles) return true
            if (tokenKey(t).let { it.contains(' ') && it in tokens }) return true
            val w = Catalog.words(t)
            if (w.size < 2) return false
            val ak = HashSet<String>()
            ak.add(Intel.nameKey(artist))
            Intel.cachedInfo(artist)?.let { ak.addAll(it.keys) }
            return ak.any { k ->
                byArtist[k]?.any { o ->
                    kotlin.math.abs(o.size - w.size) <= 1 && o.intersect(w).size.toDouble() / minOf(o.size, w.size) >= 0.85
                } == true
            }
        }

        fun has(r: SearchResult): Boolean = (r.vid.isNotBlank() && r.vid in vids) || has(r.title, r.artist)
    }

    // --------------------------------------------------------------- refresh

    @Volatile private var running = false

    /** Blocking; run on IO. */
    fun refresh(library: Library, ai: AiCore?, follow: Follow?, force: Boolean = false) {
        if (running || (!force && !stale())) return
        running = true
        try {
            _busy.value = "Reading your taste…"
            val top = confirmedArtists(library, 6)
            if (top.isEmpty()) {
                _busy.value = null
                return
            }
            val owned = Owned(library)
            val taste = runCatching { TasteStore.profile() }.getOrDefault(TasteModel.EMPTY)
            val part = TasteStore.partNow()
            fun learned(items: List<SearchResult>) = items.filterNot {
                taste.burned(TasteModel.songKey(it.title, it.artist)) || taste.avoided(TasteModel.artistKey(it.artist))
            }
            val followed = follow?.artists().orEmpty()
            val pool = Executors.newFixedThreadPool(4)
            try {
                // 1. Because you play X — top 3 artists
                _busy.value = "Finding songs from ${top.take(3).joinToString(", ")}…"
                val catalogArtists = top.take(3).map { name -> name to Catalog.findArtist(name) }
                val because = pool.invokeAll(catalogArtists.map { (name, a) ->
                    Callable { Section("artist:$name", "Because you play $name", "", learned(songsOf(name, a, owned, 6))) }
                }).mapNotNull { runCatching { it.get() }.getOrNull() }.filter { it.items.isNotEmpty() }

                // 2. Artists you might like
                _busy.value = "Looking for artists like yours…"
                val known = (library.songs.value.map { it.artist } + top)
                    .map { Dedupe.normalize(it).replace(" ", "") }.toHashSet()
                val cards = LinkedHashMap<String, ArtistCard>()
                catalogArtists.forEach { (name, a) ->
                    if (a == null) return@forEach
                    Catalog.related(a, 8).forEach { r ->
                        val k = Dedupe.normalize(r.name).replace(" ", "")
                        if (k !in known && k !in cards && !taste.avoided(TasteModel.artistKey(r.name))) cards[k] = ArtistCard(r.name, r.picture, name)
                    }
                }
                if (cards.size < 4 && ai != null && ai.isConfigured()) {
                    aiSimilarArtists(ai, top.take(4)).forEach { n ->
                        val k = Dedupe.normalize(n).replace(" ", "")
                        if (k.isNotBlank() && k !in known && k !in cards) {
                            cards[k] = ArtistCard(n, Catalog.findArtist(n)?.picture, top.first())
                        }
                    }
                }
                val artistCards = cards.values.take(10).toList()
                    .sortedByDescending { c -> followed.any { Catalog.sameName(it, c.name) } }

                // 3. A taste of the new artists
                _busy.value = "Picking new artists to try…"
                // the wide artist finder's best picks when it has run, else the related cards
                val wide = ArtistDiscovery.list.value.take(8).map { it.name }
                val tryNames = if (wide.size >= 4) wide else artistCards.take(6).map { it.name }
                val discover = pool.invokeAll(tryNames.map { n ->
                    Callable { songsOf(n, Catalog.findArtist(ArtistDiscovery.lookupName(n)), owned, 2) }
                }).flatMap { runCatching { it.get() }.getOrDefault(emptyList()) }.let { learned(it) }

                // 3b. Hidden gems: songs of your artists past their top hits
                _busy.value = "Digging for hidden gems…"
                val gems = pool.invokeAll(catalogArtists.mapNotNull { it.second }.map { a ->
                    Callable {
                        Catalog.topTracks(a, 20, index = 15)
                            .filterNot { owned.has(it.title, it.artist) }
                            .shuffled(java.util.Random(System.currentTimeMillis() / 86_400_000L))
                            .take(3)
                            .mapNotNull { t -> Catalog.toPlayable(t)?.takeIf { !owned.has(it) } }
                    }
                }).flatMap { runCatching { it.get() }.getOrDefault(emptyList()) }.let { learned(it) }

                // 4. Daily mix: AI picks first (if any), then a day-seeded blend of the rest
                _busy.value = "Mixing today's playlist…"
                val aiPicks = if (ai != null && ai.isConfigured()) aiMix(ai, library, owned, pool) else emptyList()
                val day = System.currentTimeMillis() / 86_400_000L
                // ranked by what you finish, replay and like at this time of day; the day seed
                // keeps it varied but stable until tomorrow
                val blend = TasteModel.rerank(
                    (because.flatMap { it.items.take(4) } + discover).shuffled(java.util.Random(day)),
                    taste, part, java.util.Random(day), jitter = 1.2, title = { it.title }, artist = { it.artist }
                )
                val rankedMix = ResultRules.unique(learned(aiPicks) + blend, { it.vid }, { it.title }, { it.artist })
                val mix = TasteModel.spread(rankedMix, 25) { it.artist }

                val sections = buildList {
                    if (mix.isNotEmpty()) add(Section("mix", "Your daily mix", "", mix))
                    addAll(because)
                    if (discover.isNotEmpty()) add(Section("new", "New artists to try", "", discover))
                    if (gems.isNotEmpty()) add(Section("gems", "Hidden gems", "Deeper songs from artists you love", gems))
                }
                val feed = Feed(System.currentTimeMillis(), sections, artistCards)
                _feed.value = feed
                runCatching { file.writeText(toJson(feed).toString()) }
            } finally {
                pool.shutdown()
            }
        } finally {
            running = false
            _busy.value = null
        }
    }

    /** Best songs of one artist that you don't own: catalogue top tracks, else a search. */
    fun songsOf(name: String, a: Catalog.Artist?, owned: Owned, n: Int): List<SearchResult> {
        val out = ArrayList<SearchResult>()
        if (a != null) {
            for (t in Catalog.topTracks(a, n * 2 + 2)) {
                if (owned.has(t.title, t.artist)) continue
                Catalog.toPlayable(t)?.let { out.add(it) }
                if (out.size >= n) break
            }
        }
        if (out.size < n) {
            runCatching { SearchEngine.search(name, budgetSec = 10) }.getOrDefault(emptyList())
                .filter { (it.durationSec == 0 || it.durationSec in 90..600) && !owned.has(it) }
                .filter { r -> out.none { Catalog.overlap(it.title, r.title) >= 0.6 } }
                .take(n - out.size)
                .forEach { out.add(it) }
        }
        return out
    }

    private fun aiSimilarArtists(ai: AiCore, seeds: List<String>): List<String> {
        val reply = ai.chat(
            system = "You recommend music artists. Given artists a listener loves, name 8 other real " +
                "artists with a similar style, language and region. Write each name the way it is most " +
                "commonly written. Reply ONLY as a JSON array of strings.",
            user = seeds.joinToString(", "),
            temperature = 0.6,
            maxTokens = 300
        ) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(reply.substring(reply.indexOf('['), reply.lastIndexOf(']') + 1))
            (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotBlank() && it.length < 60 }
        }.getOrDefault(emptyList())
    }

    private fun aiMix(ai: AiCore, library: Library, owned: Owned, pool: java.util.concurrent.ExecutorService): List<SearchResult> {
        val reply = ai.chat(
            system = "You are a personal DJ. From the listener's habits, pick 10 real released songs they " +
                "probably don't know yet but will love: same languages and moods, mostly by artists they " +
                "play plus a few similar ones. Never pick artists they keep skipping; favour what they " +
                "finish, replay and like. Reply ONLY as JSON: [{\"title\":\"…\",\"artist\":\"…\"}]",
            user = "Habits: ${PlayHistory.digest()}\nTop artists: ${tasteArtists(library, 8).joinToString(", ")}" +
                TasteStore.digest().takeIf { it.isNotBlank() }?.let { "\nReactions: $it" }.orEmpty(),
            temperature = 0.9,
            maxTokens = 600
        ) ?: return emptyList()
        val wanted = runCatching {
            val arr = JSONArray(reply.substring(reply.indexOf('['), reply.lastIndexOf(']') + 1))
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .map { Catalog.Track(it.optString("title").trim(), it.optString("artist").trim()) }
                .filter { it.title.isNotBlank() && !owned.has(it.title, it.artist) }
        }.getOrDefault(emptyList())
        return pool.invokeAll(wanted.take(10).map { t -> Callable { Catalog.toPlayable(t) } })
            .mapNotNull { runCatching { it.get() }.getOrNull() }
    }

    // ----------------------------------------------------------- persistence

    fun resultJson(r: SearchResult): JSONObject = JSONObject()
        .put("vid", r.vid).put("t", r.title).put("a", r.artist)
        .put("th", r.thumbnail ?: "").put("d", r.durationSec).put("s", r.source)
        .put("u", r.directUrl ?: "")

    fun resultFrom(o: JSONObject) = SearchResult(
        vid = o.optString("vid"),
        title = o.optString("t"),
        artist = o.optString("a"),
        thumbnail = o.optString("th").ifBlank { null },
        durationSec = o.optInt("d"),
        source = o.optString("s"),
        directUrl = o.optString("u").ifBlank { null }
    )

    private fun toJson(f: Feed): JSONObject = JSONObject()
        .put("at", f.at)
        .put("sections", JSONArray().apply {
            f.sections.forEach { s ->
                put(JSONObject().put("id", s.id).put("t", s.title).put("sub", s.subtitle)
                    .put("items", JSONArray().apply { s.items.forEach { put(resultJson(it)) } }))
            }
        })
        .put("artists", JSONArray().apply {
            f.artists.forEach { put(JSONObject().put("n", it.name).put("p", it.picture ?: "").put("b", it.because)) }
        })

    private fun fromJson(o: JSONObject): Feed {
        val secs = o.optJSONArray("sections") ?: JSONArray()
        val arts = o.optJSONArray("artists") ?: JSONArray()
        return Feed(
            at = o.optLong("at"),
            sections = (0 until secs.length()).mapNotNull { secs.optJSONObject(it) }.map { s ->
                val items = s.optJSONArray("items") ?: JSONArray()
                Section(
                    s.optString("id"), s.optString("t"), s.optString("sub"),
                    (0 until items.length()).mapNotNull { items.optJSONObject(it) }.map { resultFrom(it) }
                )
            },
            artists = (0 until arts.length()).mapNotNull { arts.optJSONObject(it) }.map {
                ArtistCard(it.optString("n"), it.optString("p").ifBlank { null }, it.optString("b"))
            }
        )
    }
}
