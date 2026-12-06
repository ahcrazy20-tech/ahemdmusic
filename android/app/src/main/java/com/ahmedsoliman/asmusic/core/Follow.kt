package com.ahmedsoliman.asmusic.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Follow an artist and the app keeps an eye out for tracks you don't own yet.
 *
 * Deliberately simple and offline-friendly: for each followed name it runs the normal
 * multi-source search, drops anything already in the library (or already seen and
 * dismissed), and hands back the rest. The Magic DL tab can queue them with one tap,
 * or "Auto-download" can do it unattended.
 */
class Follow(ctx: Context) {

    private val p = ctx.getSharedPreferences("asmusic_follow", Context.MODE_PRIVATE)

    fun artists(): List<String> = runCatching {
        val arr = JSONArray(p.getString("artists", "[]"))
        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    fun isFollowing(name: String) = artists().any { it.equals(name.trim(), true) }

    fun toggle(name: String) {
        val n = name.trim()
        if (n.isBlank()) return
        val list = artists().toMutableList()
        if (!list.removeIf { it.equals(n, true) }) list.add(n)
        p.edit().putString("artists", JSONArray(list).toString()).apply()
        _followed.value = list.toList()
    }

    private val _followed = kotlinx.coroutines.flow.MutableStateFlow(artists())
    /** Followed names as state, so screens update the moment you follow someone. */
    val followed: kotlinx.coroutines.flow.StateFlow<List<String>> = _followed

    var autoDownload: Boolean
        get() = p.getBoolean("auto", false)
        set(v) = p.edit().putBoolean("auto", v).apply()

    private fun seen(): MutableSet<String> =
        p.getStringSet("seen", emptySet())!!.toMutableSet()

    fun markSeen(ids: Collection<String>) {
        val s = seen(); s.addAll(ids)
        p.edit().putStringSet("seen", s.take(2000).toSet()).apply()
    }

    fun lastCheck(): Long = p.getLong("last_check", 0)

    /** Blocking — run it off the main thread. */
    fun check(library: Library, onStage: (String) -> Unit = {}): List<SearchResult> {
        val names = artists()
        if (names.isEmpty()) return emptyList()
        val have = library.songs.value.map { "${it.artist} ${it.title}".lowercase() }
        val known = seen()
        val out = LinkedHashMap<String, SearchResult>()

        names.forEachIndexed { i, artist ->
            onStage("Checking ${i + 1}/${names.size}: $artist")
            SearchEngine.search(artist, budgetSec = 10).take(12).forEach { r ->
                val key = r.vid.ifBlank { r.title }
                val dup = have.any { it.contains(r.title.lowercase().take(24)) }
                if (!dup && key !in known && key !in out) out[key] = r
            }
        }
        p.edit().putLong("last_check", System.currentTimeMillis()).apply()
        return out.values.toList()
    }

    // ------------------------------------------------------ new releases feed

    data class FeedItem(
        val result: SearchResult,
        val artist: String,
        val date: String,        // release date (yyyy-MM-dd) when the catalogue knows it
        val kind: String,        // single / album / ep / song
        val foundAt: Long,
        val fresh: Boolean
    )

    private val _feed = kotlinx.coroutines.flow.MutableStateFlow(loadFeed())
    val feed: kotlinx.coroutines.flow.StateFlow<List<FeedItem>> = _feed

    var notify: Boolean
        get() = p.getBoolean("notify", true)
        set(v) = p.edit().putBoolean("notify", v).apply()

    fun freshCount(): Int = _feed.value.count { it.fresh }

    fun markFeedSeen() {
        if (_feed.value.none { it.fresh }) return
        saveFeed(_feed.value.map { it.copy(fresh = false) })
    }

    fun removeFromFeed(item: FeedItem) = saveFeed(_feed.value.filterNot { it.result.vid == item.result.vid && it.result.title == item.result.title })

    /** "Hamaki - Ewaa Tensany | Official … - حماقي" → "Ewaa Tensany", artist kept clean. */
    private fun tidy(r: SearchResult, artistName: String): SearchResult {
        var (t, a) = TitleDoctor.rules(r.title, r.artist.ifBlank { artistName })
        if (t.any { it in 'A'..'Z' || it in 'a'..'z' }) {
            t = t.replace(Regex("\\s*[-–|]\\s*[\\u0600-\\u06FF\\s]{2,40}$"), "")
        }
        t = t.replace(Regex("[\\s.…]+$"), "")
        val (t2, a2) = TitleParse.split(t, a, false)
        return r.copy(
            title = t2.ifBlank { r.title },
            artist = if (TagFixer.suspicious(a2)) artistName else a2
        )
    }

    /** Drops what the person already owns or downloaded (called after every download). */
    fun pruneOwned(owned: ForYou.Owned) {
        val keep = _feed.value.filterNot { owned.has(it.result) }
        if (keep.size != _feed.value.size) saveFeed(keep)
    }

    private fun loadFeed(): List<FeedItem> = runCatching {
        val arr = JSONArray(p.getString("feed", "[]"))
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { o ->
            FeedItem(
                tidy(ForYou.resultFrom(o.getJSONObject("r")), o.optString("a")),
                o.optString("a"), o.optString("d"), o.optString("k"),
                o.optLong("f"), o.optBoolean("n")
            )
        }
    }.getOrDefault(emptyList())

    private fun saveFeed(list: List<FeedItem>) {
        val capped = list.take(80)
        _feed.value = capped
        val arr = JSONArray()
        capped.forEach {
            arr.put(
                JSONObject().put("r", ForYou.resultJson(it.result)).put("a", it.artist)
                    .put("d", it.date).put("k", it.kind).put("f", it.foundAt).put("n", it.fresh)
            )
        }
        p.edit().putString("feed", arr.toString()).apply()
    }

    @Volatile private var checking = false

    /**
     * Look for new releases from every followed artist. Blocking; run off the main
     * thread. Returns only what is new since the last check (already added to [feed]).
     *
     * With the catalogue: releases from the last 120 days that were never shown
     * before. Without it (names the catalogue doesn't know): the newest search hits
     * you don't own and haven't seen.
     */
    fun checkReleases(library: Library, onStage: (String) -> Unit = {}): List<FeedItem> {
        val names = artists()
        if (names.isEmpty() || checking) return emptyList()
        checking = true
        try {
            val owned = ForYou.Owned(library)
            val known = seen()
            val newSeen = ArrayList<String>()
            val found = ArrayList<FeedItem>()
            val now = System.currentTimeMillis()
            val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

            names.forEachIndexed { i, name ->
                onStage("Checking ${i + 1}/${names.size}: $name")
                val a = Catalog.findArtist(name)
                var got = 0
                if (a != null) {
                    // newest first; a release whose songs you already have is skipped and
                    // the search keeps going further back until fresh songs turn up
                    for (rel in Catalog.releases(a, 40).filter { "rel:${it.id}" !in known }.take(10)) {
                        if (got >= 4) break
                        newSeen.add("rel:${rel.id}")
                        val tracks = Catalog.albumTracks(rel, if (rel.type == "single") 1 else 3)
                        for (t in tracks.filterNot { owned.has(it.title, it.artist) }) {
                            Catalog.toPlayable(t)?.let { r ->
                                if (!owned.has(r)) {
                                    found.add(FeedItem(tidy(r, a.name), a.name, rel.date, rel.type, now, true)); got++
                                }
                            }
                        }
                    }
                    if (got == 0) {
                        // nothing new in the albums: songs of theirs you don't have yet
                        for (t in Catalog.topTracks(a, 40)) {
                            val k = "trk:${a.id}:${Dedupe.normalize(t.title)}"
                            if (got >= 3) break
                            if (k in known || owned.has(t.title, t.artist)) continue
                            Catalog.toPlayable(t)?.let { r ->
                                if (!owned.has(r)) {
                                    newSeen.add(k)
                                    found.add(FeedItem(tidy(r, a.name), a.name, "", "song", now, true)); got++
                                }
                            }
                        }
                    }
                }
                if (a == null || (got == 0 && known.none { it.startsWith("art:${a.id}") })) {
                    // fallback for names the catalogue doesn't know
                    val hits = runCatching { SearchEngine.search("$name $year", budgetSec = 10) }
                        .getOrDefault(emptyList())
                    hits.filter {
                        (it.durationSec == 0 || it.durationSec in 90..600) &&
                            it.vid.ifBlank { it.title } !in known && !owned.has(it)
                    }.take(if (a == null) 4 else 2).forEach { r ->
                        newSeen.add(r.vid.ifBlank { r.title })
                        found.add(FeedItem(tidy(r, name), name, "", "song", now, true))
                    }
                }
                if (a != null) newSeen.add("art:${a.id}")
            }
            markSeen(newSeen)
            p.edit().putLong("last_check", now).apply()
            val existing = _feed.value
            val fresh = found.filter { f -> existing.none { it.result.vid == f.result.vid && f.result.vid.isNotBlank() } && !owned.has(f.result) }
                .distinctBy { it.result.vid.ifBlank { it.result.title } }
            saveFeed((fresh + existing).filterNot { owned.has(it.result) })
            return fresh
        } finally {
            checking = false
        }
    }

    /** Store metadata for the UI: last result count per artist. */
    fun remember(json: JSONObject) = p.edit().putString("state", json.toString()).apply()
}
