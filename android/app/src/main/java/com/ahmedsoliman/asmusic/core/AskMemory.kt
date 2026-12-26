package com.ahmedsoliman.asmusic.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What "Ask Tarab" keeps: the conversation (`ask_chat.json`), what it was told to remember, and
 * short names (P1, S1, O1) for the playlists and songs both sides are talking about, so the AI
 * points at an exact one instead of spelling its name again.
 */
object AskMemory {

    private var chatFile: File? = null
    private var noteFile: File? = null
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    private val _notes = MutableStateFlow<List<String>>(emptyList())
    val notes: StateFlow<List<String>> = _notes

    /** The playlist made, played or changed last. */
    @Volatile var lastList: String? = null

    private val listRefs = LinkedHashMap<String, String>()
    private val songRefs = LinkedHashMap<String, String>()
    private val online = ArrayList<SearchResult>()

    /** Reads the saved conversation; call once, off the main thread is fine. */
    @Synchronized
    fun load(ctx: Context): List<AskTarab.Msg> {
        if (chatFile != null) return emptyList()
        chatFile = File(ctx.filesDir, "ask_chat.json"); noteFile = File(ctx.filesDir, "ask_notes.json")
        _notes.value = runCatching { JSONArray(noteFile!!.readText()).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList())
        return runCatching {
            val o = JSONObject(chatFile!!.readText())
            lastList = o.optString("list").ifBlank { null }
            val a = o.getJSONArray("chat")
            (0 until a.length()).map { i ->
                val m = a.getJSONObject(i)
                val songs = m.optJSONArray("songs")
                AskTarab.Msg(
                    m.getBoolean("mine"), m.getString("text"),
                    songs = (0 until (songs?.length() ?: 0)).map { k ->
                        val s = songs!!.getJSONObject(k)
                        SearchResult(s.optString("vid"), s.optString("title"), s.optString("artist"), s.optString("cover").ifBlank { null }, s.optInt("sec"), s.optString("from"), s.optString("url").ifBlank { null })
                    },
                    localIds = m.optJSONArray("local")?.let { l -> (0 until l.length()).map { l.getString(it) } }.orEmpty(),
                    at = m.optLong("at")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun save(chat: List<AskTarab.Msg>) {
        val f = chatFile ?: return
        val list = lastList.orEmpty()
        io.execute {
            runCatching {
                val a = JSONArray()
                chat.takeLast(60).forEach { m ->
                    val songs = JSONArray()
                    m.songs.forEach { s ->
                        songs.put(JSONObject().put("vid", s.vid).put("title", s.title).put("artist", s.artist).put("cover", s.thumbnail ?: "")
                            .put("sec", s.durationSec).put("from", s.source).put("url", s.directUrl ?: ""))
                    }
                    a.put(JSONObject().put("mine", m.mine).put("text", m.text).put("at", m.at).put("songs", songs).put("local", JSONArray(m.localIds)))
                }
                AtomicFile.write(f, JSONObject().put("list", list).put("chat", a).toString())
            }
        }
    }

    // ------------------------------------------------------------------- notes

    fun remember(note: String): Boolean {
        val n = note.trim().take(160)
        if (n.isEmpty() || _notes.value.any { DupMatch.normalize(it) == DupMatch.normalize(n) }) return false
        put((_notes.value + n).takeLast(40)); return true
    }

    /** They were asked "did you mean…?": from now on [heard] is [meant]. A newer answer replaces the older one. */
    fun learn(heard: String, meant: String) {
        put((_notes.value.filterNot { NameGuess.learned(heard, listOf(it)) != null } + NameGuess.lesson(heard, meant)).takeLast(40))
    }

    /** The note itself, or the one that has all these words. */
    fun forget(words: String): String? {
        val hit = _notes.value.firstOrNull { it == words } ?: _notes.value.lastOrNull { LibraryFind.within(words, it) } ?: return null
        put(_notes.value - hit); return hit
    }

    private fun put(l: List<String>) {
        _notes.value = l
        val f = noteFile ?: return
        io.execute { runCatching { AtomicFile.write(f, JSONArray(l).toString()) } }
    }

    // -------------------------------------------------------------- short names

    @Synchronized fun ref(p: Playlist): String = listRefs.getOrPut(p.id) { "P${listRefs.size + 1}" }
    @Synchronized fun ref(s: Song): String = songRefs.getOrPut(s.id) { "S${songRefs.size + 1}" }
    @Synchronized fun ref(r: SearchResult): String {
        val i = online.indexOfFirst { it.vid == r.vid && it.title == r.title && it.artist == r.artist && it.directUrl == r.directUrl }
        if (i >= 0) return "O${i + 1}"
        online.add(r); return "O${online.size}"
    }

    @Synchronized fun list(lib: Library, ref: String): Playlist? =
        listRefs.entries.firstOrNull { it.value.equals(ref.trim(), true) }?.let { lib.playlist(it.key) }
    @Synchronized fun song(lib: Library, ref: String): Song? =
        songRefs.entries.firstOrNull { it.value.equals(ref.trim(), true) }?.let { lib.song(it.key) }
    @Synchronized fun online(ref: String): SearchResult? =
        if (!ref.trim().startsWith("O", true)) null else ref.trim().drop(1).toIntOrNull()?.let { online.getOrNull(it - 1) }
}
