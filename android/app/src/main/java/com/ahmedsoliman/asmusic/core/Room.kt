package com.ahmedsoliman.asmusic.core

import android.content.Context
import androidx.media3.common.Player
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Listen together": friends hear what the host plays, at the same second, each phone
 * fetching the song by itself. Only small encrypted notes ("this song, at 1:20") travel,
 * through ntfy.sh, a free public message relay, so there is no Tarab server and no account.
 * The relay allows about 250 notes a day per connection, so the host speaks only when
 * something changed. The rules are in [RoomRules].
 */
object Room {

    private const val RELAY = "https://ntfy.sh"
    private const val PREFS = "asmusic_room"

    data class Asked(val who: String, val track: RoomRules.Track)
    data class Ui(
        val hosting: Boolean,
        val code: String,
        val connected: Boolean = false,
        val track: RoomRules.Track? = null,
        val guests: Set<String> = emptySet(),
        val asks: List<Asked> = emptyList(),
        /** Guest: paused here, waiting for them to press play. */
        val held: Boolean = false,
        val note: String = ""
    )

    private val _ui = MutableStateFlow<Ui?>(null)
    /** Null when not in a room. */
    val ui: StateFlow<Ui?> = _ui
    /** Why the last room ended, for the screen. */
    val lastWord = MutableStateFlow("")
    /** A room link that opened the app, waiting for the person to say yes. */
    val invite = MutableStateFlow<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("room"))
    private var jobs: List<Job> = emptyList()
    @Volatile private var line: HttpURLConnection? = null
    private var clock = RoomRules.Clock()
    private var radioBefore = true
    private var latest: RoomRules.State? = null

    fun link(code: String) = "tarab://room?c=$code"

    /** Finds a room code in a link, or in a whole pasted chat message. */
    fun codeIn(text: String): String? =
        (Regex("tarab://room\\?c=([a-z0-9]+)").find(text)?.groupValues?.get(1) ?: text.trim()).takeIf { RoomRules.validCode(it) }

    fun name(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("name", "").orEmpty()
    fun setName(ctx: Context, v: String) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("name", v.take(30)).apply()

    private fun now() = System.currentTimeMillis() + clock.offsetMs
    private fun edit(f: (Ui) -> Ui) { _ui.value = _ui.value?.let(f) }

    fun host(app: AsMusicApp) {
        enter(Ui(hosting = true, code = RoomRules.newCode()))
        val code = _ui.value!!.code
        jobs = listOf(scope.launch(Dispatchers.IO) { listen(code, null) }, scope.launch { hostLoop(app, code) })
    }

    fun join(app: AsMusicApp, code: String) {
        enter(Ui(hosting = false, code = code, note = "Joining…"))
        radioBefore = app.player.radioMode.value
        val me = name(app).ifBlank { "Guest" }
        jobs = listOf(
            // "all": the host's last note may be from minutes ago
            scope.launch(Dispatchers.IO) { listen(code, "all") },
            scope.launch(Dispatchers.IO) { send(code, RoomRules.Hello(me)) },
            scope.launch { guestLoop(app) }
        )
    }

    private fun enter(u: Ui) {
        stop()
        clock = RoomRules.Clock(); latest = null; lastWord.value = ""
        _ui.value = u
    }

    /** Leaves the room; the music goes on. A host tells the guests. */
    fun leave(app: AsMusicApp, why: String = "") {
        val u = _ui.value ?: return
        stop()
        _ui.value = null
        lastWord.value = why
        if (u.hosting) scope.launch(Dispatchers.IO) { send(u.code, RoomRules.Bye) }
        else app.player.setRadioMode(radioBefore)
    }

    private fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        val l = line; line = null
        scope.launch(Dispatchers.IO) { runCatching { l?.disconnect() } }
    }

    // ------------------------------------------------------------- the relay

    /** Returns the HTTP code, 0 when there was no answer. */
    private fun send(code: String, m: RoomRules.Msg): Int {
        val sent = System.currentTimeMillis()
        val (status, body) = Net.postFull("$RELAY/${RoomRules.topic(code)}", RoomRules.seal(code, RoomRules.write(m)), 12_000)
        val sec = body?.let { Net.parseObj(it) }?.optLong("time") ?: 0L
        if (status in 200..299 && sec > 0) synchronized(clock) { clock.reply(sec, sent, System.currentTimeMillis()) }
        else CrashLog.note("room: relay answered $status")
        return status
    }

    /** Keeps one open connection to the room and comes back after every drop. */
    private suspend fun listen(code: String, from: String?) {
        var since = from
        var wait = 2_000L
        while (scope.isActive && _ui.value?.code == code) {
            runCatching {
                val sent = System.currentTimeMillis()
                val c = URL("$RELAY/${RoomRules.topic(code)}/json" + (since?.let { "?since=$it" } ?: "")).openConnection() as HttpURLConnection
                line = c
                c.connectTimeout = 15_000
                c.readTimeout = 120_000                 // the relay sends a sign of life every 45 s or so
                c.inputStream.bufferedReader().use { r ->
                    while (_ui.value?.code == code) {
                        val o = Net.parseObj(r.readLine() ?: break) ?: continue
                        when (o.optString("event")) {
                            "open" -> {
                                synchronized(clock) { clock.reply(o.optLong("time"), sent, System.currentTimeMillis()) }
                                wait = 2_000L
                                withContext(Dispatchers.Main) { edit { it.copy(connected = true) } }
                            }
                            "message" -> {
                                since = o.optString("id")
                                take(o, code)
                            }
                        }
                    }
                }
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            withContext(Dispatchers.Main) { if (_ui.value?.code == code) edit { it.copy(connected = false) } }
            delay(wait)
            wait = (wait * 2).coerceAtMost(60_000L)
        }
    }

    private suspend fun take(o: JSONObject, code: String) {
        val m = RoomRules.open(code, o.optString("message"))?.let { RoomRules.read(it) } ?: return
        withContext(Dispatchers.Main) {
            val u = _ui.value?.takeIf { it.code == code } ?: return@withContext
            when (m) {
                is RoomRules.State -> if (!u.hosting) { latest = m; edit { it.copy(track = m.track) } }
                is RoomRules.Hello -> if (u.hosting) edit { it.copy(guests = it.guests + m.name.ifBlank { "Guest" }) }
                is RoomRules.Ask -> if (u.hosting) edit { it.copy(asks = (it.asks + Asked(m.name, m.track)).takeLast(20)) }
                RoomRules.Bye -> if (!u.hosting) ended = true
            }
        }
    }
    @Volatile private var ended = false

    // ------------------------------------------------------------------ host

    private fun trackOf(app: AsMusicApp): RoomRules.Track? {
        val s = app.player.current.value ?: return null
        val r = if (app.player.streaming.value) app.player.currentStreamResult else null
        return if (r != null) asTrack(r) else RoomRules.Track(s.title, s.artist, s.sourceVid.orEmpty(), "", s.artworkUrl.orEmpty())
    }

    private fun asTrack(r: SearchResult) = RoomRules.Track(r.title, r.artist, r.vid, r.directUrl.orEmpty(), r.thumbnail.orEmpty())

    /** Trimmed songs start later in the file; the room speaks in the full song's time. */
    private fun trim(app: AsMusicApp): Long =
        app.player.current.value?.id?.let { AudioEdit.get(it)?.startMs } ?: 0L

    private suspend fun hostLoop(app: AsMusicApp, code: String) {
        val p = app.player
        var told: RoomRules.State? = null
        var seen: RoomRules.Track? = null
        while (true) {
            delay(1200)
            val t = trackOf(app) ?: continue
            edit { if (it.track == t) it else it.copy(track = t) }
            val playing = p.isPlaying.value
            // connecting or changing song: wait for it to settle, one note instead of three
            if (!p.casting && p.player.playWhenReady && !playing && p.player.playbackState != Player.STATE_ENDED) continue
            if (t != seen) { seen = t; continue }
            val i = p.currentStreamIndex()
            val next = if (p.streaming.value) p.streamQueue.value.getOrNull(i + 1)?.let { asTrack(it) } else null
            val pos = if (p.casting) p.position.value else p.player.currentPosition
            val s = RoomRules.State(t, pos + trim(app), p.duration.value + trim(app), playing, now(), next)
            if (!RoomRules.stale(told, s)) continue
            val status = withContext(Dispatchers.IO) { send(code, s) }
            if (status in 200..299) { told = s; edit { it.copy(note = "") } }
            else {
                edit { it.copy(note = if (status == 429) "The free relay is busy or today's limit is used up. Trying again in a minute." else "No connection to the room, trying again…") }
                delay(if (status == 429) 60_000 else 8_000)
            }
        }
    }

    /** Host: say yes to a guest's request. */
    fun accept(app: AsMusicApp, a: Asked) {
        edit { it.copy(asks = it.asks - a) }
        val item = ShareLinks.Item(a.track.title, a.track.artist, a.track.vid)
        val (owned, missing) = ShareLinks.resolve(app.library, listOf(item))
        when {
            app.player.streaming.value -> app.player.playNextOnline(result(a.track))
            owned.isNotEmpty() -> app.player.playNext(owned.first())
            // the queue of songs on the phone can't hold an online one
            else -> app.downloads.enqueueAll(missing)
        }
    }

    fun decline(a: Asked) = edit { it.copy(asks = it.asks - a) }

    // ----------------------------------------------------------------- guest

    private fun result(t: RoomRules.Track) = SearchResult(
        vid = t.vid, title = t.title, artist = t.artist, thumbnail = t.art.ifBlank { null },
        source = "Party", directUrl = t.url.ifBlank { null }
    )

    private suspend fun guestLoop(app: AsMusicApp) {
        val p = app.player
        ended = false
        var on: RoomRules.Track? = null          // the host's song this phone started
        var id: String? = null                   // and what it is called here
        var missing: RoomRules.Track? = null
        var pausedByHost = false
        var lead = 0L                            // how late this phone is after a jump, learned
        var jumps = 0
        var warmed: String? = null
        var seekAt = 0L
        while (true) {
            delay(800)
            if (ended) { leave(app, "The host closed the room"); return }
            val s = latest ?: continue
            if (p.casting) { edit { it.copy(note = "Stop casting to listen with the room") }; continue }
            s.next?.let { n -> if (n.vid.length == 11 && n.vid != warmed) { warmed = n.vid; Resolver.prefetch(n.vid) } }
            if (on != null && p.current.value?.id != id) {
                leave(app, "You left the room by playing something else"); return
            }
            val mine = on == s.track
            val held = on != null && !p.player.playWhenReady && !pausedByHost
            val pos = p.player.currentPosition + (if (mine) trim(app) else 0L)
            edit { it.copy(held = held) }
            // settle right after a start, then leave small differences alone (a jump is audible)
            val tolerance = if (jumps < 3) 350L else RoomRules.DRIFT_MS
            when (RoomRules.step(s, now(), mine, pos, p.player.isPlaying, held, tolerance)) {
                RoomRules.Do.NOTHING -> if (mine && s.playing) edit { it.copy(note = "") }
                RoomRules.Do.PAUSE -> { pausedByHost = true; p.player.pause(); edit { it.copy(note = "The host paused") } }
                RoomRules.Do.RESUME -> if (pausedByHost) { pausedByHost = false; p.player.play(); edit { it.copy(note = "") } }
                RoomRules.Do.SEEK -> {
                    val t = android.os.SystemClock.elapsedRealtime()
                    if (t - seekAt < 2_500) continue             // the last jump is still landing
                    val off = RoomRules.expected(s, now()) - pos
                    // still behind (or ahead) right after a jump: this phone needs that much extra
                    if (jumps > 0 && t - seekAt < 8_000) lead = (lead + off).coerceIn(-1_000L, 4_000L)
                    seekAt = t; jumps++
                    p.seekTo((RoomRules.expected(s, now()) + lead - trim(app)).coerceAtLeast(0L))
                    edit { it.copy(note = "") }
                }
                RoomRules.Do.START -> {
                    if (missing == s.track) continue
                    edit { it.copy(note = "Finding the song…") }
                    val want = s.track
                    val item = ShareLinks.Item(want.title, want.artist, want.vid)
                    val owned = ShareLinks.resolve(app.library, listOf(item)).first.firstOrNull()
                    if (owned != null) { p.play(listOf(owned), 0); id = owned.id }
                    else {
                        val r = if (want.vid.length == 11 || want.url.isNotBlank()) result(want)
                        else withContext(Dispatchers.IO) { Catalog.toPlayable(Catalog.Track(want.title, want.artist)) }
                        if (r == null) { missing = want; edit { it.copy(note = "Couldn't find this song, waiting for the next one") }; continue }
                        p.setRadioMode(false)            // the host chooses what comes next
                        p.playOnline(listOf(r), 0)
                        id = streamIdOf(r)
                    }
                    on = want; pausedByHost = false; jumps = 0; seekAt = 0L
                    // up to 45 s to connect; the host moving on ends the wait
                    var waited = 0
                    while (waited < 45_000 && latest?.track == want && !ended && !(p.current.value?.id == id && p.player.isPlaying)) { delay(200); waited += 200 }
                    if (p.current.value?.id != id) { on = null; id = null; if (waited >= 45_000) missing = want }
                }
            }
        }
    }

    /** Guest: ask the host for a song. Blocking. True when the note was delivered. */
    fun ask(app: AsMusicApp, r: SearchResult): Boolean {
        val u = _ui.value ?: return false
        return send(u.code, RoomRules.Ask(name(app).ifBlank { "Guest" }, asTrack(r))) in 200..299
    }
}
