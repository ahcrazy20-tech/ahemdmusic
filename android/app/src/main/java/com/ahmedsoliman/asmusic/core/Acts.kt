package com.ahmedsoliman.asmusic.core

import org.json.JSONObject

/**
 * Everything "Ask Tarab" can do to the app, as a list of plain actions. They come from two
 * places: [local] knows the everyday ones from the words alone (instant, offline), and
 * [fromJson] reads what the AI planned for a sentence that asks for several things or says
 * them in a new way. [AppControl] carries them out. No Android here; tested in ActsTest.
 */
object Acts {

    data class Act(
        val name: String, val song: String = "", val artist: String = "", val list: String = "",
        val value: String = "", val on: Boolean = true, val n: Double? = null,
        /** Only for "clarify": the requests they may have meant. */
        val options: List<String> = emptyList(),
        /** Exact songs by their short names in the conversation ([AskMemory]). */
        val refs: List<String> = emptyList()
    )

    /** What the AI may ask for: name → how to use it. Anything else it makes up is dropped. */
    val KNOWN: Map<String, String> = linkedMapOf(
        "play" to "a song, an artist, or a mood (short English mood in value); n=1 for only old songs, n=2 for only new ones",
        "play_latest" to "artist: their newest release, for last/latest/newest song (آخر/أحدث اغنية); value=all for several new songs, value=album for the newest album",
        "download_latest" to "artist: download their newest song; value=album for the whole new album, value=all for several", "latest_info" to "artist: they only ask what is new, nothing plays",
        "play_songs" to "refs: exactly these songs in this order", "play_minutes" to "n: songs that fill this many minutes",
        "play_playlist" to "list",
        "play_favourites" to "",
        "similar" to "play songs like the current one",
        "play_sound" to "songs on the phone chosen by how they really sound: value calm|lively|run (a running pace)|like (sound like the current one)",
        "count_songs" to "how many songs they have: artist, or empty for all",
        "pause" to "", "resume" to "", "next" to "", "previous" to "", "restart" to "the song from its start",
        "repeat_part" to "one part over and over: value start (it starts here), end (it ends here) or off",
        "seek" to "n seconds from the start, or value=by with n seconds forward (negative = back)",
        "shuffle" to "on", "repeat" to "value one|all|off", "speed" to "n, 1 = normal",
        "volume" to "n percent, or value up|down", "karaoke" to "on (removes the singer's voice)",
        "studio" to "sing a song in the studio: the singer's voice really taken out, recording and a score; song/artist, or empty for the current one",
        "status_video" to "a short video of a song with its words, for WhatsApp status; song/artist, or empty for the current one",
        "party" to "a DJ mix: several songs of the phone joined on the beat into one long song that is saved (takes a few minutes): refs, or artist, or empty = lively songs they like; n = how many songs",
        "mash" to "one singer's voice over the music of another song: song/artist = whose voice, or empty for the current one; they pick the music on the page",
        "clip" to "watch the song's video clip: song/artist, or empty for the current one",
        "mixer" to "the volume of the drums, the bass, the singer and the rest of the band, each by itself: song/artist, or empty for the current one",
        "clean_recording" to "takes the hiss and crackle out of an old recording: song/artist, or empty for the current one",
        "chords" to "the chords and the maqam of a song, for whoever plays an instrument: song/artist, or empty for the current one",
        "story" to "makes a spoken episode about a singer's life with their songs in between, in a few minutes: artist, or empty for the singer of the current song (for a plain question about a singer use ask)",
        "skip_intro" to "jumps to where the singer comes in", "next_part" to "jumps to the next verse of a long song; value=back for the one before",
        "key" to "moves the song higher or lower without changing its speed: n half steps (negative = lower), 0 = as recorded, or value up|down",
        "steps" to "on: the speed of the song follows their walking or running",
        "queue_next" to "song/artist: plays right after this one", "queue_add" to "song/artist: plays at the end",
        "queue_save" to "list = name: saves what is in the queue now as a playlist",
        "song_info" to "who wrote, composed or arranged a song, its album, its date or what it is about: value writer|composer|arranger|album|date|meaning|all; song/artist, or empty for the current one",
        "play_credits" to "songs on the phone written, composed or arranged by a person: artist = the person, value writer|composer|arranger or empty",
        "better_copies" to "replace songs saved in weak quality with better copies",
        "like" to "on; song or empty for the current one",
        "playlist_create" to "list: an empty one", "playlist_add" to "list; refs, or song, or nothing for the current one",
        "playlist_remove" to "takes a SONG out of a list: list; refs, or song, or nothing for the current one", "playlist_rename" to "list, value = new name",
        "playlist_delete" to "the whole list: list", "playlist_merge" to "list: joins the playlists of the same name into one (nothing is lost)",
        "playlist_make" to "makes and fills a new playlist: list = short name, artist = all the singers wanted, value = mood or description, n = how many",
        "playlist_grow" to "finds well-known songs that are not on the phone and downloads them into the list: list, artist, n",
        "delete_song" to "song or empty for the current one",
        "download" to "song/artist, or empty for the current one; value may be check (look in the library first) or anyway",
        "download_songs" to "refs: downloads these, skipping the ones on the phone; list = also put them in this playlist",
        "duplicates_remove" to "extra copies of the same song on the phone", "backup" to "save a copy of the songs and lists",
        "downloads_pause" to "", "downloads_resume" to "", "downloads_clear" to "finished ones leave the list",
        "follow" to "artist, on", "artist_page" to "artist",
        "radio" to "value = station name or kind, may be empty", "quran" to "value = surah name or number, artist = reciter",
        "sleep" to "n minutes", "sleep_end" to "stop when this song ends", "sleep_off" to "",
        "eq" to "value FLAT|BASS|VOCAL|ARABIC|TREBLE|ROCK|POP|JAZZ|CLASSICAL|ELECTRONIC|HIPHOP|LOUDNESS|SPEECH",
        "setting" to "value = one of the settings below, on (or n where noted)",
        "theme" to "value dark|light|amoled|system", "language" to "value ar|en",
        "text_size" to "value up|down", "interface_size" to "value up|down",
        "open" to "value = one of the pages below",
        "remember" to "value = a short fact about them or a word of theirs, in their language", "forget" to "value",
        "undo" to "take back the last change",
        "clarify" to "only if you truly can't tell which of two things they want: value = a short question in their language, options = 2 or 3 full requests to choose from",
        "ask" to "they asked a question or just chat: nothing to do in the app"
    )

