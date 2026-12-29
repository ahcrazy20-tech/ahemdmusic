package com.ahmedsoliman.asmusic.ui

import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.lazy.itemsIndexed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.ahmedsoliman.asmusic.AsMusicApp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import kotlinx.coroutines.launch
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import com.ahmedsoliman.asmusic.core.RepeatMode
import com.ahmedsoliman.asmusic.core.formatTime

@Composable
fun AppRoot(app: AsMusicApp, initialTab: Int = TAB_HOME) {
    val prefs = remember(app) { app.getSharedPreferences("tarab_ui", 0) }
    val style = remember { mutableStateOf(prefs.getBoolean("premium", true)) }
    androidx.compose.runtime.CompositionLocalProvider(TarabStyle provides style) {
        TarabRoot(app, initialTab)
    }
}

internal val TarabStyle = androidx.compose.runtime.compositionLocalOf<androidx.compose.runtime.MutableState<Boolean>> { mutableStateOf(false) }

@Composable
private fun TarabRoot(app: AsMusicApp, initialTab: Int) {
    val premium = TarabStyle.current.value
    val homeState = androidx.compose.foundation.lazy.rememberLazyListState()
    val cardVisible by remember(homeState) {
        androidx.compose.runtime.derivedStateOf {
            val layout = homeState.layoutInfo
            layout.visibleItemsInfo.any { it.key == "resume" && it.offset + it.size / 2 >= layout.viewportStartOffset &&
                it.offset + it.size / 2 < layout.viewportEndOffset }
        }
    }
    var tab by remember { mutableStateOf(initialTab.coerceIn(0, TAB_HOME)) }
    var safeBanner by remember { mutableStateOf(app.safeMode) }
    var showPlayer by remember { mutableStateOf(false) }
    var showUpNext by remember { mutableStateOf(false) }

    val current by app.player.current.collectAsState()
    val isPlaying by app.player.isPlaying.collectAsState()
    val flash by app.downloads.flash.collectAsState()
    val tasks by app.downloads.tasks.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val pendingShare by com.ahmedsoliman.asmusic.core.ShareLinks.pending.collectAsState()
    pendingShare?.let { sh ->
        SharedLinkDialog(app, sh) { com.ahmedsoliman.asmusic.core.ShareLinks.pending.value = null }
    }
    val roomInvite by com.ahmedsoliman.asmusic.core.Room.invite.collectAsState()
    roomInvite?.let { code -> RoomScreen(app, code) { com.ahmedsoliman.asmusic.core.Room.invite.value = null } }
    // a Spotify link (or a song list) shared to Tarab from another app
    val sharedImport by com.ahmedsoliman.asmusic.core.SpotifyImport.pendingText.collectAsState()
    sharedImport?.let { t ->
        ImportListDialog(app, initialText = t) { com.ahmedsoliman.asmusic.core.SpotifyImport.pendingText.value = null }
    }
    val update by com.ahmedsoliman.asmusic.core.Updater.available.collectAsState()
    val updateDismissed by com.ahmedsoliman.asmusic.core.Updater.dismissed.collectAsState()
    update?.let { u ->
        if (!updateDismissed) UpdateDialog(u) { com.ahmedsoliman.asmusic.core.Updater.dismissed.value = true }
    }

    // After a crash: say so plainly and offer the report (nothing leaves the phone
    // unless the person shares it).
    var lastCrash by remember { mutableStateOf(com.ahmedsoliman.asmusic.core.CrashLog.pendingCrash()) }
    lastCrash?.let { crash ->
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        fun done() { com.ahmedsoliman.asmusic.core.CrashLog.dismissPending(); lastCrash = null }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { done() },
            title = { Text("Tarab closed unexpectedly") },
            text = {
                androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    Text("A crash report was saved on this phone. Sharing it is the fastest way to get the cause fixed. Nothing is sent unless you share it.")
                    Text(
                        crash.lines().drop(1).firstOrNull { it.isNotBlank() }?.trim()?.take(160) ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (app.safeMode) Text("Safe mode is on for now, so the app opens with extras switched off.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { com.ahmedsoliman.asmusic.core.CrashLog.share(ctx); done() }) { Text("Share report") }
            },
            dismissButton = {
                androidx.compose.foundation.layout.Row {
                    TextButton(onClick = {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(com.ahmedsoliman.asmusic.core.CrashLog.report()))
                        done()
                    }) { Text("Copy") }
                    TextButton(onClick = { done() }) { Text("Not now") }
                }
            }
        )
    }

    LaunchedEffect(flash) {
        flash?.let { f ->
            app.downloads.consumeFlash()
            // short and non-blocking even with a button ("Download anyway")
            val r = snackbar.showSnackbar(
                message = com.ahmedsoliman.asmusic.core.tr(f.text),
                actionLabel = f.actionLabel?.let { com.ahmedsoliman.asmusic.core.tr(it) },
                withDismissAction = false,
                duration = SnackbarDuration.Short
            )
            if (r == SnackbarResult.ActionPerformed) runCatching { f.action?.invoke() }
        }
    }

    // Samsung DeX, the Ultra unfolded on a monitor, or plain landscape: a side rail
    // beats a bottom bar once the window is wide.
    val wide = LocalConfiguration.current.screenWidthDp >= 720
    val navItems = listOf(
        Triple("Home", AsIcons.Home, TAB_HOME),
        Triple("Discover", AsIcons.Search, 1),
        Triple("Library", AsIcons.LibraryMusic, 0),
        Triple("Lists", AsIcons.Playlist, 2),
        Triple("Downloads", AsIcons.Download, 3),
        Triple("More", AsIcons.More, 6)
    )
    // Browser (4) and Settings (5) live under More (6)
    val navSelected = if (tab in 4..6) 6 else tab
    val downloadBusy = tasks.any {
        it.state.name == "DOWNLOADING" || it.state.name == "QUEUED" || it.state.name == "RESOLVING"
    }

    Box(modifier = Modifier.fillMaxSize().background(LocalAppGradient.current)) {
        val animBg by app.prefs.animBg.collectAsState()
        if (animBg && !safeBanner) AuroraBackground()
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        bottomBar = {
            Column {
                if (safeBanner) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Safe mode: Tarab crashed twice, so extras are off (auto-checks, resume, animations).",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f)
                            )
                            val bannerCtx = androidx.compose.ui.platform.LocalContext.current
                            TextButton(onClick = { com.ahmedsoliman.asmusic.core.CrashLog.share(bannerCtx) }) { Text("Report") }
                            TextButton(onClick = { app.leaveSafeMode(); safeBanner = false }) { Text("Exit safe mode") }
                        }
                    }
                }
                val buffering by app.player.buffering.collectAsState()
                val streaming by app.player.streaming.collectAsState()
                if (buffering != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            buffering!!,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
                val sleepLeft by app.player.sleepLeft.collectAsState()
                if (sleepLeft > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { app.player.cancelSleepTimer() }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Sleep timer on · music stops in $sleepLeft min",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                // with big letters the sentence wraps and the button keeps its line
                                modifier = Modifier.weight(1f).padding(end = 10.dp)
                            )
                            Text(
                                "TAP TO CANCEL",
                                maxLines = 1,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                if (!premium || tab != TAB_HOME || !cardVisible) current?.let { song ->
                    MiniPlayer(
                        app = app,
                        song = song,
                        isPlaying = isPlaying,
                        onOpen = { showPlayer = true },
                        onQueue = { showUpNext = true },
                        onSave = if (streaming) ({ if (app.player.saveCurrentStream(app.downloads)) tab = 3 }) else null
                    )
                }
                if (!wide) GlassNavBar(navItems.map { it.first to it.second }, navItems.indexOfFirst { it.third == navSelected }, if (downloadBusy) navItems.indexOfFirst { it.third == 3 } else -1) { tab = navItems[it].third }
            }
        }
    ) { padding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (wide) {
                NavigationRail(containerColor = androidx.compose.ui.graphics.Color.Transparent) {
                    navItems.forEach { (label, icon, index) ->
                        val badge = index == 3 && downloadBusy
                        NavigationRailItem(
                            selected = navSelected == index,
                            onClick = { tab = index },
                            icon = {
                                Icon(
                                    icon,
                                    contentDescription = label,
                                    modifier = Modifier.size(22.dp),
                                    tint = if (badge && tab != index) MaterialTheme.colorScheme.primary
                                    else androidx.compose.ui.graphics.Color.Unspecified
                                )
                            },
                            label = {
                                // One line always: "Downloads" used to wrap into "Downloa/ds".
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = androidx.compose.ui.unit.TextUnit(10.5f, androidx.compose.ui.unit.TextUnitType.Sp),
                                        letterSpacing = androidx.compose.ui.unit.TextUnit(0f, androidx.compose.ui.unit.TextUnitType.Sp)
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Visible
                                )
                            }
                        )
                    }
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
            // Tabs settle in: a quick fade with a slight lift and zoom, like a page landing.
            androidx.compose.animation.AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260, delayMillis = 40)) +
                        androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(300), initialScale = 0.97f) +
                        androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(300)) { it / 40 }) togetherWith
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140))
                },
                label = "tab"
            ) { shown ->
            when (shown) {
                0 -> LibraryScreen(app) { showPlayer = true }
                1 -> DiscoverScreen(app)
                2 -> PlaylistsScreen(app)
                3 -> DownloadsScreen(app)
                4 -> BrowserScreen(app)
                5 -> SettingsScreen(app)
                TAB_HOME -> HomeScreen(app, homeState, { showPlayer = true }, { showUpNext = true }) { tab = it }
                else -> MoreScreen(app) { tab = it }
                }
            }
            }
        }
    }
        if (premium && !showPlayer && !safeBanner) {
            TarabActivityPill(current?.title, isPlaying, downloadBusy && tab != 3,
                Modifier.align(Alignment.TopCenter), { showPlayer = true }, { tab = 3 })
        }
        SplashOverlay()
        // back goes Home first, then leaves the app
        androidx.activity.compose.BackHandler(enabled = tab != TAB_HOME && tab != 4) { tab = if (tab == 5) 6 else TAB_HOME }
        androidx.activity.compose.BackHandler(enabled = showPlayer) { showPlayer = false }
        androidx.compose.animation.AnimatedVisibility(
            visible = showPlayer && current != null,
            enter = androidx.compose.animation.slideInVertically(
                androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 380f)
            ) { it } + androidx.compose.animation.fadeIn() +
                androidx.compose.animation.scaleIn(initialScale = 0.92f),
            exit = androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(280)) { it } +
                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(280))
        ) {
            NowPlaying(app, onClose = { showPlayer = false }, onQueue = { showUpNext = true })
        }
    }

    // a page asked for by voice or in the chat; the chat closes itself first
    val go by com.ahmedsoliman.asmusic.core.AppNav.go.collectAsState()
    LaunchedEffect(go) {
        val to = go ?: return@LaunchedEffect
        kotlinx.coroutines.delay(250)
        showPlayer = false; showUpNext = false
        when {
            to.startsWith("artist:") -> ArtistPageStore.open.value = to.removePrefix("artist:")
            to.startsWith("settings") -> {
                tab = 5
                com.ahmedsoliman.asmusic.core.AppNav.settings.value = to.substringAfter(':', "")
            }
            to == "player" -> showPlayer = true
            to == "queue" -> showUpNext = true
            to.startsWith("sing:") -> app.library.song(to.removePrefix("sing:"))?.let { StudioStore.open.value = StudioPage.Sing(it) }
            to.startsWith("video:") -> app.library.song(to.removePrefix("video:"))?.let { StudioStore.open.value = StudioPage.Video(it) }
            to == "studio" -> StudioStore.open.value = StudioPage.Home
            to == "hum" -> StudioStore.open.value = StudioPage.Hum
            to == "party" -> StudioStore.open.value = StudioPage.Party
            to.startsWith("mash:") -> StudioStore.open.value = StudioPage.Mash(app.library.song(to.removePrefix("mash:")))
            to.startsWith("mixer") -> StudioStore.open.value = StudioPage.Mixer(app.library.song(to.substringAfter(':', "")))
            to.startsWith("clean") -> StudioStore.open.value = StudioPage.Clean(app.library.song(to.substringAfter(':', "")))
            to.startsWith("chords") -> StudioStore.open.value = StudioPage.Players(app.library.song(to.substringAfter(':', "")))
            to.startsWith("story") -> StudioStore.open.value = StudioPage.Tale(to.substringAfter(':', "").ifEmpty { null })
            to == "guess" -> StudioStore.open.value = StudioPage.Guess
            else -> {
                val at = mapOf("home" to TAB_HOME, "library" to 0, "discover" to 1, "playlists" to 2, "downloads" to 3, "browser" to 4)[to]
                tab = at ?: 6
                if (at == null) com.ahmedsoliman.asmusic.core.AppNav.sheet.value = to
            }
        }
        com.ahmedsoliman.asmusic.core.AppNav.go.value = null
    }

    val explorerOpen by ArtistExplorerStore.open.collectAsState()
    if (explorerOpen) ArtistExplorer(app) { ArtistExplorerStore.open.value = false }
    val artistOpen by ArtistPageStore.open.collectAsState()
    artistOpen?.let { n -> ArtistPage(app, n) { ArtistPageStore.open.value = null } }

    val albumOpen by AlbumPageStore.open.collectAsState()
    albumOpen?.let { a -> AlbumPage(app, a) { AlbumPageStore.open.value = null } }

    StudioHost(app)

    val infoOpen by SongInfoStore.open.collectAsState()
    infoOpen?.let { s -> SongInfoPage(app, s) { SongInfoStore.open.value = null; if (ArtistPageStore.open.value != null) showPlayer = false } }

    if (showUpNext) {
        val streamQ by app.player.streamQueue.collectAsState()
        val localQ by app.player.queue.collectAsState()
        val isStreaming by app.player.streaming.collectAsState()
        val radio by app.player.radioMode.collectAsState()
        val queue = if (isStreaming) streamQ else emptyList()
        val playingNow by app.player.current.collectAsState()
        val dlTasks by app.downloads.tasks.collectAsState()
        // Match the row to the song actually playing, not a remembered index.
        val nowIndex = if (isStreaming) {
            val id = playingNow?.id
            queue.indexOfFirst { r -> id != null && id == "stream:" + r.vid.ifBlank { r.title.hashCode().toString() } }
                .takeIf { it >= 0 } ?: app.player.currentStreamIndex()
        } else {
            localQ.indexOfFirst { it.id == playingNow?.id }.takeIf { it >= 0 } ?: app.player.currentQueueIndex()
        }
        // open on the song that is playing, not at the top of a long list
        val queueAt = androidx.compose.foundation.lazy.rememberLazyListState((nowIndex - 1).coerceAtLeast(0))
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showUpNext = false },
            title = { Text(if (isStreaming) "Up next · online" else "Up next · ${localQ.size} in queue") },
            text = {
                Column(modifier = Modifier.heightIn(max = 420.dp)) {
                    if (isStreaming) Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Endless radio", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Keep playing similar songs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = radio,
                            onCheckedChange = { app.player.setRadioMode(it) }
                        )
                    }
                    if (!isStreaming) {
                        // The local queue: jump, remove, or move a track up.
                        androidx.compose.foundation.lazy.LazyColumn(state = queueAt) {
                            itemsIndexed(localQ) { i, song ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { app.player.jumpTo(i) }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        if (i == nowIndex) "▶" else "${i + 1}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (i == nowIndex) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.width(28.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        RawText(
                                            song.title,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = if (i == nowIndex) FontWeight.Bold else FontWeight.Normal
                                        )
                                        RawText(
                                            song.artist,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (i > 0) IconButton(onClick = { app.player.moveInQueue(i, i - 1) }) {
                                        Icon(AsIcons.Up, contentDescription = "Move up")
                                    }
                                    if (i != nowIndex) IconButton(onClick = { app.player.removeFromQueue(i) }) {
                                        Icon(AsIcons.Close, contentDescription = "Remove")
                                    }
                                }
                            }
                        }
                    } else androidx.compose.foundation.lazy.LazyColumn(state = queueAt) {
                        itemsIndexed(queue) { i, r ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { app.player.playOnlineAt(i) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (i == nowIndex) "▶" else "${i + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (i == nowIndex) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(28.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    RawText(
                                        r.title,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = if (i == nowIndex) FontWeight.Bold else FontWeight.Normal
                                    )
                                    RawText(
                                        r.artist,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                val queued = dlTasks.any { it.vid == r.vid && r.vid.isNotBlank() }
                                IconButton(enabled = !queued, onClick = { app.downloads.enqueue(r) }) {
                                    Icon(
                                        if (queued) AsIcons.Check else AsIcons.Download,
                                        contentDescription = if (queued) "Queued" else "Download",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (i != nowIndex) IconButton(onClick = { app.player.removeFromStreamQueue(i) }) {
                                    Icon(AsIcons.Close, contentDescription = "Remove")
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = if (isStreaming || localQ.size < 2) null else ({
                TextButton(onClick = {
                    val pl = com.ahmedsoliman.asmusic.core.AppControl.saveQueue(app, "")
                    android.widget.Toast.makeText(app, com.ahmedsoliman.asmusic.core.tr(pl.text), android.widget.Toast.LENGTH_SHORT).show()
                    showUpNext = false
                }) { Text("Save as a playlist") }
            }),
            confirmButton = { TextButton(onClick = { showUpNext = false }) { Text("Close") } }
        )
    }


}

/**
 * The floating now-playing card above the tab bar. Glass card washed with the
 * cover's colour; swipe it sideways to skip, tap to open the player.
 */
@Composable
private fun MiniPlayer(
    app: AsMusicApp,
    song: com.ahmedsoliman.asmusic.core.Song,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onQueue: () -> Unit,
    onSave: (() -> Unit)? = null
) {
    val position by app.player.position.collectAsState()
    val duration by app.player.duration.collectAsState()
    val accentRaw = rememberArtAccent(song)
    val accent by androidx.compose.animation.animateColorAsState(accentRaw, label = "ma")
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val dx = remember { androidx.compose.animation.core.Animatable(0f) }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .graphicsLayer { translationX = dx.value; alpha = 1f - (kotlin.math.abs(dx.value) / 700f).coerceIn(0f, 0.5f) }
            .shadow(18.dp, shape, ambientColor = accent, spotColor = accent)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .background(
                androidx.compose.ui.graphics.Brush.horizontalGradient(
                    listOf(accent.copy(alpha = 0.42f), accent.copy(alpha = 0.10f))
                )
            )
            .glass(shape, 0.6f)
            .pointerInput(song.id) {
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        scope.launch {
                            if (kotlin.math.abs(total) > 140f) {
                                val dir = if (total < 0) -1f else 1f
                                dx.animateTo(dir * 900f, androidx.compose.animation.core.tween(180))
                                if (dir < 0) app.player.next() else app.player.previous()
                                dx.snapTo(-dir * 400f)
                            }
                            dx.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.7f))
                        }
                    }
                ) { ch, d -> ch.consume(); total += d; scope.launch { dx.snapTo(total) } }
            }
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpen)
                    .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(contentAlignment = Alignment.Center) {
                    SongArt(song = song, size = 46, rounded = 14)
                    if (isPlaying) Box(
                        Modifier.size(46.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f)),
                        contentAlignment = Alignment.Center
                    ) { MiniBars(Modifier.size(18.dp)) }
                }
                // Title and artist slide up when the song changes.
                androidx.compose.animation.AnimatedContent(
                    targetState = song.title to song.artist,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    transitionSpec = {
                        (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(280)) +
                            androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(280)) { it / 2 }) togetherWith
                            (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) +
                                androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(160)) { -it / 2 })
                    },
                    label = "miniTitle"
                ) { (title, artist) ->
                    val castOn = app.player.cast?.status?.collectAsState()?.value
                    Column {
                        RawText(
                            title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (castOn != null && !castOn.connecting) "$artist · on ${castOn.device}" else artist,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (castOn != null) accent else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (onSave != null) IconButton(onClick = onSave) {
                    Icon(AsIcons.Download, contentDescription = "Save to library", tint = accent)
                }
                Ltr { Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(accent.lighten(0.3f), accent)))
                        .bounceClick { app.player.toggle() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isPlaying) AsIcons.Pause else AsIcons.Play,
                        contentDescription = "Play/Pause",
                        tint = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.85f),
                        modifier = Modifier.size(24.dp)
                    )
                }
                IconButton(onClick = { app.player.next() }) {
                    Icon(AsIcons.Next, contentDescription = "Next")
                }
                } }
                IconButton(onClick = onQueue) {
                    Icon(AsIcons.Playlist, contentDescription = "Queue", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val progress = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            Ltr { Box(Modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))) {
                Box(
                    Modifier.fillMaxWidth(progress).height(3.dp)
                        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(accent, accent.lighten(0.4f))))
                )
            } }
        }
    }
}

