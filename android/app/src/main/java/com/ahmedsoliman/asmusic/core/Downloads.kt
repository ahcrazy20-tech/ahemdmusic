package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update as flowUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.UUID

/**
 * Port of `DownloadCenter` (SmartDownloader.swift), rebuilt for speed in v1.2:
 *
 *  • resolving and transferring run in SEPARATE pools, so a track being converted
 *    server-side no longer blocks a track that is ready to stream;
 *  • transfers use [ChunkedDownloader] — several sockets per file;
 *  • concurrency and chunk count adapt to the connection (Wi-Fi 7 / 5G on an S26
 *    gets 4 tracks × 6 sockets; metered mobile data stays modest);
 *  • [BackendHealth] reorders the backends by measured throughput and parks
 *    anything that answers 429.
 */
class DownloadCenter(private val ctx: Context, private val library: Library, private val prefs: Prefs) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CrashLog.handler("downloads"))
    private val resolveGate = Semaphore(2)
    private val transferGate = Semaphore(3)
    // tagging, artwork and lyrics are heavy: at most two songs are finished at a time
    private val finishGate = java.util.concurrent.Semaphore(2)
    private val lastEmit = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val cancelled = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    // Every start of a task gets a number. Pausing and resuming quickly used to leave the first
    // attempt alive beside the second, both writing the same file.
    private val runs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val runNo = java.util.concurrent.atomic.AtomicLong()
    private val jobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    private fun gone(taskId: String, run: Long) = taskId in cancelled || runs[taskId] != run

    /** Asked to go before everything else: no waiting in line, and not for the night either. */
    private val urgent = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks

    /** A short, non-blocking message; [action] adds a button such as "Download anyway". */
    data class Flash(val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

    private val _flash = MutableStateFlow<Flash?>(null)
    val flash: StateFlow<Flash?> = _flash

    private fun flash(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        _flash.value = Flash(text, actionLabel, action)
    }

    fun activeCount(): Int = _tasks.value.count {
        it.state == DlState.QUEUED || it.state == DlState.RESOLVING || it.state == DlState.DOWNLOADING
    }

    /** Aggregate throughput, for the notification and the Magic DL header. */
    fun totalSpeedBps(): Long = _tasks.value.filter { it.state == DlState.DOWNLOADING }.sumOf { it.speedBps }

    // ------------------------------------------------------ duplicate guard

    // Built once per library change (the song list is replaced on every rescan).
    @Volatile private var libIndex: Pair<List<Song>, DupMatch.Index>? = null
    private val enqueueLock = Any()

    private fun libraryIndex(): DupMatch.Index? {
        if (!prefs.skipExisting.value) return null
        val songs = library.songs.value
        libIndex?.let { (list, idx) -> if (list === songs) return idx }
        val idx = DupMatch.Index(songs.map {
            DupMatch.Item(it.id, it.title, it.artist, it.sourceVid, (TripMix.durationMs(it) / 1000).toInt())
        })
        libIndex = songs to idx
        return idx
    }

    /** The library song that would make a download of this one a second copy, or null. */
    fun ownedCopy(title: String, artist: String): Song? {
        val hit = runCatching { libraryIndex()?.find(DupMatch.Item("", title, artist)) }.getOrNull() ?: return null
        return library.songs.value.firstOrNull { it.id == hit.item.id }
    }

    private fun taskInfos() = _tasks.value.map {
        DownloadPolicy.TaskInfo(it.id, it.vid, it.title, it.artist, it.state, it.message, it.durationSec)
    }

    private fun itemOf(r: SearchResult) = DupMatch.Item("", r.title, r.artist, r.vid.ifBlank { null }, r.durationSec)

    /**
     * Already in the library, queued, downloading or just downloaded (failed downloads
     * count too: asking for them again retries them). Ignores the "skip songs I already
     * have" switch on purpose: this decides what is *new*, not what may be downloaded.
     */
    fun isOwned(title: String, artist: String, vid: String? = null, durationSec: Int = 0): Boolean {
        val item = DupMatch.Item("", title, artist, vid?.ifBlank { null }, durationSec)
        val v = runCatching { DownloadPolicy.decide(item, ownedIndex(), taskInfos()) }.getOrDefault(DownloadPolicy.Verdict.New)
        return v != DownloadPolicy.Verdict.New
    }

    fun isOwned(r: SearchResult): Boolean = isOwned(r.title, r.artist, r.vid, r.durationSec)

    @Volatile private var ownIndex: Pair<List<Song>, DupMatch.Index>? = null

    private fun ownedIndex(): DupMatch.Index {
        if (prefs.skipExisting.value) libraryIndex()?.let { return it }
        val songs = library.songs.value
        ownIndex?.let { (list, idx) -> if (list === songs) return idx }
        val idx = DupMatch.Index(songs.map {
            DupMatch.Item(it.id, it.title, it.artist, it.sourceVid, (TripMix.durationMs(it) / 1000).toInt())
        })
        ownIndex = songs to idx
        return idx
    }

    /**
     * "Download all / Top 10" on any discovery list: walks the whole ranked list and
     * queues the first [want] songs you don't have yet, instead of the first [want]
     * songs (which on a second tap were all already downloaded). Returns queued count.
     */
    fun downloadNew(candidates: List<SearchResult>, want: Int, label: String = "these", playlistId: String? = null): Int {
        val pick = FreshPick.fromList(want, candidates, { isOwned(it) }) { DupMatch.Item("", it.title, it.artist, it.vid.ifBlank { null }, it.durationSec) }
        if (pick.picked.isEmpty()) {
            flash(if (candidates.isEmpty()) "Nothing to download" else "You already have all of $label (${pick.skippedOwned} songs)")
            return 0
        }
        val (queued, _) = enqueueAll(pick.picked, playlistId)
        flash(buildString {
            append("$queued new downloading")
            if (pick.skippedOwned > 0) append(" · skipped ${pick.skippedOwned} you already have")
            if (pick.exhausted && pick.picked.size < want) append(" · that's everything new here")
        })
        return queued
    }

    /** Files an already-owned song into the playlist an import was filling. */
    private fun fileInto(playlistId: String?, songId: String) {
        val pid = playlistId ?: return
        val song = library.song(songId) ?: return
        library.playlists.value.firstOrNull { it.id == pid }?.let { pl -> library.addToPlaylist(song, pl) }
    }

    /**
     * Returns true when the track was actually queued. Before anything is fetched the
     * library, the queue and earlier failed or paused attempts are checked
     * ([DownloadPolicy.decide]); [force] is the "Download anyway" button.
     */
    fun enqueue(result: SearchResult, playlistId: String? = null, force: Boolean = false): Boolean = enqueueLocked(result, playlistId, force)

    private fun enqueueLocked(result: SearchResult, playlistId: String?, force: Boolean): Boolean { synchronized(enqueueLock) {
        Dismissed.remove(result.title, result.artist, result.vid)   // asking for it again = wanted
        val verdict = runCatching { DownloadPolicy.decide(itemOf(result), libraryIndex(), taskInfos(), force) }
            .onFailure { CrashLog.note("duplicate check failed: ${it.javaClass.simpleName}: ${it.message}") }
            .getOrDefault(DownloadPolicy.Verdict.New)
        when (verdict) {
            is DownloadPolicy.Verdict.InLibrary -> {
                fileInto(playlistId, verdict.songId)
                flash("Already in your library: \"${verdict.title}\"", "Download anyway") {
                    enqueue(result, playlistId, force = true)
                }
                return false
            }
            is DownloadPolicy.Verdict.JustDownloaded -> {
                flash("Already downloaded: \"${verdict.title}\"", "Download anyway") {
                    enqueue(result, playlistId, force = true)
                }
                return false
            }
            is DownloadPolicy.Verdict.Queued -> {
                flash("\"${verdict.title}\" is already downloading")
                return false
            }
            is DownloadPolicy.Verdict.Revive -> {
                _tasks.value.firstOrNull { it.id == verdict.taskId }?.let { retry(it) }
                flash("\"${verdict.title}\" was already in your downloads · trying it again")
                return false
            }
            DownloadPolicy.Verdict.New -> {}
        }
        val task = DownloadTask(
            id = UUID.randomUUID().toString(),
            vid = result.vid,
            title = result.title,
            artist = result.artist,
            thumbnail = result.thumbnail,
            directUrl = result.directUrl,
            playlistId = playlistId,
            durationSec = result.durationSec,
            force = force
        )
        _tasks.value = listOf(task) + _tasks.value
        start(task.id)
        return true
    } }

    /**
     * Returns added to skipped, so bulk import can report honestly. The library index is
     * built once, every request is checked against it, the queue and the rest of the
     * batch, all new tasks are added in a single state update, and the work is started
     * afterwards: 20 taps worth of work no longer freezes the screen.
     */
    fun enqueueAll(results: List<SearchResult>, playlistId: String? = null, force: Boolean = false): Pair<Int, Int> { synchronized(enqueueLock) {
        if (results.isEmpty()) return 0 to 0
        results.forEach { Dismissed.remove(it.title, it.artist, it.vid) }
        val lib = runCatching { libraryIndex() }.getOrNull()
        val infos = taskInfos().toMutableList()
        val fresh = ArrayList<DownloadTask>()
        val skippedResults = ArrayList<SearchResult>()
        var revived = 0
        for (r in results) {
            val verdict = runCatching { DownloadPolicy.decide(itemOf(r), lib, infos, force) }
                .getOrDefault(DownloadPolicy.Verdict.New)
            when (verdict) {
                is DownloadPolicy.Verdict.InLibrary -> { fileInto(playlistId, verdict.songId); skippedResults.add(r); continue }
                is DownloadPolicy.Verdict.JustDownloaded -> { skippedResults.add(r); continue }
                is DownloadPolicy.Verdict.Queued -> { continue }
                is DownloadPolicy.Verdict.Revive -> {
                    _tasks.value.firstOrNull { it.id == verdict.taskId }?.let { retry(it); revived++ }
                    infos.replaceAll { if (it.id == verdict.taskId) it.copy(state = DlState.QUEUED) else it }
                    continue
                }
                DownloadPolicy.Verdict.New -> {}
            }
            val t = DownloadTask(
                id = UUID.randomUUID().toString(), vid = r.vid, title = r.title, artist = r.artist,
                thumbnail = r.thumbnail, directUrl = r.directUrl, playlistId = playlistId,
                durationSec = r.durationSec, force = force
            )
            fresh.add(t)
            // later items in the same batch are checked against this one too
            infos.add(DownloadPolicy.TaskInfo(t.id, t.vid, t.title, t.artist, DlState.QUEUED, "", t.durationSec))
        }
        if (fresh.isNotEmpty()) {
            _tasks.flowUpdate { fresh.reversed() + it }
            ensureServiceRunning()
            // gates hold the extra tasks as "Queued"; only a few ever run at once
            fresh.forEach { startNoService(it.id) }
        }
        val skipped = results.size - fresh.size
        val text = "${fresh.size} queued" +
            (if (skippedResults.isNotEmpty()) " · ${skippedResults.size} already in your library" else "") +
            (if (revived > 0) " · $revived retried" else "") +
            (skipped - skippedResults.size - revived).let { if (it > 0) " · $it already downloading" else "" }
        if (skippedResults.isNotEmpty()) {
            val again = skippedResults.toList()
            flash(text, "Download anyway") { enqueueAll(again, playlistId, force = true) }
        } else flash(text)
        return fresh.size to skipped
    } }

    /** Port of `enqueueDirect`: a URL we already have (in-app browser, SoundCloud). */
    fun enqueueDirect(url: String, suggestedName: String, referer: String? = null, force: Boolean = false) { synchronized(enqueueLock) {
        val (title, artist) = TitleCleaner.clean(suggestedName)
        val req = SearchResult(vid = "", title = title, artist = artist.ifBlank { "Web" }, directUrl = url)
        if (!force) {
            val queuedSameUrl = _tasks.value.firstOrNull {
                it.directUrl == url && DownloadPolicy.slotOf(it.state, it.message) == DownloadPolicy.Slot.ACTIVE
            }
            if (queuedSameUrl != null) { flash("\"$title\" is already downloading"); return }
            val verdict = runCatching { DownloadPolicy.decide(itemOf(req), libraryIndex(), taskInfos()) }
                .getOrDefault(DownloadPolicy.Verdict.New)
            val owned = when (verdict) {
                is DownloadPolicy.Verdict.InLibrary -> verdict.title
                is DownloadPolicy.Verdict.JustDownloaded -> verdict.title
                is DownloadPolicy.Verdict.Queued -> { flash("\"${verdict.title}\" is already downloading"); return }
                else -> null
            }
            if (owned != null) {
                flash("Already in your library: \"$owned\"", "Download anyway") { enqueueDirect(url, suggestedName, referer, force = true) }
                return
            }
        }
        val task = DownloadTask(
            id = UUID.randomUUID().toString(),
            vid = "",
            title = title,
            artist = artist.ifBlank { "Web" },
            thumbnail = null,
            directUrl = url,
            referer = referer,
            force = force
        )
        _tasks.value = listOf(task) + _tasks.value
        start(task.id)
    } }

    private fun halt(taskId: String) {
        cancelled.add(taskId)
        urgent.remove(taskId)
        jobs[taskId]?.cancel()
    }

    fun cancel(task: DownloadTask) {
        halt(task.id)
        update(task.id) { it.copy(state = DlState.CANCELLED, message = "Cancelled") }
    }

    /** Stops a download and keeps it in the list as "Paused"; ↻ starts it again. */
    fun pause(task: DownloadTask) {
        halt(task.id)
        update(task.id) { it.copy(state = DlState.CANCELLED, message = "${DownloadPolicy.PAUSED_PREFIX} — tap ↻ to resume") }
    }

    fun pauseAll() {
        _tasks.value.filter {
            it.state == DlState.QUEUED || it.state == DlState.RESOLVING || it.state == DlState.DOWNLOADING
        }.forEach { pause(it) }
    }

    /** Restarts everything paused, cancelled or failed. */
    fun resumeAll() {
        _tasks.value.filter { it.state == DlState.CANCELLED || it.state == DlState.FAILED }.forEach { retry(it) }
    }

    /** Network came back: restart only what failed (never what the user cancelled). */
    fun resumeFailed() {
        val lib = runCatching { libraryIndex() }.getOrNull()
        _tasks.value.filter { it.state == DlState.FAILED }.forEach { t ->
            // it may have arrived another way since (a second search, an import)
            val have = if (t.force || lib == null) null
            else runCatching { lib.find(DupMatch.Item("", t.title, t.artist, t.vid.ifBlank { null }, t.durationSec)) }.getOrNull()
            if (have != null) update(t.id) { it.copy(state = DlState.DONE, progress = 1f, message = "Already in your library") }
            else retry(t)
        }
    }

    fun retry(task: DownloadTask) {
        cancelled.remove(task.id)
        update(task.id) { it.copy(state = DlState.QUEUED, progress = 0f, message = "Queued", bytesDone = 0) }
        start(task.id)
    }

    /** "Download this first": to the top of the list, and it starts beside whatever is running. */
    fun first(task: DownloadTask) {
        if (_tasks.value.none { it.id == task.id && it.state == DlState.QUEUED }) return
        urgent.add(task.id)
        _tasks.flowUpdate { l -> l.filter { it.id == task.id } + l.filter { it.id != task.id } }
        retry(task)
    }

    fun remove(task: DownloadTask) {
        halt(task.id)
        _tasks.value = _tasks.value.filterNot { it.id == task.id }
    }

    fun clearCompleted() {
        _tasks.value = _tasks.value.filterNot { it.state == DlState.DONE || it.state == DlState.CANCELLED }
    }

    /** Builds the "already have it" index off the main thread so the first tap is instant. */
    fun warmDuplicateIndex() { runCatching { libraryIndex() } }

    fun consumeFlash() {
        _flash.value = null
    }

    // ------------------------------------------------------- after a restart

    private val born = System.currentTimeMillis()
    private val queueFile = File(ctx.filesDir, "downloads.json")

    /**
     * Brings back what was still waiting when the app was closed, then keeps the file up to
     * date. [hold] = safe mode: they come back paused. Blocking, once, off the main thread.
     */
    fun restore(hold: Boolean) {
        // pieces of downloads that were cut off; this process's own downloads are left alone
        library.musicDir.listFiles()?.filter { (it.name.endsWith(".part") || it.name.endsWith(".tmp")) && it.lastModified() < born - 5_000 }?.forEach { it.delete() }
        val lib = runCatching { ownedIndex() }.getOrNull()
        val old = runCatching { QueueStore.read(queueFile.readText()) }.getOrDefault(emptyList()).filter { t ->
            // it may have been saved just before the app closed
            t.force || runCatching { lib?.find(DupMatch.Item("", t.title, t.artist, t.vid.ifBlank { null }, t.durationSec)) }.getOrNull() == null
        }.map { if (hold && it.state == DlState.QUEUED) it.copy(state = DlState.CANCELLED, message = "${DownloadPolicy.PAUSED_PREFIX} — tap ↻ to resume") else it }
        val back = synchronized(enqueueLock) {
            val now = _tasks.value
            val fresh = old.filter { o -> now.none { it.id == o.id || o.vid.isNotEmpty() && it.vid == o.vid } }
            _tasks.flowUpdate { it + fresh }
            fresh
        }
        // the newest is on top, and the oldest goes first
        val go = back.filter { it.state == DlState.QUEUED }.asReversed()
        if (go.isNotEmpty()) { CrashLog.note("downloads: ${go.size} carried on after a restart"); ensureServiceRunning(); go.forEach { startNoService(it.id) } }
        scope.launch {
            // progress changes many times a second; only a change of the list itself is written
            _tasks.map { l -> l.map { it.id to it.state } }.distinctUntilChanged().conflate().collect {
                runCatching { AtomicFile.write(queueFile, QueueStore.write(_tasks.value)) }
                kotlinx.coroutines.delay(1500)
            }
        }
    }

    // ---------------------------------------------------------------- worker

    private fun start(taskId: String) {
        ensureServiceRunning()
        startNoService(taskId)
    }

    private fun startNoService(taskId: String) {
        val run = runNo.incrementAndGet()
        runs[taskId] = run
        val before = jobs[taskId]
        before?.cancel()
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                // the attempt before this one may be in the middle of a read: let it close its file
                kotlinx.coroutines.withTimeoutOrNull(8_000) { before?.join() }
                // it was already saving the song when it was stopped: then there is nothing left to do
                if (_tasks.value.firstOrNull { it.id == taskId }?.state == DlState.DONE) return@launch
                // An exception here (disk full, a bad tag, a broken file) used to escape the
                // coroutine and close the app, and left the task stuck as "Downloading"
                // forever, which kept the download service and the widget line alive.
                val ok = try {
                    val resolved = gated(resolveGate, taskId) { resolveStep(taskId, run) }
                    if (resolved != null) gated(transferGate, taskId) { transferStep(taskId, run, resolved) } else false
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    CrashLog.note("download failed with ${e.javaClass.simpleName}: ${e.message}")
                    if (!gone(taskId, run)) update(taskId) { it.copy(message = "Error: ${e.javaClass.simpleName}") }
                    false
                }
                if (!ok) runCatching { scheduleRetry(taskId, run) }
            } finally {
                if (activeCount() == 0) stopServiceIfIdle()
            }
        }
        jobs[taskId] = job
        job.invokeOnCompletion { jobs.remove(taskId, job) }
        job.start()
    }

    private suspend fun <T> gated(gate: Semaphore, taskId: String, work: () -> T): T =
        if (taskId in urgent) work() else gate.withPermit { work() }

    /**
     * Converter backends rate-limit (cnvmp3 answers 403/429 to bursts) and links expire,
     * so a first failure means "try again shortly", not "impossible". Three automatic
     * attempts at 30 s / 90 s / 180 s, with a visible countdown, replaces the dead-end
     * "Every backend refused this track" the user was seeing on a big queue.
     */
    private fun scheduleRetry(taskId: String, run: Long) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (gone(taskId, run) || task.state == DlState.DONE) return
        val wait = DownloadPolicy.retryDelaySec(task.attempt)
        if (wait == null) {
            update(taskId) {
                it.copy(state = DlState.FAILED, message = "Gave up after ${it.attempt} tries — tap ↻")
            }
            return
        }
        update(taskId) { it.copy(state = DlState.QUEUED, attempt = it.attempt + 1, progress = 0f, bytesDone = 0) }
        scope.launch {
            for (left in wait downTo 1) {
                // stopped, or started again by hand: that attempt counts now, not this countdown
                if (gone(taskId, run)) return@launch
                update(taskId) {
                    if (it.state == DlState.QUEUED)
                        it.copy(message = "Backend busy · retrying in ${left}s (try ${it.attempt + 1}/4)")
                    else it
                }
                kotlinx.coroutines.delay(1000)
            }
            if (!gone(taskId, run)) start(taskId)
        }
    }

    private fun resolveStep(taskId: String, run: Long): Resolver.Resolved? {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return null
        if (gone(taskId, run)) return null

        // Night window: hold the task until 1–7 AM when the person asked for that.
        var napped = 0
        while (prefs.nightOnly.value && taskId !in urgent && !gone(taskId, run) &&
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) !in 1..6
        ) {
            update(taskId) { it.copy(state = DlState.QUEUED, message = "Waiting for the night window (1–7 AM)") }
            Thread.sleep(30000)
            napped += 30
            if (napped > 6 * 3600) return null
        }
        // Wi-Fi-only: hold the task instead of spending mobile data.
        var waited = 0
        while (prefs.wifiOnly.value && isMetered() && !gone(taskId, run)) {
            update(taskId) {
                it.copy(state = DlState.QUEUED, message = "Waiting for Wi-Fi (Wi-Fi-only is on)")
            }
            Thread.sleep(5000)
            waited += 5
            if (waited > 3600) return null      // give the retry ladder a turn after an hour
        }
        if (gone(taskId, run)) return null

        if (task.directUrl != null) {
            update(taskId) { it.copy(state = DlState.RESOLVING, message = "Opening source…") }
            val direct = Sources.resolveDirect(task.directUrl)
            if (gone(taskId, run)) return null
            if (direct != null) return direct
            update(taskId) { it.copy(message = "Source link expired") }
            return null
        }

        update(taskId) { it.copy(state = DlState.RESOLVING, message = "Finding the fastest source…") }
        Resolver.quality = prefs.quality.value
        val resolved = Resolver.resolve(task.vid) { stage ->
            if (!gone(taskId, run)) update(taskId) { it.copy(message = stage) }
        }
        if (gone(taskId, run)) return null
        if (resolved == null) {
            update(taskId) { it.copy(message = "No backend answered — will retry") }
        }
        return resolved
    }

    private fun transferStep(taskId: String, run: Long, resolved: Resolver.Resolved): Boolean {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return true
        if (gone(taskId, run)) return true

        val threads = chunkCount()
        val name = TitleCleaner.ensureExt(
            TitleCleaner.safeFileName("${task.artist} - ${task.title}"), resolved.ext
        )
        val target = File(library.musicDir, name)
        update(taskId) {
            it.copy(
                state = DlState.DOWNLOADING,
                message = "Downloading via ${resolved.backend} · $threads streams",
                backend = resolved.backend,
                threads = threads
            )
        }

        val startedAt = System.currentTimeMillis()
        val onProgress = fun(p: ChunkedDownloader.Progress) {
            val nowMs = android.os.SystemClock.elapsedRealtime()
            val last = lastEmit[taskId] ?: 0L
            if (gone(taskId, run)) return
            if (nowMs - last < 600 && !(p.total > 0 && p.done >= p.total)) return
            lastEmit[taskId] = nowMs
            update(taskId) {
                it.copy(
                    progress = if (p.total > 0) (p.done.toFloat() / p.total).coerceIn(0f, 1f) else 0f,
                    bytesDone = p.done,
                    bytesTotal = p.total,
                    speedBps = p.bytesPerSec
                )
            }
        }

        val stop = { gone(taskId, run) }
        val bytes = if (resolved.hls) HlsDownload.download(resolved.url, target, threads, stop, onProgress = onProgress)
        else ChunkedDownloader.download(resolved.url, target, resolved.referer, threads, stop, onProgress)

        if (gone(taskId, run)) return true
        if (bytes == null) {
            BackendHealth.recordFailure(resolved.backend)
            update(taskId) { it.copy(message = "Transfer failed on ${resolved.backend}") }
            return false
        }

        val secs = ((System.currentTimeMillis() - startedAt) / 1000.0).coerceAtLeast(0.2)
        BackendHealth.recordSuccess(resolved.backend, (bytes / secs).toLong())

        finishGate.acquireUninterruptibly()
        try {
        library.registerDownloaded(target, resolved.title ?: task.title, task.artist, task.vid, task.thumbnail)
        val saved = library.song(Library.stableId(target.name))
        if (saved != null && prefs.skipExisting.value && !task.force) {
            // the file only reveals its real tags after it lands, so check once more
            val twin = library.songs.value.firstOrNull {
                it.id != saved.id && Dedupe.key(it) == Dedupe.key(saved)
            }
            if (twin != null && twin.sizeBytes >= saved.sizeBytes) {
                library.deleteSong(saved, permanently = true, dismiss = false)
                update(taskId) {
                    it.copy(state = DlState.DONE, progress = 1f, message = "Already had it — kept your copy")
                }
                return true
            }
        }
        if (saved != null) {
            Artwork.ensure(saved)
            if (prefs.autoTag.value) runCatching { AutoTag.enrich(library, saved) }
            // keep lyrics with the song so they work offline
            runCatching { Lyrics.fetch(library.song(saved.id) ?: saved, 0, deep = false) }
        }
        task.playlistId?.let { pid ->
            val pl = library.playlists.value.firstOrNull { it.id == pid }
            val song = library.song(Library.stableId(target.name))
            if (pl != null && song != null) library.addToPlaylist(song, pl)
        }
        } finally { finishGate.release() }
        val mb = bytes / 1_048_576.0
        update(taskId) {
            it.copy(
                state = DlState.DONE,
                progress = 1f,
                message = "Saved · ${"%.1f".format(mb)} MB in ${"%.1f".format(secs)}s " +
                    "(${"%.1f".format(mb / secs)} MB/s, ${it.threads} streams)"
            )
        }
        flash("Saved \"${task.title}\" · ${"%.1f".format(mb / secs)} MB/s")
        return true
    }

    // ------------------------------------------------- network-aware tuning

    /** Wi-Fi / unmetered 5G gets the full fan-out; metered data stays polite. */
    private fun chunkCount(): Int {
        val manual = prefs.chunks.value
        if (prefs.saver.value) return 2
        if (manual > 0) return manual
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val unmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        return when {
            wifi && unmetered -> 6     // Wi-Fi 7 on the S26 swallows this easily
            wifi -> 4
            unmetered -> 4
            else -> 3                  // mobile data
        }
    }

    fun isMetered(): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun ensureServiceRunning() {
        runCatching { ctx.startService(Intent(ctx, DownloadService::class.java)) }
    }

    private fun stopServiceIfIdle() {
        runCatching { ctx.stopService(Intent(ctx, DownloadService::class.java)) }
    }

    private fun update(id: String, block: (DownloadTask) -> DownloadTask) {
        _tasks.flowUpdate { list -> list.map { if (it.id == id) block(it) else it } }
    }
}
