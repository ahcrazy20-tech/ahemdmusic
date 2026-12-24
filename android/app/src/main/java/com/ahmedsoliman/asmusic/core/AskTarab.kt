package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.AskRules.Ask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One place to ask for anything: play, download, make a playlist, sleep timer, "what is
 * this", questions about music, and every control and setting of the app ([Acts] decides
 * what was meant, [AppControl] does it). It replaces the separate voice assistant, AI search and
 * AI DJ boxes for everyday use. The conversation lives here, so closing the sheet does
 * not stop a request that is still running.
 */
object AskTarab {

    data class Msg(val mine: Boolean, val text: String, val songs: List<SearchResult> = emptyList(), val local: List<Song> = emptyList())

    /** A deletion waiting for "yes": the question is the last thing said. */
    private val _waiting = MutableStateFlow<List<Acts.Act>>(emptyList())
    val waiting: StateFlow<List<Acts.Act>> = _waiting

    /** Takes back what the last request changed, newest change first. */
    private var undo: List<() -> Unit> = emptyList()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo

    private val _chat = MutableStateFlow<List<Msg>>(emptyList())
    val chat: StateFlow<List<Msg>> = _chat
    private val _busy = MutableStateFlow<String?>(null)
    /** What it is doing right now, null when idle. */
    val busy: StateFlow<String?> = _busy

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("ask tarab"))

    private fun say(m: Msg) { _chat.value = (_chat.value + m).takeLast(60) }
    fun clear() { _chat.value = emptyList(); _waiting.value = emptyList() }

    /** [onReply] gets the answer as shown, for reading it aloud. False = still busy with the last one. */
    fun ask(app: AsMusicApp, text: String, onReply: (Msg) -> Unit = {}): Boolean {
        val q = text.trim()
        if (q.isEmpty() || _busy.value != null) return false
        say(Msg(true, q))
        _busy.value = "Thinking…"
        scope.launch {
            val reply = try {
                answer(app, q)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                CrashLog.note("ask failed: ${e.javaClass.simpleName} ${e.message}")
                Msg(false, "Something went wrong.")
            } finally {
                _busy.value = null
            }
            say(reply)
            onReply(reply)
        }
        return true
    }

    private suspend fun answer(app: AsMusicApp, q: String): Msg {
        if (_waiting.value.isNotEmpty()) {
            val acts = _waiting.value
            _waiting.value = emptyList()
            when (Acts.answer(q)) {
                true -> return perform(app, acts, q, sure = true)
                false -> return Msg(false, "OK, I left it as it is")
                null -> {}      // they moved on, and that is not a yes
            }
        }
        // several plain requests in one sentence: no AI needed
        Acts.several(q)?.let { (first, rest) ->
            val head = Acts.local(first)
            if (head != null) return perform(app, listOf(head) + rest, q)
            val before = undo
            val m = single(app, first)
            // a question first ("delete it?") must be answered before anything else happens
            return if (_waiting.value.isNotEmpty()) m else merge(m, perform(app, rest, q, keepUndo = undo !== before))
        }
        return single(app, q)
    }

    /** [ai] = false: the AI was already asked and didn't answer, so the words alone decide. */
    private suspend fun single(app: AsMusicApp, q: String, ai: Boolean = true): Msg {
        val now = app.player.current.value
        fun mixed(how: AskRules.How = AskRules.How()) = ai && !how.check && app.ai.isConfigured() && Acts.split(q).size > 1
        Acts.local(q)?.let { return if (mixed()) plan(app, q) else perform(app, listOf(it), q) }
        return when (val a = AskRules.parse(q)) {
            Ask.WhatIsThis ->
                if (now == null) Msg(false, "Nothing playing")
                else Msg(false, "This is \"${now.title}\" by ${now.artist}")
            // more than one request in it: only the AI can tell them apart
            is Ask.SaveCurrent -> if (mixed(a.how)) plan(app, q) else saveCurrent(app, a.how)
            is Ask.Download -> if (mixed(a.how)) plan(app, q) else download(app, a.query, a.how)
            is Ask.MakePlaylist -> if (mixed()) plan(app, q) else makePlaylist(app, a.request)
            Ask.MyTaste -> {
                _busy.value = "Reading your taste…"
                Msg(false, withContext(Dispatchers.IO) { AiBrain.tasteSummary(app.ai) })
            }
            Ask.Similar -> if (mixed()) plan(app, q) else similar(app)
            is Ask.Question -> question(app, a.text)
            else -> {
                val local = CommandWords.parse(q)
                // a song they own needs no AI and no internet
                val mine = if (local.kind == CommandWords.Kind.SEARCH) withContext(Dispatchers.IO) { VoiceAssistant.owned(app, local.query) } else null
                if (mine != null) {
                    VoiceAssistant.playOwned(app, mine)
                    Msg(false, "Playing \"${mine.title}\" from your library")
                } else if (ai) plan(app, q)
                else { _busy.value = "Searching…"; command(app, local) }
            }
        }
    }

    /** The AI turns the sentence into actions; without it (or when it is slow) the words decide. */
    private suspend fun plan(app: AsMusicApp, q: String): Msg {
        val now = app.player.current.value
        if (app.ai.isConfigured()) {
            val reply = withContext(Dispatchers.IO) {
                app.ai.quick(
                    Acts.prompt(app.library.playlists.value.map { it.name }),
                    (if (now != null) "Playing now: ${now.title} by ${now.artist}\n" else "") + history(4) + "\nUser: " + q, maxTokens = 500
                )
            }
            val acts = reply?.let { Acts.fromJson(it) }
            if (!acts.isNullOrEmpty()) return if (acts.all { it.name == "ask" }) question(app, q) else perform(app, acts.filter { it.name != "ask" }, q)
        }
        return single(app, q, ai = false)
    }

    private suspend fun command(app: AsMusicApp, c: CommandWords.Command): Msg =
        Msg(false, withContext(Dispatchers.IO) { VoiceAssistant.execute(app, c) { block -> scope.launch { block() } } })

    /** Carries out [acts] in order. Deletions wait for a yes unless [sure]. */
    private suspend fun perform(app: AsMusicApp, acts: List<Acts.Act>, q: String, sure: Boolean = false, keepUndo: Boolean = false): Msg {
        val undos = ArrayList<() -> Unit>()
        if (keepUndo) undos.addAll(undo)
        val later = ArrayList<Acts.Act>()
        val questions = ArrayList<String>()
        var out: Msg? = null
        for (a in acts) {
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
            "download" -> {
                val how = AskRules.How(check = a.value == "check", play = a.value == "check", anyway = a.value == "anyway")
                val now = app.player.current.value
                val it = what.isBlank() || (now != null && app.player.streaming.value && LibraryFind.find(what, listOf(now), { s -> s.title }, { s -> s.artist }) != null)
                if (it) saveCurrent(app, how) else download(app, what, how)
            }
            "play_latest", "download_latest", "latest_info" -> latest(app, a)
            "playlist_make" -> makePlaylist(app, a.value.ifBlank { q })
            "similar" -> similar(app)
            else -> Msg(false, "I didn't catch that")
        }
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
        if (a.name == "play_latest" && a.value.isNotEmpty()) {
            val set = if (a.value == "album") Newest.album(drops) else drops.take(12)
            if (set.isEmpty()) return Msg(false, "I found no new album, only single songs")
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

    private suspend fun makePlaylist(app: AsMusicApp, request: String): Msg {
        val r = withContext(Dispatchers.IO) {
            AiPlaylist.build(request, app.library, app.ai, app.downloads, fillGaps = false) { _busy.value = it }
        }
        val made = app.library.playlists.value.lastOrNull { it.name == r.name }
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
        val hits = withContext(Dispatchers.IO) { SearchEngine.search(query, budgetSec = 12) }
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

    /** The last few lines, so "and what about his old songs?" makes sense. */
    private fun history(lines: Int) =
        _chat.value.dropLast(1).takeLast(lines).joinToString("\n") { (if (it.mine) "User: " else "Tarab: ") + it.text.take(300) }

    private suspend fun question(app: AsMusicApp, q: String): Msg {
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
            app.ai.chat(
                system = "You are Tarab, a friendly music expert inside a music app. Answer in the user's own language and dialect " +
                    "(Egyptian Arabic for Arabic), in at most 4 short sentences, plain text. Trust the catalogue facts over your memory. If you are not sure of a fact, say so. " +
                    "If songs would help, end with one line per song in the form ♪ Title - Artist (real songs only, at most 5).",
                user = (if (now != null) "Playing now: ${now.title} by ${now.artist}\n" else "") +
                    facts + TasteStore.digest().take(500) + "\n" + history(6) + "\nUser: " + q,
                temperature = 0.6, maxTokens = 500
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
