package com.ahmedsoliman.asmusic.core

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.MainActivity
import com.ahmedsoliman.asmusic.R
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/**
 * Background playback, lock-screen / Now Bar controls **and Android Auto**.
 *
 * This was a plain `MediaSessionService`; it is now a `MediaLibraryService`, which is
 * what a car head unit, Wear OS or Assistant connects to in order to *browse* the
 * library rather than only control the current track. What it sees there is [CarMenu], the
 * pictures are [CarArt].
 *
 * It still reuses the single app-wide ExoPlayer, so what plays in the car is exactly
 * what plays in the app.
 */
class PlaybackService : MediaLibraryService() {

    private var session: MediaLibrarySession? = null

    private val app: AsMusicApp get() = application as AsMusicApp
    private val menu by lazy { CarMenu(app) }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** What a tap in the car means, worked out off the main thread and carried out by [wrap]. */
    private val plans = java.util.concurrent.ConcurrentHashMap<String, CarMenu.Plan>()
    private val planNo = java.util.concurrent.atomic.AtomicInteger()

    override fun onCreate() {
        super.onCreate()
        CrashLog.note("playback service created")
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        /*
         * Android Auto only draws a transport button when the player advertises the
         * matching command. While streaming we hand ExoPlayer a single MediaItem (the
         * queue lives in PlayerController), so `hasNextMediaItem()` was false and the
         * car hid Next — which is exactly what the screenshot showed. This wrapper
         * always advertises next/previous and routes them to the real queue logic.
         */
        val carPlayer = wrap(app.player.player)
        session = MediaLibrarySession.Builder(this, carPlayer, LibraryCallback())
            .setSessionActivity(openApp)
            .setCustomLayout(customLayout())
            .build()

        // Casting: the notification, lock screen, Bluetooth and volume follow the TV.
        kotlinx.coroutines.CoroutineScope(
            castJob + kotlinx.coroutines.Dispatchers.Main + CrashLog.handler("cast session")
        ).also { sc ->
            followApp(sc)
            app.player.cast?.let { link ->
                sc.launch {
                    link.sessionPlayer.collect { cp ->
                        runCatching { session?.player = wrap(cp ?: app.player.player) }
                            .onFailure { CrashLog.note("cast: session swap failed ${it.message}") }
                    }
                }
            }
        }
    }

    private val castJob = kotlinx.coroutines.SupervisorJob()

    /** Keeps the car's buttons and pages in step with what happens on the phone. */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun followApp(sc: kotlinx.coroutines.CoroutineScope) {
        val p = app.player
        sc.launch {
            combine(p.current, p.shuffle, p.repeat, p.streaming, app.library.favorites) { _, _, _, _, _ -> }.collect {
                runCatching { session?.setCustomLayout(customLayout()) }
            }
        }
        sc.launch {
            // lists, hearts and new downloads; not the pages of songs, so a list never jumps under a finger
            combine(app.library.playlists, app.library.favorites, app.library.songs, p.current, app.prefs.lang) { _, _, _, _, _ -> }
                .debounce(2500).collect { refreshPages() }
        }
        backgroundExecutor.execute {
            runCatching { CarTiles.tidy(this) }
        }
    }

    private fun refreshPages() {
        val s = session ?: return
        for (page in listOf(CarMenu.HOME, CarMenu.PLAYLISTS, CarMenu.SINGERS))
            runCatching { s.notifyChildrenChanged(page, Int.MAX_VALUE, null) }
    }

    @Volatile private var learnedAt = 0L

