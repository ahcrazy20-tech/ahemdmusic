package com.ahmedsoliman.asmusic.core

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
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
import java.io.File
import kotlinx.coroutines.launch

/**
 * Background playback, lock-screen / Now Bar controls **and Android Auto**.
 *
 * This was a plain `MediaSessionService`; it is now a `MediaLibraryService`, which is
 * what a car head unit, Wear OS or Assistant connects to in order to *browse* the
 * library rather than only control the current track. The browse tree is:
 *
 *     root ├── Songs        (everything, sorted)
 *          ├── Playlists    (your playlists, then their tracks)
 *          ├── Favourites
 *          └── On repeat    (most played)
 *
 * It still reuses the single app-wide ExoPlayer, so what plays in the car is exactly
 * what plays in the app.
 */
class PlaybackService : MediaLibraryService() {

    private var session: MediaLibrarySession? = null

    private val app: AsMusicApp get() = application as AsMusicApp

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
    }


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
                .add(androidx.media3.session.SessionCommand(ACTION_NEXT, android.os.Bundle.EMPTY))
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
                putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2) // grid
                putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)  // list
            }
            val styled = LibraryParams.Builder().setExtras(hints).build()
            return Futures.immediateFuture(
                LibraryResult.ofItem(browsable(ROOT, "Tarab"), styled)
            )
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            // Built off the main thread: AI stations and big libraries used to block the
            // UI (and the car) while the list was put together.
            Futures.submit(java.util.concurrent.Callable { children(parentId, params) }, backgroundExecutor)

        private fun children(parentId: String, params: LibraryParams?): LibraryResult<ImmutableList<MediaItem>> {
            val items: List<MediaItem> = when {
                parentId == ROOT -> listOf(
                    browsable(NODE_STATIONS, "AI stations"),
                    browsable(NODE_RECENT, "Recently played"),
                    browsable(NODE_SONGS, "Songs"),
                    browsable(NODE_PLAYLISTS, "Playlists"),
                    browsable(NODE_FAVS, "Favourites"),
                    browsable(NODE_TOP, "On repeat"),
                    browsable(NODE_ARTISTS, "Artists")
                )

                // Tap a station on the car screen and the AI builds the set.
                parentId == NODE_STATIONS -> STATIONS.map { (id, label) ->
                    browsable("$PREFIX_STATION$id", label)
                }

                parentId.startsWith(PREFIX_STATION) ->
                    station(parentId.removePrefix(PREFIX_STATION)).map(::playable)

                parentId == NODE_RECENT -> {
                    val seen = LinkedHashSet<String>()
                    PlayHistory.all().reversed()
                        .mapNotNull { e -> app.library.song(e.songId) }
                        .filter { seen.add(it.id) }
                        .take(40)
                        .map(::playable)
                }

                parentId == NODE_ARTISTS ->
                    app.library.artists().take(60).map { (name, count) ->
                        val first = app.library.songs.value.firstOrNull { it.artist == name && Artwork.file(it.id).exists() }
                        browsable("$PREFIX_ARTIST$name", "$name · $count", first?.let { Artwork.file(it.id) })
                    }

                parentId.startsWith(PREFIX_ARTIST) -> {
                    val artist = parentId.removePrefix(PREFIX_ARTIST)
                    app.library.songs.value.filter { it.artist.equals(artist, true) }.map(::playable)
                }

                parentId == NODE_SONGS ->
                    app.library.sorted(app.prefs.sort.value).map(::playable)

                parentId == NODE_FAVS -> {
                    val favs = app.library.favorites.value
                    app.library.songs.value.filter { favs.contains(it.id) }.map(::playable)
                }

                parentId == NODE_TOP -> {
                    val counts = app.library.playCounts.value
                    app.library.songs.value
                        .sortedByDescending { counts[it.id] ?: 0 }
                        .take(50)
                        .map(::playable)
                }

                parentId == NODE_PLAYLISTS ->
                    app.library.playlists.value.map { browsable("$PREFIX_PLAYLIST${it.id}", it.name) }

                parentId.startsWith(PREFIX_PLAYLIST) -> {
                    val id = parentId.removePrefix(PREFIX_PLAYLIST)
                    val pl = app.library.playlists.value.firstOrNull { it.id == id }
                    pl?.songIds?.mapNotNull { sid -> app.library.song(sid) }?.map(::playable).orEmpty()
                }

                else -> emptyList()
            }
            // Remember the listing: when the driver taps one song we must be able to
            // queue the whole folder, otherwise the car gets a one-item queue with no
            // "next" — which is exactly what happened with the stations.
            if (items.isNotEmpty()) {
                servedChildren[parentId] = items
                items.forEach { itemParent[it.mediaId] = parentId }
            }
            return LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
        }

        /**
         * Android Auto sends only the item that was tapped. Expand it back into the
         * list it came from and start at that position, so next/previous and auto-advance
         * work exactly like they do in the app.
         */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // A voice search already carries its own list — leave it alone.
            val searchQuery = mediaItems.firstNotNullOfOrNull { it.requestMetadata.searchQuery }
            if (!searchQuery.isNullOrBlank()) {
                return Futures.submit(
                    java.util.concurrent.Callable {
                        val list = voiceSearch(searchQuery)
                        MediaSession.MediaItemsWithStartPosition(list, 0, 0L)
                    },
                    backgroundExecutor
                )
            }

            if (mediaItems.size == 1) {
                val tapped = mediaItems[0].mediaId
                val parent = itemParent[tapped]
                val siblings = parent?.let { servedChildren[it] }
                if (siblings != null && siblings.size > 1) {
                    val index = siblings.indexOfFirst { it.mediaId == tapped }.coerceAtLeast(0)
                    val resolved = siblings.map { item ->
                        app.library.song(item.mediaId)?.let(::playable) ?: item
                    }
                    return Futures.immediateFuture(
                        MediaSession.MediaItemsWithStartPosition(resolved, index, startPositionMs)
                    )
                }
            }

            val resolved = mediaItems.map { item ->
                app.library.song(item.mediaId)?.let(::playable) ?: item
            }
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(resolved, startIndex, startPositionMs)
            )
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val song = app.library.song(mediaId)
            return Futures.immediateFuture(
                if (song != null) LibraryResult.ofItem(playable(song), null)
                else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
            )
        }

        /**
         * The car (and Gemini / Assistant) asks for real playable items.
         *
         * Two shapes arrive here:
         *  · an item with a `mediaId` we published in the browse tree → map back to the file;
         *  · an item with **`requestMetadata.searchQuery`** set — that is voice: *"play
         *    Amr Diab on AS Music"*. We answer from the library first, and fall back to
         *    an online search resolved to a streamable URL, so a voice request works even
         *    for songs that were never downloaded.
         */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val query = mediaItems.firstNotNullOfOrNull {
                it.requestMetadata.searchQuery?.takeIf { q -> q.isNotBlank() }
            }
            if (query != null) {
                return Futures.submit(
                    java.util.concurrent.Callable { voiceSearch(query) },
                    backgroundExecutor
                )
            }
            val resolved = mediaItems.map { item ->
                val song = app.library.song(item.mediaId)
                if (song != null) playable(song) else item
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }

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
                val found = runCatching { voiceSearch(query) }.getOrDefault(mutableListOf())
                lastSearch = query
                lastSearchResults = found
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
            return Futures.submit(java.util.concurrent.Callable {
                val items = if (query == lastSearch && lastSearchResults.isNotEmpty()) lastSearchResults
                else runCatching { voiceSearch(query) }.getOrDefault(mutableListOf())
                // search results are their own "folder" so a tap queues all of them
                if (items.isNotEmpty()) {
                    servedChildren[SEARCH_NODE] = items
                    items.forEach { itemParent[it.mediaId] = SEARCH_NODE }
                }
                LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
            }, backgroundExecutor)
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
                MediaSession.MediaItemsWithStartPosition(
                    songs.map(::playable),
                    app.player.currentQueueIndex().coerceIn(0, songs.lastIndex),
                    0L
                )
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
                ACTION_NEXT -> app.player.next()
                ACTION_FAVOURITE -> app.player.current.value?.let { app.library.toggleFavorite(it) }
                ACTION_SAVE -> app.player.saveCurrentStream(app.downloads)
            }
            // refresh the labels (Shuffle → Shuffle on, Repeat → Repeat one, …)
            runCatching { this@PlaybackService.session?.setCustomLayout(customLayout()) }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    /**
     * Car "stations". Everything you own is matched against the mood first, so a station
     * starts instantly and works with no signal; the AI only refines the order when a key
     * is configured. Deliberately no network call on the car's critical path.
     */
    private fun station(id: String): List<Song> {
        val all = app.library.songs.value
        if (all.isEmpty()) return emptyList()
        val counts = app.library.playCounts.value
        val favs = app.library.favorites.value

        if (id.startsWith("trip")) {
            val min = id.removePrefix("trip").toIntOrNull() ?: 30
            return TripMix.build(app.library, min)
        }
        val base = when (id) {
            "favourites" -> all.filter { favs.contains(it.id) }
            "drive" -> all.sortedByDescending { (counts[it.id] ?: 0) }.take(40)
            "fresh" -> all.sortedByDescending { it.addedAt }.take(40)
            "rediscover" -> all.filter { (counts[it.id] ?: 0) == 0 }
            else -> all
        }.ifEmpty { all }

        val picked = runCatching {
            if (app.ai.isConfigured() && id !in setOf("favourites", "fresh")) {
                Smart.dj(STATIONS.firstOrNull { it.first == id }?.second ?: id, app.library, app.ai)
            } else emptyList()
        }.getOrDefault(emptyList())

        return (picked.ifEmpty { base.shuffled() }).take(40)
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
        return com.google.common.collect.ImmutableList.of(
            button(
                ACTION_SHUFFLE,
                if (shuffleOn) "Shuffle on" else "Shuffle",
                R.drawable.ic_auto_shuffle
            ),
            button(
                ACTION_REPEAT,
                when (repeat) { "ALL" -> "Repeat all"; "ONE" -> "Repeat one"; else -> "Repeat" },
                R.drawable.ic_auto_repeat
            ),
            button(ACTION_NEXT, "Next", R.drawable.ic_auto_next),
            button(ACTION_FAVOURITE, "Favourite", R.drawable.ic_auto_heart),
            button(ACTION_SAVE, "Save offline", R.drawable.ic_auto_save)
        )
    }

    private val backgroundExecutor: java.util.concurrent.ExecutorService =
        java.util.concurrent.Executors.newCachedThreadPool { r ->
            Thread(r, "auto-search").apply { isDaemon = true }
        }

    private var lastResumptionLog = 0L
    @Volatile private var lastSearch: String = ""
    @Volatile private var lastSearchResults: MutableList<MediaItem> = mutableListOf()

    /** mediaId -> the node it was listed under, filled in by onGetChildren. */
    private val itemParent = java.util.Collections.synchronizedMap(HashMap<String, String>())

    /** node -> the exact list we handed the car, so taps can restore the full queue. */
    private val servedChildren =
        java.util.Collections.synchronizedMap(HashMap<String, List<MediaItem>>())

    /**
     * Library first (instant, offline), then the normal multi-source online search with
     * the URL resolved up front so the car can start playing straight away.
     */
    private fun voiceSearch(query: String): MutableList<MediaItem> {
        // "play something calm", "old Amr Diab songs": understood in Arabic and English
        runCatching {
            val cmd = VoiceAssistant.parse(query, app.ai)
            if (cmd.mood.isNotBlank()) {
                val mood = Smart.dj(cmd.mood, app.library, app.ai)
                if (mood.isNotEmpty()) return mood.take(30).map(::playable).toMutableList()
            }
            if (cmd.artist.isNotBlank()) {
                val byArtist = app.library.songs.value.filter { Catalog.sameName(it.artist, cmd.artist) }
                if (byArtist.isNotEmpty()) return byArtist.take(30).map(::playable).toMutableList()
            }
        }
        val q = query.trim().lowercase()
        val local = app.library.songs.value.filter {
            "${it.artist} ${it.title}".lowercase().contains(q) ||
                q.split(' ').filter { w -> w.length > 2 }.any { w ->
                    "${it.artist} ${it.title}".lowercase().contains(w)
                }
        }
        if (local.isNotEmpty()) return local.take(30).map(::playable).toMutableList()

        // Not a literal title? Let the brain decide what was meant ("something calm
        // for the drive") and search for that instead.
        val effective = runCatching {
            val cmd = AiBrain.route(query, app.ai)
            if (cmd.query.isNotBlank()) cmd.query else query
        }.getOrDefault(query)

        val online = runCatching { SearchEngine.search(effective, budgetSec = 10) }
            .getOrDefault(emptyList())
            .take(8)
        val out = ArrayList<MediaItem>()
        for (r in online) {
            val resolved = runCatching {
                if (r.directUrl != null) Sources.resolveDirect(r.directUrl)
                else Resolver.resolveForStream(r.vid, budgetSec = 20)
            }.getOrNull() ?: continue
            out.add(
                MediaItem.Builder()
                    .setMediaId("stream:" + r.vid)
                    .setUri(Uri.parse(Net.sanitize(resolved.url)))
                    .apply { if (resolved.hls) setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8) }
                    .setCustomCacheKey(StreamPick.cacheKey("stream:" + r.vid, resolved.backend, resolved.ext))
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(resolved.title ?: r.title)
                            .setArtist(r.artist)
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                            .apply {
                                // the car can't load web images: use the cached cover, else a tile
                                val cached = Artwork.file("stream:" + r.vid)
                                val file = if (cached.exists()) cached else CarTiles.tile(this@PlaybackService, "song_" + r.artist, r.artist.take(1).uppercase())
                                file?.let { carArtUri(it) }?.let { setArtworkUri(it) }
                            }
                            .build()
                    )
                    .build()
            )
            if (out.size >= 4) break        // enough to start; the car wants a fast answer
        }
        return out
    }

    private fun browsable(id: String, name: String, cover: File? = null): MediaItem {
        val title = tr(name)
        // Folders without a picture show a warning triangle in the car's grid.
        val art = cover?.takeIf { it.exists() } ?: CarTiles.tile(this, id, title.substringBefore(" · "))
        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .apply { art?.let { carArtUri(it) }?.let { setArtworkUri(it) } }
                    .build()
            )
            .build()
    }

    /**
     * content:// URI for a cover, readable by Android Auto (and the system media UI),
     * which can't open file:// paths in this app's private storage.
     */
    private fun carArtUri(art: File): Uri? = runCatching {
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.art", art)
        listOf(
            "com.google.android.projection.gearhead",   // Android Auto
            "com.android.systemui",
            "com.google.android.autosimulator"
        ).forEach { pkg ->
            runCatching { grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        uri
    }.getOrNull()

    private fun playable(song: Song): MediaItem {
        val art = Artwork.file(song.id)
        return MediaItem.Builder()
            .setMediaId(song.id)
            .setUri(Uri.fromFile(File(song.path)))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .apply {
                        val file = if (art.exists()) art else CarTiles.tile(this@PlaybackService, "song_" + song.artist, song.artist.take(1).uppercase())
                        file?.let { carArtUri(it) }?.let { setArtworkUri(it) }
                    }
                    .build()
            )
            .build()
    }

    companion object {
        private const val ACTION_SHUFFLE = "com.ahmedsoliman.asmusic.SHUFFLE"
        private const val ACTION_REPEAT = "com.ahmedsoliman.asmusic.REPEAT"
        private const val ACTION_NEXT = "com.ahmedsoliman.asmusic.NEXT"
        private const val ACTION_FAVOURITE = "com.ahmedsoliman.asmusic.FAVOURITE"

        private const val ACTION_SAVE = "com.ahmedsoliman.asmusic.SAVE"

        private val STATIONS = listOf(
            "drive" to "Drive",
            "trip20" to "20-min trip",
            "trip45" to "45-min trip",
            "trip90" to "90-min trip",
            "chill" to "Chill",
            "hype" to "Hype",
            "arabic" to "Arabic",
            "favourites" to "Favourites",
            "fresh" to "Just added",
            "rediscover" to "Rediscover"
        )

        private const val NODE_STATIONS = "as_stations"
        private const val NODE_RECENT = "as_recent"
        private const val NODE_ARTISTS = "as_artists"
        private const val PREFIX_STATION = "as_st_"
        private const val PREFIX_ARTIST = "as_ar_"

        private const val SEARCH_NODE = "as_search"
        private const val ROOT = "as_root"
        private const val NODE_SONGS = "as_songs"
        private const val NODE_PLAYLISTS = "as_playlists"
        private const val NODE_FAVS = "as_favs"
        private const val NODE_TOP = "as_top"
        private const val PREFIX_PLAYLIST = "as_pl_"
    }
}
