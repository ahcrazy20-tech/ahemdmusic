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
 * this", questions about music. It replaces the separate voice assistant, AI search and
 * AI DJ boxes for everyday use. The conversation lives here, so closing the sheet does
 * not stop a request that is still running.
 */
object AskTarab {

    data class Msg(val mine: Boolean, val text: String, val songs: List<SearchResult> = emptyList(), val local: List<Song> = emptyList())

    private val _chat = MutableStateFlow<List<Msg>>(emptyList())
    val chat: StateFlow<List<Msg>> = _chat
    private val _busy = MutableStateFlow<String?>(null)
    /** What it is doing right now, null when idle. */
    val busy: StateFlow<String?> = _busy

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("ask tarab"))

    private fun say(m: Msg) { _chat.value = (_chat.value + m).takeLast(60) }
    fun clear() { _chat.value = emptyList() }

    fun ask(app: AsMusicApp, text: String) {
        val q = text.trim()
        if (q.isEmpty() || _busy.value != null) return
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
        }
    }

    private suspend fun answer(app: AsMusicApp, q: String): Msg {
        val p = app.player
        val now = p.current.value
        return when (val a = AskRules.parse(q)) {
            is Ask.Sleep -> { p.startSleepTimer(a.minutes); Msg(false, "The music will stop in ${a.minutes} min") }
            Ask.SleepEndOfSong -> {
                if (now == null) Msg(false, "Nothing playing")
                else { p.sleepAtEndOfTrack(); Msg(false, "The music will stop when this song ends") }
            }
            Ask.SleepOff -> { p.cancelSleepTimer(); Msg(false, "Sleep timer is off") }
            Ask.WhatIsThis ->
                if (now == null) Msg(false, "Nothing playing")
                else Msg(false, "This is \"${now.title}\" by ${now.artist}")
            is Ask.SaveCurrent -> saveCurrent(app, a.how)
            is Ask.Download -> download(app, a.query, a.how)
            is Ask.MakePlaylist -> {
                val r = withContext(Dispatchers.IO) {
                    AiPlaylist.build(a.request, app.library, app.ai, app.downloads, fillGaps = false) { _busy.value = it }
                }
                val made = app.library.playlists.value.lastOrNull { it.name == r.name }
                Msg(false, r.note, local = made?.let { app.library.songsOf(it).take(6) }.orEmpty())
            }
            Ask.MyTaste -> {
                _busy.value = "Reading your taste…"
                Msg(false, withContext(Dispatchers.IO) { AiBrain.tasteSummary(app.ai) })
            }
            Ask.Similar -> {
                if (now == null) return Msg(false, "Nothing playing")
                _busy.value = "Finding songs like \"${now.title.take(40)}\"…"
                val found = withContext(Dispatchers.IO) {
                    val seed = SearchResult(vid = "", title = now.title, artist = now.artist)
                    val picks = runCatching { AiBrain.radioPicks(seed, app.library, app.ai, emptySet()) }.getOrDefault(emptyList())
                    picks.ifEmpty { SearchEngine.search("${now.artist} ${now.title}", budgetSec = 10) }
                }.filter { DupMatch.normalize(it.title) != DupMatch.normalize(now.title) }
                if (found.isEmpty()) Msg(false, "Nothing found online right now")
                else { p.setRadioMode(true); p.playOnline(found, 0); Msg(false, "Playing songs like it", songs = found.take(5)) }
            }
            is Ask.Question -> question(app, a.text)
            Ask.Command -> {
                val local = CommandWords.parse(q)
                // a song they own needs no AI and no internet
                val mine = if (local.kind == CommandWords.Kind.SEARCH) withContext(Dispatchers.IO) { VoiceAssistant.owned(app, local.query) } else null
                if (mine != null) {
                    VoiceAssistant.playOwned(app, mine)
                    return Msg(false, "Playing \"${mine.title}\" from your library")
                }
                val context = (if (now != null) "Playing now: ${now.title} by ${now.artist}\n" else "") + history(4)
                val cmd = withContext(Dispatchers.IO) { VoiceAssistant.parse(q, app.ai, context) }
                when (cmd.kind) {
                    CommandWords.Kind.ASK -> question(app, q)
                    CommandWords.Kind.DOWNLOAD ->
                        if (cmd.query.isBlank() || (now != null && p.streaming.value && LibraryFind.find(cmd.query, listOf(now), { it.title }, { it.artist }) != null)) saveCurrent(app, cmd.how)
                        else download(app, cmd.query, cmd.how)
                    else -> {
                        if (cmd.kind == CommandWords.Kind.SEARCH || cmd.kind == CommandWords.Kind.PLAY) _busy.value = "Searching…"
                        Msg(false, withContext(Dispatchers.IO) { VoiceAssistant.execute(app, cmd) { block -> scope.launch { block() } } })
                    }
                }
            }
        }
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
            app.ai.chat(
                system = "You are Tarab, a friendly music expert inside a music app. Answer in the user's own language and dialect " +
                    "(Egyptian Arabic for Arabic), in at most 4 short sentences, plain text. If you are not sure of a fact, say so. " +
                    "If songs would help, end with one line per song in the form ♪ Title - Artist (real songs only, at most 5).",
                user = (if (now != null) "Playing now: ${now.title} by ${now.artist}\n" else "") +
                    TasteStore.digest().take(500) + "\n" + history(6) + "\nUser: " + q,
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
