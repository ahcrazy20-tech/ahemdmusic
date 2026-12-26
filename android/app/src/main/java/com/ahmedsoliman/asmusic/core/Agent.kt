package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.Acts.Act
import org.json.JSONObject

/**
 * How "Ask Tarab" thinks. Before anything happens the AI writes down what the person really
 * meant (mishearings cleaned, "it" and "the list you made" filled in from the conversation),
 * looks things up in the app with [LOOKS] when it needs to, and only then acts. [AskTarab]
 * runs the rounds and [AgentTools] answers the looks. No Android here; tested in AgentTest.
 */
object Agent {

    const val ROUNDS = 5

    /** Reading only: the answer goes back to the AI, nothing changes for the person. */
    val LOOKS: Map<String, String> = linkedMapOf(
        "find_songs" to "songs on the phone: song = words, artist, value = most_played|newest|never_played|favourites, n = how many (max 25)",
        "show_playlist" to "list: its songs",
        "top_songs" to "artist: their best known songs in the world, and which are on the phone",
        "new_songs" to "artist: their newest songs with dates",
        "search_online" to "song, artist: what can be streamed or downloaded",
        "lyrics" to "words of the song playing now",
        "song_facts" to "who wrote, composed and arranged a song, album, date: song and artist, or nothing for the one playing",
        "listening" to "what they listen to most, and when",
        "downloads" to "what is downloading, waiting or failed",
        "check_singer" to "artist: is this name right? the exact singer, or the closest real names",
        "which_song" to "song = a title or a line of the words, maybe half wrong; artist if known: the real songs it may be",
        "app_state" to "volume, repeat, sleep timer and every setting as it is now",
        "wiki" to "value = a singer, film, place or anything: what Wikipedia says",
        "skill" to "value = name of a skill below: its steps",
        "queue" to "what plays next",
        "recent" to "what they heard last"
    )

    data class Reply(val meant: String, val say: String, val acts: List<Act>, val sure: Boolean, val heard: String = "")

    // ------------------------------------------------------------------ prompt

    /** The part that never changes. */
    fun system(): String = buildString {
        append("You are Tarab, the assistant that runs a music app for its owner. They speak Egyptian Arabic (or English), mostly by voice, so the text has mishearings, ")
        append("half sentences and filler. Think about what this person MEANS, not the literal words.\n")
        append("Reply with ONLY JSON, fields in this order: {\"heard\":\"\",\"meant\":\"\",\"sure\":true,\"actions\":[{\"do\":\"name\",\"song\":\"\",\"artist\":\"\",\"list\":\"\",\"value\":\"\",\"on\":true,\"n\":0,\"refs\":[]}],\"say\":\"\"}. Leave empty fields out.\n")
        append("0. heard: only when a recording comes with the message. Listen to it yourself and write their exact words. LAST MESSAGE is then only a machine's guess at the recording: where they differ, believe your ears.\n")
        append("1. meant: their last message as one clean request. Drop filler and noise, repair misheard words from the names you are given, and replace it / them / the list / the one you made with what the conversation shows.\n")
        append("2. sure: false when two readings are really possible or the words make no sense. Then do nothing risky: use clarify, or say briefly in their dialect that you didn't catch it. Words of a song or background talk are not a request.\n")
        append("3. actions: need to know something first? Send only LOOK tools; you get the results and go on. Otherwise send everything needed, in order. The app shows the result of each action itself; say may hold one short warm sentence with a reason or an idea, never a result.\n")
        append("Rules:\n")
        append("- Never say you did, are doing or will do something unless the action is in this same reply. \"Can you make / تقدر تعمل / مستنيك\" means: do it now.\n")
        append("- Only the LAST message counts. Earlier requests are finished or dropped: use them to understand, never repeat them. A deletion only when the last message asks for it.\n")
        append("- The singer they named is the singer: never swap them for another, not even one they listen to more. A name or title that fits nothing you know: check_singer or which_song first.\n")
        append("- An action that found nothing comes back to you: try another spelling, song or tool, never the same thing again.\n")
        append("- When they say you got it wrong, find in the conversation what they wanted, use undo if your last change was the mistake, and do it right.\n")
        append("- P1, S1, O1 name an exact playlist, a song on the phone, a song online. Use them in refs (songs) or list (playlists) whenever you have them.\n")
        append("- Playlists only hold songs that are on the phone. To add songs that aren't, use playlist_grow, or playlist_add with O refs: both download. \"Download the list you made\" = playlist_grow on it.\n")
        append("- Two playlists with the same name and they want one gone = playlist_merge.\n")
        append("- A mix, a list, a set of several singers = playlist_make with all of them in artist, separated by commas.\n")
        append("- If they tell you a habit, a taste or what a word of theirs means, also use remember.\n")
        append("- A question about music, or just chat = ask, alone.\nLOOK tools:\n")
        LOOKS.forEach { (k, v) -> append(k).append(": ").append(v).append('\n') }
        append("Actions:\n")
        Acts.KNOWN.forEach { (k, v) -> append(k); if (v.isNotEmpty()) append(": ").append(v); append('\n') }
        append("Skills (a bigger wish? look up its steps with skill, fit them to this person, then send all the actions together): ").append(Skills.menu()).append('\n')
        append("Settings: ").append(Acts.SETTINGS.joinToString(", ")).append("\nPages: ").append(Acts.pages.joinToString(", "))
    }

