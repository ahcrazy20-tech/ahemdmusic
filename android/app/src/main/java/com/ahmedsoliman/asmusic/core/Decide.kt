package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.Acts.Act
import org.json.JSONObject

/**
 * Questions for Google's decision model. It writes nothing, it only picks one of our own
 * actions and says how sure it is, and its free allowance is twenty times the one of the
 * smallest writing model. So it goes first; anything with a name in it, several wishes or
 * doubt goes on to a model that writes. Pure, tested in DecideTest.
 */
object Decide {

    const val MODEL = "gemini-decision-2"
    private const val SURE = 0.85

    /** [act] null = not settled here. */
    data class Verdict(val act: Act?)

    private const val QUESTION = "question"
    private const val NAMED = "named"
    private const val UNCLEAR = "unclear"
    private const val OTHER = "other"

    private val OPTIONS: Map<String, Pair<String, Act?>> = LinkedHashMap<String, Pair<String, Act?>>().apply {
        fun o(id: String, what: String, act: Act?) { put(id, what to act) }
        o("pause", "Stop or pause the music now", Act("pause"))
        o("resume", "Continue the music that was paused", Act("resume"))
        o("next", "Skip this song, they don't want it now", Act("next"))
        o("previous", "Go back to the song before", Act("previous"))
        o("restart", "Play this same song again from its start", Act("restart"))
        o("shuffle_on", "Play in random order", Act("shuffle")); o("shuffle_off", "Stop the random order", Act("shuffle", on = false))
        o("repeat_one", "Keep repeating this song", Act("repeat", value = "one")); o("repeat_all", "Repeat the whole list", Act("repeat", value = "all"))
        o("repeat_off", "Stop repeating", Act("repeat", value = "off"))
        o("faster", "Play faster", Act("speed", value = "up")); o("slower", "Play slower", Act("speed", value = "down"))
        o("volume_up", "The sound is too low, make it louder", Act("volume", value = "up"))
        o("volume_down", "The sound is too loud, make it quieter", Act("volume", value = "down"))
        o("karaoke_on", "Remove the singer's voice", Act("karaoke")); o("karaoke_off", "Bring the singer's voice back", Act("karaoke", on = false))
        o("like", "They love this song: put it in the favourites", Act("like")); o("unlike", "Take this song out of the favourites", Act("like", on = false))
        o("favourites", "Play their favourite songs", Act("play_favourites"))
        o("similar", "Play more songs like the one playing", Act("similar"))
        o("sleep_end", "Stop the music when this song ends", Act("sleep_end")); o("sleep_off", "Cancel the sleep timer", Act("sleep_off"))
        o("downloads_pause", "Pause the downloads", Act("downloads_pause")); o("downloads_resume", "Continue the downloads", Act("downloads_resume"))
        o("downloads_clear", "Clear finished downloads from the list", Act("downloads_clear"))
        o("clip", "Watch the video clip of the song that plays", Act("clip")); o("mixer", "Change how loud the drums, the bass or the band are", Act("mixer"))
        o("chords", "The chords or the maqam of this song, to play it on an instrument", Act("chords")); o("clean", "Clean the noise out of this old recording", Act("clean_recording"))
        o("skip_intro_now", "Skip the introduction, go to where the singing starts", Act("skip_intro")); o("next_part", "Go to the next verse of this song", Act("next_part"))
        o("steps_on", "The song should follow the pace of their walking or running", Act("steps"))
        o("bass", "More bass", Act("eq", value = "BASS")); o("vocal", "Make the singer's voice clearer", Act("eq", value = "VOCAL"))
        o("normal_sound", "Normal sound without effects", Act("eq", value = "FLAT"))
        o("dark", "Dark look", Act("theme", value = "dark")); o("light", "Light look", Act("theme", value = "light"))
        o("arabic", "Change the app to Arabic", Act("language", value = "ar")); o("english", "Change the app to English", Act("language", value = "en"))
        o("text_up", "Bigger letters", Act("text_size", value = "up")); o("text_down", "Smaller letters", Act("text_size", value = "down"))
        listOf(
            "crossfade" to "songs blend into each other", "smart_mix" to "smart mixing between songs", "gapless" to "no gap between songs",
            "same_volume" to "all songs equally loud", "surround" to "surround sound", "skip_intro" to "always skip the introduction of songs", "wifi_only" to "download on Wi-Fi only",
            "night_downloads" to "download at night only", "battery_saver" to "save battery", "moving_background" to "moving background",
            "skip_owned" to "don't download songs they already have", "auto_keep" to "keep songs they replay by itself",
            "resume_after_call" to "continue the music after a phone call", "stop_on_swipe" to "stop the music when the app is swiped away",
            "cover_colors" to "colours taken from the song's cover", "dj_voice" to "a DJ voice that talks between songs"
        ).forEach { (id, what) ->
            o("${id}_on", "Turn on: $what", Act("setting", value = id)); o("${id}_off", "Turn off: $what", Act("setting", value = id, on = false))
        }
        listOf(
            "home" to "home page", "library" to "their songs", "discover" to "search and discover", "playlists" to "playlists page", "downloads" to "downloads page",
            "settings" to "settings", "player" to "the player with the lyrics", "queue" to "what plays next", "settings:sound" to "sound settings and equalizer",
            "settings:look" to "settings of the look", "settings:ai" to "AI settings", "settings:library" to "backup", "settings:stats" to "listening statistics",
            "car" to "car mode", "podcast" to "podcasts", "identify" to "recognise a song that plays nearby", "wrapped" to "summary of the year", "taste" to "their taste"
        ).forEach { (id, what) -> o("open_" + id.replace(':', '_'), "Open a page: $what", Act("open", value = id)) }
        o(QUESTION, "They ask something about music or a singer and want an answer in words, or just chat", Act("ask"))
        o(NAMED, "They name a song, a singer, a mood, a playlist, a station or a surah, to play, download, add or delete it", null)
        o(UNCLEAR, "The words make no sense as something to ask a music app: misheard speech, song lyrics, other people talking", null)
        o(OTHER, "Anything else, unclear, or it needs an exact number or time", null)
    }

