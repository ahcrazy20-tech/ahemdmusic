package com.ahmedsoliman.asmusic.core

/**
 * What a play command means, read from its words alone, so it works offline and at once.
 * [VoiceAssistant] asks the AI only for what this can't settle. Pure, tested in CommandWordsTest.
 */
object CommandWords {

    enum class Kind {
        PLAY, PAUSE, RESUME, NEXT, PREVIOUS, SHUFFLE, FAVOURITES, SEARCH,
        /** Only the AI finds these two; [AskRules] spots the plain ones before. */
        DOWNLOAD, ASK
    }

    data class Command(
        val kind: Kind,
        val mood: String = "",
        val artist: String = "",
        val era: String = "",      // "old" | "new" | ""
        val query: String = "",
        val heard: String = "",
        val how: AskRules.How = AskRules.How()
    )

    private val PAUSE = listOf("كفاية", "اقفلها", "سكتها", "وقف", "إيقاف", "ايقاف", "بس كده", "اسكت", "pause", "stop")
    private val RESUME = listOf("كملها", "كمل تشغيل", "كمل", "استمر", "resume", "continue")
    private val NEXT = listOf("فوتها", "اللي بعديها", "اللي وراها", "تخطى", "عديها", "عدّيها", "اللي بعدها", "التالي", "الي بعده", "اللي بعده", "غيرها", "غير الاغنيه", "غير الأغنية", "next", "skip")
    private val PREV = listOf("اللي قبل دي", "السابقة", "السابق", "اللي قبلها", "الي قبلها", "ارجع", "previous", "go back")
    private val SHUFFLE = listOf("شفل", "عشوائي", "shuffle", "random")
    private val FAVS = listOf("المفضل", "المفضلة", "المفضله", "favourite", "favorite", "favourites")

    private val MOODS = listOf(
        "calm, relaxed, soft" to listOf("روقان", "روقاني", "رايقة", "على رواق", "هادي", "هادئ", "هاديه", "هادية", "هادئة", "رايق", "calm", "chill", "relax", "soft", "quiet"),
        "sad, emotional, slow" to listOf("حزين", "حزينة", "حزينه", "زعلان", "بكا", "sad", "cry", "heartbreak", "emotional"),
        "energetic, upbeat, workout" to listOf("فرفشة", "شغل عالي", "حماس", "نشيط", "حماسي", "سريع", "جيم", "تمرين", "energetic", "upbeat", "workout", "gym", "hype", "fast"),
        "party, dance" to listOf("حفلة", "رقص", "فرح", "مهرجان", "party", "dance", "club"),
        "romantic, love" to listOf("رومانسي", "رومانسية", "حب", "romantic", "love"),
        "driving, road trip" to listOf("سواقة", "سفر", "طريق", "driving", "road", "drive"),
        "sleep, soft, ambient" to listOf("نوم", "أنام", "انام", "sleep", "lullaby"),
        "focus, background" to listOf("مذاكرة", "تركيز", "study", "focus", "work")
    )

    private val OLD = listOf("قديم", "قديمة", "قديمه", "زمان", "كلاسيك", "ذهبي", "old", "classic", "golden", "retro", "vintage", "90s", "80s", "2000s")
    private val NEW = listOf("جديد", "جديدة", "جديده", "احدث", "أحدث", "latest", "new", "newest", "recent")

    private val FILLER = Regex(
        "(?<![\\p{L}])(?:play|put on|some|songs?|music|of|by|from|please|something|me|the|a|any|i want|i wanna|listen to|to|for|hits?|best|" +
            "(?:ت|ا)?شغل(?:ي|لي|نا|ها)?|عايز(?:ك|ه)?|عاوز(?:ك|ه)?|ابغي|بدي|ودي|ابي|سمعني|سمعيني|حط لي|حطلي|حطلنا|ضربلي|هاتلي|اسمع|حاجه|اغاني|اغنيه|" +
            "طيب|طب|ممكن|من|ل|لي|لو سمحت|بقي|كمان)(?![\\p{L}])"
    )

    /** Whole words only ("حبيبي" is not the mood "حب"), with what Arabic glues to the front. */
    private fun regex(words: List<String>) =
        Regex("(?<![\\p{L}])(?:و|ب|ل|لل|ال|وال|بال)?(?:" + words.map { Regex.escape(AskRules.fold(it)) }.distinct().sortedByDescending { it.length }.joinToString("|") + ")(?![\\p{L}])")

    private val pause = regex(PAUSE); private val resume = regex(RESUME); private val next = regex(NEXT)
    private val prev = regex(PREV); private val shuffle = regex(SHUFFLE); private val favs = regex(FAVS)
    private val old = regex(OLD); private val new = regex(NEW)
    private val moods = MOODS.map { it.first to regex(it.second) }
    private val STOPS = Regex("[.!،,؛؟?]+(?=\\s|$)")
    private val playWord = Regex("شغل|play")

    /** Words-only reading of [text]; no network. */
    fun parse(text: String): Command {
        // speech comes with a full stop, and "عمرو دياب." is nobody
        val t = AskRules.fold(text).replace(STOPS, " ").trim()
            .replace(Regex("^(?:يا طرب +)?(?:ابغي|ابي|ودي|عايز|عاوزه|عايزه|عاوز) +(?:شي|شيء|حاجه) +"), "")
            .removePrefix("يا طرب ").trim()
        fun has(r: Regex) = r.containsMatchIn(t)
        return when {
            has(next) -> Command(Kind.NEXT, heard = text)
            has(prev) -> Command(Kind.PREVIOUS, heard = text)
            has(pause) && !has(playWord) -> Command(Kind.PAUSE, heard = text)
            has(resume) -> Command(Kind.RESUME, heard = text)
            has(favs) -> Command(Kind.FAVOURITES, heard = text)
            has(shuffle) && t.split(" ").size <= 3 -> Command(Kind.SHUFFLE, heard = text)
            else -> {
                val mood = moods.firstOrNull { has(it.second) }?.first.orEmpty()
                val era = when { has(old) -> "old"; has(new) -> "new"; else -> "" }
                var rest = t
                (moods.map { it.second } + old + new + FILLER).forEach { rest = it.replace(rest, " ") }
                rest = rest.replace(Regex("\\s+"), " ").trim()
                when {
                    mood.isNotEmpty() && rest.length < 3 -> Command(Kind.PLAY, mood = mood, era = era, heard = text)
                    rest.isNotEmpty() && (era.isNotEmpty() || mood.isNotEmpty()) -> Command(Kind.PLAY, mood = mood, artist = rest, era = era, heard = text)
                    rest.isNotEmpty() -> Command(Kind.SEARCH, query = rest, heard = text)
                    else -> Command(Kind.SHUFFLE, heard = text)
                }
            }
        }
    }
}
