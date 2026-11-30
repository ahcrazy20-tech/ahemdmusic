package com.ahmedsoliman.asmusic.core

import org.json.JSONObject

/**
 * Understands spoken or typed commands in Arabic and English ("شغلي حاجة هادية",
 * "أغاني عمرو دياب القديمة", "play something upbeat", "next") and carries them out.
 *
 * Simple commands (pause, next, shuffle) are recognised on the phone. Anything that
 * needs understanding (a mood, an artist, an era) goes to the configured AI model when
 * there is one, with built-in word lists as the fallback so it still works offline.
 */
object VoiceAssistant {

    enum class Kind { PLAY, PAUSE, RESUME, NEXT, PREVIOUS, SHUFFLE, FAVOURITES, SEARCH }

    data class Command(
        val kind: Kind,
        val mood: String = "",
        val artist: String = "",
        val era: String = "",      // "old" | "new" | ""
        val query: String = "",
        val heard: String = ""
    )

    private val PAUSE = listOf("كفاية", "اقفلها", "سكتها", "وقف", "إيقاف", "ايقاف", "بس كده", "اسكت", "pause", "stop")
    private val RESUME = listOf("كمل", "استمر", "resume", "continue")
    private val NEXT = listOf("عديها", "عدّيها", "اللي بعدها", "التالي", "الي بعده", "اللي بعده", "غيرها", "غير الاغنيه", "غير الأغنية", "next", "skip")
    private val PREV = listOf("السابق", "اللي قبلها", "الي قبلها", "ارجع", "previous", "go back")
    private val SHUFFLE = listOf("شفل", "عشوائي", "shuffle", "random")
    private val FAVS = listOf("المفضل", "المفضلة", "المفضله", "favourite", "favorite", "favourites")

    private val MOODS = listOf(
        "calm, relaxed, soft" to listOf("رايقة", "على رواق", "هادي", "هادئ", "هاديه", "هادية", "هادئة", "رايق", "calm", "chill", "relax", "soft", "quiet"),
        "sad, emotional, slow" to listOf("حزين", "حزينة", "حزينه", "زعلان", "بكا", "sad", "cry", "heartbreak", "emotional"),
        "energetic, upbeat, workout" to listOf("فرفشة", "شغل عالي", "حماس", "نشيط", "حماسي", "سريع", "جيم", "تمرين", "energetic", "upbeat", "workout", "gym", "hype", "fast"),
        "party, dance" to listOf("حفلة", "رقص", "فرح", "مهرجان", "party", "dance", "club"),
        "romantic, love" to listOf("رومانسي", "رومانسية", "حب", "romantic", "love"),
        "driving, road trip" to listOf("سواقة", "سفر", "طريق", "driving", "road", "drive"),
        "sleep, soft, ambient" to listOf("نوم", "أنام", "انام", "sleep", "lullaby"),
        "focus, background" to listOf("مذاكرة", "شغل", "تركيز", "study", "focus", "work")
    )

    private val OLD = listOf("قديم", "قديمة", "قديمه", "زمان", "كلاسيك", "ذهبي", "old", "classic", "golden", "retro", "vintage", "90s", "80s", "2000s")
    private val NEW = listOf("جديد", "جديدة", "جديده", "احدث", "أحدث", "latest", "new", "newest", "recent")

    private val FILLER = Regex(
        "(?i)\\b(play|put on|some|songs?|music|of|by|from|please|something|me|the|a|any|i want|i wanna|listen to|to|for|hits?|best)\\b|" +
            "(?<![\\p{L}])(شغلي|شغل|شغّل|عايز|عاوز|ابغى|أبغى|بدي|ودي|ابي|أبي|سمعني|سمعيني|حطلي|حطلنا|ضربلي|هاتلي|اسمع|حاجة|حاجه|أغاني|اغاني|أغنية|اغنية|اغنيه|من|لـ|ل|لو سمحت|بقى|كمان)(?![\\p{L}])"
    )

    private fun has(t: String, words: List<String>) = words.any { t.contains(it) }

    /** Words-only reading of [text]; no network. */
    fun parseLocal(text: String): Command {
        val t = text.lowercase().trim()
        return when {
            has(t, NEXT) -> Command(Kind.NEXT, heard = text)
            has(t, PREV) -> Command(Kind.PREVIOUS, heard = text)
            has(t, PAUSE) && !has(t, listOf("شغل", "play")) -> Command(Kind.PAUSE, heard = text)
            has(t, RESUME) -> Command(Kind.RESUME, heard = text)
            has(t, FAVS) -> Command(Kind.FAVOURITES, heard = text)
            has(t, SHUFFLE) && t.split(" ").size <= 3 -> Command(Kind.SHUFFLE, heard = text)
            else -> {
                val mood = MOODS.firstOrNull { has(t, it.second) }?.first.orEmpty()
                val era = when { has(t, OLD) -> "old"; has(t, NEW) -> "new"; else -> "" }
                var rest = t
                (MOODS.flatMap { it.second } + OLD + NEW).forEach { rest = rest.replace(it, " ") }
                rest = rest.replace(FILLER, " ").replace(Regex("\\s+"), " ").trim()
                when {
                    mood.isNotEmpty() && rest.length < 3 -> Command(Kind.PLAY, mood = mood, era = era, heard = text)
                    rest.isNotEmpty() && (era.isNotEmpty() || mood.isNotEmpty()) -> Command(Kind.PLAY, mood = mood, artist = rest, era = era, heard = text)
                    rest.isNotEmpty() -> Command(Kind.SEARCH, query = rest, heard = text)
                    else -> Command(Kind.SHUFFLE, heard = text)
                }
            }
        }
    }

