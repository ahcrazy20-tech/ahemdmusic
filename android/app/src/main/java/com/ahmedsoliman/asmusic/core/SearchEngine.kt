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
    fun search(query: String, budgetSec: Long = 12): List<SearchResult> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()

        val jobs = listOf<Callable<List<SearchResult>>>(
            Callable { cnvcx(q) },
            Callable { innerTube(q) },
            Callable { piped(q) },
            Callable { invidious(q) },
            Callable { mp3juice(q) },
            Callable { runCatching { Sources.SoundCloud.search(q) }.getOrDefault(emptyList()) },
            Callable { runCatching { Sources.Archive.search(q) }.getOrDefault(emptyList()) }
        )

        val results = ArrayList<List<SearchResult>>()
        try {
            val futures = pool.invokeAll(jobs, budgetSec, TimeUnit.SECONDS)
            futures.forEach { f ->
                results.add(runCatching { if (f.isCancelled) emptyList() else f.get() }.getOrDefault(emptyList()))
            }
        } catch (_: Throwable) {
            return emptyList()
        }

        val seen = HashSet<String>()
        val out = ArrayList<SearchResult>()
        results.forEach { list ->
            list.forEach { r ->
                if (seen.add(r.vid)) out.add(r)
            }
        }
        return out
    }

    // ------------------------------------------------------- 1. YouTube InnerTube

    private const val INNERTUBE_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"

    private fun innerTube(query: String): List<SearchResult> {
        val body = JSONObject()
            .put(
                "context", JSONObject().put(
                    "client", JSONObject()
                        .put("clientName", "WEB")
                        .put("clientVersion", "2.20240401.00.00")
                        .put("hl", "en")
                        .put("gl", "US")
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
        for (base in Registry.piped().take(6)) {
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
        for (base in Registry.invidious().take(6)) {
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
