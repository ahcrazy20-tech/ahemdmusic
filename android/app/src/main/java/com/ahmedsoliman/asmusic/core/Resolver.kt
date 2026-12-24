package com.ahmedsoliman.asmusic.core

import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The download resolver — Android port of `DownloadCenter.startFastRace` and its
 * fallback ladder (SmartDownloader.swift), re-ordered after live-testing every
 * backend on 2026-09-26:
 *
 *   0. This phone  asks YouTube directly (DeviceExtractor), original sound; first since 2026-12
 *   1. cnvmp3      POST get_video_data -> download_video_ucep  ✅ returns a real
 *                  160 kbps MP3 with ID3 tags (this is the one that works today)
 *   2. CF worker   the mp3juice worker (?m=i&v=…) with progress polling
 *   3. Piped       /streams m4a — currently blocked by YouTube's "confirm you're
 *                  not a bot" wall on datacenter IPs, but often fine on a phone
 *   4. Invidious   /latest_version?itag=140
 *   5. Your own    BYO yt-dlp server from Settings (CustomExtractor.swift)
 *
 * 1 and 2 are raced in parallel (first validated URL wins); 3-5 run in order.
 * Every candidate must survive `Net.probeForAudio`, so an HTML error page can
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

    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "resolve").apply { isDaemon = true }
    }

    private const val WORKER = "https://fancy-sea-5d3d.holy-breeze-fec5.workers.dev/?m=i"
    private const val CNV_INFO = "https://cnvmp3.com/get_video_data.php"
    private const val CNV_CONVERT = "https://cnvmp3.com/download_video_ucep.php"
    private const val CNV_REFERER = "https://cnvmp3.com/v55"

    @Volatile var customServer: String = ""

    /** Your own cobalt instance (see SELF-HOSTED-SERVER.md) — tried first when set. */
    @Volatile var cobaltUrl: String = ""
    @Volatile var cobaltKey: String = ""

    /** cnvmp3 quality id: 0 = best (320k) … 4 = 128k (what the iOS app sends). */
    @Volatile var quality: Int = 4

    /** Converter links expire within minutes, so the cache is deliberately short. */
    private val linkCache = java.util.Collections.synchronizedMap(HashMap<String, Pair<Long, Resolved>>())
    private const val CACHE_TTL_MS = 90_000L
    private const val CNVCX_REFERER = "https://mp3youtube.cc/"

    /**
     * cnvmp3 bans bursts (measured: >2 rapid calls -> 403, then 429 on everything).
     * Two conversions at a time, at least 1.2 s apart, keeps it happy while still
     * overlapping conversions across the queue.
     */
    private val cnvGate = java.util.concurrent.Semaphore(1, true)
    private var lastCnvCall = 0L
    private val cnvLock = Any()

    private fun cnvSpace() {
        synchronized(cnvLock) {
            val since = System.currentTimeMillis() - lastCnvCall
            if (since < 2500) Thread.sleep(2500 - since)
            lastCnvCall = System.currentTimeMillis()
        }
    }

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
        // cnv.cx is pinned ahead of the scored list: measured 1.1 s vs cnvmp3's 11.7 s,
        // and it does not rate-limit. Health scoring still orders everything after it.
        if (!BackendHealth.isParked("cnv.cx") && Servers.isOn(Servers.Kind.CNVCX)) chain.add("cnv.cx")
        // Servers removed in Settings → Servers are skipped here too.
        val offline = HashSet<String>()
        if (!Servers.isOn(Servers.Kind.CNVMP3)) offline.add("cnvmp3")
        if (!Servers.isOn(Servers.Kind.MP3JUICE)) offline.add("Mp3Juice")
        chain.addAll(
            BackendHealth.order(
                listOf("cnvmp3", "Mp3Juice", "Piped", "Invidious", "My server")
            ).filter { it !in offline }
        )
        chain.add("Cobalt")   // public cobalt is slow (~20 s), so it is the last rung
        val order = chain
        for (backend in order) {
            if (BackendHealth.isParked(backend)) continue
            onStage("Trying $backend…")
            val r = when (backend) {
                StreamPick.DEVICE -> DeviceExtractor.resolve(vid)
                "cnvmp3" -> cnvmp3(vid)
                "Mp3Juice" -> worker(vid)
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
     * the September 2026 sweep: measured **1.1 s** to convert (cnvmp3 takes ~12 s),
     * **320 kbps** output (cnvmp3 gives 128), and four conversions back to back with no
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
     * Lanes: your cobalt / your server (if set), cnv.cx, the Mp3Juice worker, cnvmp3,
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
        if (has(Servers.Kind.MP3JUICE)) add("Mp3Juice") { worker(vid) }
        if (!full) return out
        if (customServer.isNotBlank()) add("My server") { customExtractor(vid) }
        if (has(Servers.Kind.CNVMP3)) add("cnvmp3") { cnvmp3(vid) }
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
            Servers.Kind.MP3JUICE -> { { worker(vid) } }
            Servers.Kind.CNVMP3 -> { { cnvmp3(vid) } }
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

    /** cnvmp3 and the Cloudflare worker at the same time; first valid answer wins. */
    private fun fastRace(vid: String): Resolved? {
        val ecs = ExecutorCompletionService<Resolved?>(pool)
        val jobs = listOf<Callable<Resolved?>>(
            Callable { cnvcx(vid) },
            Callable { cnvmp3(vid) },
            Callable { worker(vid) }
        )
        val futures = jobs.map { ecs.submit(it) }
        var answer: Resolved? = null
        try {
            repeat(jobs.size) {
                val f = ecs.poll(150, TimeUnit.SECONDS) ?: return@repeat
                val r = runCatching { f.get() }.getOrNull()
                if (r != null && answer == null) answer = r
                if (answer != null) return@repeat
            }
        } catch (_: Throwable) {
        } finally {
            futures.forEach { it.cancel(true) }
        }
        return answer
    }

    // ------------------------------------------------------------- cnvmp3

    private fun cnvmp3(vid: String): Resolved? = cnvGate.let { gate ->
        gate.acquire()
        try { cnvmp3Inner(vid) } finally { gate.release() }
    }

    private fun cnvmp3Inner(vid: String): Resolved? {
        val watch = "https://www.youtube.com/watch?v=$vid"

        cnvSpace()
        val (infoCode, infoBody) = Net.postFull(
            CNV_INFO,
            JSONObject().put("url", watch).put("token", "1234").toString(),
            timeoutMs = 20000,
            referer = CNV_REFERER
        )
        if (infoCode == 429) {
            BackendHealth.park("cnvmp3", 90); return null
        }
        val title = infoBody?.let { Net.parseObj(it) }?.optString("title", "")?.ifBlank { null }

        // Preferred quality first, then the safe 128k rung the iOS app uses.
        val ladder = if (quality == 4) listOf(4) else listOf(quality, 4)
        var conv: JSONObject? = null
        for (q in ladder) {
            cnvSpace()
            val (code, body) = Net.postFull(
                CNV_CONVERT,
                JSONObject()
                    .put("url", watch)
                    .put("quality", q)
                    .put("title", title ?: vid)
                    .put("formatValue", 1)   // 1 = mp3
                    .toString(),
                timeoutMs = 150000,
                referer = CNV_REFERER
            )
            if (code == 429) {
                BackendHealth.park("cnvmp3", 90); return null
            }
            val j = body?.let { Net.parseObj(it) }
            if (j != null && j.optBoolean("success", false)) {
                conv = j; break
            }
        }
        if (conv == null) return null
        val link = conv.optString("download_link", "").ifBlank { return null }
        // No probe here on purpose: converter links expire fast, so the first
        // request against them should be the real download.
        return Resolved(link, "mp3", "cnvmp3", "https://cnvmp3.com/", title)
    }

    // ------------------------------------------------- Cloudflare worker

    private fun worker(vid: String): Resolved? {
        val ts = System.currentTimeMillis()
        val first = Net.getJson("$WORKER&v=$vid&f=mp3&_=$ts", 25000) ?: return null
        if (first.optInt("error", 0) != 0) return null

        first.optString("downloadURL", "").ifBlank { null }?.let { dl ->
            val decoded = decodeWorkerUrl(dl)
            return if (Net.probeForAudio(decoded, "https://mp3juice.sc/")) {
                Resolved(decoded, "mp3", "Mp3Juice", "https://mp3juice.sc/")
            } else null
        }

        val progress = first.optString("progressURL", "").ifBlank { null } ?: return null
        // Poll like `workerPoll`: 1.5 s ticks, generous ceiling for long encodes.
        repeat(200) {
            Thread.sleep(1500)
            val p = Net.getJson(progress, 15000) ?: return@repeat
            if (p.optInt("error", 0) != 0) return null
            if (p.optString("status", "") == "download") {
                val dl = p.optString("downloadURL", "").ifBlank { return null }
                val decoded = decodeWorkerUrl(dl)
                return if (Net.probeForAudio(decoded, "https://mp3juice.sc/")) {
                    Resolved(decoded, "mp3", "Mp3Juice", "https://mp3juice.sc/")
                } else null
            }
        }
        return null
    }

    /** Port of `decodeWorkerURL`: the real link hides base64-encoded in `?u=`. */
    private fun decodeWorkerUrl(s: String): String {
        if (!s.contains("m=d&u=") && !s.contains("m=p&u=")) return s
        val u = Regex("[?&]u=([^&]+)").find(s)?.groupValues?.get(1) ?: return s
        return try {
            val padded = u + "=".repeat((4 - u.length % 4) % 4)
            String(android.util.Base64.decode(padded, android.util.Base64.DEFAULT))
        } catch (_: Throwable) {
            s
        }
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
        return if (Net.probeForAudio(c, null, 10000)) Resolved(c, "m4a", "Invidious", null) else null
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
        for (base in Servers.ranked(Servers.Kind.INVIDIOUS).take(6)) {
            listOf(
                "$base/latest_version?id=$vid&itag=140",
                "$base/latest_version?id=$vid&itag=140&local=true"
            ).forEach { c ->
                if (Net.probeForAudio(c, "https://piped.video/", 12000)) {
                    return Resolved(c, "m4a", "Invidious", "https://piped.video/")
                }
            }
        }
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