    /** On/off switches [AppControl] can flip (n = seconds or dB for the ones that say so). */
    val SETTINGS = listOf(
        "crossfade (n seconds, 0 = off)", "smart_mix", "gapless", "same_volume", "night_sound", "surround", "skip_intro", "louder (n 0-10)", "wifi_only", "night_downloads",
        "battery_saver", "moving_background", "auto_tags", "skip_owned", "auto_keep", "resume_after_call", "stop_on_swipe",
        "cover_colors", "phone_colors", "dj_voice"
    )

    /** Page → the ways people name it. */
    private val PAGES = linkedMapOf(
        "home" to listOf("الرئيسيه", "البدايه", "home"), "library" to listOf("المكتبه", "مكتبتي", "اغانيا", "library", "my songs"),
        "discover" to listOf("اكتشف", "البحث", "discover", "search"), "playlists" to listOf("القوايم", "القوائم", "قوايمي", "playlists", "lists"),
        "downloads" to listOf("التحميلات", "التنزيلات", "downloads"), "browser" to listOf("المتصفح", "browser"),
        "settings" to listOf("الاعدادات", "الضبط", "settings"), "player" to listOf("المشغل", "الكلمات", "كلمات الاغنيه", "player", "lyrics", "the lyrics"),
        "queue" to listOf("الطابور", "اللي جاي", "queue", "up next"), "settings:sound" to listOf("اعدادات الصوت", "الايكولايزر", "sound settings", "equalizer"),
        "settings:look" to listOf("المظهر", "شكل البرنامج", "appearance"), "settings:ai" to listOf("اعدادات الذكاء", "الذكاء الاصطناعي", "ai settings"),
        "settings:downloads" to listOf("اعدادات التحميل", "download settings"), "settings:library" to listOf("النسخ الاحتياطي", "backup"),
        "settings:servers" to listOf("السيرفرات", "servers"), "settings:car" to listOf("اعدادات العربيه", "car settings"),
        "settings:stats" to listOf("الاحصائيات", "stats", "statistics"), "car" to listOf("وضع العربيه", "وضع السواقه", "car mode"),
        "studio" to listOf("الاستوديو", "استوديو طرب", "studio", "tarab studio"), "party" to listOf("الدي جي", "دي جي الحفله", "صفحه الحفله", "party dj"), "hum" to listOf("الدندنه", "صفحه الدندنه", "دندنه", "hum", "humming"),
        "guess" to listOf("خمن الاغنيه", "لعبه خمن الاغنيه", "لعبه", "guess the song", "game"),
        "mixer" to listOf("ميكسر الالات", "الميكسر", "ميكسر", "instrument mixer", "mixer"), "clean" to listOf("تنضيف التسجيلات", "احياء التسجيلات القديمه", "التسجيلات القديمه", "old recordings"),
        "chords" to listOf("الكوردات", "الاكوردات", "وضع العازفين", "صفحه العازفين", "chords"), "story" to listOf("حكايه مطرب", "حكايات المطربين", "singer stories"),
        "radio" to listOf("صفحه الراديو", "radio page"), "quran" to listOf("صفحه القران", "quran page"), "podcast" to listOf("البودكاست", "podcasts"),
        "identify" to listOf("التعرف علي الاغاني", "identify"), "wrapped" to listOf("ملخص السنه", "wrapped"), "taste" to listOf("ذوقي", "my taste"),
        "import" to listOf("استيراد قايمه", "سبوتيفاي", "import")
    )
    val pages: Set<String> get() = PAGES.keys

    /** These lose something of the person's, so nothing happens until they say yes. */
    private val ASK_FIRST = setOf("playlist_delete", "delete_song", "duplicates_remove")
    fun needsYes(a: Act) = a.name in ASK_FIRST

