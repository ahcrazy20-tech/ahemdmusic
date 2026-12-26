package com.ahmedsoliman.asmusic.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the speech services are told and how their answers are read. The names in the person's
 * own library go along, because a singer's name is what a general service gets wrong most.
 * Pure, tested in HearRulesTest; [Ears] records and sends.
 */
object HearRules {

    /** Newest first; the second one has an allowance of its own. */
    val GEMINI = listOf("gemini-transcribe-1", "gemini-3.5-transcribe")
    const val WHISPER = "whisper-large-v3"

    private val FAMOUS: List<String> by lazy { ArabArtists.all.take(20).map { it.ar } }

    /** Google takes 1,000 and says about 100 work best. Lists come most important first. */
    fun vocabulary(playlists: List<String>, artists: List<String>, titles: List<String>, max: Int = 100, famous: List<String> = FAMOUS): List<String> {
        val out = LinkedHashMap<String, String>()
        fun add(raw: String) {
            val w = raw.replace(Regex("[(\\[{].*?[)\\]}]"), " ").replace(Regex("\\s+"), " ").trim()
            if (w.length in 2..40 && w.any { it.isLetter() } && out.size < max) out.putIfAbsent(DupMatch.normalize(w), w)
        }
        listOf("طرب", "كاريوكي", "بلايليست").forEach { add(it) }
        playlists.take(12).forEach { add(it) }
        // the library may hold "Amr Diab" while what is said is "عمرو دياب"
        artists.take(25).forEach { a -> ArabArtists.find(a)?.let { add(it.ar) }; add(a) }
        // with only their own singers in the list, a famous one who isn't was heard as one of them
        famous.forEach { add(it) }
        titles.forEach { add(it) }
        return out.values.toList()
    }

    /** [plain] = only the sound, for when a model refuses one of the options. */
    fun geminiBody(model: String, wav64: String, arabic: Boolean, words: List<String>, plain: Boolean = false): String {
        val o = JSONObject().put("model", model).put("store", false)
            .put("input", JSONArray().put(JSONObject().put("type", "audio").put("data", wav64).put("mime_type", "audio/wav")))
        if (!plain) {
            // people mix the two languages, whatever the app's own language is
            val langs = if (arabic) listOf("ar-EG", "en-US") else listOf("en-US", "ar-EG")
            o.put("generation_config", JSONObject().put("transcription_config",
                JSONObject().put("language_codes", JSONArray(langs)).put("custom_vocabulary", JSONArray(words))))
        }
        return o.toString()
    }

    /** What was said, "" = nothing, null = not an answer. */
    fun fromGemini(raw: String): String? = runCatching {
        val o = JSONObject(raw)
        val steps = o.optJSONArray("steps") ?: return if (o.has("output_text")) words(o.optString("output_text")) else null
        val all = StringBuilder()
        for (i in 0 until steps.length()) {
            val s = steps.optJSONObject(i) ?: continue
            if (s.optString("type") != "model_output") continue
            val c = s.optJSONArray("content") ?: continue
            for (k in 0 until c.length()) c.optJSONObject(k)?.takeIf { it.optString("type") == "text" }?.let { all.append(it.optString("text")).append(' ') }
        }
        words(all.toString())
    }.getOrNull()

    fun fromWhisper(raw: String): String? = runCatching {
        val o = JSONObject(raw)
        if (!o.has("text")) null else words(o.getString("text")).let { if (MADE_UP.containsMatchIn(AskRules.fold(it))) "" else it }
    }.getOrNull()

    // Whisper learned from video subtitles and writes these when it hears only noise
    private val MADE_UP = Regex("^(?:ترجمه نانسي|نانسي قنقر|اشتركوا في القناه|لا تنسوا الاشتراك|شكرا (?:ل|علي ال)?مشاهد|thanks? (?:you )?for watching)")

    // a description of the sound, not something said
    private val SOUND = Regex("[\\[(]?(?:صوت )?(?:موسيقي|تصفيق|ضحك|صمت|ضوضاء|music|applause|silence|noise)(?: .{0,12})?[\\])]?[.]?")
    private fun words(s: String) = tidy(s).let { if (SOUND.matches(AskRules.fold(it))) "" else it }

    private fun tidy(s: String) = s.replace(Regex("[\\u200e\\u200f\\u202a-\\u202e]"), "").replace(Regex("\\s+"), " ").trim()

    /** The phone's own service gives several guesses: the first one that names something of theirs, else its favourite. */
    fun bestGuess(guesses: List<String>, known: (String) -> Boolean): String =
        guesses.take(5).firstOrNull { known(it) } ?: guesses.firstOrNull().orEmpty()
}
