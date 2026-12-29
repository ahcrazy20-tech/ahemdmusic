package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.AskRules.Ask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One place to ask for anything: play, download, make a playlist, sleep timer, "what is
 * this", questions about music, and every control and setting of the app ([Acts] decides
 * what was meant, [AppControl] does it). It replaces the separate voice assistant, AI search and
 * AI DJ boxes for everyday use. The conversation lives here, so closing the sheet does
 * not stop a request that is still running.
 */
object AskTarab {

    data class Msg(val mine: Boolean, val text: String, val songs: List<SearchResult> = emptyList(), val local: List<Song> = emptyList(),
        val localIds: List<String> = local.map { it.id }, val at: Long = System.currentTimeMillis())

    /** A deletion waiting for "yes": the question is the last thing said. */
    private val _waiting = MutableStateFlow<List<Acts.Act>>(emptyList())
    val waiting: StateFlow<List<Acts.Act>> = _waiting

    /** "Did you mean…?": [act] is done when it is chosen; without one the label is a request of its own. [asSaid] = also what "no" means. */
    data class Option(val label: String, val act: Acts.Act? = null, val asSaid: Boolean = false)
    private val _options = MutableStateFlow<List<Option>>(emptyList())
    val options: StateFlow<List<Option>> = _options

    /** Takes back what the last request changed, newest change first. */
    private var undo: List<() -> Unit> = emptyList()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo

    private val _chat = MutableStateFlow<List<Msg>>(emptyList())
    val chat: StateFlow<List<Msg>> = _chat
    private val _busy = MutableStateFlow<String?>(null)
    /** What it is doing right now, null when idle. */
    val busy: StateFlow<String?> = _busy

    /** What the AI made of the last message, shown before and while it is done. */
    private val _meant = MutableStateFlow("")
    val meant: StateFlow<String> = _meant