    // ------------------------------------------------------------------ yes / no

    // nothing else may follow a yes: "تمام، شغل كذا" is a new request, not a go-ahead
    private val YES = Regex("^(?:ا?يوه|ايوا|اه|نعم|تمام|ماشي|اكيد|متاكد|موافق|اوكي|يلا|امسح(?:ها)?|yes|yeah|yep|ok|okay|sure|do it)(?: (?:ايوه|امسح|امسحها|طبعا|متاكد|طرب|delete|delete it|sure|do it))*$")
    private val NO = Regex("^(?:لا|لاء|لا خلاص|بلاش|سيبها|الغي|no|nope|cancel|don't|dont)(?: .{0,20})?$")

    /** true = yes, false = no, null = they moved on to something else. */
    fun answer(text: String): Boolean? {
        val t = clean(text)
        return when { NO.matches(t) -> false; YES.matches(t) -> true; else -> null }
    }

    private val BYE = Regex("^(?:خلاص|شكرا|كفايه|كفايه كده|سلام|مع السلامه|بس كده|باي|bye|goodbye|thanks|thank you|that's all|stop listening)(?: (?:خلاص|شكرا|طرب|يا طرب|كده|tarab))*$")
    /** The words that end a spoken conversation. */
    fun isBye(text: String) = BYE.matches(clean(text))

    // --------------------------------------------------------------- word rules

    private const val END = "(?![\\p{L}\\p{N}])"
    private val HABIT = Regex("(?:^|(?<= ))(?:طيب|طب|ماشي|مثلا|for example|يلا|لو سمحت|من فضلك|معلش|بقي|شويه|كمان|دلوقتي|يا طرب|please|now|a bit|a little|can you|could you)(?= |$)")
    private val WANT = Regex("^(?:(?:انا )?(?:عايزك|عاوزك|عايز|عاوز|ممكن|قوله|قول له|i want you to|i want to) )+")

    private fun clean(raw: String) =
        WANT.replace(HABIT.replace(AskRules.fold(raw).replace(Regex("[.!،,؟?]+(?= |$)"), " "), " ").replace(Regex("\\s+"), " ").trim(), "").trim()

    private const val UP = "(?:ت?علي|ت?زود|ا?ت?رفع|raise|increase|turn up)"
    private const val DOWN = "(?:ت?وطي|ت?قلل|ت?خفض|نزل|تنزل|lower|decrease|turn down)"
    private const val ONV = "(?:ت?شغل|ا?ت?فتح|ت?فعل|turn on|enable|start)"
    private const val OFFV = "(?:ا?ت?قفل|ت?وقف|ت?لغي|الغي|ت?شيل|بطل|turn off|disable|stop)"
    private const val LIST = "(?:ال)?(?:قايمه|قائمه|قايمة|بلاي ليست|بلايليست|playlist)"
    private const val THIS = "(?:دي|ده|الاغنيه دي|الاغنيه|this|it|this song)"

    private const val PLAYV = "(?:ت?شغل(?:ي|لي|ها)?|سمعني|هات(?:لي)?|حط(?:لي)?|افتح(?:لي)?)"
    private const val SOUND_THING = "(?:حاجه|اغاني|اغنيه|مزيكا|موسيقي|حاجات)"
    private const val LAST = "اخر|احدث|اجدد"
    private const val WORK = "(?:ال)?(?:اغنيه|اغاني|اغنيات|حاجه|تراك|سينجل|البوم)|songs?|single|track|release|album"

    private const val WRITES = "كتب|كاتب|كتبها|مولف|الف|wrote|the writer of|writer of"
    private const val COMPOSES = "لحن|ملحن|لحنها|composed|the composer of|composer of"
    private const val ARRANGES = "وزع|موزع|وزعها|arranged|the arranger of|arranger of"
    private const val TUNES = "الحان|تلحين"

    private fun latest(kind: String, said: String): Act {
        val k = kind.removePrefix("ال")
        return Act(
            "play_latest", artist = singer(said),
            value = when { k == "بوم" || kind.endsWith("البوم") || k == "album" -> "album"; k in setOf("اغاني", "اغنيات", "songs") -> "all"; else -> "" }
        )
    }

    /** "لتامر عاشور" → "تامر عاشور", while "لطيفه" keeps the ل that is hers. */
    fun singer(said: String): String {
        val s = said.trim()
        // the exact name only: find() also accepts a known name inside a longer one
        fun known(n: String) = ArabArtists.find(n)?.names?.any { ArabArtists.key(it) == ArabArtists.key(n) } == true
        if (!s.startsWith("ل") || s.length < 4 || known(s)) return s
        val bare = s.drop(1)
        // "للهضبه" = ل + الهضبه
        return if (bare.startsWith("ل") && !known(bare)) "ا$bare" else bare
    }

    private class Rule(pattern: String, val make: (MatchResult) -> Act?) { val rx = Regex("^(?:$pattern)$") }
    private fun MatchResult.g(i: Int) = groupValues.getOrElse(i) { "" }.trim()

