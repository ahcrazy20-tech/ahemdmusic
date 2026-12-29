package com.ahmedsoliman.asmusic.core

/**
 * What "Ask Tarab" can do beyond playing music, recognised from the words alone (Arabic
 * or English) so it works offline. Anything it doesn't recognise is a play command and
 * goes to [VoiceAssistant]. Pure, tested in AskRulesTest.
 */
object AskRules {

    /**
     * The conditions that came with "download it": [check] the library first, [play] the
     * copy that is already there, [anyway] = even if it is there.
     */
    data class How(val check: Boolean = false, val play: Boolean = false, val anyway: Boolean = false)

    sealed class Ask {
        data class Sleep(val minutes: Int) : Ask()
        object SleepEndOfSong : Ask()
        object SleepOff : Ask()
        data class Download(val query: String, val how: How = How()) : Ask()
        /** Download what is playing now. */
        data class SaveCurrent(val how: How = How()) : Ask()
        data class MakePlaylist(val request: String) : Ask()
        object WhatIsThis : Ask()
        object MyTaste : Ask()
        /** Songs like the one playing. */
        object Similar : Ask()
        /** A question to answer in words. */
        data class Question(val text: String) : Ask()
        object Command : Ask()
    }

    private const val LETTER = "\\p{L}\\p{N}"
    private fun word(vararg w: String) = Regex("(?<![$LETTER])(?:${w.joinToString("|")})(?![$LETTER])")

    /** Same letters whatever the keyboard: أ إ آ → ا, ة → ه, ى → ي, no tashkeel, Arabic digits → 0-9. */
    fun fold(s: String): String = buildString {
        for (c in s.lowercase()) when (c) {
            'أ', 'إ', 'آ' -> append('ا')
            'ة' -> append('ه')
            'ى' -> append('ي')
            in '\u064B'..'\u0652', 'ـ' -> {}
            in '٠'..'٩' -> append('0' + (c - '٠'))
            else -> append(c)
        }
    }.replace(Regex("\\s+"), " ").trim()

    private val STOPPING = word("وقف", "طفي", "اطفي", "سكر", "اقفل", "اقفلها", "نام", "انام", "هنام", "النوم", "مؤقت", "موقت", "stop", "sleep", "timer", "turn off", "pause")
    private val OFF = word("الغي", "الغ", "شيل", "cancel", "remove", "disable")
    private val SONG_END = Regex("اخر (الاغنيه|دي)|(الاغنيه|دي) (ما )?تخلص|end of (the )?(song|track)|after this (song|one)")
    private val MINUTES = Regex("(\\d{1,3})\\s*(دقيقه|دقايق|دقائق|دقيقة|د|min|mins|minute|minutes|m)(?![$LETTER])")
    private val HOURS = Regex("(\\d{1,2})\\s*(ساعه|ساعات|hour|hours|h)(?![$LETTER])")

    private val SAVE_THIS = Regex("^(حمل|نزل|احفظ)(لي|ها)?( (دي|ده|الاغنيه|الاغنيه دي|اللي شغاله))?$|^(download|save) (this|it|this song|the song)$")
    private val DOWNLOAD = Regex("^(?:(?:عايز|عاوز|ممكن) )?(?:حمل|حملي|حمللي|نزل|نزلي|نزللي|تحميل|download|get me) (?:لي )?(?:اغنيه |the song )?(.+)$")
    // "طيب حملها…", "ok, …": said out of habit, means nothing
    private val POLITE = Regex("^(?:(?:طيب|طب|ماشي|تمام|اوكي|يلا|لو سمحت|من فضلك|معلش|ok|okay|please|now|then)[ ,،.]+)+")
    // "it" is the song playing now, whatever follows: "حملها بس شوف…"
    private const val LETTERS = "[$LETTER]"
    private const val IT_AR = "(?:ا|ت)?(?:حمل|نزل|حفظ)(?:ها|ه|هالي|هولي)"
    private val SAVE_IT = Regex(
        "^(?:(?:عايزك|عاوزك|عايز|عاوز|ممكن) )?$IT_AR(?![$LETTER])|" +
            "^(?:حمل|نزل|احفظ)(?:لي)? (?:دي|ده|الاغنيه دي|الاغنيه|اللي شغاله) (?:بس|علي|في|لو|الاول|و$LETTERS*)(?![$LETTER])|" +
            "^(?:download|save) (?:it|this song|this|the song)[ ,.]+(?:and|but|if|to|in|only|first)(?![$LETTER])"
    )
    // "شوف لو موجودة، ولو مش موجودة حملها"
    private val CHECK_THEN_SAVE = Regex("^(?:شوف(?:ها|لي)?|check|see) (?:لو|اذا|هي|في|if).*(?<![$LETTER])(?:و|ف)?(?:$IT_AR|download it|save it)(?![$LETTER])")
    private val CHECK = Regex("مكتب|موجود|عندي|شبهها|library|already|have (it|one)")
    private val PLAY_IT = Regex("(?<![$LETTER])(?:و|ف)?(?:تشغل|شغل)(?:ها|ه|هالي)?(?![$LETTER])|(?<![$LETTER])play(?![$LETTER])")
    private val ANYWAY = Regex("(?<![$LETTER])(?:برضه|برضو|بردو|برده|anyway)(?![$LETTER])")
    // where the song's name ends and the conditions start
    private val CONDITIONS = Regex(
        " (?:(?:بس|لكن) .*|و?شوف(?:ها|لي)? .*|و?لو (?:مش )?(?:موجود|عندي|في|هي).*|وشغل(?:ها|ه)(?: .*)?|(?:علي|في) (?:ال)?مكتب.*|برضه|برضو|بردو|برده|anyway|" +
            "but (?:check|if|first) .*|if (?:it|i) .*|and play it.*|(?:to|in) (?:my|the) library.*)$"
    )
    private val PLAYLIST = Regex("(?:اعمل|اعملي|اعمللي|عايز|عاوز|make|create|build)(?: لي| me)?(?: a)? ?(?:قايمه|قائمه|بلاي ليست|بلايليست|playlist)\\s*(?:فيها|عن|من|for|of|with|about)?\\s*(.*)")
    private val WHAT = Regex("^(?:وش|ايش|شنو) (?:اسم )?(?:هالاغنيه|الاغنيه|اللي شغال)|(ايه|اسم|مين).*(الاغنيه|بيغني|شغال)|^مين (ده|دي)|what('s| is) (this|playing)|who('s| is) (this|singing)")
    private val TASTE = Regex("ذوقي|بسمع ايه|my taste|what do i (like|listen)")
    private val SIMILAR = Regex("(?:زي|مثل|شبه) (?:هذي|هاذي|هالاغنيه|اللي شغاله)|(زي|شبه) (دي|ده|الاغنيه|كده|اللي شغال)|(like|similar to) (this|it)|more like this")
    private val QUESTION = Regex("^(مين|ليه|امتي|فين|كام|ازاي|هل|ايه|احكيلي|قولي عن|عرفني|رشحلي|who|why|when|where|how|what|tell me|recommend)(?![$LETTER])|[?؟]$")

