package com.ahmedsoliman.asmusic.core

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
    val attempt: Int = 0,
    /** Known length from the search result, for duplicate matching. */
    val durationSec: Int = 0,
    /** "Download anyway": the person asked for a second copy, keep it. */
    val force: Boolean = false
) {
    val etaSeconds: Long
        get() = if (speedBps > 0 && bytesTotal > bytesDone) (bytesTotal - bytesDone) / speedBps else -1
}

/**
 * The download queue's decisions, kept free of Android so they are unit-tested:
 * whether a request is new, already in the library, already queued, or should
 * revive an earlier failed/paused attempt; and how long to wait between retries.
 */
object DownloadPolicy {

    const val PAUSED_PREFIX = "Paused"

    fun restart(task: DownloadTask) = task.copy(state = DlState.QUEUED, progress = 0f,
        message = "Queued", bytesDone = 0, bytesTotal = 0, speedBps = 0, attempt = 0)

    fun clearFinished(tasks: List<DownloadTask>) = tasks.filterNot { it.state == DlState.DONE }

    enum class Slot { ACTIVE, RETRYABLE, FINISHED, GONE }

    /** How an existing task counts against a new request for the same song. */
    fun slotOf(state: DlState, message: String): Slot = when (state) {
        DlState.QUEUED, DlState.RESOLVING, DlState.DOWNLOADING -> Slot.ACTIVE
        DlState.FAILED -> Slot.RETRYABLE
        // a paused task is waiting to be resumed; a cancelled one was not wanted
        DlState.CANCELLED -> if (message.startsWith(PAUSED_PREFIX)) Slot.RETRYABLE else Slot.GONE
        DlState.DONE -> Slot.FINISHED
    }

    sealed class Verdict {
        object New : Verdict()
        data class InLibrary(val songId: String, val title: String) : Verdict()
        data class Queued(val taskId: String, val title: String) : Verdict()
        data class Revive(val taskId: String, val title: String) : Verdict()
        data class JustDownloaded(val taskId: String, val title: String) : Verdict()
    }

    /** A task as the matcher sees it. */
    data class TaskInfo(val id: String, val vid: String, val title: String, val artist: String, val state: DlState, val message: String, val durationSec: Int = 0)

    /**
     * Library first (that is where the data is saved), then the queue. [force] is the
     * "Download anyway" path: it skips the library but never starts a second copy of a
     * download that is already running.
     */
    fun decide(
        request: DupMatch.Item,
        library: DupMatch.Index?,
        tasks: List<TaskInfo>,
        force: Boolean = false
    ): Verdict {
        val live = tasks.filter { slotOf(it.state, it.message) != Slot.GONE }
        if (live.isNotEmpty()) {
            val idx = DupMatch.Index(live.map { DupMatch.Item(it.id, it.title, it.artist, it.vid, it.durationSec) })
            val hit = idx.find(request.copy(id = ""))
            if (hit != null) {
                val t = live.first { it.id == hit.item.id }
                when (slotOf(t.state, t.message)) {
                    Slot.ACTIVE -> return Verdict.Queued(t.id, t.title)
                    Slot.RETRYABLE -> return Verdict.Revive(t.id, t.title)
                    Slot.FINISHED -> if (!force) return Verdict.JustDownloaded(t.id, t.title)
                    Slot.GONE -> {}
                }
            }
        }
        if (!force && library != null) {
            library.find(request.copy(id = ""))?.let { return Verdict.InLibrary(it.item.id, it.item.title) }
        }
        return Verdict.New
    }

    /** Seconds before automatic retry number [attempt] (0-based); null = give up. */
    fun retryDelaySec(attempt: Int): Int? = when (attempt) {
        0 -> 30
        1 -> 90
        2 -> 180
        else -> null
    }
}