    /** Blocking when the AI is used (a few seconds at most). */
    fun parse(text: String, ai: AiCore?): Command {
        val local = parseLocal(text)
        if (local.kind != Kind.PLAY && local.kind != Kind.SEARCH) return local
        if (ai == null || !ai.isConfigured()) return local
        return runCatching {
            val reply = ai.chat(
                system = "You turn a spoken music command (Arabic or English) into JSON. Reply with ONLY JSON: " +
                    "{\"action\":\"play|pause|next|previous|shuffle|favourites\",\"mood\":\"short English mood or empty\"," +
                    "\"artist\":\"artist name as the user said it, or empty\",\"era\":\"old|new|empty\",\"song\":\"song title or empty\"}",
                user = text, temperature = 0.1, maxTokens = 120
            ) ?: return local
            val o = JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1))
            val kind = when (o.optString("action")) {
                "pause" -> Kind.PAUSE; "next" -> Kind.NEXT; "previous" -> Kind.PREVIOUS
                "shuffle" -> Kind.SHUFFLE; "favourites" -> Kind.FAVOURITES
                else -> if (o.optString("song").isNotBlank() && o.optString("mood").isBlank() && o.optString("era").isBlank()) Kind.SEARCH else Kind.PLAY
            }
            val artist = o.optString("artist").trim()
            val song = o.optString("song").trim()
            Command(
                kind, mood = o.optString("mood").trim(), artist = artist,
                era = o.optString("era").takeIf { it == "old" || it == "new" }.orEmpty(),
                query = listOf(artist, song).filter { it.isNotBlank() }.joinToString(" ").ifBlank { local.query },
                heard = text
            )
        }.getOrDefault(local)
    }

    /**
     * Carries the command out. Blocking: call off the main thread. Returns a one-line
     * message for the screen. Playback calls are posted to the main thread by [run].
     */
    fun execute(app: com.ahmedsoliman.asmusic.AsMusicApp, c: Command, run: (() -> Unit) -> Unit): String {
        val lib = app.library
        val songs = lib.songs.value
        val p = app.player
        when (c.kind) {
            Kind.PAUSE -> { run { if (p.isPlaying.value) p.toggle() }; return "Paused" }
            Kind.RESUME -> { run { if (!p.isPlaying.value) p.toggle() }; return "Playing" }
            Kind.NEXT -> { run { p.next() }; return "Next" }
            Kind.PREVIOUS -> { run { p.previous() }; return "Previous" }
            Kind.SHUFFLE -> {
                if (songs.isEmpty()) return "Your library is empty"
                run { p.play(songs.shuffled(), 0) }; return "Shuffling your library"
            }
            Kind.FAVOURITES -> {
                val f = songs.filter { lib.favorites.value.contains(it.id) }
                if (f.isEmpty()) return "No favourites yet"
                run { p.play(f.shuffled(), 0) }; return "Playing your favourites"
            }
            Kind.SEARCH -> return playQuery(app, c.query, run)
            Kind.PLAY -> {}
        }
        // ---- PLAY: an artist (maybe with an era), or a mood
        if (c.artist.isNotBlank()) {
            var mine = songs.filter { Catalog.sameName(it.artist, c.artist) || it.artist.contains(c.artist, true) || c.artist.contains(it.artist, true) && it.artist.length > 3 }
            if (c.era != "") {
                val withYear = mine.filter { lib.tag(it.id, "year")?.toIntOrNull() != null }
                if (withYear.size >= 3) {
                    val cut = if (c.era == "old") 2008 else 2018
                    mine = withYear.filter { val y = lib.tag(it.id, "year")!!.toInt(); if (c.era == "old") y <= cut else y >= cut }
                        .ifEmpty { mine }
                }
            }
            if (mine.size >= 4) {
                run { p.play(mine.shuffled(), 0) }
                return "Playing ${c.artist}" + if (c.era == "old") " · older songs" else if (c.era == "new") " · newer songs" else ""
            }
            val q = buildString {
                append(c.artist)
                if (c.era == "old") append(" اغاني قديمة old hits") else if (c.era == "new") append(" new songs 2025")
                if (c.mood.isNotBlank()) append(" ").append(c.mood.substringBefore(','))
            }
            return playOnlineQuery(app, q, run, "Playing ${c.artist} online")
        }
        if (c.mood.isNotBlank()) {
            if (songs.size >= 8) {
                val set = Smart.dj(c.mood, lib, app.ai)
                if (set.isNotEmpty()) { run { p.play(set, 0) }; return "A ${c.mood.substringBefore(',')} set from your library" }
            }
            return playOnlineQuery(app, c.mood.substringBefore(',') + " songs playlist", run, "Playing ${c.mood.substringBefore(',')} songs online")
        }
        return playQuery(app, c.query, run)
    }

    private fun playQuery(app: com.ahmedsoliman.asmusic.AsMusicApp, q: String, run: (() -> Unit) -> Unit): String {
        if (q.isBlank()) return "I didn't catch that"
        val local = app.library.songs.value.filter { "${it.artist} ${it.title}".contains(q, true) }
        if (local.isNotEmpty()) { run { app.player.play(local, 0) }; return "Playing ${local.first().title}" }
        return playOnlineQuery(app, q, run, "Playing \"$q\" online")
    }

    private fun playOnlineQuery(app: com.ahmedsoliman.asmusic.AsMusicApp, q: String, run: (() -> Unit) -> Unit, ok: String): String {
        val hits = runCatching { SearchEngine.search(q, budgetSec = 12) }.getOrDefault(emptyList())
        if (hits.isEmpty()) return "Found nothing for \"$q\""
        run { app.player.setRadioMode(true); app.player.playOnline(hits, 0) }
        return ok
    }
}
