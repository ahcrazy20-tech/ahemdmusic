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
import kotlinx.coroutines.flow.update as flowUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.UUID

enum class DlState { QUEUED, RESOLVING, DOWNLOADING, DONE, FAILED, CANCELLED }

data class DownloadTask(
    val id: String,
    val vid: String,
    val title: String,
    val artist: String,
    val thumbnail: String?,
    val directUrl: String? = null,
    val referer: String? = null,
    val state: DlState = DlState.QUEUED,
    val progress: Float = 0f,
    val message: String = "Queued",
    val backend: String = "",
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val speedBps: Long = 0,
    val threads: Int = 1,
    /** When set, the finished song is filed into this playlist automatically. */
    val playlistId: String? = null,
    val attempt: Int = 0
) {
    val etaSeconds: Long
        get() = if (speedBps > 0 && bytesTotal > bytesDone) (bytesTotal - bytesDone) / speedBps else -1
}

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

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks

    private val _flash = MutableStateFlow<String?>(null)
    val flash: StateFlow<String?> = _flash

    fun activeCount(): Int = _tasks.value.count {
        it.state == DlState.QUEUED || it.state == DlState.RESOLVING || it.state == DlState.DOWNLOADING
    }

    /** Aggregate throughput, for the notification and the Magic DL header. */
    fun totalSpeedBps(): Long = _tasks.value.filter { it.state == DlState.DOWNLOADING }.sumOf { it.speedBps }

    /** Returns true when the track was actually queued. */
    fun enqueue(result: SearchResult, playlistId: String? = null, force: Boolean = false): Boolean {
        if (result.vid.isNotBlank() && _tasks.value.any {
                it.vid == result.vid && it.state != DlState.FAILED && it.state != DlState.CANCELLED
            }
        ) {
            _flash.value = "\"${result.title}\" is already in the queue"
            return false
        }

        Dismissed.remove(result.title, result.artist, result.vid)   // asking for it again = wanted
        // Already on the phone? Don't spend data downloading it twice.
        if (!force && prefs.skipExisting.value) {
            val owned = Dedupe.existing(library, result.title, result.artist, result.vid)
            if (owned != null) {
                // a playlist import should still file the song it already has
                playlistId?.let { pid ->
                    library.playlists.value.firstOrNull { it.id == pid }
                        ?.let { pl -> library.addToPlaylist(owned, pl) }
                }
                _flash.value = "Already in your library: \"${owned.title}\""
                return false
            }
        }
        val task = DownloadTask(
            id = UUID.randomUUID().toString(),
            vid = result.vid,
            title = result.title,
            artist = result.artist,
            thumbnail = result.thumbnail,
            directUrl = result.directUrl,
            playlistId = playlistId
        )
        _tasks.value = listOf(task) + _tasks.value
        start(task.id)
        return true
    }

    /**
     * Returns added to skipped, so bulk import can report honestly. One pass over the
     * library builds the "already have it" index, all tasks are added in a single state
     * update, and the work is started afterwards: 20 taps worth of work no longer
     * freezes the screen.
     */
    fun enqueueAll(results: List<SearchResult>, playlistId: String? = null): Pair<Int, Int> {
        if (results.isEmpty()) return 0 to 0
        results.forEach { Dismissed.remove(it.title, it.artist, it.vid) }
        val owned = if (prefs.skipExisting.value) ForYou.Owned(library, includeDismissed = false) else null
        val queuedVids = _tasks.value.filter { it.state != DlState.FAILED && it.state != DlState.CANCELLED }
            .map { it.vid }.filter { it.isNotBlank() }.toHashSet()
        val fresh = ArrayList<DownloadTask>()
        var skipped = 0
        for (r in results) {
            val dup = (r.vid.isNotBlank() && (r.vid in queuedVids || fresh.any { it.vid == r.vid })) ||
                (owned != null && owned.has(r))
            if (dup) {
                skipped++
                if (owned != null && playlistId != null) {
                    Dedupe.existing(library, r.title, r.artist, r.vid)?.let { have ->
                        library.playlists.value.firstOrNull { it.id == playlistId }?.let { pl -> library.addToPlaylist(have, pl) }
                    }
                }
                continue
            }
            fresh.add(DownloadTask(
                id = UUID.randomUUID().toString(), vid = r.vid, title = r.title, artist = r.artist,
                thumbnail = r.thumbnail, directUrl = r.directUrl, playlistId = playlistId
            ))
        }
        if (fresh.isNotEmpty()) {
            _tasks.flowUpdate { fresh.reversed() + it }
            ensureServiceRunning()
            // gates hold the extra tasks as "Queued"; only a few ever run at once
            fresh.forEach { startNoService(it.id) }
        }
        _flash.value = "${fresh.size} queued" + if (skipped > 0) " · $skipped already in your library" else ""
        return fresh.size to skipped
    }

    /** Port of `enqueueDirect`: a URL we already have (in-app browser, SoundCloud). */
    fun enqueueDirect(url: String, suggestedName: String, referer: String? = null) {
        val (title, artist) = TitleCleaner.clean(suggestedName)
        val task = DownloadTask(
            id = UUID.randomUUID().toString(),
            vid = "",
            title = title,
            artist = artist.ifBlank { "Web" },
            thumbnail = null,
            directUrl = url,
            referer = referer
        )
        _tasks.value = listOf(task) + _tasks.value
        start(task.id)
    }

    fun cancel(task: DownloadTask) {
        cancelled.add(task.id)
        retrying.remove(task.id)
        update(task.id) { it.copy(state = DlState.CANCELLED, message = "Cancelled") }
    }

    /** Stops a download and keeps it in the list as "Paused"; ↻ starts it again. */
    fun pause(task: DownloadTask) {
        cancelled.add(task.id)
        retrying.remove(task.id)
        update(task.id) { it.copy(state = DlState.CANCELLED, message = "Paused — tap ↻ to resume") }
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
        _tasks.value.filter { it.state == DlState.FAILED }.forEach { retry(it) }
    }

    fun retry(task: DownloadTask) {
        cancelled.remove(task.id)
        retrying.remove(task.id)
        update(task.id) { it.copy(state = DlState.QUEUED, progress = 0f, message = "Queued", bytesDone = 0) }
        start(task.id)
    }

    fun remove(task: DownloadTask) {
        cancelled.add(task.id)
        _tasks.value = _tasks.value.filterNot { it.id == task.id }
    }

    fun clearCompleted() {
        _tasks.value = _tasks.value.filterNot { it.state == DlState.DONE || it.state == DlState.CANCELLED }
    }

    fun consumeFlash() {
        _flash.value = null
    }

    // ---------------------------------------------------------------- worker

    private fun start(taskId: String) {
        ensureServiceRunning()
        startNoService(taskId)
    }

    private fun startNoService(taskId: String) {
        scope.launch {
            // An exception here (disk full, a bad tag, a broken file) used to escape the
            // coroutine and close the app, and left the task stuck as "Downloading"
            // forever, which kept the download service and the widget line alive.
            val ok = try {
                val resolved = resolveGate.withPermit { resolveStep(taskId) }
                if (resolved != null) transferGate.withPermit { transferStep(taskId, resolved) } else false
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                CrashLog.note("download failed with ${e.javaClass.simpleName}: ${e.message}")
                update(taskId) { it.copy(message = "Error: ${e.javaClass.simpleName}") }
                false
            }
            if (!ok) runCatching { scheduleRetry(taskId) }
            if (activeCount() == 0) stopServiceIfIdle()
        }
    }

    /**
     * Converter backends rate-limit (cnvmp3 answers 403/429 to bursts) and links expire,
     * so a first failure means "try again shortly", not "impossible". Three automatic
     * attempts at 30 s / 90 s / 180 s, with a visible countdown, replaces the dead-end
     * "Every backend refused this track" the user was seeing on a big queue.
     */
    private val retrying = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private fun scheduleRetry(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (taskId in cancelled || task.state == DlState.DONE) return
        if (task.attempt >= 3) {
            update(taskId) {
                it.copy(state = DlState.FAILED, message = "Gave up after ${it.attempt} tries — tap ↻")
            }
            return
        }
        val wait = when (task.attempt) {
            0 -> 30; 1 -> 90; else -> 180
        }
        update(taskId) { it.copy(state = DlState.QUEUED, attempt = it.attempt + 1, progress = 0f, bytesDone = 0) }
        if (!retrying.add(taskId)) return        // a countdown is already running
        scope.launch {
            for (left in wait downTo 1) {
                if (taskId in cancelled) return@launch
                update(taskId) {
                    if (it.state == DlState.QUEUED)
                        it.copy(message = "Backend busy · retrying in ${left}s (try ${it.attempt + 1}/4)")
                    else it
                }
                kotlinx.coroutines.delay(1000)
            }
            retrying.remove(taskId)
            if (taskId !in cancelled) start(taskId)
        }
    }

    private fun resolveStep(taskId: String): Resolver.Resolved? {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return null
        if (taskId in cancelled) return null

        // Night window: hold the task until 1–7 AM when the person asked for that.
        var napped = 0
        while (prefs.nightOnly.value && taskId !in cancelled &&
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) !in 1..6
        ) {
            update(taskId) { it.copy(state = DlState.QUEUED, message = "Waiting for the night window (1–7 AM)") }
            Thread.sleep(30000)
            napped += 30
            if (napped > 6 * 3600) return null
        }
        // Wi-Fi-only: hold the task instead of spending mobile data.
        var waited = 0
        while (prefs.wifiOnly.value && isMetered() && taskId !in cancelled) {
            update(taskId) {
                it.copy(state = DlState.QUEUED, message = "Waiting for Wi-Fi (Wi-Fi-only is on)")
            }
            Thread.sleep(5000)
            waited += 5
            if (waited > 3600) return null      // give the retry ladder a turn after an hour
        }
        if (taskId in cancelled) return null

        if (task.directUrl != null) {
            update(taskId) { it.copy(state = DlState.RESOLVING, message = "Opening source…") }
            val direct = Sources.resolveDirect(task.directUrl)
            if (direct != null) return direct
            update(taskId) { it.copy(message = "Source link expired") }
            return null
        }

        update(taskId) { it.copy(state = DlState.RESOLVING, message = "Finding the fastest source…") }
        Resolver.quality = prefs.quality.value
        val resolved = Resolver.resolve(task.vid) { stage ->
            update(taskId) { it.copy(message = stage) }
        }
        if (resolved == null) {
            update(taskId) { it.copy(message = "No backend answered — will retry") }
        }
        return resolved
    }

    private fun transferStep(taskId: String, resolved: Resolver.Resolved): Boolean {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return true
        if (taskId in cancelled) return true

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
        val bytes = ChunkedDownloader.download(
            url = resolved.url,
            target = target,
            referer = resolved.referer,
            threads = threads,
            isCancelled = { taskId in cancelled }
        ) { p ->
            val nowMs = android.os.SystemClock.elapsedRealtime()
            val last = lastEmit[taskId] ?: 0L
            if (nowMs - last < 600 && !(p.total > 0 && p.done >= p.total)) return@download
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

        if (taskId in cancelled) return true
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
        if (saved != null && prefs.skipExisting.value) {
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
            runCatching { Lyrics.fetch(library.song(saved.id) ?: saved, 0) }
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
        _flash.value = "Saved \"${task.title}\" · ${"%.1f".format(mb / secs)} MB/s"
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

    private fun isMetered(): Boolean {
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
