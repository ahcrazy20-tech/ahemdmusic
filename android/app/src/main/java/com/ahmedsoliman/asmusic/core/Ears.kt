package com.ahmedsoliman.asmusic.core

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Base64
import com.ahmedsoliman.asmusic.AsMusicApp
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Hears what is said with a speech model that knows Egyptian Arabic and the names in this
 * library: Google first (the person's Gemini key), then Whisper on Groq. When neither can be
 * used [Talk] goes back to the phone's own speech service. Everything here blocks: call it
 * off the main thread. The sound is only kept in memory.
 */
object Ears {

    /** Service → until when it is left alone after failing. */
    private val resting = ConcurrentHashMap<String, Long>()
    private fun rested(id: String) = (resting[id] ?: 0) < System.currentTimeMillis()

    private fun gemini(app: AsMusicApp) = if (app.ai.geminiKey.value.isBlank()) emptyList() else HearRules.GEMINI.filter { rested(it) }
    private fun whisper(app: AsMusicApp) = app.ai.groqKey.value.isNotBlank() && rested(HearRules.WHISPER)

    /** "On-device only" means nothing leaves the phone, the voice least of all. Whisper alone hears no better than the phone, so it only stands in for Google. */
    fun ready(app: AsMusicApp): Boolean =
        app.prefs.cloudEars.value && app.ai.provider.value != AiProvider.ON_DEVICE && app.ai.geminiKey.value.isNotBlank() &&
            (gemini(app).isNotEmpty() || whisper(app))

    sealed class Take {
        class Sound(val wav: ByteArray) : Take()
        object Silence : Take()
        object Busy : Take()
        object Cancelled : Take()
    }

    /** Records until the person stops talking or [done] says so. The microphone permission is checked by the caller. */
    @SuppressLint("MissingPermission")
    fun record(cancelled: () -> Boolean, done: () -> Boolean, onSpeech: () -> Unit): Take {
        val least = AudioRecord.getMinBufferSize(SpeechGate.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (least <= 0) return Take.Busy
        val mic = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SpeechGate.RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(least, SpeechGate.RATE)
            )
        }.getOrNull() ?: return Take.Busy
        try {
            if (mic.state != AudioRecord.STATE_INITIALIZED) return Take.Busy
            mic.startRecording()
            if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) return Take.Busy
            val gate = SpeechGate()
            val frame = ShortArray(SpeechGate.FRAME)
            val out = ByteArrayOutputStream(SpeechGate.RATE * 2 * 6)
            while (true) {
                if (cancelled()) return Take.Cancelled
                val n = mic.read(frame, 0, frame.size)
                if (n <= 0) return Take.Busy
                for (i in 0 until n) { out.write(frame[i].toInt() and 0xff); out.write(frame[i].toInt() shr 8 and 0xff) }
                val step = gate.feed(SpeechGate.rms(frame, n))
                if (step == SpeechGate.Step.STARTED) onSpeech()
                if (step == SpeechGate.Step.SILENT) return Take.Silence
                if (step == SpeechGate.Step.ENDED || done()) break
            }
            // half a second before the first word is enough
            val from = ((gate.startedAt - 500).coerceAtLeast(0) / SpeechGate.FRAME_MS) * SpeechGate.FRAME * 2
            val all = out.toByteArray()
            return Take.Sound(SpeechGate.wav(all.copyOfRange(from.coerceAtMost(all.size), all.size)))
        } catch (t: Throwable) {
            CrashLog.note("ears: ${t.javaClass.simpleName}")
            return Take.Busy
        } finally {
            runCatching { mic.stop() }
            runCatching { mic.release() }
        }
    }

    /** What was said, "" = no words in it, null = no service answered. */
    fun understand(app: AsMusicApp, wav: ByteArray): String? {
        val words = words(app)
        val began = System.currentTimeMillis()
        for (m in gemini(app)) {
            val w64 = Base64.encodeToString(wav, Base64.NO_WRAP)
            fun send(plain: Boolean) = Net.postFull(
                "https://generativelanguage.googleapis.com/v1beta/interactions", HearRules.geminiBody(m, w64, Tr.arabic, words, plain),
                timeoutMs = 9_000, headers = mapOf("x-goog-api-key" to app.ai.geminiKey.value)
            )
            app.ai.count(m)
            var (status, raw) = send(plain = false)
            if (status == 400) send(plain = true).let { status = it.first; raw = it.second }
            val text = if (status in 200..299) raw?.let { HearRules.fromGemini(it) } else null
            if (text != null) { CrashLog.note("ears: $m in ${System.currentTimeMillis() - began}ms"); return text }
            failed(m, status)
            // no connection: the next one would only wait as long again
            if (status == 0) { HearRules.GEMINI.forEach { resting[it] = System.currentTimeMillis() + 60_000L }; break }
        }
        if (whisper(app)) {
            app.ai.count(HearRules.WHISPER)
            val (status, raw) = Net.postForm(
                "https://api.groq.com/openai/v1/audio/transcriptions",
                mapOf(
                    "model" to HearRules.WHISPER, "language" to (if (Tr.arabic) "ar" else "en"), "temperature" to "0", "response_format" to "json",
                    "prompt" to words.take(18).joinToString("، ")
                ),
                "file", "say.wav", "audio/wav", wav, timeoutMs = 9_000, headers = mapOf("Authorization" to "Bearer ${app.ai.groqKey.value}")
            )
            val text = if (status in 200..299) raw?.let { HearRules.fromWhisper(it) } else null
            if (text != null) { CrashLog.note("ears: whisper in ${System.currentTimeMillis() - began}ms"); return text }
            failed(HearRules.WHISPER, status)
        }
        return null
    }

    private fun failed(id: String, status: Int) {
        CrashLog.note("ears: $id gave no answer ($status)")
        // a dropped connection comes back sooner than a used-up allowance
        resting[id] = System.currentTimeMillis() + if (status == 0) 60_000L else AiModels.restMs(status)
    }

    /** The most played singers and songs, and the playlists. */
    private fun words(app: AsMusicApp): List<String> {
        val plays = app.library.playCounts.value
        val songs = app.library.songs.value.sortedByDescending { plays[it.id] ?: 0 }
        return HearRules.vocabulary(app.library.playlists.value.map { it.name }, singers(app), songs.take(60).map { it.title })
    }

    /** Followed and owned singers, the most played first. */
    fun singers(app: AsMusicApp): List<String> {
        val plays = app.library.playCounts.value
        val owned = app.library.songs.value.groupBy { it.artist }.entries
            .sortedByDescending { (_, s) -> s.sumOf { 1 + (plays[it.id] ?: 0) } }.map { it.key }
        return (owned.take(20) + app.follow.followed.value + owned.drop(20)).filter { it.isNotBlank() && !DupMatch.isWeakArtist(it) }.distinct()
    }
}