    /** A car (or another browser) opened our pages: get the singers' photos ready, once an hour at most. */
    private fun learnPhotos() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (learnedAt != 0L && now - learnedAt < 3600_000L) return
        learnedAt = now
        backgroundExecutor.execute {
            runCatching { if (CarArt.learn(this, menu.topSingers(40))) main.post { refreshPages() } }
        }
    }

    private fun wrap(target: androidx.media3.common.Player) = object : androidx.media3.common.ForwardingPlayer(target) {
        override fun getAvailableCommands(): androidx.media3.common.Player.Commands =
            super.getAvailableCommands().buildUpon()
                .add(androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT)
                .add(androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .add(androidx.media3.common.Player.COMMAND_SET_SHUFFLE_MODE)
                .add(androidx.media3.common.Player.COMMAND_SET_REPEAT_MODE)
                .build()

        override fun isCommandAvailable(command: Int): Boolean = when (command) {
            androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT,
            androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS,
            androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            androidx.media3.common.Player.COMMAND_SET_SHUFFLE_MODE,
            androidx.media3.common.Player.COMMAND_SET_REPEAT_MODE -> true
            else -> super.isCommandAvailable(command)
        }

        override fun hasNextMediaItem(): Boolean = true
        override fun hasPreviousMediaItem(): Boolean = true
        override fun seekToNext() = app.player.next()
        override fun seekToNextMediaItem() = app.player.next()
        override fun seekToPrevious() = app.player.previous()
        override fun seekToPreviousMediaItem() = app.player.previous()

        /*
         * A tap in the car used to load ExoPlayer directly, behind the app's back: the queue
         * on the phone stayed on the old songs, and after an online song "next" jumped back to
         * the online list. A tap now goes through the same calls as a tap in the app.
         * The session then asks for prepare and play itself; the app has done both already
         * (or is still looking an online song up), so those two are let go once.
         */
        private var handled = false

        private fun take(items: List<MediaItem>): Boolean {
            val plan = items.firstOrNull()?.mediaId?.let { plans.remove(it) } ?: return false
            handled = true
            main.post { handled = false }
            menu.run(plan)
            return true
        }

        override fun setMediaItems(items: MutableList<MediaItem>) { if (!take(items)) super.setMediaItems(items) }
        override fun setMediaItems(items: MutableList<MediaItem>, reset: Boolean) { if (!take(items)) super.setMediaItems(items, reset) }
        override fun setMediaItems(items: MutableList<MediaItem>, index: Int, fromMs: Long) { if (!take(items)) super.setMediaItems(items, index, fromMs) }
        override fun setMediaItem(item: MediaItem) { if (!take(listOf(item))) super.setMediaItem(item) }
        override fun setMediaItem(item: MediaItem, fromMs: Long) { if (!take(listOf(item))) super.setMediaItem(item, fromMs) }
        override fun setMediaItem(item: MediaItem, reset: Boolean) { if (!take(listOf(item))) super.setMediaItem(item, reset) }
        override fun prepare() { if (!handled) super.prepare() }
        override fun play() { if (!handled) super.play() }
        override fun seekToDefaultPosition() { if (!handled) super.seekToDefaultPosition() }
    }

    /** Hands [plan] to the player as an item it recognises; nothing to play = the tap is ignored. */
    private fun planned(plan: CarMenu.Plan?): MediaSession.MediaItemsWithStartPosition {
        if (plan == null) throw UnsupportedOperationException("nothing found to play")
        val id = "plan:" + planNo.incrementAndGet()
        if (plans.size > 8) plans.clear()
        plans[id] = plan
        return MediaSession.MediaItemsWithStartPosition(ImmutableList.of(MediaItem.Builder().setMediaId(id).build()), 0, 0L)
    }

    private fun <T> later(work: () -> T): ListenableFuture<T> =
        Futures.submit(java.util.concurrent.Callable { work() }, backgroundExecutor)


    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Paused when swiped away: the app's own MediaController binding used to keep
        // this service (and the whole app) alive, so stopSelf() did nothing and the
        // notification and widget kept looking like Tarab was still running.
        val stop = runCatching { app.player.onAppSwipedAway() }.getOrDefault(true)
        if (stop) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
        }
    }

    override fun onDestroy() {
        castJob.cancel()
        CrashLog.note("playback service destroyed")
        session?.run { release() }
        session = null
        runCatching { backgroundExecutor.shutdownNow() }
        com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(this)
        super.onDestroy()
    }

    // ------------------------------------------------------------ browse tree

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon()
                .add(androidx.media3.session.SessionCommand(ACTION_SHUFFLE, android.os.Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(ACTION_REPEAT, android.os.Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(ACTION_SIMILAR, android.os.Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(ACTION_FAVOURITE, android.os.Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(ACTION_SAVE, android.os.Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .setCustomLayout(customLayout())
                .build()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            // Ask Android Auto for a grid of folders and a list of tracks.
            val hints = android.os.Bundle().apply {
                putBoolean("android.media.browse.SEARCH_SUPPORTED", true)
                putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
                putInt(CarMenu.FOLDERS_AS, CarMenu.GRID)
                putInt(CarMenu.SONGS_AS, CarMenu.LIST)
            }
            val styled = LibraryParams.Builder().setExtras(hints).build()
            if (browser.packageName != packageName && browser.packageName != "com.android.systemui") learnPhotos()
            val root = MediaItem.Builder().setMediaId(CarMenu.ROOT).setMediaMetadata(
                MediaMetadata.Builder().setTitle(tr("Tarab")).setIsBrowsable(true).setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()
            ).build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, styled))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            // Built off the main thread: big libraries used to block the UI (and the car)
            // while the list was put together.
            later {
                val items = runCatching { menu.children(parentId) }
                    .onFailure { CrashLog.note("car page $parentId failed: ${it.javaClass.simpleName} ${it.message}") }.getOrDefault(emptyList())
                LibraryResult.ofItemList(ImmutableList.copyOf(PlaybackRules.carPage(items, page, pageSize)), params)
            }

        /**
         * A tap, or words said to the car ("play Amr Diab on Tarab"). The car sends only the
         * row that was tapped; [CarMenu.plan] finds the list it belongs to, so next, previous
         * and going on by itself work like in the app.
         */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val words = mediaItems.firstNotNullOfOrNull { it.requestMetadata.searchQuery }
            if (words != null) return later { planned(menu.spoken(words)) }
            val one = mediaItems.singleOrNull()
            if (one != null && one.localConfiguration == null) return later { planned(menu.plan(one.mediaId)) }
            val resolved = mediaItems.map { item -> app.library.song(item.mediaId)?.let(menu::playable) ?: item }
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(resolved, startIndex, startPositionMs))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val (parent, id) = CarIds.split(mediaId) ?: (CarMenu.SONGS to mediaId)
            val song = app.library.song(id)
            return Futures.immediateFuture(
                if (song != null) LibraryResult.ofItem(menu.songRow(parent, song), null)
                else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
            )
        }

        /** Another app adds songs to the queue by the names we published: map them to the files. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.map { item ->
                val id = CarIds.split(item.mediaId)?.second ?: item.mediaId
                app.library.song(id)?.let(menu::playable) ?: item
            }.toMutableList()
        )

        /** Browse-tree search, used by the car's search button. */
        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            // Online search on the main thread was refused by Android (network on main
            // thread), so car search only ever found songs already in the library.
            backgroundExecutor.execute {
                val found = runCatching { menu.search(query) }.getOrDefault(emptyList())
                lastSearch = query to found
                runCatching { session.notifySearchResultChanged(browser, query, found.size, params) }
            }
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            return later {
                val snapshot = lastSearch
                val items = if (snapshot?.first == query) snapshot.second
                else runCatching { menu.search(query) }.getOrDefault(emptyList())
                LibraryResult.ofItemList(ImmutableList.copyOf(PlaybackRules.carPage(items, page, pageSize)), params)
            }
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // Resume ONLY something the user was actually playing. The old version
            // invented a queue out of the library when none existed, which let a head
            // unit or the system start 25 random songs on its own.
            val songs = app.player.queue.value
            if (songs.isEmpty()) {
                // the system probes this on every connect; log it at most once a minute
                val now = System.currentTimeMillis()
                if (now - lastResumptionLog > 60_000) {
                    lastResumptionLog = now
                    CrashLog.note("resumption asked for, but nothing was playing — declined")
                }
                return Futures.immediateFailedFuture(
                    UnsupportedOperationException("nothing to resume")
                )
            }
            CrashLog.note("resumption requested by the system/car for ${songs.size} tracks")
            return Futures.immediateFuture(
                planned(CarMenu.Plan.Songs(songs, app.player.currentQueueIndex().coerceIn(0, songs.lastIndex), app.player.position.value))
            )
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_SHUFFLE -> app.player.toggleShuffle()
                ACTION_REPEAT -> app.player.cycleRepeat()
                ACTION_SIMILAR -> similar()
                ACTION_FAVOURITE -> app.player.current.value?.let { app.library.toggleFavorite(it) }
                ACTION_SAVE -> app.player.saveCurrentStream(app.downloads)
            }
            // refresh the labels (Shuffle → Shuffle on, Repeat → Repeat one, …)
            runCatching { this@PlaybackService.session?.setCustomLayout(customLayout()) }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    /** The song goes on, and what follows sounds like it (or is by the same singer). */
    private fun similar() {
        val now = app.player.current.value ?: return
        val song = app.library.song(now.id) ?: return       // an online song has its own radio already
        backgroundExecutor.execute {
            val next = runCatching { Smart.soundsLike(song, app.library) }.getOrDefault(emptyList())
                .ifEmpty { app.library.songs.value.filter { it.id != song.id && it.artist == song.artist }.shuffled() }
            if (next.isNotEmpty()) main.post { runCatching { app.player.playAfterThis(song, next) } }
        }
    }

    // Buttons Android Auto renders next to the transport controls.
    private fun customLayout(): com.google.common.collect.ImmutableList<androidx.media3.session.CommandButton> {
        val shuffleOn = runCatching { app.player.shuffle.value }.getOrDefault(false)
        val repeat = runCatching { app.player.repeat.value.name }.getOrDefault("OFF")
        fun button(action: String, name: String, icon: Int) =
            androidx.media3.session.CommandButton.Builder()
                .setDisplayName(tr(name))
                .setIconResId(icon)
                .setSessionCommand(androidx.media3.session.SessionCommand(action, android.os.Bundle.EMPTY))
                .setEnabled(true)
                .build()
        val now = runCatching { app.player.current.value }.getOrNull()
        val loved = now != null && app.library.isFavorite(now)
        val online = runCatching { app.player.streaming.value }.getOrDefault(false)
        // the car draws every button in one colour, so "on" is a filled shape, not a colour
        return com.google.common.collect.ImmutableList.of(
            button(
                ACTION_SHUFFLE,
                if (shuffleOn) "Shuffle on" else "Shuffle",
                if (shuffleOn) R.drawable.ic_auto_shuffle_on else R.drawable.ic_auto_shuffle
            ),
            button(
                ACTION_REPEAT,
                when (repeat) { "ALL" -> "Repeat all"; "ONE" -> "Repeat one"; else -> "Repeat" },
                when (repeat) { "ALL" -> R.drawable.ic_auto_repeat_on; "ONE" -> R.drawable.ic_auto_repeat_one; else -> R.drawable.ic_auto_repeat }
            ),
            button(ACTION_FAVOURITE, "Favourite", if (loved) R.drawable.ic_auto_heart else R.drawable.ic_auto_heart_off),
            if (online) button(ACTION_SAVE, "Save offline", R.drawable.ic_auto_save)
            else button(ACTION_SIMILAR, "Sounds like this", R.drawable.ic_auto_similar)
        )
    }

    private val backgroundExecutor: java.util.concurrent.ExecutorService =
        java.util.concurrent.Executors.newCachedThreadPool { r ->
            Thread(r, "auto-search").apply { isDaemon = true }
        }

    private var lastResumptionLog = 0L
    @Volatile private var lastSearch: Pair<String, List<MediaItem>>? = null

    companion object {
        private const val ACTION_SHUFFLE = "com.ahmedsoliman.asmusic.SHUFFLE"
        private const val ACTION_REPEAT = "com.ahmedsoliman.asmusic.REPEAT"
        private const val ACTION_SIMILAR = "com.ahmedsoliman.asmusic.SIMILAR"
        private const val ACTION_FAVOURITE = "com.ahmedsoliman.asmusic.FAVOURITE"

        private const val ACTION_SAVE = "com.ahmedsoliman.asmusic.SAVE"
    }
}
