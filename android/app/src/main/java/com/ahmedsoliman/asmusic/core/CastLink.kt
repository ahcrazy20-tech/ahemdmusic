package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Same id the player gives a streamed song, so the phone and the TV agree on it. */
fun streamIdOf(r: SearchResult): String = "stream:" + r.vid.ifBlank { r.title.hashCode().toString() }

/**
 * Chromecast / Google TV / Nest speakers / any Cast-enabled speaker or speaker group.
 *
 * How it fits the rest of the app:
 * - The phone stays in charge of the queue ([PlayerController]); the TV gets the whole
 *   queue (up to 100 songs around the current one) so it keeps going on its own, and
 *   the lock screen, notification and Bluetooth buttons keep working because
 *   [PlaybackService] swaps its session onto [castPlayer] while casting.
 * - Music comes from the phone over Wi-Fi ([CastServer]): downloads straight from the
 *   file, online songs resolved when the TV is about to play them.
 * - While casting, the phone's own player is held paused and silent, but follows the
 *   TV, so disconnecting continues on the phone at the same song and second.
 *
 * Uses Google's Default Media Receiver, so nothing has to be registered or installed.
 * Devices without Google Play services simply never show the cast button.
 */
@OptIn(UnstableApi::class)
class CastLink(private val app: Context, private val pc: PlayerController) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("cast"))
    private var cc: CastContext? = null

    var castPlayer: CastPlayer? = null
        private set

    /** The Cast SDK started (Play services present). */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    data class Status(val device: String, val connecting: Boolean)

    /** Null when not casting. */
    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status

    /** Short message for the picker ("Couldn't connect…"). */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    /** The player the media session should drive: [castPlayer] while casting, else null. */
    private val _sessionPlayer = MutableStateFlow<Player?>(null)
    val sessionPlayer: StateFlow<Player?> = _sessionPlayer

    /** True from the moment the TV took over until it lets go. */
    @Volatile var active = false
        private set

    data class Route(val id: String, val name: String, val detail: String, val speaker: Boolean, val selected: Boolean)

    private val _routes = MutableStateFlow<List<Route>>(emptyList())
    val routes: StateFlow<List<Route>> = _routes

    // what the TV currently holds, in its order
    private var tvIds: List<String> = emptyList()
    private var tvResults: List<SearchResult?> = emptyList()
    private var tvStreaming = false
    private var lastId: String? = null
    private var lastPos = 0L
    private var shownId: String? = null
    private var ticker: Job? = null
    private var loadGen = 0

    // ------------------------------------------------------------------ setup

    fun init() {
        if (cc != null) return
        runCatching {
            val c = CastContext.getSharedInstance(app)
            cc = c
            val cp = CastPlayer(c)
            cp.setSessionAvailabilityListener(object : SessionAvailabilityListener {
                override fun onCastSessionAvailable() = onConnected()
                override fun onCastSessionUnavailable() = onDisconnected()
            })
            cp.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = mirror()
            })
            c.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
            castPlayer = cp
            _ready.value = true
            CrashLog.note("cast: ready")
            // the app was restarted while a TV was still playing from it
            if (cp.isCastSessionAvailable) onConnected()
        }.onFailure {
            CrashLog.note("cast: not available on this phone (${it.javaClass.simpleName}: ${it.message})")
        }
        scope.launch {
            pc.streamQueue.collect { q -> if (active && tvStreaming) appendNew(q) }
        }
    }

    private fun deviceName(s: CastSession?): String =
        runCatching { s?.castDevice?.friendlyName }.getOrNull()?.takeIf { it.isNotBlank() } ?: "TV"

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {
            _message.value = null
            _status.value = Status(deviceName(session), connecting = true)
        }
        override fun onSessionStarted(session: CastSession, sessionId: String) {
            _status.value = Status(deviceName(session), connecting = false)
            CrashLog.note("cast: connected to ${deviceName(session)}")
        }
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            _status.value = null
            _message.value = "Couldn't connect to ${deviceName(session)} (error $error). Is it on the same Wi-Fi?"
            CrashLog.note("cast: start failed $error")
        }
        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionEnded(session: CastSession, error: Int) {
            _status.value = null
            CrashLog.note("cast: session ended ($error)")
        }
        override fun onSessionResuming(session: CastSession, sessionId: String) {
            _status.value = Status(deviceName(session), connecting = true)
        }
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            _status.value = Status(deviceName(session), connecting = false)
        }
        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            _status.value = null
        }
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    // ------------------------------------------------------------ device list

    private val router: MediaRouter by lazy { MediaRouter.getInstance(app) }
    private val selector: MediaRouteSelector by lazy {
        MediaRouteSelector.Builder()
            .addControlCategory(
                CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            )
            .build()
    }
    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteSelected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = refreshRoutes()
        override fun onRouteUnselected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = refreshRoutes()
    }
    private var scanning = false

    /** Look for TVs and speakers while the picker is open (active scan costs battery). */
    fun startScan() {
        if (!_ready.value || scanning) return
        runCatching {
            router.addCallback(selector, routerCallback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
            scanning = true
            refreshRoutes()
        }.onFailure { CrashLog.note("cast: scan failed ${it.message}") }
    }

    fun stopScan() {
        if (!scanning) return
        scanning = false
        runCatching { router.removeCallback(routerCallback) }
    }

    private fun refreshRoutes() {
        _routes.value = runCatching {
            router.routes
                .filter { !it.isDefault && !it.isBluetooth && it.isEnabled && it.matchesSelector(selector) }
                .map {
                    Route(
                        id = it.id,
                        name = it.name,
                        detail = it.description ?: "",
                        speaker = it.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_SPEAKER,
                        selected = it.isSelected
                    )
                }
                .sortedBy { it.name.lowercase() }
        }.getOrDefault(emptyList())
    }

    fun connect(routeId: String) {
        runCatching {
            _message.value = null
            router.routes.firstOrNull { it.id == routeId }?.select()
        }.onFailure { _message.value = "Couldn't connect: ${it.message}" }
    }

    /** Stops the music on the TV and carries on (paused) on the phone. */
    fun disconnect() {
        runCatching { cc?.sessionManager?.endCurrentSession(true) }
    }

    // ----------------------------------------------------------------- volume

    fun volume(): Float =
        runCatching { cc?.sessionManager?.currentCastSession?.volume?.toFloat() }.getOrNull() ?: 0f

    fun setVolume(v: Float) {
        runCatching { cc?.sessionManager?.currentCastSession?.setVolume(v.coerceIn(0f, 1f).toDouble()) }
    }

    /** Phone volume keys move the TV's volume while casting. */
    fun stepVolume(up: Boolean): Boolean {
        if (!active) return false
        setVolume(volume() + if (up) 0.05f else -0.05f)
        return true
    }

    // ------------------------------------------------------- session hand-off

    private fun onConnected() {
        if (active) return
        val cp = castPlayer ?: return
        active = true
        _status.value = Status(deviceName(cc?.sessionManager?.currentCastSession), connecting = false)
        val snap = pc.castSnapshot()
        pc.enterCast()
        pc.ensureMediaSession()
        _sessionPlayer.value = cp
        ticker?.cancel()
        ticker = scope.launch {
            while (true) { delay(500); mirror() }
        }
        // The phone's queue moves to the TV (also after the app restarted mid-cast: the
        // old process's links died with it, so the TV needs fresh ones).
        if (snap.hasSomething) load(snap, snap.positionMs, snap.playing)
    }

    private fun onDisconnected() {
        if (!active) return
        active = false
        loadGen++
        ticker?.cancel()
        _sessionPlayer.value = null
        val id = lastId
        val pos = lastPos
        tvIds = emptyList(); tvResults = emptyList(); shownId = null
        CrashLog.note("cast: back on the phone at ${id ?: "-"} · ${pos / 1000}s")
        pc.leaveCast(id, pos)
        scope.launch(Dispatchers.IO) { runCatching { CastServer.stop() } }
    }

    // --------------------------------------------------------------- loading

    private class Built(val items: List<MediaItem>, val ids: List<String>, val results: List<SearchResult?>, val start: Int)

    /** Sends the phone's queue to the TV again (new songs, shuffle, a jump outside it). */
    fun reload(positionMs: Long, play: Boolean) {
        if (!active) return
        load(pc.castSnapshot(), positionMs, play)
    }

    private fun load(snap: PlayerController.CastSnapshot, positionMs: Long, play: Boolean) {
        val cp = castPlayer ?: return
        val gen = ++loadGen
        // the TV's address, so the server answers on the Wi-Fi it can reach (looked up by
        // name: older and newer Cast SDKs spell this accessor differently)
        val device = runCatching {
            val d = cc?.sessionManager?.currentCastSession?.castDevice ?: return@runCatching null
            d.javaClass.getMethod("getInetAddress").invoke(d) as? java.net.InetAddress
        }.getOrNull()
        scope.launch {
            val built = withContext(Dispatchers.IO) {
                runCatching { CastServer.start(device)?.let { build(snap) } }
                    .onFailure { CrashLog.note("cast: server failed ${it.message}") }
                    .getOrNull()
            }
            if (gen != loadGen || !active) return@launch
            if (built == null || built.items.isEmpty()) {
                _message.value = "The TV can't reach this phone. Are both on the same Wi-Fi?"
                return@launch
            }
            tvIds = built.ids
            tvResults = built.results
            tvStreaming = snap.streaming
            shownId = null
            runCatching {
                cp.setMediaItems(built.items, built.start, positionMs.coerceAtLeast(0L))
                cp.repeatMode = repeatFor(snap.repeat)
                cp.playWhenReady = play
                cp.prepare()
            }.onFailure { CrashLog.note("cast: load failed ${it.message}") }
            CrashLog.note("cast: sent ${built.items.size} songs to the TV (${if (snap.streaming) "online" else "library"})")
        }
    }

    private fun build(snap: PlayerController.CastSnapshot): Built {
        val items = ArrayList<MediaItem>()
        val ids = ArrayList<String>()
        val results = ArrayList<SearchResult?>()
        if (snap.streaming) {
            val q = snap.results
            val w = CastMath.window(q.size, snap.index)
            for (i in w) {
                val r = q[i]
                val url = CastServer.streamUrl(r) ?: continue
                items += streamItem(r, url)
                ids += streamIdOf(r)
                results += r
            }
            return Built(items, ids, results, (snap.index - w.first).coerceIn(0, (items.size - 1).coerceAtLeast(0)))
        }
        val q = snap.songs
        if (q.isEmpty()) return Built(items, ids, results, 0)
        val cur = snap.index.coerceIn(0, q.lastIndex)
        val order: List<Int> = if (snap.shuffle) {
            listOf(cur) + q.indices.filter { it != cur }.shuffled().take(99)
        } else CastMath.window(q.size, cur).toList()
        var start = 0
        for (i in order) {
            val s = q[i]
            val item = songItem(s) ?: continue
            if (i == cur) start = items.size
            items += item
            ids += s.id
            results += null
        }
        return Built(items, ids, results, start)
    }

    private fun meta(title: String, artist: String, art: String?): MediaMetadata =
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle("Tarab")
            .setArtworkUri(art?.let { Uri.parse(it) })
            .build()

    private fun songItem(s: Song): MediaItem? {
        if (!File(s.path).isFile) return null
        val url = CastServer.fileUrl(s.path) ?: return null
        val coverFile = Artwork.file(s.id)
        val art = if (coverFile.isFile) CastServer.fileUrl(coverFile.path)
        else s.artworkUrl?.takeIf { it.startsWith("http") }
        return MediaItem.Builder()
            .setMediaId(s.id)
            .setUri(url)
            .setMimeType(CastMath.mimeForPath(s.path))
            .setMediaMetadata(meta(s.title, s.artist, art))
            .build()
    }

    private fun streamItem(r: SearchResult, url: String): MediaItem =
        MediaItem.Builder()
            .setMediaId(streamIdOf(r))
            .setUri(url)
            .setMimeType("audio/mpeg")
            .setMediaMetadata(meta(r.title, r.artist, r.thumbnail?.takeIf { it.startsWith("http") }))
            .build()

    /** Endless radio on the TV: songs the phone adds to the online queue follow. */
    private fun appendNew(q: List<SearchResult>) {
        val cp = castPlayer ?: return
        val last = tvResults.lastOrNull() ?: return
        val at = q.indexOfLast { it.vid == last.vid && it.title == last.title }
        if (at < 0) return
        val have = tvIds.toHashSet()
        val fresh = q.drop(at + 1).filter { streamIdOf(it) !in have }
        if (fresh.isEmpty()) return
        val items = fresh.mapNotNull { r -> CastServer.streamUrl(r)?.let { r to streamItem(r, it) } }
        if (items.isEmpty()) return
        runCatching {
            cp.addMediaItems(items.map { it.second })
            tvIds = tvIds + items.map { streamIdOf(it.first) }
            tvResults = tvResults + items.map { it.first }
        }
    }

    // -------------------------------------------------------------- mirroring

    /** Copies what the TV is doing into the app's player state (UI, widgets, Up Next). */
    private fun mirror() {
        val cp = castPlayer ?: return
        if (!active || !cp.isCastSessionAvailable || cp.mediaItemCount == 0) return
        val idx = cp.currentMediaItemIndex
        val id = tvIds.getOrNull(idx) ?: return
        val state = cp.playbackState
        val playing = cp.isPlaying || (cp.playWhenReady && state == Player.STATE_BUFFERING)
        val pos = cp.currentPosition.coerceAtLeast(0L)
        val dur = cp.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        lastId = id
        lastPos = pos
        pc.mirrorFromCast(id, tvResults.getOrNull(idx), playing, pos, dur)
        if (id != shownId) {
            shownId = id
            if (tvStreaming) {
                tvResults.getOrNull(idx + 1)?.let { n -> if (n.directUrl == null && n.vid.isNotBlank()) Resolver.prefetch(n.vid) }
                if (idx >= tvIds.size - 3) pc.extendRadioForCast()
            }
        }
    }

    // --------------------------------------------------------------- controls

    fun toggle() {
        val cp = castPlayer ?: return
        if (cp.mediaItemCount == 0) { reload(pc.castSnapshot().positionMs, true); return }
        if (cp.playWhenReady && cp.playbackState != Player.STATE_ENDED) cp.pause()
        else {
            if (cp.playbackState == Player.STATE_ENDED) cp.seekTo(0, 0L)
            cp.play()
        }
    }

    fun pause() { castPlayer?.pause() }

    fun next() {
        val cp = castPlayer ?: return
        if (cp.hasNextMediaItem()) cp.seekToNextMediaItem()
        else if (tvStreaming) pc.extendRadioForCast()
        else if (cp.mediaItemCount > 0) cp.seekTo(0, 0L)
    }

    fun previous() {
        val cp = castPlayer ?: return
        if (cp.currentPosition > 4000 || !cp.hasPreviousMediaItem()) cp.seekTo(0L)
        else cp.seekToPreviousMediaItem()
    }

    fun seekTo(ms: Long) { castPlayer?.seekTo(ms) }

    /** Plays [id] if the TV already has it; false when a reload is needed. */
    fun jumpTo(id: String): Boolean {
        val cp = castPlayer ?: return false
        val i = tvIds.indexOf(id)
        if (i < 0 || i >= cp.mediaItemCount) return false
        cp.seekTo(i, 0L)
        cp.play()
        return true
    }

    fun setRepeat(mode: RepeatMode) { runCatching { castPlayer?.repeatMode = repeatFor(mode) } }

    fun setSpeed(speed: Float) { runCatching { castPlayer?.setPlaybackSpeed(speed) } }

    fun append(song: Song) {
        val cp = castPlayer ?: return
        val item = songItem(song) ?: return
        runCatching { cp.addMediaItem(item); tvIds = tvIds + song.id; tvResults = tvResults + null }
    }

    fun insertNext(song: Song) {
        val cp = castPlayer ?: return
        val item = songItem(song) ?: return
        val at = (cp.currentMediaItemIndex + 1).coerceIn(0, tvIds.size)
        runCatching {
            cp.addMediaItem(at, item)
            tvIds = tvIds.toMutableList().apply { add(at, song.id) }
            tvResults = tvResults.toMutableList().apply { add(at, null) }
        }
    }

    fun remove(id: String) {
        val cp = castPlayer ?: return
        val i = tvIds.indexOf(id)
        if (i < 0 || i == cp.currentMediaItemIndex) return
        runCatching {
            cp.removeMediaItem(i)
            tvIds = tvIds.toMutableList().apply { removeAt(i) }
            tvResults = tvResults.toMutableList().apply { removeAt(i) }
        }
    }

    /** Moves [id] to where [toId] is now (the TV may hold a slice or a shuffled order). */
    fun move(id: String, toId: String) {
        val cp = castPlayer ?: return
        val a = tvIds.indexOf(id)
        val b = tvIds.indexOf(toId)
        if (a < 0 || b < 0 || a == b) return
        runCatching {
            cp.moveMediaItem(a, b)
            tvIds = tvIds.toMutableList().apply { add(b, removeAt(a)) }
            tvResults = tvResults.toMutableList().apply { add(b, removeAt(a)) }
        }
    }

    fun stopPlayback() {
        runCatching { castPlayer?.stop(); castPlayer?.clearMediaItems() }
        tvIds = emptyList(); tvResults = emptyList(); shownId = null
    }

    private fun repeatFor(m: RepeatMode): Int = when (m) {
        RepeatMode.OFF -> Player.REPEAT_MODE_OFF
        RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        RepeatMode.ONE -> Player.REPEAT_MODE_ONE
    }
}