    private val rules = listOf(
        // volume and sound
        Rule("(?:خلي )?(?:ال)?(?:صوت|volume)(?: (?:علي|to))? (\\d{1,3})(?: ?%| في الميه)?") { Act("volume", n = it.g(1).toDouble()) },
        Rule("$UP (?:ال)?(?:صوت|the volume|volume|it)|volume up") { Act("volume", value = "up") },
        Rule("$DOWN (?:ال)?(?:صوت|the volume|volume|it)|volume down") { Act("volume", value = "down") },
        Rule("ا?كتم(?: الصوت)?|اقفل الصوت|mute") { Act("volume", n = 0.0) },
        Rule("(?:$UP|$ONV) (?:the )?(?:ال)?(?:بيز|باس|bass)") { Act("eq", value = "BASS") },
        Rule("(?:$DOWN|$OFFV) (?:the )?(?:ال)?(?:بيز|باس|bass|ايكولايزر|equalizer)") { Act("eq", value = "FLAT") },
        Rule("(?:$ONV )?(?:ال)?(?:كاريوكي|karaoke)|شيل صوت (?:المطرب|المغني|المطربه)") { Act("karaoke") },
        Rule("$OFFV (?:ال)?(?:كاريوكي|karaoke)|رجع صوت (?:المطرب|المغني|المطربه)") { Act("karaoke", on = false) },
        Rule("(?:(?:انا )?(?:عايز |عاوز )?(?:ا?غني(?:ها)?|اسجل(?:ها)? بصوتي)|سجل(?:ي|لي)? صوتي)(?: معاك| بصوتي| $THIS)*|(?:let me )?sing (?:$THIS|along)|record my voice") { Act("studio") },
        Rule("(?:ا?عمل|هات)(?:لي|ي)? (?:لي )?(?:فيديو )?(?:حاله|ستوري|استوري|ريلز)(?: واتساب| واتس)?(?: (?:من|ب) ?$THIS)?|make a (?:status|story)(?: video)?(?: (?:from|of) $THIS)?") { Act("status_video") },
        Rule("(?:ا?عمل|هات)(?:لي|ي)? (?:لي )?(?:حفله|ميكس)(?: دي جي| حفله| للحفله)?(?: من (?:اغانيا|اغاني|اللي عندي))?|(?:make|mix) (?:me )?a party(?: mix)?") { Act("party") },
        Rule("(?:ا?عمل|هات)(?:لي|ي)? (?:لي )?(?:حفله|ميكس)(?: دي جي)? (?:من اغاني |ل)([^ ].+)") { Act("party", artist = it.g(1)) },
        Rule("(?:انا )?(?:عايز |عاوز |ممكن )?(?:ا?دندن|هدندن)(?: ?ل(?:ك|كي))?(?: (?:لحن|اغنيه|نغمه|حاجه))?(?: و(?:ا?عرفها|انت ا?عرفها|تعرفها))?|(?:let me |i'll )?hum (?:a|the) (?:tune|song)") { Act("open", value = "hum") },
        Rule("(?:ركب|حط) صوت (?:المطرب|المغني|المطربه)(?: ده| دي)? علي (?:موسيقي|مزيكا|لحن)(?: اغنيه)? (?:تاني|تانيه)") { Act("mash") },
        Rule("(?:يلا |تعالي )?(?:ا?نلعب|العب معايا|عايز العب)(?: (?:خمن|لعبه)(?: الاغنيه)?)?|let's play a game") { Act("open", value = "guess") },
        Rule("(?:$PLAYV |وريني |اتفرج علي |فرجني علي |play |watch |show me )(?:لي )?(?:the )?(?:ال)?(?:كليب|فيديو كليب|video clip|music video|clip)(?: (?:بتاع(?:ها|ه)?|of|for))?(?: ?$THIS)?") { Act("clip") },
        Rule("(?:$PLAYV |وريني |اتفرج علي |فرجني علي |play |watch |show me )(?:لي )?(?:the )?(?:كليب|فيديو كليب|music video of|clip of) (.+)") { Act("clip", song = it.g(1)) },
        Rule("(?:احكي(?:لي)?|قول(?:ي|لي)?|اعمل(?:ي|لي)?) (?:لي )?(?:حكايه|قصه|حلقه عن) (?!$THIS$)(.+)|(?:tell me |make )(?:the |a )?story (?:of|about) (.+)") { m -> Act("story", artist = singer(m.g(1).ifBlank { m.g(2) })) },
        Rule("(?:نضف|نضفلي|نقي) (?:صوت )?(?:$THIS|التسجيل(?: ده)?)|شيل (?:ال)?(?:وش|خشخشه|تشويش)(?: من $THIS)?|clean (?:$THIS|the recording)") { Act("clean_recording") },
        Rule("(?:هات(?:لي)? |وريني |طلع(?:لي)? |show me )?(?:the )?(?:ال)?(?:كوردات|اكوردات|chords)(?: (?:of ))?(?: ?$THIS)?|(?:$THIS )?(?:من )?مقام ايه(?: $THIS)?") { Act("chords") },
        Rule("(?:فوت|عدي|تخطي|اتخطي|skip)(?:لي)? (?:the )?(?:ال)?(?:مقدمه|intro|introduction)|(?:هات|روح) (?:ل)?(?:اول )?(?:ال)?(?:غنا|غني)") { Act("skip_intro") },
        Rule("(?:هات |روح (?:لل|ل)?|شغل )?(?:ال)?(?:كوبليه|كوبليهات|مقطع)(?: (?:اللي بعده|الجاي|التاني|بعده))|next verse") { Act("next_part") },
        Rule("(?:هات |روح (?:لل|ل)?|شغل )?(?:ال)?(?:كوبليه|مقطع)(?: (?:اللي قبله|اللي فات))|previous verse") { Act("next_part", value = "back") },
        Rule("(?:$UP) (?:ال)?طبقه|raise the key|higher key") { Act("key", value = "up") },
        Rule("(?:$DOWN) (?:ال)?طبقه|lower the key|lower key") { Act("key", value = "down") },
        Rule("(?:خلي )?(?:الاغنيه |المزيكا )?(?:تمشي|امشي) (?:علي|مع) (?:خطوتي|خطوتى|خطواتي|مشيتي)|follow my steps") { Act("steps") },
        // player
        Rule("(?:كرر|repeat) ?(?:$THIS)?|كررها") { Act("repeat", value = "one") },
        Rule("(?:كرر|repeat) (?:الكل|القايمه|all)") { Act("repeat", value = "all") },
        Rule("$OFFV (?:ال)?(?:تكرار|repeat)") { Act("repeat", value = "off") },
        Rule("$OFFV (?:ال)?(?:عشوائي|شفل|shuffle)") { Act("shuffle", on = false) },
        Rule("عيدها|عيد $THIS|(?:شغلها )?من الاول|restart|from the start") { Act("restart") },
        Rule("سرع(?:ها| $THIS)?|faster") { Act("speed", value = "up") },
        Rule("بط[اي](?:ها|ء| $THIS)?|slower") { Act("speed", value = "down") },
        Rule("(?:رجع |خلي )?السرعه (?:ال)?(?:عاديه|طبيعيه)|normal speed") { Act("speed", n = 1.0) },
        Rule("(قدم|رجع|forward|back|rewind) (?:(\\d{1,3}) )?(ثانيه|ثواني|ثوان|دقيقه|دقايق|دقائق|seconds?|minutes?)") {
            val each = if (it.g(3).startsWith("دق") || it.g(3).startsWith("min")) 60 else 1
            val s = (it.g(2).toIntOrNull() ?: if (each == 60) 1 else 10) * each
            Act("seek", value = "by", n = (if (it.g(1) == "قدم" || it.g(1) == "forward") s else -s).toDouble())
        },
        Rule("(?:شغل|حط|ضيف|play)(?:لي)? (.+) (?:بعد (?:دي|الاغنيه دي)|بعدها|after this(?: one| song)?|next)") { m ->
            // "شغل اللي بعدها" is just "next"
            m.g(1).takeIf { it !in setOf("اللي", "الاغنيه اللي", "the") }?.let { Act("queue_next", song = it) }
        },
        // "كم أغنية عندي", "عندي كام أغنية لعمرو دياب"
        Rule("(?:(?:انا )?عندي )?(?:كم|كام) (?:اغنيه|اغاني)(?: (?:عندي|في (?:ال)?مكتب(?:ه|تي)|علي الموبايل))?(?: (?!عندي|في |علي )(.+?))?(?: عندي)?|(?:عدد|عد) (?:اغانيا|الاغاني)(?: اللي عندي)?|how many songs(?: do i have| are (?:there|in my library))?(?: (?:by|of|from) (.+?))?(?: do i have)?") { m ->
            Act("count_songs", artist = singer(m.g(1).removePrefix("اغاني ").ifBlank { m.g(2) }))
        },
        // by how the songs sound, from what is on the phone
        Rule("$PLAYV (?:لي )?$SOUND_THING (?:ال)?(?:هاديه|هادي|هادئه|رايقه|رايق|بطيئه)|play (?:something (?:calm|quiet|chill|slow)|(?:some |my )?(?:calm|quiet|chill|slow) (?:songs|music))") { Act("play_sound", value = "calm") },
        Rule("$PLAYV (?:لي )?$SOUND_THING (?:ال)?(?:حماسيه|حماسي|فرفشه|مفرفشه|سريعه|فيها طاقه|ترقص)|play (?:something (?:lively|upbeat|energetic|fast)|(?:some |my )?(?:lively|upbeat|energetic|fast) (?:songs|music))") { Act("play_sound", value = "lively") },
        Rule("$PLAYV (?:لي )?$SOUND_THING (?:لل|ل)?(?:جري|للجري|رياضه|الجري)|play (?:something|some songs|songs|music)? ?(?:for running|to run to)") { Act("play_sound", value = "run") },
        Rule("$PLAYV (?:لي )?(?:$SOUND_THING )?(?:من )?(?:عندي|اغانيا|مكتبتي) (?:زي|شبه) $THIS|$PLAYV (?:لي )?(?:$SOUND_THING )?(?:زي|شبه) $THIS (?:من )?(?:عندي|اغانيا|مكتبتي)") { Act("play_sound", value = "like") },
        // the newest song: found by its release date, not by the word "آخر" in a title
        Rule("(?:ايه|ايه هي|ما هي|ما|قولي|قول لي|what is|what's|whats) (?:the )?(?:$LAST|latest|newest|last) (?:$WORK)s? (?:(?:نزلت|نزل|by|from|of) )?(.+)") { Act("latest_info", artist = singer(it.g(1))) },
        Rule("(?:$LAST) (?:$WORK) (.+?) (?:اسمها ايه|نزلت امتي|ايه)") { Act("latest_info", artist = singer(it.g(1))) },
        Rule("(?:ت?حمل|ت?نزل|download)(?:لي)? (?:لي )?(?:the )?(?:$LAST|latest|newest|last) ($WORK)(?: (?:نزلت|جديده|by|from|of))? (.+)") { latest(it.g(1), it.g(2)).copy(name = "download_latest") },
        Rule("(?:$PLAYV )?(?:لي )?(?:$LAST) ($WORK)(?: (?:جديده|جديد|نزلت|نزل|عملها|عمله|موجوده|عند))* (?:(?:ل|لل|من|بتاعه|بتاعت|بتاع|عند) )?(.+)") { latest(it.g(1), it.g(2)) },
        Rule("(?:$PLAYV )?(?:لي )?($WORK) (.+?) (?:الجديد|الجديده|الاخيره|الاخير|الاخرانيه|الاخراني)") { latest(it.g(1), it.g(2)) },
        Rule("(?:play |play me )?(?:the )?(?:latest|newest|last|new) ($WORK)s? (?:by|from|of|for) (.+)") { latest(it.g(1), it.g(2)) },
        Rule("(?:play |play me )?(.+?)(?:'s|s') (?:latest|newest|last|new) ($WORK)") { latest(it.g(2), it.g(1)) },
        // who made it, and what it says
        Rule("(?:مين|who) (?:(?:اللي |هو |هي |is )*)(?:$WRITES) (?:$THIS)") { Act("song_info", value = "writer") },
        Rule("(?:مين|who) (?:(?:اللي |هو |هي |is )*)(?:$COMPOSES) (?:$THIS)|(?:$THIS) (?:من )?(?:$TUNES) مين|(?:$TUNES) مين") { Act("song_info", value = "composer") },
        Rule("(?:مين|who) (?:(?:اللي |هو |هي |is )*)(?:$ARRANGES) (?:$THIS)|(?:$THIS) (?:من )?توزيع مين|توزيع مين") { Act("song_info", value = "arranger") },
        Rule("(?:$THIS) (?:من )?(?:كلمات|كتابه) مين|كلمات مين") { Act("song_info", value = "writer") },
        Rule("(?:$THIS) (?:من |في )?(?:انهي |اي )?البوم(?: ايه)?|what album is (?:this|it)(?: from| on)?") { Act("song_info", value = "album") },
        Rule("(?:$THIS) (?:نزلت|طلعت|اتعملت) (?:امتي|سنه كام)|when (?:was|did) (?:$THIS) (?:released|come out)") { Act("song_info", value = "date") },
        Rule("(?:$THIS) (?:بتتكلم|بتحكي|كلامها) (?:عن|علي) ايه|(?:ايه )?(?:معني|قصه) (?:$THIS)|(?:اشرح|فسر)(?: لي)? (?:$THIS)|(?:اشرحها|فسرها)(?: لي)?|what(?:'s| is) (?:$THIS) about|explain (?:$THIS)") { Act("song_info", value = "meaning") },
        Rule("(?:قولي |هات(?:لي)? |اديني )?(?:معلومات|تفاصيل) (?:عن )?(?:$THIS)|(?:about|info about) (?:$THIS)") { Act("song_info", value = "all") },
        Rule("(?:$PLAYV |play )(?:لي )?(?:اغاني|الاغاني|songs)(?: اللي)? (?:من )?(?:$TUNES|$COMPOSES|composed by) (.+)") { Act("play_credits", artist = it.g(1), value = "composer") },
        Rule("(?:$PLAYV |play )(?:لي )?(?:اغاني|الاغاني|songs)(?: اللي)? (?:من )?(?:كلمات|كتابه|كتبها|written by) (.+)") { Act("play_credits", artist = it.g(1), value = "writer") },
        Rule("(?:$PLAYV |play )(?:لي )?(?:اغاني|الاغاني|songs)(?: اللي)? (?:من )?(?:توزيع|وزعها|arranged by) (.+)") { Act("play_credits", artist = it.g(1), value = "arranger") },
        Rule("(?:احفظ|save) (?:ال)?(?:طابور|queue|the queue)(?: (?:في |ك|as )?(?:$LIST)?(?: (?:اسمها |باسم |called ))?(.*))?") { Act("queue_save", list = it.g(1)) },
        Rule("(?:حسن|حسني) (?:جوده |صوت )?(?:الاغاني|اغانيا)(?: الضعيفه)?|improve (?:my )?(?:songs|quality)") { Act("better_copies") },
        Rule("(?:كرر |عيد )?(?:ال)?(?:جزء|مقطع) (?:ده |دي )?(?:يبدا |بيبدا |من )هنا|كرر من هنا|(?:repeat )?(?:from here|start here)") { Act("repeat_part", value = "start") },
        Rule("(?:لحد |لغايه |لحد ما )هنا|(?:ينتهي|بينتهي|يخلص) هنا|(?:to|until|end) here") { Act("repeat_part", value = "end") },
        Rule("$OFFV (?:تكرار )?(?:ال)?(?:جزء|مقطع)|stop repeating (?:the |this )?part") { Act("repeat_part", value = "off") },
        // favourites and playlists
        Rule("(?:حطها|ضيفها|احفظها|ضيف $THIS|حط $THIS|add $THIS) (?:في |ل|لل|الي |to )?(?:ال)?(?:مفضله|my favou?rites|favou?rites)|(?:اعمل|حط) ?(?:لها )?لايك|like $THIS") { Act("like") },
        Rule("(?:شيلها|امسحها|شيل $THIS|remove $THIS) (?:من|from) (?:ال)?(?:مفضله|my favou?rites|favou?rites)|unlike(?: $THIS)?") { Act("like", on = false) },
        Rule("(?:حطها|ضيفها|ضيف $THIS|حط $THIS|add $THIS) (?:في |علي |ل|الي |to )(?:my )?$LIST (.+)") { Act("playlist_add", list = it.g(1)) },
        Rule("(?:شيلها|شيل $THIS|remove $THIS) (?:من|from) $LIST (.+)") { Act("playlist_remove", list = it.g(1)) },
        Rule("(?:ت?شغل|play)(?:لي)? (?:my )?$LIST (.+)") { Act("play_playlist", list = it.g(1)) },
        Rule("(?:ا?ت?مسح|ا?ت?حذف|delete) $LIST (.+)") { Act("playlist_delete", list = it.g(1)) },
        Rule("(?:ا?ت?مسح|ا?ت?حذف)(?:ها| $THIS)|delete $THIS") { Act("delete_song") },
        // downloads
        Rule("(?:ت?وقف|pause|stop) (?:كل )?(?:ال)?(?:تحميل|تحميلات|تنزيل|تنزيلات|downloads?|the downloads?)") { Act("downloads_pause") },
        Rule("(?:ت?كمل|resume|continue) (?:كل )?(?:ال)?(?:تحميل|تحميلات|تنزيل|تنزيلات|downloads?|the downloads?)") { Act("downloads_resume") },
        // singers, radio, Quran
        Rule("(?:الغي متابعه|بطل تتابع|unfollow) (.+)") { Act("follow", artist = it.g(1), on = false) },
        Rule("(?:ت?تابع|follow) (?:المطرب |المطربه |الفنان )?(.+)") { Act("follow", artist = it.g(1)) },
        Rule("(?:ت?شغل|ا?ت?فتح|play|open)(?:لي)? (?:ال)?(?:راديو|اذاعه|radio)(?: (.+))?") { Act("radio", value = it.g(1)) },
        Rule("(?:ت?شغل|سمعني|ا?ت?فتح|play)(?:لي)? (?:ال)?(?:قران|القران الكريم|quran)(?: (?:بصوت|بتلاوه|للشيخ|by) (.+))?") { Act("quran", artist = it.g(1)) },
        Rule("(?:ت?شغل|سمعني|ا?ت?فتح|play)(?:لي)? (?:سوره|surah|surat) (.+?)(?: (?:بصوت|بتلاوه|للشيخ|للقارئ|by) (.+))?") { Act("quran", value = it.g(1), artist = it.g(2)) },
        // look and language
        Rule("(?:خلي |شغل |غير )?(?:الوضع|الشكل|البرنامج|التطبيق)? ?(?:ال)?(غامق|داكن|ليلي|dark|dark mode)") { Act("theme", value = "dark") },
        Rule("(?:خلي |شغل |غير )?(?:الوضع|الشكل|البرنامج|التطبيق)? ?(?:ال)?(فاتح|نهاري|light mode)") { Act("theme", value = "light") },
        Rule("(?:خلي|غير|حول) (?:اللغه|البرنامج|التطبيق)(?: ل| الي)? ?(?:ال|لل)?(?:انجليزي|انجليزيه)|(?:switch to|speak) english") { Act("language", value = "en") },
        Rule("(?:خلي|غير|حول) (?:اللغه|البرنامج|التطبيق)(?: ل| الي)? ?(?:ال|لل)?(?:عربي|عربيه)|switch to arabic") { Act("language", value = "ar") },
        Rule("(?:كبر|زود) (?:ال)?(?:خط|كلام)|bigger text") { Act("text_size", value = "up") },
        Rule("(?:صغر|قلل) (?:ال)?(?:خط|كلام)|smaller text") { Act("text_size", value = "down") },
        Rule("رجعها|رجعهم|رجع(?:ها)? (?:زي ما كانت?|زي الاول|اللي عملته)|(?:الغي|تراجع عن) اللي عملته|تراجع|undo(?: that| it)?") { Act("undo") },
        Rule("(?:ا?ت?فتح|وديني|روح|هات|وريني|open|go to|show me|show)(?:لي)? (?:لي |علي |ل|the )?(?:صفحه |شاشه )?(.+?)(?: page)?") { m -> page(m.g(1))?.let { Act("open", value = it) } }
    )

