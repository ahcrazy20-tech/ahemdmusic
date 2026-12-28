package com.ahmedsoliman.asmusic.core

import android.os.SystemClock
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * The studio's workbench: the jobs that need the whole song and a while ([SongParts], [Revive],
 * [Band], [PlayAlong], [Story]), one after the other, with [StudioService] keeping the phone awake.
 */
object Bench {
    enum class Kind { PARTS, CLEAN, BAND, CHORDS, STORY }
    /** [key] = the song's id (or the singer for a story). [text] says what is being done; [progress] below 0 = nothing to count yet. */
    data class Job(val kind: Kind, val key: String, val title: String, val text: String, val progress: Float = -1f, val leftSec: Int = -1)
    data class Problem(val kind: Kind, val key: String, val text: String)

    /** Handed to the work: says when to stop and shows how far it is. */
    class Desk internal constructor(private val kind: Kind, private val key: String) {
        @Volatile internal var stopped = false
        private var since = 0L; private var step = ""
        fun stop() = stopped
        fun check() { if (stopped) throw Stopped() }
        fun show(text: String, progress: Float) {
            val now = SystemClock.elapsedRealtime()
            if (text != step) { step = text; since = now }
            val left = if (progress > 0.05f) ((now - since) * (1 - progress) / progress / 1000).toInt() else -1
            synchronized(Bench) { _jobs.value = _jobs.value.map { if (it.kind == kind && it.key == key) it.copy(text = text, progress = progress, leftSec = left) else it } }
        }
        /** A trained network, fetched once. */
        fun net(file: File, sha: String, urls: List<String>, what: String): File =
            NetFile.get(file, sha, urls, { stopped }) { show(what, it) } ?: run { check(); throw Say("Couldn't get what this needs. Check the internet and try again.") }
    }
    class Stopped : Exception()
    /** Ends the work with these words for the user. */
    class Say(m: String) : Exception(m)

    private class Task(val desk: Desk, val work: (Desk) -> Unit)
    private lateinit var app: AsMusicApp
    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    /** The first one is being worked on. */
    val jobs: StateFlow<List<Job>> = _jobs
    val problem = MutableStateFlow<Problem?>(null)
    private val tasks = LinkedHashMap<Pair<Kind, String>, Task>()
    private var worker: Thread? = null

    fun init(app: AsMusicApp) { this.app = app }

    /** [quiet] = nobody asked for it: no notification and no word when it fails. */
    fun add(kind: Kind, key: String, title: String, quiet: Boolean = false, work: (Desk) -> Unit) {
        synchronized(this) {
            if ((kind to key) in tasks) return
            if (problem.value?.key == key) problem.value = null
            tasks[kind to key] = Task(Desk(kind, key), work)
            _jobs.value = _jobs.value + Job(kind, key, title, "Waiting for its turn")
            if (worker?.isAlive != true) worker = thread(name = "bench", isDaemon = true) { run() }
        }
        if (!quiet) StudioService.start(app)
    }

    fun cancel(kind: Kind, key: String) = synchronized(this) {
        val t = tasks[kind to key] ?: return@synchronized
        t.desk.stopped = true
        // the one being worked on stops by itself in a moment
        if (_jobs.value.firstOrNull()?.let { it.kind == kind && it.key == key } != true) drop(kind to key)
    }

    fun cancelAll() { _jobs.value.reversed().forEach { cancel(it.kind, it.key) } }

    private fun drop(k: Pair<Kind, String>) { tasks.remove(k); _jobs.value = _jobs.value.filter { it.kind != k.first || it.key != k.second } }

    private fun run() {
        while (true) {
            val (k, t) = synchronized(this) { tasks.entries.firstOrNull()?.toPair() ?: run { worker = null; return } }
            val t0 = SystemClock.elapsedRealtime()
            try {
                t.work(t.desk)
                CrashLog.note("bench: ${k.first.name.lowercase()} done in ${(SystemClock.elapsedRealtime() - t0) / 1000}s")
            } catch (_: Stopped) {} catch (e: Throwable) {
                if (!t.desk.stopped) {
                    CrashLog.note("bench: ${k.first.name.lowercase()} failed: ${e.javaClass.simpleName} ${e.message}")
                    problem.value = Problem(k.first, k.second, when {
                        e is Say -> e.message.orEmpty()
                        e is OutOfMemoryError -> "This phone doesn't have enough free memory for that right now"
                        e is java.io.IOException && app.library.musicDir.usableSpace < 100L * 1024 * 1024 -> "Not enough space on the phone"
                        else -> "That didn't work with this song"
                    })
                }
            }
            synchronized(this) { drop(k) }
        }
    }

    /** A folder name for a song: its id comes from a file name, which may hold anything. */
    fun hash(id: String) = MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
}