/** Floating glass tab bar; the active tab sits on a gradient pill that slides in. */
@Composable
private fun GlassNavBar(
    items: List<Pair<String, androidx.compose.ui.graphics.vector.ImageVector>>,
    selected: Int,
    busy: Int,
    onSelect: (Int) -> Unit
) {
    val modern = TarabStyle.current.value
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(if (modern) 22.dp else 28.dp)
    Row(
        Modifier
            .navigationBarsPadding()
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 8.dp)
            .shadow(20.dp, shape)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
            .glass(shape, 0.8f)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEachIndexed { i, (label, icon) ->
            val on = i == selected
            val bg by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, androidx.compose.animation.core.spring(dampingRatio = 0.7f), label = "nb")
            Column(
                Modifier
                    .weight(1f)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .bounceClick { onSelect(i) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(width = if (modern) 44.dp else 52.dp, height = 32.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .graphicsLayer { scaleX = 0.6f + 0.4f * bg; alpha = bg }
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                            .background(brandBrush())
                    )
                    Icon(
                        icon, contentDescription = label,
                        modifier = Modifier.size(22.dp).graphicsLayer { val k = 0.85f + 0.25f * bg; scaleX = k; scaleY = k },
                        tint = when {
                            on -> androidx.compose.ui.graphics.Color.White
                            i == busy -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Text(
                    label,
                    modifier = Modifier.padding(top = 2.dp),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = androidx.compose.ui.unit.TextUnit(if (modern) 11f else 10f, androidx.compose.ui.unit.TextUnitType.Sp)),
                    maxLines = 1,
                    softWrap = false,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun TarabActivityPill(title: String?, playing: Boolean, busy: Boolean,
    modifier: Modifier, open: () -> Unit, downloads: () -> Unit) {
    var label by remember { mutableStateOf("") }
    var forDownloads by remember { mutableStateOf(false) }
    var previousBusy by remember { mutableStateOf(busy) }
    var previousPlay by remember { mutableStateOf(playing to title) }
    val ar = com.ahmedsoliman.asmusic.core.Tr.arabic
    LaunchedEffect(playing, title, busy) {
        val changed = previousPlay != (playing to title)
        val started = !previousBusy && busy
        previousBusy = busy
        previousPlay = playing to title
        forDownloads = started
        label = when {
            started -> if (ar) "التحميل جارٍ" else "Downloads active"
            changed && playing && !title.isNullOrBlank() -> title
            else -> ""
        }
        if (label.isNotBlank()) { kotlinx.coroutines.delay(2000); label = "" }
    }
    androidx.compose.animation.AnimatedVisibility(visible = label.isNotEmpty(),
        modifier = modifier.statusBarsPadding().padding(top = 6.dp),
        enter = androidx.compose.animation.slideInVertically { -it } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.fadeOut()) {
        Row(Modifier.widthIn(max = 260.dp).clip(androidx.compose.foundation.shape.CircleShape)
            .background(androidx.compose.ui.graphics.Color(0xF5161520))
            .clickable { if (forDownloads) downloads() else open() }
            .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (forDownloads) AsIcons.Download else AsIcons.Play, null,
                tint = androidx.compose.ui.graphics.Color(0xFFF2B9EB), modifier = Modifier.size(18.dp))
            RawText(label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = androidx.compose.ui.graphics.Color.White, modifier = Modifier.padding(start = 8.dp))
        }
    }
}
