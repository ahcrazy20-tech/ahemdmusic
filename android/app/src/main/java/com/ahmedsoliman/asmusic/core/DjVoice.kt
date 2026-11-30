package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Calendar
import java.util.Locale

/**
 * Radio-style DJ: a short spoken intro over the start of each new song, with the music
 * ducked underneath. Arabic voice when the phone has one, English otherwise. With AI
 * set up, an occasional line is written by the model; otherwise varied templates.
 */
object DjVoice {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var arabic = true
    private lateinit var prefs: android.content.SharedPreferences

    /** Called with 1f / 0.25f to duck the music while the DJ talks. */
    var onDuck: (Float) -> Unit = {}

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("asmusic_dj", Context.MODE_PRIVATE)
        if (enabled) start(ctx)
    }

    var enabled: Boolean
        get() = ::prefs.isInitialized && prefs.getBoolean("on", false)
        private set(v) { prefs.edit().putBoolean("on", v).apply() }

    fun setEnabled(ctx: Context, on: Boolean) {
        enabled = on
        if (on) start(ctx) else { tts?.stop(); tts?.shutdown(); tts = null; ready = false }
    }

    private fun start(ctx: Context) {
        if (tts != null) return
        tts = TextToSpeech(ctx.applicationContext) { status ->
            if (status != TextToSpeech.SUCCESS) return@TextToSpeech
            val t = tts ?: return@TextToSpeech
            val ar = t.setLanguage(Locale("ar"))
            arabic = ar != TextToSpeech.LANG_MISSING_DATA && ar != TextToSpeech.LANG_NOT_SUPPORTED
            if (!arabic) t.setLanguage(Locale.US)
            t.setSpeechRate(1.05f)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { onDuck(0.25f) }
                override fun onDone(id: String?) { onDuck(1f) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { onDuck(1f) }
            })
            ready = true
        }
    }

    private val exec = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var lastSpoken = ""
    private var count = 0

    /** Introduce a song that just started. */
    fun introduce(song: Song, ai: AiCore?) {
        if (!enabled || !ready || song.id == lastSpoken) return
        lastSpoken = song.id
        count++
        val line = (if (count % 4 == 1 && ai != null && ai.isConfigured()) aiLine(song, ai) else null)
            ?: template(song)
        runCatching { tts?.speak(line, TextToSpeech.QUEUE_FLUSH, null, "dj-${song.id}") }
    }

    private fun greeting(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (arabic) when (h) {
            in 5..11 -> "صباح الخير"
            in 12..16 -> "مساء الفل"
            else -> "مساء الخير"
        } else when (h) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            else -> "Good evening"
        }
    }

    private fun template(s: Song): String {
        val artist = s.artist.takeIf { !TagFixer.suspicious(it) }
        val t = s.title
        val ar = listOfNotNull(
            "${greeting()}، معاكم طرب. دلوقتي $t" + (artist?.let { " لـ $it" } ?: ""),
            artist?.let { "اللي جاي $it، $t" },
            "استمتعوا بـ $t",
            artist?.let { "$it، وأغنية $t" }
        )
        val en = listOfNotNull(
            "${greeting()}, this is Tarab. Here's $t" + (artist?.let { " by $it" } ?: ""),
            artist?.let { "Up next, $it with $t" },
            "Enjoy $t",
            artist?.let { "$it. $t" }
        )
        val pool = if (arabic) ar else en
        return pool[count % pool.size]
    }

    /** One sentence from the model; null when it's slow or unavailable. */
    private fun aiLine(s: Song, ai: AiCore): String? = runCatching {
        val f = exec.submit<String?> {
            ai.chat(
                system = "You are a warm radio DJ on a station called Tarab. Write ONE short spoken intro " +
                    "(max 18 words) for the next song. ${if (arabic) "Write in Egyptian Arabic." else "Write in English."} " +
                    "No emoji, no quotes, no hashtags.",
                user = "${s.artist} - ${s.title}",
                temperature = 0.9,
                maxTokens = 60
            )
        }
        f.get(4, java.util.concurrent.TimeUnit.SECONDS)?.lines()?.firstOrNull { it.isNotBlank() }?.trim()?.take(160)
    }.getOrNull()
}