    private fun page(said: String): String? {
        fun bare(s: String) = s.removePrefix("ال").removePrefix("لل")
        // the "ل" of "وديني للإعدادات" is cut off before this, and so is the one "لعبة" begins with
        return PAGES.entries.firstOrNull { (_, names) -> names.any { bare(it) == bare(said) || it == "ل$said" } }?.key
    }

    /** One plain request, or null when words alone don't settle it. */
    fun local(clause: String): Act? {
        val t = clean(clause)
        if (t.isEmpty()) return null
        for (r in rules) r.rx.matchEntire(t)?.let { m -> r.make(m)?.let { return it } }
        return when (val a = AskRules.parse(clause)) {
            is AskRules.Ask.Sleep -> Act("sleep", n = a.minutes.toDouble())
            AskRules.Ask.SleepEndOfSong -> Act("sleep_end")
            AskRules.Ask.SleepOff -> Act("sleep_off")
            AskRules.Ask.Command -> when {
                // only a bare "وقف" / "next": with more words it may be a song's name
                t.split(' ').size > 3 -> null
                else -> when (CommandWords.parse(t).kind) {
                    CommandWords.Kind.PAUSE -> Act("pause")
                    CommandWords.Kind.RESUME -> Act("resume")
                    CommandWords.Kind.NEXT -> Act("next")
                    CommandWords.Kind.PREVIOUS -> Act("previous")
                    CommandWords.Kind.FAVOURITES -> Act("play_favourites")
                    else -> null
                }
            }
            else -> null
        }
    }