    fun parse(raw: String): Ask {
        val t = POLITE.replace(fold(raw), "")
        if (t.isBlank()) return Ask.Command
        // ---- sleep timer
        if (STOPPING.containsMatchIn(t)) {
            if (SONG_END.containsMatchIn(t)) return Ask.SleepEndOfSong
            minutes(t)?.let { return Ask.Sleep(it) }
        }
        if (OFF.containsMatchIn(t) && word("المؤقت", "الموقت", "مؤقت", "موقت", "النوم", "timer", "sleep").containsMatchIn(t)) return Ask.SleepOff
        // ---- the song playing now
        val how = How(CHECK.containsMatchIn(t), PLAY_IT.containsMatchIn(t), ANYWAY.containsMatchIn(t))
        if (SAVE_THIS.matches(t)) return Ask.SaveCurrent()
        if (SAVE_IT.containsMatchIn(t) || CHECK_THEN_SAVE.containsMatchIn(t)) return Ask.SaveCurrent(how)
        if (WHAT.containsMatchIn(t)) return Ask.WhatIsThis
        if (SIMILAR.containsMatchIn(t)) return Ask.Similar
        // ---- making things
        PLAYLIST.find(t)?.let { return Ask.MakePlaylist(it.groupValues[1].trim().ifBlank { raw.trim() }) }
        DOWNLOAD.find(t)?.let { 
            val name = CONDITIONS.replace(it.groupValues[1].trim(), "").trim()
            if (name.isNotBlank()) return Ask.Download(name, how)
        }
        if (TASTE.containsMatchIn(t)) return Ask.MyTaste
        if (QUESTION.containsMatchIn(t)) return Ask.Question(raw.trim())
        return Ask.Command
    }

    /** "بعد نص ساعة", "after 45 minutes", "ساعة وربع" → minutes. */
    fun minutes(folded: String): Int? {
        val extra = MINUTES.find(folded)?.groupValues?.get(1)?.toInt() ?: 0
        var total = HOURS.find(folded)?.groupValues?.get(1)?.toInt()?.times(60) ?: 0
        val half = Regex("نص(?:ف)? ساعه|half an? hour").containsMatchIn(folded)
        val quarter = Regex("ربع ساعه|quarter of an hour").containsMatchIn(folded)
        if (total == 0) {
            if (half) return 30
            if (quarter) return 15
            if (Regex("تلت ساعه|ثلث ساعه").containsMatchIn(folded)) return 20
            if (Regex("ساعتين|two hours").containsMatchIn(folded)) total = 120
            else if (word("ساعه", "an hour", "one hour").containsMatchIn(folded)) total = 60
        }
        if (extra > 0) return (total + extra).takeIf { it in 1..600 }
        if (total == 0) return null
        if (Regex("و *نص|and a half").containsMatchIn(folded)) total += 30
        else if (Regex("و *ربع|and a quarter").containsMatchIn(folded)) total += 15
        return total.takeIf { it in 1..600 }
    }
}
