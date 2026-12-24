package com.ahmedsoliman.asmusic.core

/**
 * Which AI model to ask first. Pure, tested in AiModelsTest.
 *
 * Google brings out a new Gemini every few weeks and retires old ones, so the app asks the
 * key itself which models it may use; [GEMINI_FREE] only decides the order among them.
 */
object AiModels {

    /** Saved instead of a model name: "always the newest free one". */
    const val AUTO = "auto"

    /**
     * Models with a free tier, best first (checked 2026-12-22). `geminiModels` in
     * backend-registry.json replaces this list without a new APK.
     */
    val GEMINI_FREE = listOf(
        "gemini-helium", "gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.6-flash",
        "gemini-3.5-flash-lite", "gemini-3.1-flash-lite"
    )

    /** Groq's free models, strongest first (checked 2026-12-24); `groqModels` in the same file replaces it. */
    val GROQ_FREE = listOf("openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b")

    private val GROQ_NOT_CHAT = Regex("whisper|guard|orpheus|tts|compound|embed")

    fun groqChatModels(ids: List<String>, known: List<String> = GROQ_FREE): List<String> {
        val ok = ids.filter { it.isNotBlank() && !GROQ_NOT_CHAT.containsMatchIn(it) }.distinct()
        return known.filter { it in ok } + ok.filter { it !in known }
    }

    /** `reasoning_effort` for a Groq model: as little as it accepts, null = it has no such option. */
    fun groqEffort(model: String, reason: Boolean = false): String? = when {
        "gpt-oss" in model -> if (reason) "medium" else "low"
        "qwen3" in model -> "none"
        else -> null
    }

    // the same list also holds models that draw, speak or only make number lists
    private val NOT_CHAT = Regex(
        "image|banana|tts|live|audio|transcribe|translate|embedding|robotics|computer-use|omni|imagen|veo|lyria|aqa|research|antigravity|customtools"
    )

    /** From everything a key can reach to what can hold a conversation, known ones first. */
    fun chatModels(ids: List<String>, known: List<String> = GEMINI_FREE): List<String> {
        val ok = ids.map { it.removePrefix("models/") }.filter { it.startsWith("gemini-") && !NOT_CHAT.containsMatchIn(it) }.distinct()
        return known.filter { it in ok } + ok.filter { it !in known }
    }

    /**
     * The order to try. [live] = what the key can reach, empty when not known yet.
     * [resting] just failed and are only used when nothing else is left.
     */
    fun order(picked: String, live: List<String>, resting: Set<String>, known: List<String> = GEMINI_FREE): List<String> {
        val base = known.filter { live.isEmpty() || it in live }.ifEmpty { live.take(4) }.ifEmpty { known }
        val all = (if (picked == AUTO || picked.isBlank()) base else listOf(picked) + base).distinct()
        return all.filter { it !in resting } + all.filter { it in resting }
    }

    /**
     * Google gives its strong models about 20 free answers a day and the small ones 500, so
     * the strong ones are kept for real questions. A model the person picked is never moved.
     */
    fun scarce(model: String, picked: String): Boolean = model.startsWith("gemini-") && "flash-lite" !in model && model != picked

    /**
     * How little a model may think. Song lists and short answers need no long reasoning,
     * and thinking is paid from the same allowance as the answer: a tight one came back empty.
     */
    fun thinking(model: String, reason: Boolean = false): String? = when {
        model.startsWith("gemini-2") || model.startsWith("gemma") -> null
        model == "gemini-helium" || "flash-lite" in model || model == "gemini-3.6-flash" -> if (reason) "low" else "minimal"
        else -> "low"
    }

    /**
     * Only the characters a key is made of. A copied key can bring along a line break or an
     * invisible right-to-left mark, and Android then refuses to send it at all.
     */
    fun cleanKey(pasted: String): String = pasted.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._-" }

    /** How long a model that answered with [status] is left alone, in ms. */
    fun restMs(status: Int): Long = when (status) {
        404 -> 24 * 3_600_000L       // retired
        429 -> 10 * 60_000L          // today's or this minute's free allowance is used up
        0 -> 10 * 60_000L            // left us hanging: Google's free models do that for hours
        else -> 2 * 60_000L
    }

    /** "gemini-4-hydrogen" → "Gemini 4 Hydrogen". */
    fun label(id: String): String = id.substringAfter('/').split('-').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
}