    /** What is true right now. */
    data class Now(
        val clock: String = "", val playing: String = "", val lists: List<String> = emptyList(), val lastList: String = "", val singers: List<String> = emptyList(),
        val shown: List<String> = emptyList(), val notes: List<String> = emptyList(), val talk: List<String> = emptyList(),
        /** Other ways the phone's speech service understood the same words. */
        val guesses: List<String> = emptyList()
    )

    /** [seen] = the looks of this request and what came back. */
    fun user(now: Now, seen: List<String>, said: String): String = buildString {
        if (now.clock.isNotBlank()) append("Now: ").append(now.clock).append('\n')
        append("Playing: ").append(now.playing.ifBlank { "nothing" }).append('\n')
        if (now.lists.isNotEmpty()) append("Playlists: ").append(now.lists.joinToString("; ")).append('\n')
        if (now.lastList.isNotBlank()) append("The list you last made or used: ").append(now.lastList).append('\n')
        if (now.singers.isNotEmpty()) append("Singers they listen to: ").append(now.singers.joinToString(", ") { it.take(30) }).append('\n')
        if (now.shown.isNotEmpty()) append("Songs last shown, in order: ").append(now.shown.joinToString("; ")).append('\n')
        if (now.notes.isNotEmpty()) append("What they told you to remember: ").append(now.notes.joinToString("; ")).append('\n')
        if (now.talk.isNotEmpty()) append("Conversation so far:\n").append(now.talk.joinToString("\n")).append('\n')
        append("LAST MESSAGE: ").append(said)
        if (now.guesses.isNotEmpty()) append("\n(spoken; the speech service also guessed: ").append(now.guesses.joinToString(" / ")).append(")")
        if (seen.isNotEmpty()) append("\n\nYou already looked:\n").append(seen.joinToString("\n")).append("\nNow act, or look once more if you must.")
    }

    // ------------------------------------------------------------------- reply

    fun read(raw: String): Reply? = runCatching {
        val o = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
        if (!o.has("actions") && !o.has("say")) return null
        val acts = if (o.optJSONArray("actions") == null) emptyList() else Acts.fromJson(o.toString()).orEmpty()
        Reply(o.optString("meant").trim(), o.optString("say").trim().take(600), acts, o.optBoolean("sure", true), o.optString("heard").trim().take(300))
    }.getOrNull()

    // ------------------------------------------------------------------ guards

    private const val E = "(?![\\p{L}\\p{N}])"
    private const val S = "(?<![\\p{L}\\p{N}])"
    private val DELETE = Regex("$S(?:و|ف)?(?:[اتن]?(?:مسح|حذف|حزف|شيل|لغي|زيل)\\p{L}*|(?:delete|remove|erase|drop)$E|تخلص من)")
    private val DONT = Regex("$S(?:لا|لاء|بلاش|ما|مت|متم|من غير ما) ?(?:لا )*[تن]?(?:مسح|حذف|شيل|لغي)|$S(?:ما|م)ت(?:مسح|حذف|شيل|لغي)\\p{L}*ش$E|don'?t (?:delete|remove)")
    private val BACK = Regex("$S(?:و)?(?:رجع|ترجع|ارجع|تراجع|الغي|غلط|مش كده|قصدي|لا|undo|wrong|back|not that)")
    private val THIS = Regex("$S(?:دي|ده|الاغنيه|الاغنيه دي|شيلها|امسحها|احذفها|this|it|song)$E")