    /** Said aloud, so the written words may be wrong; with the other guesses of the phone's speech service. */
    class Voice(val guesses: List<String> = emptyList())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("ask tarab"))

    private fun say(m: Msg) {
        // two answers can end at the same time: a download that finished and a request
        _chat.update { (it + m).takeLast(60) }
        AskMemory.save(_chat.value)
    }

    /** Brings back the conversation of last time. */
    fun load(app: AsMusicApp) {
        if (loaded) return
        loaded = true
        val old = AskMemory.load(app).map { m -> m.copy(local = m.localIds.mapNotNull { app.library.song(it) }) }
        if (_chat.value.isEmpty()) _chat.value = old
    }
    private var loaded = false

    fun clear() { _chat.value = emptyList(); _waiting.value = emptyList(); _options.value = emptyList(); AskMemory.save(emptyList()) }

    /** [onReply] gets the answer as shown, for reading it aloud. False = still busy with the last one. */
    fun ask(app: AsMusicApp, text: String, voice: Voice? = null, onReply: (Msg) -> Unit = {}): Boolean {
        val q = text.trim()
        if (q.isEmpty() || _busy.value != null) return false
        load(app)
        say(Msg(true, q))
        _busy.value = "Thinking…"
        _meant.value = ""
        val began = System.currentTimeMillis()
        scope.launch {
            val reply = try {
                answer(app, q, voice)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                CrashLog.note("ask failed: ${e.javaClass.simpleName} ${e.message}")
                Msg(false, "Something went wrong.")
            } finally {
                _busy.value = null
                _meant.value = ""
            }
            CrashLog.note("ask: answered in ${System.currentTimeMillis() - began}ms")
            say(reply)
            onReply(reply)
        }
        return true
    }

    /** Orders that hold no name ("next", "louder"): safe to do from the words alone, even misheard ones. */
    private fun plain(q: String): Boolean = Acts.split(q).let { l -> l.isNotEmpty() && l.all { p -> Acts.local(p)?.let { !Agent.hasName(it) } == true } }

    private suspend fun answer(app: AsMusicApp, q: String, voice: Voice? = null): Msg {
        if (_waiting.value.isNotEmpty()) {
            val acts = _waiting.value
            _waiting.value = emptyList()
            when (Acts.answer(q)) {
                true -> return perform(app, acts, q, sure = true)
                false -> return Msg(false, "OK, I left it as it is")
                null -> {}      // they moved on, and that is not a yes
            }
        }
        if (_options.value.isNotEmpty()) {
            val opts = _options.value
            _options.value = emptyList()
            val i = NameGuess.pick(q, opts.map { it.label })
            val o = opts.getOrNull(i) ?: when (Acts.answer(q)) {
                true -> opts.first()
                false -> opts.firstOrNull { it.asSaid } ?: return Msg(false, "OK, say it again in other words")
                null -> null        // a new request
            }
            // what a word of theirs means is worth keeping, so the same question never comes twice
            val heard = opts.firstOrNull { it.asSaid }?.act?.artist.orEmpty()
            if (o?.act != null && o.act.name in ABOUT_SINGERS && heard.isNotBlank() && o.act.artist.isNotBlank()) AskMemory.learn(heard, o.act.artist)
            // asked once is enough: from here on no second question
            if (o?.act?.name == "nothing") return Msg(false, "OK, I left it as it is")
            if (o != null) return if (o.act != null) perform(app, listOf(o.act), q, asked = true) else single(app, o.label, asked = true)
        }
        // Explicit correction and a fully constrained local listening request.
        Regex("^(?:لما اقول|اذا قلت) (.{1,45}?) (?:اقصد|قصدي|اعني) (.{1,60})$").matchEntire(AskRules.fold(q))?.let {
            val heard = it.groupValues[1]
            val meant = it.groupValues[2]
            AskMemory.learn(heard, meant)
            return Msg(false, "حفظت التصحيح: $heard ← $meant")
        }
        val folded = AskRules.fold(q)
        if (Regex("^(?:شغل|شغلي|شغللي|سمعني|ابي|ابغي|حط لي)").containsMatchIn(folded) &&
            Regex("رايق|هادي|هادئ|روقان").containsMatchIn(folded) && folded.contains("تسعين") &&
            Regex("بلاش|من غير|بدون|استبعد|ما ابي").containsMatchIn(folded) && folded.contains("اسبوع") &&
            !Regex("حذف|امسح|نزل|حمل|الغ|غير التسعين").containsMatchIn(folded)) {
            val timer = if (Regex("اقفل|وقف|طفي|سكر").containsMatchIn(folded)) AskRules.minutes(folded) else null
            val picks = withContext(Dispatchers.Default) {
                val cutoff = System.currentTimeMillis() - 7L * 86400000L
                val recent = PlayHistory.all().filter { it.at >= cutoff }.map { TasteModel.songKey(it.title, it.artist) }.toSet()
                val moods = SongSense.moods()
                val candidates = app.library.songs.value.filter { song ->
                    val year = app.library.tag(song.id, "year")?.take(4)?.toIntOrNull() ?: 0
                    year in 1990..1999 && TasteModel.songKey(song.title, song.artist) !in recent &&
                        (moods[song.id] == SoundSense.Mood.CALM || Smart.CALM.any { word -> song.title.contains(word, true) })
                }
                TasteModel.spread(candidates.shuffled(), 40) { it.artist }
            }
            if (picks.isEmpty()) return Msg(false, "ملقيتش في مكتبتك أغاني هادية من التسعينات بسنة معروفة خارج آخر ٧ أيام.")
            app.player.play(picks, 0)
            if (timer != null) app.player.startSleepTimer(timer)
            return Msg(false, "شغلت ${picks.size} من مكتبتك، من غير اللي سمعته آخر ٧ أيام." +
                (timer?.let { " مؤقت النوم: $it دقيقة." } ?: ""))
        }
        // spoken, with a name in it: the AI puts it right first, and only then is it done
        if (voice != null && app.ai.isConfigured() && !plain(q)) return decide(app, q) ?: agent(app, q, voice = voice)
        // it leans on the conversation or on their lists: the words alone would be misread
        if (app.ai.isConfigured() && Agent.needsContext(q)) {
            Acts.local(q)?.takeIf { settled(app, it) }?.let { return perform(app, listOf(it), q) }
            return agent(app, q)
        }
        // several plain requests in one sentence: no AI needed
        Acts.several(q)?.let { (first, rest) ->
            val head = Acts.local(first)
            if (head != null) return perform(app, listOf(head) + rest, q)
            val before = undo
            val m = single(app, first)
            // a question first ("delete it?") must be answered before anything else happens
            return if (_waiting.value.isNotEmpty() || _options.value.isNotEmpty()) m else merge(m, perform(app, rest, q, keepUndo = undo !== before))
        }
        return single(app, q)
    }

    /** A plain order about a playlist that is really there. */
    private fun settled(app: AsMusicApp, a: Acts.Act) = a.list.isBlank() || AppControl.findList(app.library, a.list) != null

    /** [ai] = false: the AI was already asked and didn't answer, so the words alone decide. */
    private suspend fun single(app: AsMusicApp, q: String, ai: Boolean = true, asked: Boolean = false): Msg {
        val now = app.player.current.value
        fun mixed(how: AskRules.How = AskRules.How()) = ai && !how.check && app.ai.isConfigured() && Acts.split(q).size > 1
        Acts.local(q)?.let { return if (mixed()) agent(app, q, asked) else perform(app, listOf(it), q, asked = asked) }
        return when (val a = AskRules.parse(q)) {
            Ask.WhatIsThis ->
                if (now == null) Msg(false, "Nothing playing")
                else Msg(false, "This is \"${now.title}\" by ${now.artist}")
            // more than one request in it: only the AI can tell them apart
            is Ask.SaveCurrent -> if (mixed(a.how)) agent(app, q) else saveCurrent(app, a.how)
            is Ask.Download -> if (mixed(a.how)) agent(app, q) else download(app, a.query, a.how)
            is Ask.MakePlaylist -> if (ai && app.ai.isConfigured()) agent(app, q, asked) else {
                // only singers named: their own songs, and nothing guessed
                val named = ListPick.asked(a.request)
                val sure = named.isNotEmpty() && withContext(Dispatchers.IO) { val mine = Ears.singers(app); named.all { NameGuess.known(it, mine) } }
                if (sure) buildList(app, Acts.Act("playlist_make", artist = named.joinToString("، ") { ArabArtists.shown(it) }), q)
                else makePlaylist(app, a.request)
            }
            Ask.MyTaste -> {
                _busy.value = "Reading your taste…"
                Msg(false, withContext(Dispatchers.IO) { AiBrain.tasteSummary(app.ai) })
            }
            Ask.Similar -> if (mixed()) agent(app, q) else similar(app)
            is Ask.Question -> if (ai && app.ai.isConfigured() && Agent.wantsDoing(q)) agent(app, q, asked) else question(app, a.text)
            else -> {
                val local = CommandWords.parse(q)
                // a song they own needs no AI and no internet
                val search = local.kind == CommandWords.Kind.SEARCH
                val fits = if (search) withContext(Dispatchers.IO) { VoiceAssistant.ownedAll(app, local.query) } else emptyList()
                val mine = fits.firstOrNull()
                if (fits.size > 1 && !asked) {
                    _options.value = fits.take(3).map { Option("${it.title} · ${it.artist}", Acts.Act("play_owned", value = it.id)) }
                    Msg(false, tr("You have more than one song with this name. Which one?") + "\n" + fits.take(3).joinToString("\n") { it.artist })
                } else if (mine != null) {
                    VoiceAssistant.playOwned(app, mine)
                    Msg(false, "Playing \"${mine.title}\" from your library")
                } else if (search && ai && !mixed() && withContext(Dispatchers.IO) { singer(app, local.query) }) {
                    // only a singer's name: that needs no AI either
                    perform(app, listOf(Acts.Act("play", artist = local.query)), q, asked = asked)
                } else if (ai) (if (mixed()) null else decide(app, q)) ?: agent(app, q, asked)
                else { _busy.value = "Searching…"; command(app, local) }
            }
        }
    }

    /** A singer they have, a well-known one, or one letter away from either. */
    private fun singer(app: AsMusicApp, name: String): Boolean {
        val mine = Ears.singers(app)
        return NameGuess.known(name, mine) || NameGuess.near(name, mine, most = 1) != null
    }

    /** Google's decision model picks one of our plain actions. null = it needs the writing AI. */
    private suspend fun decide(app: AsMusicApp, q: String): Msg? {
        if (!Decide.worthAsking(q)) return null
        val now = app.player.current.value
        val act = withContext(Dispatchers.IO) {
            app.ai.decide(Decide.body(q, now?.let { "${it.title} by ${it.artist}" }.orEmpty()))
        }?.act ?: return null
        return if (act.name == "ask") question(app, q) else perform(app, listOf(act), q)
    }

    /**
     * The AI works out what was meant, looks things up when it has to, and acts; see [Agent].
     * Without an answer from it the words decide, unless they need the conversation.
     */
    private suspend fun agent(app: AsMusicApp, q: String, asked: Boolean = false, voice: Voice? = null): Msg {
        if (!app.ai.isConfigured()) return single(app, q, ai = false, asked = asked)
        val seen = ArrayList<String>()
        var nudged = false
        var doubted = false
        var failed: Msg? = null
        val mine = withContext(Dispatchers.Default) { Ears.singers(app) }
        // when the words alone make sense there is less reason to wait for a slow model
        val clear = Agent.singersIn(q, mine).size == 1
        val deadline = System.currentTimeMillis() + 28_000
        suspend fun think(strong: Boolean): Agent.Reply? {
            val left = deadline - System.currentTimeMillis()
            if (left < 2_500) return null
            val now = situation(app).copy(guesses = voice?.guesses.orEmpty())
            return withContext(Dispatchers.IO) {
                app.ai.reason(Agent.system(), Agent.user(now, seen, q), minOf(left, if (strong) 6_000L else if (clear) 7_000L else 12_000L), strong)
            }?.let { Agent.read(it) }
        }
        for (round in 1..Agent.ROUNDS) {
            _busy.value = if (round == 1) "Thinking…" else if (failed != null) "Trying another way…" else "Looking around in your music…"
            var r = think(strong = false) ?: break
            if (!r.sure && !doubted) {
                // the small model is in doubt: worth one of the few answers of a strong one
                doubted = true
                _busy.value = "Making sure I got it right…"
                think(strong = true)?.let { r = it }
            }
            _meant.value = r.meant
            CrashLog.note("ask: round $round, ${r.acts.joinToString { it.name }.ifEmpty { "words" }}${if (r.sure) "" else ", unsure"}")
            val acts = r.acts.filter { Agent.allowed(it, q) }.map { a ->
                // the AI may not replace the singer they named
                Agent.mixedUp(a, q, mine)?.let { CrashLog.note("ask: singer put right"); a.copy(artist = it) } ?: a
            }
            val looks = acts.filter { it.name in Agent.LOOKS }
            if (looks.isNotEmpty() && round < Agent.ROUNDS) {
                // all at once, and one that hangs is left behind
                val answers = looks.take(4).map { l -> l to scope.async(Dispatchers.IO) { AgentTools.look(app, l) } }
                for ((l, d) in answers) {
                    val asks = listOf(l.artist, l.song, l.list, l.value).filter { it.isNotBlank() }.joinToString(", ")
                    seen.add("${l.name}($asks) = " + (withTimeoutOrNull(8_000) { d.await() } ?: "no answer in time"))
                }
                continue
            }
            val doing = acts.filter { it.name !in Agent.LOOKS }
            val real = doing.filter { it.name != "ask" }
            if (!r.sure && r.say.isNotBlank() && real.none { it.name == "clarify" }) return Msg(false, r.say)
            if (real.isNotEmpty()) {
                val done = perform(app, real, r.meant.ifBlank { q }, asked = asked)
                if (real.size == 1 && !asked && Agent.failed(done.text) && _options.value.isEmpty()) {
                    // it came to nothing: the AI hears about it and tries another way
                    failed = done
                    seen.add("You already did ${real[0].name}(${listOf(real[0].artist, real[0].song, real[0].list, real[0].value).filter { it.isNotBlank() }.joinToString(", ")}) and the app answered: ${done.text}")
                    _busy.value = "Trying another way…"
                    continue
                }
                // after a plain order the AI only repeats what the app says anyway
                return if (r.say.isBlank() || (real.size == 1 && seen.isEmpty()) || _waiting.value.isNotEmpty() || _options.value.isNotEmpty()) done else merge(Msg(false, r.say), done)
            }
            if (doing.isNotEmpty()) return question(app, r.meant.ifBlank { q }, seen)
            if (r.acts.isNotEmpty() && r.say.isBlank()) return Msg(false, "I didn't get what you want. Say it again in other words")
            if (r.say.isNotBlank()) {
                // words instead of deeds: once more, with a reminder
                if (r.sure && !nudged && Agent.wantsDoing(q)) { nudged = true; seen.add("You only answered in words. They want it done: send the actions, or clarify."); continue }
                return Msg(false, r.say)
            }
            break
        }
        failed?.let { return it }
        if (Agent.needsContext(q)) return Msg(false, "The AI didn't answer. Try again in a moment.")
        return single(app, q, ai = false, asked = asked)
    }

    /** What the AI has to know to understand the next sentence. */
    private fun situation(app: AsMusicApp): Agent.Now {
        val lib = app.library
        val now = app.player.current.value
        val lists = lib.playlists.value
        val last = AskMemory.lastList?.let { lib.playlist(it) }
        val shown = _chat.value.lastOrNull { !it.mine && (it.local.isNotEmpty() || it.songs.isNotEmpty()) }
        return Agent.Now(
            clock = java.text.SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", java.util.Locale.US).format(java.util.Date()),
            playing = now?.let { "${it.title.take(80)} by ${it.artist}" }.orEmpty(),
            // the newest are the ones being talked about
            lists = (listOfNotNull(last) + lists.asReversed()).distinctBy { it.id }.take(20).map { "${AskMemory.ref(it)} \"${it.name.take(40)}\" (${it.songIds.size} songs)" },
            lastList = last?.let { AskMemory.ref(it) }.orEmpty(),
            singers = Ears.singers(app).take(25),
            shown = shown?.let { m -> m.local.map { "${AskMemory.ref(it)} ${it.title.take(50)}" } + m.songs.map { "${AskMemory.ref(it)} ${it.title.take(50)}" } }.orEmpty(),
            notes = AskMemory.notes.value, talk = history(12)
        )
    }

    private suspend fun command(app: AsMusicApp, c: CommandWords.Command): Msg =
        Msg(false, withContext(Dispatchers.IO) { VoiceAssistant.execute(app, c) { block -> scope.launch { block() } } })

    /** Carries out [acts] in order. Deletions wait for a yes unless [sure]. */
    private suspend fun perform(app: AsMusicApp, acts: List<Acts.Act>, q: String, sure: Boolean = false, keepUndo: Boolean = false, asked: Boolean = false): Msg {
        val undos = ArrayList<() -> Unit>()
        _busy.value = "Doing it…"
        if (keepUndo) undos.addAll(undo)
        val later = ArrayList<Acts.Act>()
        val questions = ArrayList<String>()
        var out: Msg? = null
        for (said in acts) {
            if (said.name == "clarify") {
                if (asked || said.options.size < 2 || acts.size > 1) continue
                _options.value = said.options.map { Option(it) }
                out = merge(out, Msg(false, said.value.ifBlank { tr("Which one do you mean?") } + "\n" + said.options.joinToString("\n")))
                continue
            }
            val a = if (asked) said else when (val g = heardName(app, said)) {
                null -> said
                else -> if (g.fixed != null) said.copy(artist = g.fixed) else {
                    _options.value = g.ask.map { Option(it, said.copy(artist = it)) } + Option(said.artist, said, asSaid = true)
                    out = merge(out, Msg(false, if (g.ask.size > 1) "Did you mean \"${g.ask[0]}\" or \"${g.ask[1]}\"?" else "Did you mean \"${g.ask[0]}\"?"))
                    continue
                }
            }
            if (a.name == "undo") {
                val had = undo.isNotEmpty()
                takeBack()
                out = merge(out, Msg(false, if (had) "Put it back as it was" else "There is nothing to take back"))
                continue
            }
            if (!sure && Acts.needsYes(a)) {
                // nothing to delete: fall through and let the action say so
                val ask = AppControl.question(app, a)
                if (ask != null) { later.add(a); questions.add(ask); continue }
            }
            val step = AppControl.run(app, a)
            step?.undo?.let { undos.add(it) }
            out = merge(out, if (step != null) Msg(false, step.text, local = step.local) else music(app, a, q))
        }
        // "next" or "what is this" doesn't use up the undo of the change before it
        if (undos.isNotEmpty()) { undo = undos; _canUndo.value = true }
        if (later.isNotEmpty()) {
            _waiting.value = later
            questions.forEach { out = merge(out, Msg(false, it)) }
        }
        return out ?: Msg(false, "I didn't catch that")
    }

    /** A singer's name that was probably misheard, or null when it is fine. */
    private suspend fun heardName(app: AsMusicApp, a: Acts.Act): NameGuess.Guess? =
        if (a.artist.isBlank() || a.name !in ABOUT_SINGERS) null
        else when (val meant = NameGuess.learned(a.artist, AskMemory.notes.value)?.takeIf { !NameGuess.known(a.artist, emptyList()) }) {
            null -> withContext(Dispatchers.IO) { NameGuess.near(a.artist, Ears.singers(app)) }
            a.artist -> null
            else -> NameGuess.Guess(fixed = meant)
        }

    private val ABOUT_SINGERS = setOf("play", "download", "play_latest", "download_latest", "latest_info", "follow", "artist_page", "queue_next", "queue_add")

    /** The actions that find music. */
    private suspend fun music(app: AsMusicApp, a: Acts.Act, q: String): Msg {
        val what = "${a.artist} ${a.song}".trim()
        return when (a.name) {
            "play" -> {
                _busy.value = "Searching…"
                command(app, CommandWords.Command(
                    if (a.song.isNotBlank()) CommandWords.Kind.SEARCH else CommandWords.Kind.PLAY,
                    mood = a.value, artist = a.artist, era = when (a.n?.toInt()) { 1 -> "old"; 2 -> "new"; else -> "" },
                    query = what.ifBlank { a.value }, heard = q
                ))
            }
            "play_owned" -> app.library.song(a.value)?.let { VoiceAssistant.playOwned(app, it); Msg(false, "Playing \"${it.title}\" from your library") }
                ?: Msg(false, "I didn't catch that")
            "download" -> {
                val how = AskRules.How(check = a.value == "check", play = a.value == "check", anyway = a.value == "anyway")
                val now = app.player.current.value
                val it = what.isBlank() || (now != null && app.player.streaming.value && LibraryFind.find(what, listOf(now), { s -> s.title }, { s -> s.artist }) != null)
                if (it) saveCurrent(app, how) else download(app, what, how)
            }
            "play_latest", "download_latest", "latest_info" -> latest(app, a)
            "playlist_make" -> buildList(app, a, q)
            "playlist_grow" -> grow(app, a)
            "play_songs" -> playExact(app, a.refs)
            "download_songs" -> {
                val away = a.refs.mapNotNull { AskMemory.online(it) }
                val pl = if (a.list.isBlank()) null else AppControl.findList(app.library, a.list) ?: app.library.createPlaylist(a.list)
                pl?.let { AskMemory.lastList = it.id }
                val here = withContext(Dispatchers.IO) { a.refs.mapNotNull { AskMemory.song(app.library, it) } + away.mapNotNull { app.downloads.ownedCopy(it.title, it.artist) } }
                if (pl != null) here.forEach { app.library.addToPlaylist(it, pl) }
                val need = withContext(Dispatchers.IO) { away.filter { app.downloads.ownedCopy(it.title, it.artist) == null } }
                fetch(app, need, pl?.id)
                if (need.isEmpty()) Msg(false, "They are all in your library already")
                else Msg(false, tr("Downloading ${need.size} songs") + if (here.isEmpty()) "" else "\n" + tr("${here.size} are in your library already"))
            }
            "similar" -> similar(app)
            "song_info" -> info(app, a)
            "play_credits" -> credits(app, a)
            else -> Msg(false, "I didn't catch that")
        }
    }

    /** Who made a song, or what it says. */
    private suspend fun info(app: AsMusicApp, a: Acts.Act): Msg {
        val s = withContext(Dispatchers.IO) { AgentTools.about(app, a) } ?: return Msg(false, "Nothing playing")
        if (a.value == "meaning") {
            if (!app.ai.isConfigured()) return Msg(false, "Add a free AI key in Settings > AI and I'll explain it")
            _busy.value = "Reading the words…"
            return Msg(false, withContext(Dispatchers.IO) { SongFacts.meaning(app, s) } ?: tr("I couldn't read the words of this song, so I can't explain it"))
        }
        _busy.value = "Looking up who made this song…"
        val playing = app.player.current.value?.id == s.id
        val f = withContext(Dispatchers.IO) { SongFacts.of(s, if (playing) app.player.duration.value else 0L) }
            ?: return Msg(false, "I found nothing about \"${s.title}\"")
        fun people(r: Credits.Role) = f.sheet.people[r]?.joinToString("، ") { it.show(Tr.arabic) }?.let { "${tr(r.label)}: $it" }
        fun fact(label: String, v: String) = v.ifEmpty { null }?.let { "${tr(label)}: $it" }
        val everything = Credits.Role.entries.mapNotNull { people(it) } + listOfNotNull(fact("Album", f.sheet.album), fact("Released", f.sheet.date), fact("Label", f.sheet.label))
        val asked = when (a.value) {
            "writer" -> people(Credits.Role.WRITER)
            "composer" -> people(Credits.Role.COMPOSER)
            "arranger" -> people(Credits.Role.ARRANGER)
            "album" -> fact("Album", f.sheet.album)
            "date" -> fact("Released", f.sheet.date)
            else -> everything.joinToString("\n")
        }
        val name = "♪ ${s.title}"
        return Msg(false, if (asked != null) "$name\n$asked" else (listOf(name, tr("I couldn't find that, but here is what I know:")) + everything).joinToString("\n"))
    }

    /** Songs on the phone by their composer, lyricist or arranger. */
    private suspend fun credits(app: AsMusicApp, a: Acts.Act): Msg {
        val who = a.artist.trim()
        if (who.isEmpty()) return Msg(false, "Whose songs?")
        val role = when (a.value) { "writer" -> Credits.Role.WRITER; "composer" -> Credits.Role.COMPOSER; "arranger" -> Credits.Role.ARRANGER; else -> null }
        val all = app.library.songs.value
        val hits = withContext(Dispatchers.IO) { SongFacts.by(who, all, role) }
        val unread = withContext(Dispatchers.IO) { all.count { SongFacts.cached(it.title, it.artist) == null } }
        if (hits.isEmpty()) {
            if (unread > all.size / 10) { SongFacts.learnAll(all); return Msg(false, "I don't know yet who made most of your songs. I'm reading about them now, ask me again in a while") }
            return Msg(false, "I found no songs of \"$who\" on your phone")
        }
        val plays = app.library.playCounts.value
        val list = hits.sortedByDescending { plays[it.id] ?: 0 }
        app.player.play(list, 0)
        return Msg(false, "Playing ${list.size} songs", local = list.take(6))
    }

    /** The newest song or album of a singer, by release date; heard and downloaded from the usual servers. */
    private suspend fun latest(app: AsMusicApp, a: Acts.Act): Msg {
        val who = a.artist.ifBlank { app.player.current.value?.artist.orEmpty() }
        if (who.isBlank()) return Msg(false, "Which singer?")
        _busy.value = "Looking up the newest songs…"
        val drops = withContext(Dispatchers.IO) { Catalog.newest(who) }
        if (a.name == "latest_info") {
            if (drops.isEmpty()) return Msg(false, "I couldn't find out what's new right now")
            return Msg(false, tr("The newest songs:") + "\n" + drops.take(4).joinToString("\n") { "♪ ${it.shortTitle} · ${it.artist} (${it.day})" })
        }
        if (drops.isEmpty()) {
            // nobody knows the date, so say so instead of passing off a guess as the newest
            val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            val hits = withContext(Dispatchers.IO) { SearchEngine.search("$who اغنية جديدة $year", budgetSec = 12) }
            if (hits.isEmpty()) return Msg(false, "Found nothing for \"$who\"")
            return Msg(false, "I couldn't check the release dates, but these look new. Tap the one you want:", songs = hits.take(5))
        }
        if (a.name != "latest_info" && a.value.isNotEmpty()) {
            val set = if (a.value == "album") Newest.album(drops) else drops.take(12)
            if (set.isEmpty()) return Msg(false, "I found no new album, only single songs")
            if (a.name == "download_latest") {
                val need = withContext(Dispatchers.IO) { set.filter { app.downloads.ownedCopy(it.shortTitle, it.artist) == null } }
                if (need.isEmpty()) return Msg(false, "They are all in your library already")
                fetch(app, with(AgentTools) { need.map { it.track().asResult() } }, null)
                return Msg(false, "Downloading ${need.size} songs")
            }
            com.ahmedsoliman.asmusic.ui.AlbumPageStore.listen(app, set.map { it.track() }, 0)
            return if (a.value == "album") Msg(false, "Playing the newest album: \"${set.first().album}\" (${set.first().day})")
            else Msg(false, "Playing the newest songs of ${set.first().artist}")
        }
        // a song just out may not be on the servers yet: take the newest one that is
        for ((i, d) in drops.take(4).withIndex()) {
            val mine = withContext(Dispatchers.IO) { app.downloads.ownedCopy(d.shortTitle, d.artist) }
            val r = if (mine != null) null else withContext(Dispatchers.IO) { Catalog.toPlayable(d.track(), 10) } ?: continue
            val about = if (i == 0) "The newest: \"${d.shortTitle}\" (${d.day})" else "The newest I could find to play: \"${d.shortTitle}\" (${d.day})"
            if (a.name == "download_latest") {
                if (mine != null) return Msg(false, "You already have the newest: \"${mine.title}\"", local = listOf(mine))
                withContext(Dispatchers.IO) { app.downloads.enqueue(r!!) }
                return Msg(false, tr(about) + "\n" + tr("Downloading it"))
            }
            if (mine != null) VoiceAssistant.playOwned(app, mine)
            else { app.player.setRadioMode(true); app.player.playOnline(listOf(r!!), 0) }
            return Msg(false, about)
        }
        return Msg(false, "The newest is \"${drops.first().shortTitle}\" (${drops.first().day}), but I couldn't find it on the servers yet")
    }

    /** The undo button and "رجّعها". */
    fun takeBack() {
        val all = undo
        undo = emptyList()
        _canUndo.value = false
        all.asReversed().forEach { u -> runCatching { u() }.onFailure { CrashLog.note("undo failed: ${it.javaClass.simpleName}") } }
    }

    private fun merge(a: Msg?, b: Msg): Msg =
        if (a == null) b else Msg(false, tr(a.text) + "\n" + tr(b.text), (a.songs + b.songs).take(6), (a.local + b.local).take(6))

    /** Songs by their short names, in the order given. */
    private fun playExact(app: AsMusicApp, refs: List<String>): Msg {
        val here = refs.mapNotNull { AskMemory.song(app.library, it) }
        val away = refs.mapNotNull { AskMemory.online(it) }
        if (here.isEmpty() && away.isEmpty()) return Msg(false, "I didn't catch that")
        if (away.isEmpty()) {
            app.player.play(here, 0)
            return Msg(false, if (here.size == 1) "Playing \"${here[0].title}\" from your library" else "Playing ${here.size} songs", local = if (here.size == 1) emptyList() else here.take(6))
        }
        if (here.isEmpty() && away.all { it.vid.isNotBlank() || it.directUrl != null }) app.player.playOnline(away, 0)
        else com.ahmedsoliman.asmusic.ui.AlbumPageStore.listen(
            app, refs.mapNotNull { r -> AskMemory.song(app.library, r)?.let { Catalog.Track(it.title, it.artist) } ?: AskMemory.online(r)?.let { Catalog.Track(it.title, it.artist, cover = it.thumbnail, durationSec = it.durationSec) } }, 0
        )
        return Msg(false, if (refs.size == 1) "Playing \"${away[0].title}\"" else "Playing ${refs.size} songs")
    }

    /** A playlist from the singers and the mood that were asked for, out of the songs on the phone. */
    private suspend fun buildList(app: AsMusicApp, a: Acts.Act, q: String): Msg {
        val singers = ListPick.singers(a.artist)
        if (singers.isEmpty()) return makePlaylist(app, a.value.ifBlank { q }, a.list)
        _busy.value = "Choosing from your library…"
        val want = (a.n?.toInt() ?: 20).coerceIn(3, 60)
        val songs = withContext(Dispatchers.IO) { AgentTools.pick(app, singers, a.value, want) }
        val name = a.list.takeUnless { Regex("P\\d+").matches(it) }.orEmpty().ifBlank { (listOf(a.value) + singers).filter { it.isNotBlank() }.joinToString(" · ").take(40) }
        val more = Option(tr("Yes, download more for it"), Acts.Act("playlist_grow", artist = singers.joinToString("، "), n = (want - songs.size).coerceIn(5, 15).toDouble()))
        val pl = listFor(app, name)
        app.library.setPlaylistSongs(pl, songs.map { it.id })
        AskMemory.lastList = pl.id
        undo = listOf({ app.library.deletePlaylist(pl) }); _canUndo.value = true
        if (songs.size >= want * 2 / 3) return Msg(false, "\"${pl.name}\" created with ${songs.size} songs", local = songs.take(6))
        _options.value = listOf(more, Option(tr("No, that's enough"), Acts.Act("nothing"), asSaid = true))
        return Msg(false, tr("\"${pl.name}\" created with ${songs.size} songs") + "\n" + tr("Shall I download well-known songs of theirs that you don't have?"), local = songs.take(6))
    }

    /** A new playlist; a name that is taken gets a number, so there are never two alike. */
    private fun listFor(app: AsMusicApp, name: String): Playlist {
        var n = name
        var i = 2
        while (AppControl.sameName(app.library, n).any { it.songIds.isNotEmpty() }) n = "$name ${i++}"
        return AppControl.sameName(app.library, n).firstOrNull() ?: app.library.createPlaylist(n)
    }

    /** Well-known songs that aren't on the phone, downloaded into the playlist. */
    private suspend fun grow(app: AsMusicApp, a: Acts.Act): Msg {
        val lib = app.library
        val pl = (if (a.list.isBlank()) AskMemory.lastList?.let { lib.playlist(it) } else AppControl.findList(lib, a.list)) ?: return Msg(false, "Which playlist?")
        AskMemory.lastList = pl.id
        _busy.value = "Looking for tracks you don't own…"
        val want = (a.n?.toInt() ?: 10).coerceIn(1, 30)
        val need = withContext(Dispatchers.IO) {
            // nobody named: the singers the list is made of
            val singers = ListPick.singers(a.artist).ifEmpty {
                lib.songsOf(pl).filter { !DupMatch.isWeakArtist(it.artist) }.groupBy { it.artist }.entries.sortedByDescending { it.value.size }.take(4).map { it.key }
            }
            val missing = singers.map { s -> AgentTools.top(s, 25).filter { app.downloads.ownedCopy(it.title, it.artist) == null } }
            with(AgentTools) { ListPick.turns(missing, want) { DupMatch.normalize(it.title) }.map { it.asResult() } }
        }
        if (need.isEmpty()) return Msg(false, "All the well-known songs for \"${pl.name}\" are on your phone already")
        fetch(app, need, pl.id)
        return Msg(false, "Downloading ${need.size} songs you don't have into \"${pl.name}\"", songs = need.take(5))
    }

    /** Finds each song on the servers and downloads it, in the background; says so at the end if some weren't there. */
    fun fetch(app: AsMusicApp, songs: List<SearchResult>, listId: String?) {
        if (songs.isEmpty()) return
        scope.launch {
            val lost = withContext(Dispatchers.IO) {
                songs.filter { s ->
                    val r = if (s.vid.isNotBlank() || s.directUrl != null) s
                    else runCatching { Catalog.toPlayable(Catalog.Track(s.title, s.artist, cover = s.thumbnail, durationSec = s.durationSec), 12) }.getOrNull()
                    if (r != null) app.downloads.enqueue(r, playlistId = listId)
                    r == null
                }
            }
            if (lost.isNotEmpty()) say(Msg(false, tr("I couldn't find these on the servers:") + "\n" + lost.take(8).joinToString("\n") { it.title }))
        }
    }

    private suspend fun makePlaylist(app: AsMusicApp, request: String, name: String = ""): Msg {
        val r = withContext(Dispatchers.IO) {
            AiPlaylist.build(request, app.library, app.ai, app.downloads, fillGaps = false, wanted = name) { _busy.value = it }
        }
        val made = app.library.playlists.value.lastOrNull { it.name == r.name }
        if (made != null) { AskMemory.lastList = made.id; undo = listOf({ app.library.deletePlaylist(made) }); _canUndo.value = true }
        return Msg(false, r.note, local = made?.let { app.library.songsOf(it).take(6) }.orEmpty())
    }

    private suspend fun similar(app: AsMusicApp): Msg {
        val now = app.player.current.value ?: return Msg(false, "Nothing playing")
        _busy.value = "Finding songs like \"${now.title.take(40)}\"…"
        val found = withContext(Dispatchers.IO) {
            val seed = SearchResult(vid = "", title = now.title, artist = now.artist)
            val picks = runCatching { AiBrain.radioPicks(seed, app.library, app.ai, emptySet()) }.getOrDefault(emptyList())
            picks.ifEmpty { SearchEngine.search("${now.artist} ${now.title}", budgetSec = 10) }
        }.filter { DupMatch.normalize(it.title) != DupMatch.normalize(now.title) }
        if (found.isEmpty()) return Msg(false, "Nothing found online right now")
        app.player.setRadioMode(true)
        app.player.playOnline(found, 0)
        return Msg(false, "Playing songs like it", songs = found.take(5))
    }

    /** "Download it": it = the song playing now. */
    private suspend fun saveCurrent(app: AsMusicApp, how: AskRules.How): Msg {
        val p = app.player
        val now = p.current.value ?: return Msg(false, "Nothing playing")
        if (!p.streaming.value) return Msg(false, "It is already in your library")
        val mine = if (how.anyway) null else ownedCopy(app, now.title, now.artist, how)
        if (mine != null) return alreadyThere(app, mine, how)
        return when {
            !p.saveCurrentStream(app.downloads, force = how.anyway) -> Msg(false, "This one can't be downloaded")
            how.check -> Msg(false, "It is not in your library. Downloading \"${now.title}\"")
            else -> Msg(false, "Downloading \"${now.title}\"")
        }
    }

    private suspend fun download(app: AsMusicApp, query: String, how: AskRules.How): Msg {
        if (!how.anyway) withContext(Dispatchers.IO) { VoiceAssistant.owned(app, query) }?.let { return alreadyThere(app, it, how) }
        _busy.value = "Searching…"
        val hits = withContext(Dispatchers.IO) { SearchEngine.searchFast(query) { it.size >= 6 } }
        val best = hits.firstOrNull() ?: return Msg(false, "Found nothing for \"$query\"")
        if (!how.anyway) ownedCopy(app, best.title, best.artist, how)?.let { return alreadyThere(app, it, how) }
        withContext(Dispatchers.IO) { app.downloads.enqueue(best, force = how.anyway) }
        return Msg(false, "Downloading \"${best.title}\". Other versions:", songs = hits.drop(1).take(4))
    }

    /** The same recording; when they asked to look for "one like it", another version counts too. */
    private suspend fun ownedCopy(app: AsMusicApp, title: String, artist: String, how: AskRules.How): Song? = withContext(Dispatchers.IO) {
        app.downloads.ownedCopy(title, artist)
            ?: if (how.check) VoiceAssistant.owned(app, "${DupMatch.parse(title, artist).key} ${if (DupMatch.isWeakArtist(artist)) "" else artist}") else null
    }

    private fun alreadyThere(app: AsMusicApp, mine: Song, how: AskRules.How): Msg {
        if (how.play) {
            VoiceAssistant.playOwned(app, mine)
            return Msg(false, "You already have \"${mine.title}\", so I didn't download it. Playing it from your library", local = listOf(mine))
        }
        return Msg(false, "You already have \"${mine.title}\". Say \"download it anyway\" for a second copy", local = listOf(mine))
    }

    /** The last lines of today, each with the songs it showed; the one being answered is left out. */
    private fun history(lines: Int): List<String> {
        val since = System.currentTimeMillis() - 12 * 3_600_000L
        return _chat.value.dropLast(1).filter { it.at > since }.takeLast(lines).map { m ->
            val songs = m.local.map { it.title } + m.songs.map { it.title }
            (if (m.mine) "Them: " else "You: ") + m.text.replace("\n", " / ").take(200) + if (songs.isEmpty()) "" else " [showed ${songs.size} songs]"
        }
    }

    /** Worth looking the song up for, which takes some seconds. */
    private val ABOUT_SONG = Regex("لحن|الحان|كلمات|كتب|مولف|وزع|توزيع|البوم|نزلت|compos|wrote|writ|lyric|arrang|album|releas")

    private suspend fun question(app: AsMusicApp, q: String, seen: List<String> = emptyList()): Msg {
        if (!app.ai.isConfigured()) {
            // no AI key: a search is still more useful than "I can't"
            _busy.value = "Searching…"
            val hits = withContext(Dispatchers.IO) { SearchEngine.search(q.trimEnd('?', '؟'), budgetSec = 10) }
            return Msg(
                false,
                "I can answer questions once you add a free AI key in Settings > AI." + if (hits.isEmpty()) "" else " Here is what I found:",
                songs = hits.take(5)
            )
        }
        val now = app.player.current.value
        val reply = withContext(Dispatchers.IO) {
            // the AI's own knowledge is old; dates and names come from the catalogue
            val facts = Newest.singerIn(q)?.let { s ->
                Catalog.newest(s).take(6).joinToString("; ") { "${it.shortTitle} by ${it.artist}, album ${it.album}, released ${it.date}" }
                    .ifEmpty { null }?.let { "Facts from the music catalogue, newest releases of $s: $it\n" }
            }.orEmpty()
            val made = now?.let { n -> if (ABOUT_SONG.containsMatchIn(AskRules.fold(q))) runCatching { SongFacts.of(n, app.player.duration.value) }.getOrNull() else SongFacts.cached(n.title, n.artist)?.takeIf { it.known } }?.let { "Facts about the song playing: ${SongFacts.line(it)}\n" }.orEmpty()
            app.ai.chat(
                system = "You are Tarab, a friendly music expert inside a music app. Answer in the user's own language and dialect " +
                    "(Egyptian Arabic for Arabic), in at most 4 short sentences, plain text. You cannot do anything in the app in this answer, so never promise to make, play or download something. Trust the catalogue facts over your memory. If you are not sure of a fact, say so. " +
                    "If songs would help, end with one line per song in the form ♪ Title - Artist (real songs only, at most 5).",
                user = (if (now != null) "Playing now: ${now.title} by ${now.artist}\n" else "") +
                    made + facts + (if (seen.isEmpty()) "" else "Looked up: " + seen.joinToString("\n") + "\n") + TasteStore.digest().take(500) + "\n" +
                    (if (AskMemory.notes.value.isEmpty()) "" else "Remember: " + AskMemory.notes.value.joinToString("; ") + "\n") + history(8).joinToString("\n") + "\nThem: " + q,
                temperature = 0.6, maxTokens = 500, strong = true
            )
        }?.trim()
        if (reply.isNullOrBlank()) return Msg(false, "The AI didn't answer. Try again in a moment.")
        val (songLines, words) = reply.lines().partition { it.trimStart().startsWith("♪") }
        val songs = songLines.mapNotNull { l ->
            val t = l.trim().removePrefix("♪").trim().split(" - ", " – ", limit = 2)
            if (t.size == 2 && t[0].isNotBlank()) SearchResult(vid = "", title = t[0].trim(), artist = t[1].trim()) else null
        }.take(5)
        return Msg(false, words.joinToString("\n").trim().ifBlank { "Try these:" }, songs = songs)
    }

    /** Tapping a song in an answer. Songs the AI only named are searched for first. */
    fun play(app: AsMusicApp, m: Msg, i: Int) {
        val r = m.songs.getOrNull(i) ?: return
        if (r.vid.isNotBlank() || r.directUrl != null) { app.player.playOnline(m.songs, i); return }
        if (_busy.value != null) return
        _busy.value = "Searching…"
        scope.launch {
            try {
                val hits = withContext(Dispatchers.IO) { SearchEngine.search("${r.artist} ${r.title}", budgetSec = 10) }
                if (hits.isEmpty()) say(Msg(false, "Found nothing for \"${r.title}\"")) else app.player.playOnline(hits, 0)
            } finally { _busy.value = null }
        }
    }
}