    // where one request ends and the next begins; "و" only before a word that orders something
    private val JOINTS = Regex(
        "\\s*[،,;؛\\n]+\\s*(?:و(?=[\\p{L}\\p{M}]{3}))?|\\s+(?:وبعدين|وبعد كده|بعد كده|ثم|and then|then)\\s+|" +
            "\\s+and\\s+(?=(?:play|pause|stop|turn|raise|lower|download|add|open|repeat|like|follow|delete|shuffle|set|skip|mute)$END)|" +
            "\\s+و(?=(?:شغل|شغلي|شغّل|وطي|وطّي|زود|زوّد|قلل|قلّل|اقفل|وقف|وقّف|حمل|حمّل|نزل|نزّل|ضيف|ضيفها|حطها|افتح|خلي|كرر|كررها|اعمل|سرع|تابع|غير|غيّر|" +
            "امسح|احذف|الغي|شيل|رجع|اكتم|قدم|فعل|كمل|سمعني|وديني|احفظها)$END)|" +
            "\\s+و(?=(?:علي|على|علّي|ارفع)\\s+(?:ال)?(?:صوت|بيز|باس))"
    )

    fun split(sentence: String): List<String> = sentence.split(JOINTS).map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * A sentence with several requests the words alone settle: the first may be anything
     * ("شغل عمرو دياب"), the rest must be plain orders. null = leave it to the AI.
     */
    fun several(sentence: String): Pair<String, List<Act>>? {
        // "download it, but if I have it play it" is one request with a condition
        when (val a = AskRules.parse(sentence)) {
            is AskRules.Ask.SaveCurrent -> if (a.how.check) return null
            is AskRules.Ask.Download -> if (a.how.check) return null
            else -> {}
        }
        val parts = split(sentence)
        if (parts.size < 2) return null
        return parts.first() to parts.drop(1).map { local(it) ?: return null }
    }

