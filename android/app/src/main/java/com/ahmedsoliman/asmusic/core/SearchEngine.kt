package com.ahmedsoliman.asmusic.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Search, rebuilt after testing every backend the iOS app uses (Sept 2026):
 *
 *   mp3juice.sc  — DEAD (empty replies), kept last in the chain in case it returns
 *   Piped        — /search still works on ~2 of 15 mirrors, so it is a backup only
 *   Invidious    — /api/v1/search works on a couple of instances
 *   InnerTube    — YouTube's own API, no mirror, no key: instant and reliable → PRIMARY
 *
 * Everything runs in PARALLEL with short timeouts (the iOS DownloadSearchVM does the
 * same with a DispatchGroup), results are merged in source order and de-duplicated,
 * so one slow or dead backend can never stall the screen again.
 */
object SearchEngine {

    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "search").apply { isDaemon = true }
    }

    private val deadMirrors = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Runs all engines at once; returns as soon as they finish or the budget expires. */
    private val searchCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<SearchResult>>>()

    /** Same query within 5 minutes is answered instantly (saves time, battery and data). */
    fun search(query: String, budgetSec: Long = 12): List<SearchResult> {
        val key = query.trim().lowercase()
        searchCache[key]?.let { (at, r) -> if (System.currentTimeMillis() - at < 5 * 60_000L) return r }
        val r = searchProgressive(query, budgetSec, onPartial = null)
        if (r.isNotEmpty()) {
            if (searchCache.size > 40) searchCache.clear()
            searchCache[key] = System.currentTimeMillis() to r
        }
        return r
    }

    /**
     * For someone waiting for music: goes on as soon as [enough] says so, plus a moment for a
     * better answer. [search] waits for the slowest server, which is often a dead one.
     */
    fun searchFast(query: String, budgetSec: Long = 10, enough: (List<SearchResult>) -> Boolean): List<SearchResult> {
        searchCache[query.trim().lowercase()]?.let { (at, r) -> if (System.currentTimeMillis() - at < 5 * 60_000L) return r }
        return searchProgressive(query, budgetSec, enough, onPartial = null)
    }

    /**
     * Same engines and budget as [search], but [onPartial] gets the merged, ranked list
     * every time another engine answers, so the screen can show YouTube's results in
     * about a second instead of waiting for the slowest mirror. Called on a worker thread.
     */
    fun searchProgressive(
        query: String,
        budgetSec: Long = 12,
        enough: ((List<SearchResult>) -> Boolean)? = null,
        onPartial: ((List<SearchResult>) -> Unit)?
    ): List<SearchResult> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()

        val jobs = listOf<Callable<List<SearchResult>>>(
            Callable { DeviceExtractor.searchSongs(q) },
            Callable { cnvcx(q) },
            Callable { innerTube(q) },
            Callable { piped(q) },
            Callable { invidious(q) },
            Callable { mp3juice(q) },
            Callable { runCatching { Sources.SoundCloud.search(q) }.getOrDefault(emptyList()) },
            Callable { runCatching { Sources.Archive.search(q) }.getOrDefault(emptyList()) }
        )

        // Keep each engine's answer in its own slot so the merge order stays the
        // original source order no matter which engine finishes first.
        val slots = arrayOfNulls<List<SearchResult>>(jobs.size)
        val done = java.util.concurrent.ExecutorCompletionService<Pair<Int, List<SearchResult>>>(pool)
        val futures = try {
            jobs.mapIndexed { i, job ->
                done.submit {
                    i to runCatching { job.call() }.getOrDefault(emptyList())
                }
            }
        } catch (_: Throwable) {
            return emptyList()
        }

        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(budgetSec)
        repeat(jobs.size) {
            val left = deadline - System.nanoTime()
            if (left <= 0) return@repeat
            val f = runCatching { done.poll(left, TimeUnit.NANOSECONDS) }.getOrNull() ?: return@repeat
            val (i, list) = runCatching { f.get() }.getOrNull() ?: return@repeat
            slots[i] = list
            if (onPartial != null && list.isNotEmpty()) {
                val partial = rank(q, slots.filterNotNull())
                runCatching { onPartial(partial) }
            }
            if (enough != null && list.isNotEmpty() && enough(rank(q, slots.filterNotNull()))) deadline = minOf(deadline, System.nanoTime() + 600_000_000L)
        }
        futures.forEach { if (!it.isDone) it.cancel(true) }
        return rank(q, slots.filterNotNull())
    }

    // ------------------------------------------------------- ranking

    private val junkWords = listOf(
        "live", "cover", "remix", "karaoke", "instrumental", "8d", "slowed", "reverb",
        "sped up", "nightcore", "reaction", "lyrics video", "tutorial", "بث مباشر",
        "كاريوكي", "ريمكس", "موسيقى فقط", "بدون موسيقى", "حفلة", "لايف"
    )

    /**
     * Merges every engine's list (de-duplicated by video id, exactly as before) and then
     * orders it by how well each hit matches what was typed: words of the query found in
     * the title/artist (Arabic spelling variants count as the same word), a song-like
     * length, being returned by several engines, and not being a cover/live/remix unless
     * the query asked for one. Engine order breaks ties, so nothing is ever dropped.
     */
    fun rank(query: String, lists: List<List<SearchResult>>): List<SearchResult> {
        val seen = LinkedHashMap<String, SearchResult>()
        val hits = HashMap<String, Int>()
        lists.forEach { list ->
            list.forEach { r ->
                if (!seen.containsKey(r.vid)) seen[r.vid] = r
                hits[r.vid] = (hits[r.vid] ?: 0) + 1
            }
        }
        // A song uploaded by several channels shows up under several ids; count those too.
        val keyHits = HashMap<String, Int>()
        seen.values.forEach { r ->
            val k = Dedupe.normalize(r.title)
            keyHits[k] = (keyHits[k] ?: 0) + 1
        }

        val nq = Dedupe.normalize(query)
        val words = nq.split(' ').filter { it.length >= 2 }
        val qLower = query.lowercase()
        val askedForJunk = junkWords.filter { qLower.contains(it) }.toSet()

        val scored = seen.values.mapIndexed { order, r ->
            val hay = Dedupe.normalize(r.title + " " + r.artist)
            var score = 0.0
            if (words.isNotEmpty()) {
                val matched = words.count { hay.contains(it) }
                score += 10.0 * matched / words.size
                if (hay.contains(nq)) score += 4.0
            }
            val d = r.durationSec
            score += when {
                d == 0 -> 0.0
                d in 90..480 -> 2.0
                d in 60..720 -> 0.5
                d > 1200 -> -2.0
                else -> -0.5
            }
            score += 1.5 * ((hits[r.vid] ?: 1) - 1).coerceAtMost(3)
            score += 0.5 * ((keyHits[Dedupe.normalize(r.title)] ?: 1) - 1).coerceAtMost(4)
            val tLower = r.title.lowercase()
            if (junkWords.any { it !in askedForJunk && tLower.contains(it) }) score -= 3.0
            if (tLower.contains("official") || r.title.contains("رسمي")) score += 1.0
            // a real catalogue song (right title, singer and cover), not somebody's upload
            if (r.source == DeviceExtractor.SONGS) score += 2.0
            // Earlier engines are the more reliable ones; keep that as a gentle tiebreak.
            score -= order * 0.01
            r to score
        }
        return scored.sortedByDescending { it.second }.map { it.first }
    }

    // ------------------------------------------------------- suggestions

    /** YouTube's own autocomplete, for the suggestions under the search box. */
    fun suggest(query: String): List<String> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val raw = Net.getString(
            "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&ie=utf-8&oe=utf-8&q=${Net.enc(q)}",
            4000
        ) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw).optJSONArray(1) ?: return emptyList()
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }.take(8)
        }.getOrDefault(emptyList())
    }

    private fun hasArabic(s: String) = s.any { it in '\u0600'..'\u06FF' }

    // ------------------------------------------------------- 1. YouTube InnerTube

    private const val INNERTUBE_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"

    /** YouTube's own answer only, for finding the official uploads of a song. */
    fun videos(query: String): List<SearchResult> = innerTube(query)

    private fun innerTube(query: String): List<SearchResult> {
        val body = JSONObject()
            .put(
                "context", JSONObject().put(
                    "client", JSONObject()
                        .put("clientName", "WEB")
                        .put("clientVersion", "2.20240401.00.00")
                        // Arabic queries get Arabic-region results (Egypt has the
                        // biggest Arabic music catalogue); everything else stays US.
                        .put("hl", if (hasArabic(query)) "ar" else "en")
                        .put("gl", if (hasArabic(query)) "EG" else "US")
                )
            )
            .put("query", query)
            .toString()

        val raw = Net.postRaw(
            "https://www.youtube.com/youtubei/v1/search?key=$INNERTUBE_KEY&prettyPrint=false",
            body,
            timeoutMs = 15000,
            referer = "https://www.youtube.com/"
        ) ?: return emptyList()

        val root = Net.parseObj(raw) ?: return emptyList()
        val out = ArrayList<SearchResult>()
        collectVideoRenderers(root, out)
        return out.take(30)
    }

    /** Walks the InnerTube response and pulls every `videoRenderer` out of it. */
    private fun collectVideoRenderers(node: Any?, out: MutableList<SearchResult>) {
        if (out.size >= 40) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("videoRenderer")?.let { v ->
                    val vid = v.optString("videoId", "")
                    val rawTitle = runsText(v.optJSONObject("title"))
                    if (vid.isNotBlank() && rawTitle.isNotBlank()) {
                        val channel = runsText(v.optJSONObject("ownerText"))
                            .ifBlank { runsText(v.optJSONObject("longBylineText")) }
                        val (title, artist) = TitleCleaner.clean(rawTitle, channel)
                        out.add(
                            SearchResult(
                                vid = vid,
                                title = title,
                                artist = artist,
                                thumbnail = "https://i.ytimg.com/vi/$vid/mqdefault.jpg",
                                durationSec = parseClock(
                                    v.optJSONObject("lengthText")?.optString("simpleText", "") ?: ""
                                ),
                                source = "YouTube"
                            )
                        )
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectVideoRenderers(node.opt(keys.next()), out)
            }

            is JSONArray -> for (i in 0 until node.length()) collectVideoRenderers(node.opt(i), out)
        }
    }

    private fun runsText(o: JSONObject?): String {
        if (o == null) return ""
        o.optString("simpleText", "").let { if (it.isNotBlank()) return it }
        val runs = o.optJSONArray("runs") ?: return ""
        return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text", "") ?: "" }
    }

    /** "3:27" / "1:02:11" -> seconds. Port of `parseDuration` in SmartDownloader.swift. */
    private fun parseClock(s: String): Int {
        val parts = s.trim().split(":").mapNotNull { it.trim().toIntOrNull() }
        if (parts.isEmpty()) return 0
        return parts.fold(0) { acc, p -> acc * 60 + p }
    }

    // ------------------------------------------------------------- 2. Piped

    private fun piped(query: String): List<SearchResult> {
        val q = Net.enc(query)
        for (base in Servers.ranked(Servers.Kind.PIPED).take(6)) {
            if (base in deadMirrors) continue
            val body = Net.getString("$base/search?q=$q&filter=music_songs", 7000)
                ?: Net.getString("$base/search?q=$q&filter=videos", 7000)
            if (body == null) {
                deadMirrors.add(base); continue
            }
            val items = Net.parseObj(body)?.optJSONArray("items") ?: continue
            val out = ArrayList<SearchResult>()
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                val url = o.optString("url", "")
                val vid = Regex("v=([A-Za-z0-9_-]{6,})").find(url)?.groupValues?.get(1) ?: continue
                val rawTitle = o.optString("title", "")
                if (rawTitle.isBlank()) continue
                val (title, artist) = TitleCleaner.clean(rawTitle, o.optString("uploaderName", ""))
                out.add(
                    SearchResult(
                        vid, title, artist,
                        o.optString("thumbnail", "").ifBlank { "https://i.ytimg.com/vi/$vid/mqdefault.jpg" },
                        o.optInt("duration", 0),
                        "Piped"
                    )
                )
            }
            if (out.isNotEmpty()) return out.take(25)
        }
        return emptyList()
    }

    // --------------------------------------------------------- 3. Invidious

    private fun invidious(query: String): List<SearchResult> {
        val q = Net.enc(query)
        for (base in Servers.ranked(Servers.Kind.INVIDIOUS).take(6)) {
            if (base in deadMirrors) continue
            val body = Net.getString("$base/api/v1/search?q=$q&type=video", 7000)
            if (body == null) {
                deadMirrors.add(base); continue
            }
            val arr = runCatching { JSONArray(body) }.getOrNull() ?: continue
            val out = ArrayList<SearchResult>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("type") != "video") continue
                val vid = o.optString("videoId", "")
                val rawTitle = o.optString("title", "")
                if (vid.isBlank() || rawTitle.isBlank()) continue
                val (title, artist) = TitleCleaner.clean(rawTitle, o.optString("author", ""))
                out.add(
                    SearchResult(
                        vid, title, artist,
                        "https://i.ytimg.com/vi/$vid/mqdefault.jpg",
                        o.optInt("lengthSeconds", 0),
                        "Invidious"
                    )
                )
            }
            if (out.isNotEmpty()) return out.take(25)
        }
        return emptyList()
    }

    // ---------------------------------------------------------- 4. mp3juice

    /** Kept because the iOS app leads with it; currently returns nothing. */
    /**
     * cnv.cx search — the same service that converts, so results are guaranteed
     * downloadable. Verified live: `{"status":true,"items":[{v,t,a,thumbnail,…}]}`.
     * Useful because InnerTube and Piped are the parts most often blocked on a network.
     */
    private fun cnvcx(query: String): List<SearchResult> {
        val url = "https://cnv.cx/v2/search?q=" + java.net.URLEncoder.encode(query, "UTF-8")
        val j = Net.getJson(url, 15000, "https://mp3youtube.cc/") ?: return emptyList()
        val items = j.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<SearchResult>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val v = o.optString("v", "")
            if (v.length != 11) continue
            out.add(
                SearchResult(
                    vid = v,
                    title = o.optString("t", "Track"),
                    artist = o.optString("a", "YouTube"),
                    thumbnail = o.optString("thumbnail", "").ifBlank { null },
                    durationSec = o.optInt("duration", 0),
                    source = "cnv.cx"
                )
            )
        }
        return out
    }

    private fun mp3juice(query: String): List<SearchResult> {
        val b64 = android.util.Base64.encodeToString(query.toByteArray(), android.util.Base64.NO_WRAP)
        val ts = System.currentTimeMillis()
        val body = Net.getString(
            "https://mp3juice.sc/api/v1/search?y=y&q=${Net.enc(b64)}&_=$ts",
            8000,
            "https://mp3juice.sc/"
        ) ?: return emptyList()
        val yt = Net.parseObj(body)?.optJSONArray("yt") ?: return emptyList()
        val out = ArrayList<SearchResult>()
        for (i in 0 until yt.length()) {
            val o = yt.optJSONObject(i) ?: continue
            val id = o.opt("id")?.toString() ?: continue
            val rawTitle = o.optString("title", "")
            if (rawTitle.isBlank()) continue
            val (title, artist) = TitleCleaner.clean(rawTitle)
            out.add(
                SearchResult(
                    id, title, artist,
                    o.optString("thumb", "").ifBlank { "https://i.ytimg.com/vi/$id/mqdefault.jpg" },
                    parseClock(o.optString("duration", "")),
                    "Mp3Juice"
                )
            )
        }
        return out
    }
}