    /** A last check on the AI: it may not delete or take back what this very message didn't ask for. */
    fun allowed(a: Act, said: String): Boolean {
        val t = AskRules.fold(said)
        val delete = DELETE.containsMatchIn(t) && !DONT.containsMatchIn(t)
        return when (a.name) {
            "playlist_delete", "delete_song", "duplicates_remove" -> delete
            // "delete one of the two lists" is not about the song that happens to be playing
            "playlist_remove" -> delete && (a.song.isNotBlank() || a.refs.isNotEmpty() || THIS.containsMatchIn(t))
            "undo" -> BACK.containsMatchIn(t)
            else -> true
        }
    }

    private val SINGER_ACTS = setOf("play", "download", "play_latest", "download_latest", "latest_info", "follow", "artist_page", "queue_next", "queue_add", "find_songs", "top_songs", "new_songs")
    // "somebody like Amr Diab", "not Tamer": the singer named is not the one wanted
    private val NOT_THEM = Regex("$S(?:زي|شبه|غير|مش|بدل|بلاش|من غير|like|similar|not|except|instead|without)$E")

    /** Known singers named in [text], as [NameGuess.person] → the name. [mine] = the singers of this library. */
    fun singersIn(text: String, mine: List<String>): Map<String, String> {
        val t = " " + DupMatch.normalize(text) + " "
        val out = LinkedHashMap<String, String>()
        for (name in ArabArtists.all.flatMap { it.names } + mine) {
            val n = DupMatch.normalize(name)
            if (n.length >= 5 && listOf(" ", " ل", " ب", " و").any { (it + n + " ") in t }) out.putIfAbsent(NameGuess.person(name), name)
        }
        return out
    }

    /** The singer this message names while the AI is about to use another one; null = no such mix-up. */
    fun mixedUp(a: Act, said: String, mine: List<String>): String? {
        if (a.artist.isBlank() || a.name !in SINGER_ACTS || NOT_THEM.containsMatchIn(AskRules.fold(said))) return null
        val named = singersIn(said, mine)
        if (named.size != 1 || NameGuess.person(a.artist) in named || singersIn(a.artist, mine).keys.any { it in named }) return null
        return named.values.first()
    }

    private val FAILED = Regex("^(?:Found nothing|Found no station|I found (?:no|nothing)|I couldn't find|That song is not in your library|You have no playlist|I don't know that|I didn't catch that)")
    /** The result (in English, before translation) of an action that came to nothing: the AI may try another way. */
    fun failed(result: String) = FAILED.containsMatchIn(result)

    /** Has a name in it, which is what speech recognition gets wrong: worth a second pair of ears. */
    fun hasName(a: Act) = a.artist.isNotBlank() || a.song.isNotBlank() || a.list.isNotBlank() || (a.name == "radio" || a.name == "quran") && a.value.isNotBlank()

    // ----------------------------------------------------------------- routing

    private val CONTEXT = Regex(
        "$S(?:ال|لل|ل|ب|و|بال|وال)?(?:ليسته|لسته|ليست|لست|لسيته|قايمه|قائمه|قوايم|قوائم|بلايليست|بلاي ليست|playlists?|lists?|ميكس|mix)$E|" +
            "$S(?:منهم|فيهم|كلهم|دول|عملتها|عملتهم|عملته|اللي (?:عملت|فات|قلت|قولت|حملت|اخترت|قبل)\\p{L}*|نفس|زيهم|غلط|قصدي|اقصد|مش كده|مستنيك|التانيه|them|those|same|wrong|i meant)"
    )
    /** The words alone would be misread: it leans on what was said or made before, or on lists. */
    fun needsContext(said: String): Boolean = CONTEXT.containsMatchIn(AskRules.fold(said))

    private val ORDER = Regex(
        "$S(?:[تا]عمل|[تا]?شغل|[تا]?حمل|[تا]?نزل|[تا]مسح|[تا]حذف|[تا]?ضيف|[تا]?حط|[تا]?شيل|[تا]?غير|[تا]ختار|[تا]?جهز|[تا]?رتب|[تا]فتح|[تا]قفل|[تا]?وقف|[تا]?كرر)(?:ي|لي|ها|هم|لنا|هالي)?$E|" +
            "^(?:can|could|will|would) you |^please "
    )
    /** "تقدر تعمل لي ميكس؟" ends with a question mark and is still an order. */
    fun wantsDoing(said: String): Boolean = ORDER.containsMatchIn(AskRules.fold(said))
}
