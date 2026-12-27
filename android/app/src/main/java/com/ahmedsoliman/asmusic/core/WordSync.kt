package com.ahmedsoliman.asmusic.core

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import kotlin.concurrent.thread

/**
 * Lights up the words: listens to a song on this phone and learns when each word of its
 * lyrics is sung ([WordEar]), so every screen with words can follow the singer. Works for
 * Arabic songs that are on the phone and have their words. The network (72 MB) is fetched
 * once, when somebody asks for it; after that the lyrics page does it by itself.
 */
object WordSync {

    enum class Step { MODEL, LISTENING }
    data class Work(val songId: String, val step: Step, val progress: Float)

    private lateinit var app: AsMusicApp
    private lateinit var dir: File
    private val _work = MutableStateFlow<Work?>(null)
    val work: StateFlow<Work?> = _work
    private val _done = MutableStateFlow(0)
    /** Goes up whenever a song got its times: whoever shows words reads them again. */
    val done: StateFlow<Int> = _done
    /** Song id → why its words stay as they are. */
    val problem = MutableStateFlow<Pair<String, String>?>(null)

    private val queue = LinkedHashMap<String, Song>()
    private var worker: Thread? = null

    fun init(app: AsMusicApp) { this.app = app; dir = File(app.filesDir, "words") }

    private const val FROM = "https://huggingface.co/oddadmix/Nawah-ASR-60M-Max-Arabic-ONNX/resolve/1fefe017350e857c7d2449f9c9b4547a0e49f72c/"
    private val FILES = listOf(
        // the big one first: it is what the progress is about
        Triple(WordNet.ENCODER, "6d7844faf7f1258ff40e9dd56702255d14d31e8a83cdf0b008efa200f54ff0cb", 0.86f),
        Triple(WordNet.DECODER, "2d9c052cb356b92f934b59c7c3d2f1a21fb90ba22133964b92ca1665ded1ccd7", 0.12f),
        Triple(WordNet.JOINER, "8299c4e9c09268a4917f136579f77d4d55b8eda8a1d94eaa592bb1cf58127e40", 0.02f),
        Triple(WordNet.PIECES, "874f6f6823fb90371a29a2eee746556491857ac1ec50c7fc3ee798c262e65354", 0f)
    )
    fun hasModel() = FILES.all { File(dir, it.first).exists() }

    /** Whether there is anything to gain for this song. Reads small files. */
    fun can(song: Song, lines: List<Lyrics.Line>?): Boolean =
        !lines.isNullOrEmpty() && !song.id.startsWith("stream:") && lines.none { it.words.isNotEmpty() } && WordSheet.arabic(lines) && !Lyrics.hasWords(song.id)

    /** Puts the song in the queue. */
    fun ask(song: Song) {
        synchronized(this) {
            if (song.id in queue) return
            problem.value = null
            queue[song.id] = song
            if (worker?.isAlive != true) worker = thread(name = "word-sync", isDaemon = true) { run() }
        }
    }

    private class Say(m: String) : Exception(m)

    private fun run() {
        // behind the player, but not in the background group: somebody is waiting
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND - 2)
        var net: WordNet? = null; var ear: WordEar? = null
        try {
            while (true) {
                val song = synchronized(this) { queue.values.firstOrNull() ?: run { worker = null; return } }
                try {
                    fetchModel(song.id)
                    if (net == null) {
                        val mem = ActivityManager.MemoryInfo().also { (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
                        if (mem.availMem < 450L * 1024 * 1024) throw OutOfMemoryError("only ${mem.availMem shr 20} MB free")
                        net = WordNet(dir, NetFile.threads())
                        ear = WordEar(net, WordNet.pieces(File(dir, WordNet.PIECES).readText()))
                    }
                    one(song, net, ear!!)
                } catch (t: Throwable) {
                    CrashLog.note("words: ${song.title}: ${t.javaClass.simpleName} ${t.message}")
                    problem.value = song.id to when (t) {
                        is Say -> t.message!!
                        is OutOfMemoryError -> "This phone doesn't have enough free memory for that right now"
                        else -> "Couldn't listen to this song"
                    }
                }
                _work.value = null
                synchronized(this) { queue.remove(song.id) }
            }
        } finally { net?.close() }
    }

    private fun fetchModel(id: String) {
        var before = 0f
        for ((name, sha, share) in FILES) {
            val f = File(dir, name)
            if (!f.exists()) {
                _work.value = Work(id, Step.MODEL, before)
                NetFile.get(f, sha, listOf(FROM + name), { false }) { _work.value = Work(id, Step.MODEL, before + it * share) }
                    ?: throw Say("Couldn't get the word listener. Check the internet and try again.")
            }
            before += share
        }
    }

    private fun one(song: Song, net: WordNet, ear: WordEar) {
        val t0 = SystemClock.elapsedRealtime()
        _work.value = Work(song.id, Step.LISTENING, 0f)
        val lines = Lyrics.untimed(song.id)
        if (lines.isEmpty()) return
        val pcm = PcmLoad.mono(song.path, WordEar.RATE, LONGEST) ?: return
        val e = WordEar.hearAll(net, pcm.size, { false }, { _work.value = Work(song.id, Step.LISTENING, 0.1f + 0.75f * it) }) { a, b -> pcm.copyOfRange(a, b) } ?: return
        _work.value = Work(song.id, Step.LISTENING, 0.9f)
        var sure = 0f
        val got = WordSheet.time(lines) { w -> ear.follow(e, w).also { sure = it.sure } }
        CrashLog.note("words: ${song.title} ${(sure * 100).toInt()}% heard, ${got?.size ?: 0} of ${lines.size} lines, ${(SystemClock.elapsedRealtime() - t0) / 1000}s")
        if (got == null) { Lyrics.noWords(song.id); throw Say("The singer doesn't follow these words, so they stay as they are") }
        Lyrics.saveWords(song.id, got)
        _done.value++
    }

    /** An evening of Umm Kulthum is followed for its first quarter of an hour. */
    private const val LONGEST = 15 * 60_000L
}
