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
            Ask.SaveCurrent -> when {
                now == null -> Msg(false, "Nothing playing")
                !p.streaming.value -> Msg(false, "It is already in your library")
                p.saveCurrentStream(app.downloads) -> Msg(false, "Downloading \"${now.title}\"")
                else -> Msg(false, "It is already in your library")
            }
            is Ask.Download -> {
                _busy.value = "Searching…"
                val hits = withContext(Dispatchers.IO) { SearchEngine.search(a.query, budgetSec = 12) }
                val best = hits.firstOrNull() ?: return Msg(false, "Found nothing for \"${a.query}\"")
                // the queue itself says "already in your library" when it is
                withContext(Dispatchers.IO) { app.downloads.enqueue(best) }
                Msg(false, "Downloading \"${best.title}\". Other versions:", songs = hits.drop(1).take(4))
            }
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
                val msg = withContext(Dispatchers.IO) {
                    val cmd = VoiceAssistant.parse(q, app.ai)
                    _busy.value = if (cmd.kind == VoiceAssistant.Kind.SEARCH || cmd.kind == VoiceAssistant.Kind.PLAY) "Searching…" else "Thinking…"
                    VoiceAssistant.execute(app, cmd) { block -> scope.launch { block() } }
                }
                Msg(false, msg)
            }
        }
    }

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
        // the last few lines, so "and what about his old songs?" makes sense
        val history = _chat.value.dropLast(1).takeLast(6).joinToString("\n") { (if (it.mine) "User: " else "Tarab: ") + it.text.take(300) }
        val reply = withContext(Dispatchers.IO) {
            app.ai.chat(
                system = "You are Tarab, a friendly music expert inside a music app. Answer in the user's own language and dialect " +
                    "(Egyptian Arabic for Arabic), in at most 4 short sentences, plain text. If you are not sure of a fact, say so. " +
                    "If songs would help, end with one line per song in the form ♪ Title - Artist (real songs only, at most 5).",
                user = (if (now != null) "Playing now: ${now.title} by ${now.artist}\n" else "") +
                    TasteStore.digest().take(500) + "\n" + history + "\nUser: " + q,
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
