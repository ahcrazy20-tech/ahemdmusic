package com.ahmedsoliman.asmusic.core

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * The tunes of the library, for "hum it and I'll find it": each song is listened to once
 * ([TuneEar]) and its tune kept in `tunes.bin`, a few KB per song. Starts when the hum page
 * is opened for the first time; after that new songs are learned quietly after the start.
 */
object HumBook {
    private lateinit var app: AsMusicApp
    private lateinit var file: File
    private val tunes: MutableMap<String, ShortArray> = ConcurrentHashMap()
    private var loaded = false
    private var worker: Thread? = null
    private val _known = MutableStateFlow(0)
    /** How many songs of the library can be found by humming. */
    val known: StateFlow<Int> = _known
    private val _learning = MutableStateFlow(false)
    val learning: StateFlow<Boolean> = _learning

    /** Somebody is looking at the hum page: no more tiptoeing. */
    @Volatile var hurry = false

    fun init(app: AsMusicApp) { this.app = app; file = File(app.filesDir, "tunes.bin") }

    /** Somebody has used it. */
    fun wanted() = file.exists()

    @Synchronized
    private fun load() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        var good = 0L
        runCatching {
            val all = file.readBytes()
            DataInputStream(all.inputStream()).use { d ->
                while (d.available() > 0) {
                    val id = d.readUTF(); val t = ShortArray(d.readInt()) { d.readShort() }
                    tunes[id] = t
                    good = (all.size - d.available()).toLong()
                }
            }
        }.onFailure {
            // the phone died in the middle of a song: what came before it is fine
            runCatching { java.io.RandomAccessFile(file, "rw").use { it.setLength(good) } }
        }
        count()
    }

    private fun count() { val ids = app.library.songs.value.map { it.id }.toHashSet(); _known.value = tunes.count { it.key in ids && it.value.isNotEmpty() } }

    private fun add(id: String, tune: ShortArray) {
        tunes[id] = tune
        val b = ByteArrayOutputStream(tune.size * 2 + 80)
        DataOutputStream(b).use { d -> d.writeUTF(id); d.writeInt(tune.size); tune.forEach { d.writeShort(it.toInt()) } }
        file.appendBytes(b.toByteArray())
        count()
    }

    /** Learns what is still unknown, the most played songs first. One quiet thread. */
    @Synchronized
    fun learn() {
        if (worker?.isAlive == true) return
        worker = thread(name = "hum-book", isDaemon = true, priority = Thread.MIN_PRIORITY) {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                load()
                if (!file.exists()) file.createNewFile()
                _learning.value = true
                val plays = app.library.playCounts.value
                val todo = app.library.songs.value.filter { it.id !in tunes && !Party.mine(it.id) }.sortedByDescending { plays[it.id] ?: 0 }
                for (s in todo) {
                    if (!File(s.path).exists()) continue
                    // in the background group the phone gives almost nothing while a page is drawn
                    android.os.Process.setThreadPriority(if (hurry) android.os.Process.THREAD_PRIORITY_BACKGROUND - 2 else android.os.Process.THREAD_PRIORITY_BACKGROUND)
                    val t0 = android.os.SystemClock.elapsedRealtime()
                    // the studio already knows what this singer sings, note for note
                    val sung = runCatching { Studio.stems(s.id)?.melody?.let { HumMatch.coarse(it) } }.getOrNull()?.takeIf { t -> t.count { it > 0 } > 200 }
                    val tune = sung ?: runCatching { PcmLoad.mono(s.path, TuneEar.RATE, LONGEST)?.let { TuneEar.listen(it) } }.getOrNull() ?: ShortArray(0)
                    add(s.id, tune)
                    if (!hurry) Thread.sleep((android.os.SystemClock.elapsedRealtime() - t0).coerceIn(50, 5000) / 2)
                }
                if (todo.isNotEmpty()) CrashLog.note("hum: learned ${todo.size} tunes")
            } catch (t: Throwable) {
                CrashLog.note("hum: stopped, ${t.javaClass.simpleName} ${t.message}")
            } finally { _learning.value = false }
        }
    }

    data class Found(val song: Song, val atMs: Long, /** Clearly closer than all the others. */ val sure: Boolean)

    /** The songs closest to what was hummed, best first. Blocking for a few seconds with a big library. */
    fun find(hum: ShortArray): List<Found> {
        load()
        val songs = app.library.songs.value.associateBy { it.id }
        val t0 = android.os.SystemClock.elapsedRealtime()
        val hits = HumMatch.find(HumMatch.coarse(hum), tunes.filterKeys { it in songs }, 6, NetFile.threads())
        CrashLog.note("hum: ${tunes.size} tunes in ${android.os.SystemClock.elapsedRealtime() - t0} ms, best ${hits.take(2).map { it.off }}")
        return hits.mapIndexed { i, h -> Found(songs.getValue(h.id), h.atMs, i == 0 && HumMatch.sure(hits)) }
    }

    /**
     * Listens to the microphone until [stop] or [mostMs]. [onNote] sees every note (cents, 0 = none)
     * as it is hummed. Null when the microphone is taken. The permission is checked by the caller.
     */
    @SuppressLint("MissingPermission")
    fun record(mostMs: Long, stop: () -> Boolean, onNote: (Int) -> Unit): ShortArray? {
        val least = AudioRecord.getMinBufferSize(StemCutter.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (least <= 0) return null
        val mic = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, StemCutter.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least * 2, 16 * 1024)) }.getOrNull() ?: return null
        try {
            if (mic.state != AudioRecord.STATE_INITIALIZED) return null
            mic.startRecording()
            if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) return null
            val out = ArrayList<Short>(); val ear = PitchEar { out += it; onNote(it.toInt()) }
            val block = ShortArray(1024); var top = 0
            while (!stop() && out.size * PitchEar.HOP_MS < mostMs) {
                val n = mic.read(block, 0, block.size); if (n <= 0) break
                for (i in 0 until n) { ear.push(block[i] / 32768f); top = maxOf(top, abs(block[i].toInt())) }
            }
            CrashLog.note("hum: ${out.count { it > 0 }} notes of ${out.size}, loudest ${top * 100 / 32768}%")
            return Melody.tidy(out.toShortArray())
        } finally { runCatching { mic.stop() }; mic.release() }
    }

    private const val LONGEST = 12 * 60_000L
}
