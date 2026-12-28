package com.ahmedsoliman.asmusic.core

import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The download resolver — Android port of `DownloadCenter.startFastRace` and its
 * fallback ladder (SmartDownloader.swift). Order since the live test of 2026-12-27
 * (cnvmp3's domain and the Mp3Juice worker are gone):
 *
 *   0. This phone   asks YouTube directly (DeviceExtractor), original sound
 *   1. cnv.cx       converter, 320k
 *   2. [Converters] yttowav, ytdl-neww, api-cloud, best-measured first
 *   3. Invidious    a few public ones still serve the original AAC
 *   4. Piped        blocked by YouTube's "confirm you're not a bot" wall for now
 *   5. Your own     BYO yt-dlp server from Settings (CustomExtractor.swift)
 *   6. Cobalt       public, slow and rate-limited
 *
 * Candidates are checked with `Net.probeForAudio`, so an HTML error page can
 * never be saved as a song again.
 */
object Resolver {

    data class Resolved(
        val url: String,
        val ext: String,
        val backend: String,
        val referer: String?,
        val title: String? = null,
        /** The address is a list of pieces ([Hls]), not one file. */
        val hls: Boolean = false
    )

    @Volatile var customServer: String = ""

    /** Your own cobalt instance (see SELF-HOSTED-SERVER.md) — tried first when set. */
    @Volatile var cobaltUrl: String = ""
    @Volatile var cobaltKey: String = ""

    /** The download quality setting: 0 = best (original sound first), 4 = fastest first. */
    @Volatile var quality: Int = 4

    /** Converter links expire within minutes, so the cache is deliberately short. */
    private val linkCache = java.util.Collections.synchronizedMap(HashMap<String, Pair<Long, Resolved>>())
    private const val CACHE_TTL_MS = 90_000L
    private const val CNVCX_REFERER = "https://mp3youtube.cc/"

    fun resolve(vid: String, onStage: (String) -> Unit = {}): Resolved? {
        linkCache[vid]?.let { (at, r) ->
            if (System.currentTimeMillis() - at < CACHE_TTL_MS) {
                onStage("Reusing fresh link…")
                return r
            }
            linkCache.remove(vid)
        }

        // Fastest-measured backend first (BackendHealth), parked ones last.
        // A private instance you control has no rate limit and no shared-IP block,
        // so it always goes first when one is configured.
        val chain = ArrayList<String>()
        // The phone itself first: the original sound, no website in between.
        if (Servers.isOn(Servers.Kind.DEVICE)) chain.add(StreamPick.DEVICE)
        if (cobaltUrl.isNotBlank()) chain.add("My cobalt")
        // cnv.cx is pinned ahead of the scored list: measured 1.1 s per song and no rate
        // limit. With "Best available" the two converters that hand over the original sound
        // go before it, because its 320k mp3 is that same sound squeezed a second time.
        fun on(name: String) = Servers.all().any { it.kind.label == name }
        if (quality == 0) chain.addAll(BackendHealth.order(Converters.ORIGINAL.filter { on(it) }))
        if (!BackendHealth.isParked("cnv.cx") && on("cnv.cx")) chain.add("cnv.cx")
        // Servers removed in Settings → Servers are skipped here too.
        val ladder = Converters.NAMES.filter { on(it) && it !in chain }
        chain.addAll(BackendHealth.order(ladder + listOf("Invidious", "Piped", "My server")))
        chain.add("Cobalt")   // public cobalt is slow (~20 s), so it is the last rung
        val order = chain
        for (backend in order) {
            if (BackendHealth.isParked(backend)) continue
            onStage("Trying $backend…")
            val r = when (backend) {
                StreamPick.DEVICE -> DeviceExtractor.resolve(vid)
                in Converters.NAMES -> converter(backend, vid)
                "Piped" -> pipedAudio(vid)
                "Invidious" -> invidiousAudio(vid)
                "Cobalt" -> Servers.ranked(Servers.Kind.COBALT).take(2).firstNotNullOfOrNull { cobaltAt(it, "", "Cobalt", vid) }
                "My cobalt" -> cobalt(vid)
                "cnv.cx" -> cnvcx(vid)
                "My server" -> if (customServer.isNotBlank()) customExtractor(vid) else null
                else -> null
            }
            if (r != null) {
                linkCache[vid] = System.currentTimeMillis() to r
                return r
            }
            BackendHealth.recordFailure(backend)
        }

        // Last resort: race whatever is left, in case a slow one wakes up.
        onStage("Racing every backend…")
        return fastRace(vid)?.also { linkCache[vid] = System.currentTimeMillis() to it }
    }

    /**
     * **cnv.cx** — the engine behind mp3youtube.cc, and the best public route found in
     * the September 2026 sweep: measured **1.1 s** to convert,
     * **320 kbps** output, and four conversions back to back with no
     * rate limiting at all.
     *
     * Two steps, mirroring their frontend exactly:
     *   1. `GET  /v2/sanity/key?id=<videoId>`  → `{"key": "..."}` (per-video token)
     *   2. `POST /v2/converter` with that key in a **`key` header** and a form body
     *      → `{"status":"tunnel","url":"https://dlNN.yt-dl.click/tunnel?…","filename":"…"}`
     *
     * The tunnel link needs `Referer: https://mp3youtube.cc/` or it answers 403, and it
     * expires quickly, so the transfer starts immediately.
     */
    private fun cnvcx(vid: String): Resolved? {
        val key = Net.getJson(
            "https://cnv.cx/v2/sanity/key?id=$vid", 20000, CNVCX_REFERER
        )?.optString("key", "")?.ifBlank { null } ?: return null

        val form = "link=" + java.net.URLEncoder.encode("https://www.youtube.com/watch?v=$vid", "UTF-8") +
            "&format=mp3&audioBitrate=320&videoQuality=1080&vCodec=h264"

        val (code, body) = Net.postFull(
            "https://cnv.cx/v2/converter",
            form,
            120000,
            CNVCX_REFERER,
            mapOf(
                "key" to key,
                "Content-Type" to "application/x-www-form-urlencoded",
                "Origin" to "https://mp3youtube.cc"
            )
        )
        if (code == 429) { BackendHealth.park("cnv.cx", 60); return null }
        val j = body?.let { Net.parseObj(it) } ?: return null
        if (j.optBoolean("error", false)) return null
        val url = j.optString("url", "").ifBlank { return null }
        val name = j.optString("filename", "").removeSuffix(".mp3").ifBlank { null }
        return Resolved(url, "mp3", "cnv.cx", CNVCX_REFERER, name)
    }

    /**
     * Streaming resolve: **every** server is asked at once and the first one that hands
     * back a playable link wins; the rest are stopped immediately (see [Race]).
     *
     * Lanes: your cobalt / your server (if set), cnv.cx, the [Converters],
     * each Piped mirror and each Invidious instance on its own lane, plus any extra
     * `extractServers` from the remote registry. Piped/Invidious used to be skipped
     * when listening, so when the three converters were down or slow the tap just sat
     * on "Connecting…" until the 30 s budget ran out.
     *
     * Each lane has its own timeout ([LANE_TIMEOUT_MS]) and the whole race has
     * [budgetSec]. [isCancelled] lets the player abandon the race the moment the user
     * taps another song, instead of leaving it running in the background.
     */
    fun resolveForStream(
        vid: String,
        budgetSec: Long = 30,
        isCancelled: () -> Boolean = { false },
        onStage: (String) -> Unit = {}
    ): Resolved? {
        linkCache[vid]?.let { (at, r) ->
            if (System.currentTimeMillis() - at < CACHE_TTL_MS) return r
            linkCache.remove(vid)
        }
        // A prefetch of this very song may already be running: join it instead of
        // starting a second race against the same servers. Only briefly though: if the
        // fast engines haven't answered in a few seconds, the full race takes over.
        inflight[vid]?.let { f ->
            onStage("Connecting…")
            val r = runCatching { f.get(minOf(budgetSec, 6L), TimeUnit.SECONDS) }.getOrNull()
            if (r != null || isCancelled()) return r
        }
        val lanes = streamLanes(vid, full = true)
        onStage("Connecting… asking ${lanes.size} servers")
        val failed = ArrayList<Pair<String, Long>>()
        val win = Race.first(
            lanes,
            budgetMs = budgetSec * 1000,
            isCancelled = isCancelled,
            onTick = { ms, left -> onStage("Connecting… ${ms / 1000}s · $left servers still trying") },
            onLaneDone = { name, ok, ms ->
                if (!ok) CrashLog.note("stream: $name failed after ${ms}ms")
                // keep Settings → Servers live from real listening
                if (ok) laneIds[name]?.let { Servers.record(it, true, ms) } else failed.add(name to ms)
            }
        )
        val ids = laneIds
        failed.forEach { (name, ms) ->
            ids[name]?.let { Servers.record(it, false, ms, "failed while playing", othersWorked = win != null) }
        }
        if (win == null) {
            CrashLog.note("stream: no server answered for $vid within ${budgetSec}s (${lanes.size} tried)")
            return null
        }
        CrashLog.note("stream: ${win.lane} won in ${win.tookMs}ms")
        linkCache[vid] = System.currentTimeMillis() to win.value
        return win.value
    }

    /** No single server may hold a lane longer than this; the race budget caps the rest. */
    private const val LANE_TIMEOUT_MS = 25_000L

    /**
     * The racers. [full] = a real tap (everything); otherwise a background prefetch,
     * which only uses the cheap fast engines so it never floods the network or trips
     * a rate limit before the user even taps.
     */
    private fun streamLanes(vid: String, full: Boolean): List<Race.Lane<Resolved>> {
        val out = ArrayList<Race.Lane<Resolved>>()
        val on = Servers.all()
        fun has(k: Servers.Kind) = on.any { it.kind == k }
        fun add(name: String, timeout: Long = LANE_TIMEOUT_MS, run: () -> Resolved?) {
            if (!BackendHealth.isParked(name)) out.add(Race.Lane(name, timeout, run))
        }
        if (cobaltUrl.isNotBlank()) add("My cobalt") { cobalt(vid) }
        if (has(Servers.Kind.DEVICE)) add(StreamPick.DEVICE, 15_000L) { DeviceExtractor.resolve(vid) }
        if (has(Servers.Kind.CNVCX)) add("cnv.cx") { cnvcx(vid) }
        if (!full) return out
        Converters.NAMES.forEach { n -> if (on.any { it.kind.label == n }) add(n) { converter(n, vid) } }
        if (customServer.isNotBlank()) add("My server") { customExtractor(vid) }
        Servers.ranked(Servers.Kind.EXTRACT).take(8).forEach { base -> add("extract ${host(base)}") { extractFrom(base, vid) } }
        Servers.ranked(Servers.Kind.COBALT).take(5).forEach { base -> add("Cobalt ${host(base)}") { cobaltAt(base, "", "Cobalt", vid) } }
        Servers.ranked(Servers.Kind.PIPED).take(6).forEach { base -> add("Piped ${host(base)}", 15_000L) { pipedOne(base, vid) } }
        Servers.ranked(Servers.Kind.INVIDIOUS).take(5).forEach { base -> add("Invidious ${host(base)}", 15_000L) { invidiousOne(base, vid) } }
        return out
    }

    /** Lane name -> Servers id, so race results update the Servers page. */
    private val laneIds: Map<String, String>
        get() = Servers.all().associate { s ->
            when (s.kind) {
                Servers.Kind.EXTRACT -> "extract ${host(s.url)}"
                else -> s.name
            } to s.id
        }

    /**
     * Test one server on its own (Settings → Servers → Test): same code the race uses,
     * with a hard timeout and every connection closed afterwards.
     */
    fun probeServer(s: Servers.Server, vid: String): Resolved? {
        val run: () -> Resolved? = when (s.kind) {
            Servers.Kind.DEVICE -> { { DeviceExtractor.resolve(vid) } }
            Servers.Kind.CNVCX -> { { cnvcx(vid) } }
            Servers.Kind.YTTOWAV, Servers.Kind.YTNEWW, Servers.Kind.APICLOUD -> { { converter(s.kind.label, vid) } }
            Servers.Kind.COBALT -> { { cobaltAt(s.url, "", "Cobalt", vid) } }
            Servers.Kind.PIPED -> { { pipedOne(s.url, vid) } }
            Servers.Kind.INVIDIOUS -> { { invidiousOne(s.url, vid) } }
            Servers.Kind.EXTRACT -> { { extractFrom(s.url, vid) } }
        }
        return Race.first(listOf(Race.Lane(s.name, 30_000L, run)), budgetMs = 30_000L)?.value
    }

    private fun host(url: String): String = runCatching { java.net.URL(url).host }.getOrDefault(url)

    private val inflight = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Future<Resolved?>>()
    private val prefetchPool = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "prefetch").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /** Warm the cache in the background so the next tap plays instantly. */
    /** True when [vid] would start at once: its link is known and still fresh. */
    fun hasLink(vid: String): Boolean =
        linkCache[vid]?.let { System.currentTimeMillis() - it.first < CACHE_TTL_MS } == true

    fun prefetch(vid: String) {
        // an expired link used to count as "already there", so nothing was fetched again
        if (vid.isBlank() || hasLink(vid) || inflight.containsKey(vid)) return
        val task = java.util.concurrent.FutureTask<Resolved?> {
            try {
                Race.first(streamLanes(vid, full = false), budgetMs = 20_000)?.value
                    ?.also { linkCache[vid] = System.currentTimeMillis() to it }
            } finally {
                inflight.remove(vid)
            }
        }
        if (inflight.putIfAbsent(vid, task) == null) prefetchPool.execute(task)
    }

    /** Drop a cached link that turned out to be dead. */
    fun invalidate(vid: String) {
        linkCache.remove(vid)
    }

    private fun converter(name: String, vid: String): Resolved? = Converters.resolve(name, vid)

    /** Every converter at the same time; first valid answer wins, the others are stopped. */
    private fun fastRace(vid: String): Resolved? {
        val lanes = ArrayList<Race.Lane<Resolved>>()
        Converters.NAMES.filter { n -> Servers.all().any { it.kind.label == n } }
            .forEach { n -> lanes.add(Race.Lane(n, 60_000L) { converter(n, vid) }) }
        if (Servers.isOn(Servers.Kind.CNVCX)) lanes.add(Race.Lane("cnv.cx", 60_000L) { cnvcx(vid) })
        return if (lanes.isEmpty()) null else Race.first(lanes, budgetMs = 60_000L)?.value
    }

    // -------------------------------------------------------------- Piped

    /** One Piped mirror, for the streaming race (each mirror races on its own lane). */
    private fun pipedOne(base: String, vid: String): Resolved? {
        val j = Net.getJson("$base/streams/$vid", 9000) ?: return null
        if (j.has("error")) return null
        val arr = j.optJSONArray("audioStreams") ?: return null
        var best: JSONObject? = null
        var bestScore = -1
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val container = o.optString("container", "").lowercase()
            val codec = o.optString("codec", "").lowercase()
            val bonus = if (container.contains("m4a") || container.contains("mp4") ||
                codec.contains("aac") || codec.contains("mp4a")
            ) 1_000_000 else 0
            val score = bonus + o.optInt("bitrate", 0)
            if (score > bestScore) { bestScore = score; best = o }
        }
        val url = best?.optString("url", "")?.ifBlank { null } ?: return null
        if (!Net.probeForAudio(url, null, 8000)) return null
        val container = best.optString("container", "m4a").lowercase()
        val ext = if (container.contains("webm") || container.contains("opus")) "webm" else "m4a"
        return Resolved(url, ext, "Piped", null, j.optString("title", "").ifBlank { null })
    }

    /** One Invidious instance, for the streaming race. */
    private fun invidiousOne(base: String, vid: String): Resolved? {
        val c = "$base/latest_version?id=$vid&itag=140&local=true"
        if (Net.probeForAudio(c, null, 10000)) return Resolved(c, "m4a", "Invidious", null)
        // some instances closed that door and answer only here (darkness.services)
        val fm = Net.getJson("$base/api/v1/videos/$vid?local=true&fields=adaptiveFormats", 12000)
            ?.optJSONArray("adaptiveFormats") ?: return null
        val url = (0 until fm.length()).mapNotNull { fm.optJSONObject(it) }
            .firstOrNull { it.optString("itag") == "140" }?.optString("url", "")?.ifBlank { null } ?: return null
        val full = if (url.startsWith("/")) base + url else url
        return if (Net.probeForAudio(full, null, 10000)) Resolved(full, "m4a", "Invidious", null) else null
    }

    /** A server from the registry's `extractServers`: same API as "My server". */
    private fun extractFrom(base: String, vid: String): Resolved? {
        val j = Net.getJson("${base.trimEnd('/')}/extract?v=$vid", 20000) ?: return null
        val url = j.optString("url", "").ifBlank { return null }
        val ext = j.optString("ext", "m4a").ifBlank { "m4a" }
        if (!Net.probeForAudio(url, null, 10000)) return null
        return Resolved(url, ext, "extract", null, j.optString("title", "").ifBlank { null })
    }


    private fun pipedAudio(vid: String): Resolved? {
        for (base in Servers.ranked(Servers.Kind.PIPED).take(8)) {
            val j = Net.getJson("$base/streams/$vid", 9000) ?: continue
            if (j.has("error")) continue
            val arr = j.optJSONArray("audioStreams") ?: continue
            var best: JSONObject? = null
            var bestScore = -1
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val container = o.optString("container", "").lowercase()
                val codec = o.optString("codec", "").lowercase()
                val bonus = if (container.contains("m4a") || container.contains("mp4") ||
                    codec.contains("aac") || codec.contains("mp4a")
                ) 1_000_000 else 0
                val score = bonus + o.optInt("bitrate", 0)
                if (score > bestScore) {
                    bestScore = score; best = o
                }
            }
            val url = best?.optString("url", "")?.ifBlank { null } ?: continue
            if (!Net.probeForAudio(url, "https://piped.video/")) continue
            val container = best.optString("container", "m4a").lowercase()
            val ext = if (container.contains("webm") || container.contains("opus")) "webm" else "m4a"
            return Resolved(url, ext, "Piped", "https://piped.video/", j.optString("title", "").ifBlank { null })
        }
        return null
    }

    // ---------------------------------------------------------- Invidious

    private fun invidiousAudio(vid: String): Resolved? {
        for (base in Servers.ranked(Servers.Kind.INVIDIOUS).take(6)) invidiousOne(base, vid)?.let { return it }
        return null
    }

    // ------------------------------------------------- your own yt-dlp box

    /** GET {base}/extract?v={vid} -> {"url": "...", "ext": "m4a"} — CustomExtractor.swift. */
    /**
     * cobalt v10/v11 API — `POST /` with `{url, downloadMode:"audio"}`.
     *
     * The public instances now demand a Turnstile JWT, but a **self-hosted** instance
     * does not: it answers `status:"tunnel"|"redirect"` with a direct URL. Pair it with
     * the bgutil PO-token provider (see SELF-HOSTED-SERVER.md) and YouTube keeps working
     * even from a datacenter address.
     */
    private fun cobalt(vid: String): Resolved? = cobaltAt(cobaltUrl, cobaltKey, "My cobalt", vid)

    /** Any cobalt instance: your own one, or a public one that needs no Turnstile token. */
    private fun cobaltAt(rawBase: String, key: String, label: String, vid: String): Resolved? {
        val base = rawBase.trim().trimEnd('/')
        if (base.isBlank()) return null
        val headers = HashMap<String, String>()
        headers["Accept"] = "application/json"
        headers["Content-Type"] = "application/json"
        if (key.isNotBlank()) headers["Authorization"] = "Api-Key $key"

        val body = JSONObject()
            .put("url", "https://www.youtube.com/watch?v=$vid")
            .put("downloadMode", "audio")
            .put("audioFormat", "mp3")
            .put("filenameStyle", "basic")
            .toString()

        val (code, raw) = Net.postFull(base, body, 90000, null, headers)
        if (code == 429) { BackendHealth.park(label, 60); return null }
        val j = raw?.let { Net.parseObj(it) } ?: return null
        val status = j.optString("status", "")
        val url = when (status) {
            "tunnel", "redirect", "stream" -> j.optString("url", "")
            "picker" -> j.optJSONArray("picker")?.optJSONObject(0)?.optString("url", "") ?: ""
            "local-processing" -> j.optJSONArray("tunnel")?.optString(0) ?: ""
            else -> ""
        }
        if (url.isBlank()) return null
        if (label != "My cobalt" && !Net.probeForAudio(url, null, 15000)) return null
        return Resolved(url, "mp3", label, null, j.optString("filename", "").ifBlank { null })
    }

    private fun customExtractor(vid: String): Resolved? {
        val base = customServer.trim().trimEnd('/')
        if (base.isBlank()) return null
        val j = Net.getJson("$base/extract?v=$vid", 25000) ?: return null
        val url = j.optString("url", "").ifBlank { return null }
        val ext = j.optString("ext", "m4a").ifBlank { "m4a" }
        if (!Net.probeForAudio(url, null, 15000)) return null
        return Resolved(url, ext, "My server", null)
    }
}