    // ----------------------------------------------------------------- the AI

    private val REF = Regex("[SO]\\d{1,4}")

    /** The AI's plan; unknown actions are dropped. null = it didn't answer in the agreed form. */
    fun fromJson(reply: String): List<Act>? = runCatching {
        val o = JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1))
        val arr = o.getJSONArray("actions")
        (0 until arr.length()).mapNotNull { i ->
            val a = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = a.optString("do")
            if (name !in KNOWN && name !in Agent.LOOKS) return@mapNotNull null
            fun s(k: String) = if (a.isNull(k)) "" else a.optString(k).trim().take(120)
            fun all(k: String) = a.optJSONArray(k)?.let { o -> (0 until o.length()).map { o.optString(it).trim().take(80) }.filter { it.isNotEmpty() } }.orEmpty()
            // a short name put in the wrong field
            val refs = (all("refs") + listOf(s("song")).filter { REF.matches(it) }).distinct().take(40)
            val exact = when { refs.isEmpty() -> name; name == "play" -> "play_songs"; name == "download" -> "download_songs"; else -> name }
            Act(
                exact, s("song").takeUnless { REF.matches(it) }.orEmpty(), s("artist"), s("list"), s("value"),
                on = a.optBoolean("on", true), n = if (a.has("n") && !a.isNull("n")) a.optDouble("n").takeIf { !it.isNaN() } else null,
                options = all("options").take(3), refs = refs
            )
        }.take(8)
    }.getOrNull()
}