    /** Sentences that surely need a name or a number read out of them: asking would only cost time. */
    fun worthAsking(text: String): Boolean {
        val t = AskRules.fold(text)
        return t.length in 3..200 && t.none { it.isDigit() } && !NAMING.containsMatchIn(t)
    }
    private val NAMING = Regex("^(?:(?:طيب|طب|ممكن|عايز|عاوز|عايزك|عاوزك|لو سمحت|يلا) )*(?:ت?شغل(?:ي|لي)?|سمعني|ت?حمل(?:ي|لي)?|ت?نزل(?:ي|لي)?|play|download) (?!ال(?:صوت|موسيقي|مزيكا))")

    fun body(text: String, now: String): String {
        val criteria = JSONObject()
        OPTIONS.forEach { (id, o) -> criteria.put(id, o.first) }
        return JSONObject().put("model", MODEL)
            .put("input", "Someone talks to their music app, usually in Egyptian Arabic, written down by speech recognition that makes mistakes.\n" +
                (if (now.isBlank()) "Nothing is playing.\n" else "Playing now: $now\n") + "They said: \"$text\"")
            .put("questions", JSONObject()
                .put("action", JSONObject().put("type", "choice").put("instructions", "What do they want the app to do?").put("criteria", criteria))
                .put("several", JSONObject().put("type", "noul").put("instructions", "Do they ask for more than one thing?")))
            .toString()
    }

    /** null = not an answer. */
    fun read(raw: String): Verdict? = runCatching {
        val a = JSONObject(raw).getJSONObject("answers")
        val pick = a.getJSONObject("action")
        val sure = pick.optDouble("confidence", 0.0)
        val several = a.optJSONObject("several")?.optDouble("noul", 0.0) ?: 0.0
        Verdict(if (sure >= SURE && several < 0.3) OPTIONS[pick.optString("choice")]?.second else null)
    }.getOrNull()

    internal val acts: List<Act> get() = OPTIONS.values.mapNotNull { it.second }
    internal val size: Int get() = OPTIONS.size
}
