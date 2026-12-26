package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * A spoken conversation with "Ask Tarab": listen, do it, say the answer, listen again,
 * until the person says "خلاص", stays quiet twice, or closes it. Uses the phone's
 * voice, turns the music down meanwhile, and hears with [Ears] (Google's speech model) or,
 * without a key or connection, with the phone's own speech service. Main thread only.
 */
object Talk {

    enum class State { OFF, LISTENING, THINKING, SPEAKING }

    private val _state = MutableStateFlow(State.OFF)
    val state: StateFlow<State> = _state
    private val _heard = MutableStateFlow("")
    /** What is being said right now, word by word. */
    val heard: StateFlow<String> = _heard
    private val _note = MutableStateFlow("")
    /** Why the conversation ended, when it wasn't the person's choice. */
    val note: StateFlow<String> = _note

    private val main = Handler(Looper.getMainLooper())
    private var app: AsMusicApp? = null
    private var ears: SpeechRecognizer? = null
    private var voice: TextToSpeech? = null
    private var voiceReady = false
    private var quiet = 0
    /** Grows with every start and stop, so a late callback of an old turn is ignored. */
    private var turn = 0
    private var lastWords = false
    /** Tapped while talking: that was all, don't wait for the pause. */
    @Volatile private var saidAll = false
    @Volatile private var hearing = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("talk"))

    fun available(ctx: Context) = SpeechRecognizer.isRecognitionAvailable(ctx) || (ctx.applicationContext as? AsMusicApp)?.let { Ears.ready(it) } == true

    fun start(a: AsMusicApp) {
        if (_state.value != State.OFF) return
        app = a
        quiet = 0
        lastWords = false
        _note.value = ""
        if (voice == null) voice = TextToSpeech(a) { status -> main.post { prepareVoice(status) } }
        listen()
    }

    private fun prepareVoice(status: Int) {
        val v = voice ?: return
        if (status != TextToSpeech.SUCCESS) return
        v.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { main.post { spoken(id) } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { main.post { spoken(id) } }
        })
        voiceReady = true
    }

    private fun listen() {
        val a = app ?: return
        val t = ++turn
        _heard.value = ""
        _state.value = State.LISTENING
        // silent, not just low: the singer's words were taken for a request
        DjVoice.onDuck(0f)
        ears?.destroy(); ears = null
        if (Ears.ready(a)) hear(a, t) else phoneListen(a, t)
    }

    private fun hear(a: AsMusicApp, t: Int) {
        saidAll = false
        hearing = t
        scope.launch {
            val take = withContext(Dispatchers.IO) {
                Ears.record(cancelled = { hearing != t }, done = { saidAll }) { main.post { if (t == turn) _heard.value = "…" } }
            }
            if (t != turn) return@launch
            when (take) {
                is Ears.Take.Sound -> {
                    _state.value = State.THINKING
                    DjVoice.onDuck(0.2f)
                    val text = withContext(Dispatchers.IO) { Ears.understand(a, take.wav) }
                    if (t != turn) return@launch
                    if (text != null) return@launch understood(text, AskTarab.Voice(take.wav))
                    // the sound can't be handed to the phone's service, so it has to be said once more
                    if (!SpeechRecognizer.isRecognitionAvailable(a)) return@launch end("Speech needs a connection. Check the internet")
                    _note.value = "I missed that. Say it again"
                    listen()
                }
                Ears.Take.Silence -> failed(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                Ears.Take.Busy -> failed(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
                Ears.Take.Cancelled -> {}
            }
        }
    }

    private fun phoneListen(a: AsMusicApp, t: Int) {
        val e = runCatching { SpeechRecognizer.createSpeechRecognizer(a) }.getOrNull() ?: return end("This phone has no speech service")
        ears = e
        e.setRecognitionListener(object : RecognitionListener {
            override fun onResults(r: Bundle?) {
                if (t != turn) return
                val guesses = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                if (guesses.size < 2) return understood(words(r))
                _state.value = State.THINKING
                scope.launch {
                    val best = withContext(Dispatchers.Default) {
                        HearRules.bestGuess(guesses) { g ->
                            Acts.local(g) != null || CommandWords.parse(g).let { c ->
                                c.kind == CommandWords.Kind.SEARCH && (NameGuess.known(c.query, Ears.singers(a)) || VoiceAssistant.owned(a, c.query) != null)
                            }
                        }
                    }
                    if (t == turn) understood(best, AskTarab.Voice(guesses = guesses.filter { it != best }.take(4)))
                }
            }
            override fun onPartialResults(r: Bundle?) { if (t == turn) words(r).takeIf { it.isNotBlank() }?.let { _heard.value = it } }
            override fun onError(code: Int) { if (t == turn) failed(code) }
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(type: Int, p: Bundle?) {}
        })
        val lang = if (Tr.arabic) "ar-EG" else "en-US"
        runCatching {
            e.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            )
        }.onFailure { end("This phone has no speech service") }
    }

    private fun words(r: Bundle?) = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()

    private fun understood(text: String, voice: AskTarab.Voice = AskTarab.Voice()) {
        val a = app ?: return
        _state.value = State.LISTENING
        if (text.isBlank()) return failed(SpeechRecognizer.ERROR_NO_MATCH)
        quiet = 0
        _note.value = ""
        _heard.value = text
        if (Acts.isBye(text)) return end("")
        _state.value = State.THINKING
        val t = ++turn
        val taken = AskTarab.ask(a, text, voice) { m -> if (t == turn) speak(m.text) }
        if (!taken) end("")
    }

    private fun failed(code: Int) {
        CrashLog.note("talk: speech error $code")
        when (code) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> if (++quiet >= 2) end("") else later { listen() }
            // the service of the turn before is still closing
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> if (++quiet >= 3) end("The microphone is busy. Try again") else later { listen() }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> end("Tarab needs the microphone permission for this")
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> end("Speech needs a connection. Check the internet")
            else -> end("The phone couldn't hear you this time. Try again")
        }
    }

    private fun later(block: () -> Unit) { val t = ++turn; main.postDelayed({ if (t == turn) block() }, 350) }

    private fun speak(shown: String) {
        val text = tr(shown).replace(Regex("[\"♪]"), " ").replace(" · ", "، ").replace("\n", "، ").take(400)
        val v = voice
        val t = ++turn
        _state.value = State.SPEAKING
        val ok = voiceReady && v != null && run {
            // each answer in its own language, with the phone's default voice when it has none
            val ar = text.any { it in '\u0600'..'\u06FF' }
            val r = v.setLanguage(if (ar) Locale("ar") else Locale.US)
            r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED &&
                v.speak(text, TextToSpeech.QUEUE_FLUSH, null, "talk-$t") == TextToSpeech.SUCCESS
        }
        DjVoice.onDuck(0.2f)
        // no voice on this phone: leave time to read, then go on listening
        if (!ok) {
            if (_note.value.isEmpty()) _note.value = "Your phone has no Arabic voice, so I only write. You can add one in the phone's text-to-speech settings"
            main.postDelayed({ spoken("talk-$t") }, 1800)
        }
    }

    private fun spoken(id: String?) {
        if (id != "talk-$turn" || _state.value != State.SPEAKING) return
        if (lastWords) end("") else later { listen() }
    }

    /** Tapping while it talks: stop talking and listen. Tapping while listening: that was all. */
    fun interrupt() {
        if (_state.value == State.LISTENING) saidAll = true
        if (_state.value != State.SPEAKING) return
        turn++
        voice?.stop()
        listen()
    }

    fun stop() = end("")

    /** The screen is going away: finish the sentence, then end. */
    fun finish() {
        when (_state.value) {
            State.OFF -> release()
            State.SPEAKING, State.THINKING -> lastWords = true
            State.LISTENING -> end("")
        }
    }

    private fun end(why: String) {
        turn++
        hearing = 0
        if (why.isNotEmpty()) _note.value = why
        _state.value = State.OFF
        _heard.value = ""
        DjVoice.onDuck(1f)
        release()
    }

    private fun release() {
        ears?.destroy(); ears = null
        voice?.stop(); voice?.shutdown(); voice = null; voiceReady = false
        app = null
    }
}
