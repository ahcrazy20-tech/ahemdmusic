package com.ahmedsoliman.asmusic.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Many sources, one answer. Who really sings a song, and which spellings of a name
 * (Arabic, English, sort-name) are the same person, is decided by independent sources
 * agreeing:
 *
 *   no key:    MusicBrainz, Wikidata, Deezer, iTunes
 *   free key:  Last.fm, Discogs, TheAudioDB (optional, in Settings → Library → Accuracy)
 *
 * Two sources that agree are enough to fix and mark "verified". When they disagree the
 * app shows the options instead of guessing. The AI is only ever a last-resort judge.
 */
object Intel {

    enum class KeyKind(val label: String, val url: String, val pref: String) {
        LASTFM("Last.fm API key", "https://www.last.fm/api/account/create", "lastfm"),
        DISCOGS("Discogs token", "https://www.discogs.com/settings/developers", "discogs"),
        AUDIODB("TheAudioDB key", "https://www.theaudiodb.com/api_guide.php", "audiodb")
    }

    const val GEMINI_KEY_URL = "https://aistudio.google.com/apikey"
    private const val UA = "Tarab/4.0 (Android music player)"

    private var sp: android.content.SharedPreferences? = null
    private var cacheFile: File? = null
    private val _keys = MutableStateFlow<Map<KeyKind, String>>(emptyMap())
    val keys: StateFlow<Map<KeyKind, String>> = _keys

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("asmusic_intel", Context.MODE_PRIVATE)
        _keys.value = KeyKind.entries.associateWith { sp?.getString(it.pref, "") ?: "" }
        cacheFile = File(ctx.filesDir, "intel_artists.json")
        // parsed off the main thread; anything that needs it first waits for it
        kotlin.concurrent.thread(isDaemon = true, name = "intel-load") { loaded }
    }

    private val loaded: Boolean by lazy { loadCache(); true }

    fun key(k: KeyKind): String = _keys.value[k].orEmpty()

    fun setKey(k: KeyKind, v: String) {
        _keys.value = _keys.value + (k to v.trim())
        sp?.edit()?.putString(k.pref, v.trim())?.apply()
    }

    // ------------------------------------------------------------------ http

    private fun call(url: String): Pair<Int, JSONObject?> = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 12000
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept", "application/json")
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }
        code to runCatching { JSONObject(body ?: "") }.getOrNull()
    } catch (_: Throwable) { -1 to null }

    private fun get(url: String): JSONObject? {
        val r = call(url)
        return if (r.first in 200..299) r.second else null
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // MusicBrainz asks for one request a second and a real User-Agent.
    private val mbLock = Any()
    private var mbLast = 0L
    private fun mb(url: String): JSONObject? = synchronized(mbLock) {
        val wait = 1100 - (System.currentTimeMillis() - mbLast)
        if (wait > 0) Thread.sleep(wait)
        val r = call(url)
        mbLast = System.currentTimeMillis()
        if (r.first in 200..299) r.second else null
    }

    // ------------------------------------------------------------- name logic

    fun nameKey(s: String) = Dedupe.normalize(s).replace(" ", "")

    private fun lev(a: String, b: String): Int {
        if (a == b) return 0
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }

    private fun closeKeys(x: String, y: String): Boolean {
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        if (minOf(x.length, y.length) >= 6 && lev(x, y) <= 1) return true
        return minOf(x.length, y.length) >= 5 && (x.contains(y) || y.contains(x))
    }

    // ------------------------------------------------------------ artist info

    data class Hit(val source: String, val name: String, val aliases: Set<String> = emptySet())

    /** What the sources agree an artist name is: all known spellings and who confirmed it. */
    data class ArtistInfo(val name: String, val aliases: Set<String>, val sources: Set<String>) {
        val keys: Set<String> by lazy { (aliases + name).map { nameKey(it) }.filter { it.isNotEmpty() }.toSet() }
    }

    private val cache = java.util.concurrent.ConcurrentHashMap<String, ArtistInfo>()
    private var dirty = 0

    private fun loadCache() {
        runCatching {
            val o = JSONObject(cacheFile!!.readText())
            o.keys().forEach { k ->
                val v = o.getJSONObject(k)
                fun set(a: String) = v.optJSONArray(a)?.let { arr -> (0 until arr.length()).map { arr.getString(it) }.toSet() } ?: emptySet()
                cache[k] = ArtistInfo(v.optString("n"), set("a"), set("s"))
            }
        }
    }

    fun flush() {
        loaded
        runCatching {
            val o = JSONObject()
            cache.forEach { (k, v) ->
                o.put(k, JSONObject().put("n", v.name).put("a", JSONArray(v.aliases.toList())).put("s", JSONArray(v.sources.toList())))
            }
            cacheFile?.writeText(o.toString())
            dirty = 0
        }
    }

    fun cachedInfo(name: String): ArtistInfo? { loaded; return cache[nameKey(name)] }

    private fun hasArabic(s: String) = s.any { it in '؀'..'ۿ' }

    private fun mbArtist(name: String): Hit? {
        val j = mb("https://musicbrainz.org/ws/2/artist/?query=" + enc("artist:\"$name\"") + "&fmt=json&limit=3") ?: return null
        val a = j.optJSONArray("artists") ?: return null
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (o.optInt("score", 0) < 80) continue
            val names = HashSet<String>()
            names.add(o.optString("name")); names.add(o.optString("sort-name"))
            o.optJSONArray("aliases")?.let { arr -> for (k in 0 until arr.length()) names.add(arr.getJSONObject(k).optString("name")) }
            val hit = Hit("MusicBrainz", o.optString("name"), names.filter { it.isNotBlank() }.toSet())
            if (matches(name, hit)) return hit
        }
        return null
    }

    private val MUSIC_WORDS = Regex("(?i)singer|musician|rapper|band|composer|vocalist|songwriter|producer|dj|مغن|مطرب|موسيق|ملحن|فنان|رابر|فرقة|ممثل")

    private fun wikidata(name: String): Hit? {
        val lang = if (hasArabic(name)) "ar" else "en"
        val j = get("https://www.wikidata.org/w/api.php?action=wbsearchentities&search=${enc(name)}&language=$lang&uselang=$lang&limit=5&format=json&type=item") ?: return null
        val arr = j.optJSONArray("search") ?: return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!MUSIC_WORDS.containsMatchIn(o.optString("description"))) continue
            val id = o.optString("id")
            val e = get("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$id&props=labels|aliases&languages=ar|en&format=json")
                ?.optJSONObject("entities")?.optJSONObject(id) ?: continue
            val names = HashSet<String>()
            e.optJSONObject("labels")?.let { l -> l.keys().forEach { k -> names.add(l.getJSONObject(k).optString("value")) } }
            e.optJSONObject("aliases")?.let { al ->
                al.keys().forEach { k ->
                    val ar = al.optJSONArray(k) ?: return@forEach
                    for (n in 0 until ar.length()) names.add(ar.getJSONObject(n).optString("value"))
                }
            }
            val hit = Hit("Wikidata", o.optString("label").ifBlank { name }, names.filter { it.isNotBlank() }.toSet())
            if (matches(name, hit)) return hit
        }
        return null
    }

    private fun deezerArtist(name: String): Hit? =
        runCatching { Catalog.findArtist(name) }.getOrNull()?.let { Hit("Deezer", it.name) }

    private fun itunesArtist(name: String): Hit? {
        val j = Net.getJson("https://itunes.apple.com/search?term=${enc(name)}&entity=musicArtist&limit=3") ?: return null
        val arr = j.optJSONArray("results") ?: return null
        for (i in 0 until arr.length()) {
            val n = arr.optJSONObject(i)?.optString("artistName").orEmpty()
            if (n.isNotBlank()) {
                val hit = Hit("iTunes", n)
                if (matches(name, hit)) return hit
            }
        }
        return null
    }

    private fun lastfmArtist(name: String): Hit? {
        val k = key(KeyKind.LASTFM); if (k.isBlank()) return null
        val j = get("https://ws.audioscrobbler.com/2.0/?method=artist.getinfo&artist=${enc(name)}&autocorrect=1&api_key=$k&format=json") ?: return null
        val n = j.optJSONObject("artist")?.optString("name").orEmpty()
        return if (n.isBlank()) null else Hit("Last.fm", n)
    }

    private fun discogsArtist(name: String): Hit? {
        val k = key(KeyKind.DISCOGS); if (k.isBlank()) return null
        val j = get("https://api.discogs.com/database/search?q=${enc(name)}&type=artist&per_page=3&token=$k") ?: return null
        val arr = j.optJSONArray("results") ?: return null
        for (i in 0 until arr.length()) {
            val n = arr.optJSONObject(i)?.optString("title").orEmpty().replace(Regex("\\s*\\(\\d+\\)$"), "")
            if (n.isNotBlank()) {
                val hit = Hit("Discogs", n)
                if (matches(name, hit)) return hit
            }
        }
        return null
    }

    private fun audiodbArtist(name: String): Hit? {
        val k = key(KeyKind.AUDIODB).ifBlank { "2" }
        val j = get("https://www.theaudiodb.com/api/v1/json/$k/search.php?s=${enc(name)}") ?: return null
        val o = j.optJSONArray("artists")?.optJSONObject(0) ?: return null
        val alt = o.optString("strArtistAlternate").split('/', ',', ';').map { it.trim() }.filter { it.isNotBlank() }
        val hit = Hit("TheAudioDB", o.optString("strArtist"), (alt + o.optString("strArtistStripped")).filter { it.isNotBlank() }.toSet())
        return if (matches(name, hit)) hit else null
    }

    private fun matches(name: String, h: Hit): Boolean {
        val nk = nameKey(name)
        return (h.aliases + h.name).any { closeKeys(nk, nameKey(it)) }
    }

    /** Asks every source who this name is. Cached on disk, so a library is looked up once. */
    fun artistInfo(name: String): ArtistInfo {
        loaded
        val k = nameKey(name)
        if (k.isEmpty()) return ArtistInfo(name, emptySet(), emptySet())
        cache[k]?.let { return it }
        val hits = listOf<() -> Hit?>(
            { deezerArtist(name) }, { itunesArtist(name) }, { wikidata(name) }, { mbArtist(name) },
            { lastfmArtist(name) }, { discogsArtist(name) }, { audiodbArtist(name) }
        ).map { runCatching(it).getOrNull() }
        val ok = hits.filterNotNull().filter { matches(name, it) }
        val info = ArtistInfo(
            name = ok.firstOrNull { it.source == "MusicBrainz" }?.name ?: ok.firstOrNull()?.name ?: name,
            aliases = ok.flatMap { it.aliases + it.name }.toSet() + name,
            sources = ok.map { it.source }.toSet()
        )
        // nothing at all came back (probably offline): do not remember the failure
        if (ok.isNotEmpty() || hits.any { it != null }) {
            cache[k] = info
            if (++dirty >= 25) flush()
        }
        return info
    }

    /** Same person? Spelling first, then what the sources say about the aliases. */
    fun sameArtist(a: String, b: String, net: Boolean = true, strict: Boolean = false): Boolean {
        loaded
        val x = nameKey(a); val y = nameKey(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (if (strict) (x == y || (minOf(x.length, y.length) >= 6 && lev(x, y) <= 1)) else closeKeys(x, y)) return true
        val ia = cache[x] ?: if (net) artistInfo(a) else null
        if (ia != null && y in ia.keys) return true
        val ib = cache[y] ?: if (net) artistInfo(b) else null
        return ib != null && x in ib.keys
    }

    /** True when at least one catalogue knows this as a real artist. */
    fun isRealArtist(name: String): Boolean = artistInfo(name).sources.isNotEmpty()

    // ----------------------------------------------------------- track votes

    data class Vote(val source: String, val artist: String, val album: String?, val year: String?, val genre: String?)
    data class Group(val name: String, val sources: Set<String>)
    data class TrackVerdict(val groups: List<Group>, val album: String?, val year: String?, val genre: String?)

    private fun cluster(votes: List<Vote>, net: Boolean): List<Group> {
        val groups = ArrayList<MutableList<Vote>>()
        for (v in votes) {
            val g = groups.firstOrNull { sameArtist(it.first().artist, v.artist, net) }
            if (g != null) g.add(v) else groups.add(mutableListOf(v))
        }
        return groups.map { g ->
            Group(g.groupingBy { it.artist }.eachCount().maxByOrNull { it.value }?.key ?: g.first().artist, g.map { it.source }.toSet())
        }.sortedByDescending { it.sources.size }
    }

    /**
     * Who sings [title]? Deezer and iTunes first; when they do not already agree, Last.fm
     * and MusicBrainz are asked too. [hint] is the artist we believe it is, if any.
     */
    fun trackVote(title: String, hint: String, durSec: Long): TrackVerdict {
        val votes = ArrayList<Vote>()
        val q = if (hint.isBlank()) title else "$hint $title"
        fun ok(t: Catalog.Track) = Catalog.overlap(title, t.title) >= 0.8 &&
            (durSec <= 0 || t.durationSec <= 0 || kotlin.math.abs(durSec - t.durationSec) <= 15) &&
            !TagFixer.suspicious(t.artist, t.title)
        runCatching { Catalog.searchDeezer(q, 5).firstOrNull { ok(it) } }.getOrNull()
            ?.let { votes.add(Vote("Deezer", it.artist, it.album, it.year, it.genre)) }
        runCatching { Catalog.searchItunes(q, 5).firstOrNull { ok(it) } }.getOrNull()
            ?.let { votes.add(Vote("iTunes", it.artist, it.album, it.year, it.genre)) }
        var groups = cluster(votes, net = votes.size > 1)
        if (groups.none { it.sources.size >= 2 }) {
            lastfmTrack(title, hint)?.let { votes.add(it) }
            mbTrack(title, hint, durSec)?.let { votes.add(it) }
            groups = cluster(votes, net = true)
        }
        fun pick(sel: (Vote) -> String?) = votes.mapNotNull(sel).filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        return TrackVerdict(groups, pick { it.album }, pick { it.year }, pick { it.genre })
    }

    private fun lastfmTrack(title: String, hint: String): Vote? {
        val k = key(KeyKind.LASTFM); if (k.isBlank()) return null
        val j = get("https://ws.audioscrobbler.com/2.0/?method=track.search&track=${enc(title)}" +
            (if (hint.isBlank()) "" else "&artist=${enc(hint)}") + "&limit=5&api_key=$k&format=json") ?: return null
        val arr = j.optJSONObject("results")?.optJSONObject("trackmatches")?.optJSONArray("track") ?: return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val a = o.optString("artist")
            if (Catalog.overlap(title, o.optString("name")) >= 0.8 && !TagFixer.suspicious(a, title)) return Vote("Last.fm", a, null, null, null)
        }
        return null
    }

    private fun mbTrack(title: String, hint: String, durSec: Long): Vote? {
        val query = "recording:\"$title\"" + if (hint.isBlank()) "" else " AND artist:\"$hint\""
        val j = mb("https://musicbrainz.org/ws/2/recording?query=${enc(query)}&fmt=json&limit=5") ?: return null
        val arr = j.optJSONArray("recordings") ?: return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optInt("score", 0) < 80) continue
            if (Catalog.overlap(title, o.optString("title")) < 0.8) continue
            val len = o.optLong("length", 0) / 1000
            if (durSec > 0 && len > 0 && kotlin.math.abs(durSec - len) > 15) continue
            val credit = o.optJSONArray("artist-credit")?.optJSONObject(0)
            val a = credit?.optJSONObject("artist")?.optString("name").orEmpty().ifBlank { credit?.optString("name").orEmpty() }
            if (a.isNotBlank() && !TagFixer.suspicious(a, title)) return Vote("MusicBrainz", a, null, null, null)
        }
        return null
    }

    // ------------------------------------------------------------------ test

    /** For the Test buttons in Settings. */
    fun test(kind: KeyKind): String {
        val k = key(kind)
        if (k.isBlank() && kind != KeyKind.AUDIODB) return "Paste a key first"
        val r = when (kind) {
            KeyKind.LASTFM -> call("https://ws.audioscrobbler.com/2.0/?method=artist.getinfo&artist=Coldplay&api_key=$k&format=json")
            KeyKind.DISCOGS -> call("https://api.discogs.com/database/search?q=Coldplay&type=artist&per_page=1&token=$k")
            KeyKind.AUDIODB -> call("https://www.theaudiodb.com/api/v1/json/${k.ifBlank { "2" }}/search.php?s=coldplay")
        }
        if (r.first == -1) return "No connection"
        if (r.first == 401 || r.first == 403) return "Key rejected"
        val body = r.second
        val msg = body?.optString("message").orEmpty()
        return when {
            r.first !in 200..299 -> "Failed (${r.first}) $msg".trim()
            body?.has("error") == true && kind == KeyKind.LASTFM -> "Key rejected: $msg"
            else -> "Works ✓"
        }
    }
}
