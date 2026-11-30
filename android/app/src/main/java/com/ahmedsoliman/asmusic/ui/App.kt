package com.ahmedsoliman.asmusic.ui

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
import androidx.compose.material3.Icon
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
import androidx.compose.material3.Text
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
import com.ahmedsoliman.asmusic.core.RepeatMode
import com.ahmedsoliman.asmusic.core.formatTime

@Composable
fun AppRoot(app: AsMusicApp, initialTab: Int = 0) {
    var tab by remember { mutableStateOf(initialTab.coerceIn(0, 5)) }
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
    val update by com.ahmedsoliman.asmusic.core.Updater.available.collectAsState()
    val updateDismissed by com.ahmedsoliman.asmusic.core.Updater.dismissed.collectAsState()
    update?.let { u ->
        if (!updateDismissed) UpdateDialog(u) { com.ahmedsoliman.asmusic.core.Updater.dismissed.value = true }
    }

    LaunchedEffect(flash) {
        flash?.let {
            snackbar.showSnackbar(it)
            app.downloads.consumeFlash()
        }
    }

    // Samsung DeX, the Ultra unfolded on a monitor, or plain landscape: a side rail
    // beats a bottom bar once the window is wide.
    val wide = LocalConfiguration.current.screenWidthDp >= 720
    val navItems = listOf(
        Triple("Library", AsIcons.LibraryMusic, 0),
        Triple("Discover", AsIcons.Search, 1),
        Triple("Lists", AsIcons.Playlist, 2),
        Triple("Downloads", AsIcons.Download, 3),
        Triple("Browser", AsIcons.Globe, 4),
        Triple("Settings", AsIcons.Settings, 5)
    )
    val downloadBusy = tasks.any {
        it.state.name == "DOWNLOADING" || it.state.name == "QUEUED" || it.state.name == "RESOLVING"
    }

    Box(modifier = Modifier.fillMaxSize().background(LocalAppGradient.current)) {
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
                                "Safe mode after a crash. Details in Settings → App log.",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { app.leaveSafeMode(); safeBanner = false }) { Text("OK") }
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
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                "TAP TO CANCEL",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                current?.let { song ->
                    MiniPlayer(
                        app = app,
                        song = song,
                        isPlaying = isPlaying,
                        onOpen = { showPlayer = true },
                        onQueue = { showUpNext = true },
                        onSave = if (streaming) ({ if (app.player.saveCurrentStream(app.downloads)) tab = 3 }) else null
                    )
                }
                if (!wide) NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 0.dp
                ) {
                    navItems.forEach { (label, icon, index) ->
                        val badge = index == 3 && downloadBusy
                        NavigationBarItem(
                            selected = tab == index,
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
        }
    ) { padding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (wide) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    navItems.forEach { (label, icon, index) ->
                        val badge = index == 3 && downloadBusy
                        NavigationRailItem(
                            selected = tab == index,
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
            when (tab) {
                0 -> LibraryScreen(app) { showPlayer = true }
                1 -> DiscoverScreen(app)
                2 -> PlaylistsScreen(app)
                3 -> DownloadsScreen(app)
                4 -> BrowserScreen(app)
                else -> SettingsScreen(app)
                }
            }
        }
    }
    }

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
                        androidx.compose.foundation.lazy.LazyColumn {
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
                                        Text(
                                            song.title,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = if (i == nowIndex) FontWeight.Bold else FontWeight.Normal
                                        )
                                        Text(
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
                    } else androidx.compose.foundation.lazy.LazyColumn {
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
                                    Text(
                                        r.title,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = if (i == nowIndex) FontWeight.Bold else FontWeight.Normal
                                    )
                                    Text(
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
            confirmButton = { TextButton(onClick = { showUpNext = false }) { Text("Close") } }
        )
    }

    if (showPlayer && current != null) {
        Dialog(
            onDismissRequest = { showPlayer = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            FullPlayer(app) { showPlayer = false }
        }
    }
}

/**
 * The floating now-playing card above the tab bar: artwork, title, play/pause in a
 * filled circle, next, queue, and a thin progress line. Lives in its own composable
 * so the position ticks only recompose this card, not the whole screen.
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
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpen)
                    .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SongArt(song = song, size = 44, rounded = 10)
                Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(
                        song.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        song.artist,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(42.dp)
                ) {
                    IconButton(onClick = { app.player.toggle() }) {
                        Icon(
                            if (isPlaying) AsIcons.Pause else AsIcons.Play,
                            contentDescription = "Play/Pause",
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                if (onSave != null) IconButton(onClick = onSave) {
                    Icon(AsIcons.Download, contentDescription = "Save to library", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = { app.player.next() }) {
                    Icon(AsIcons.Next, contentDescription = "Next")
                }
                IconButton(onClick = onQueue) {
                    Icon(AsIcons.Playlist, contentDescription = "Queue")
                }
            }
            val progress = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
            )
        }
    }
}

/** Average colour of the cover, used to tint the full player's background. */
@Composable
private fun rememberArtColor(song: com.ahmedsoliman.asmusic.core.Song): androidx.compose.ui.graphics.Color {
    val fallback = MaterialTheme.colorScheme.primary
    val version = com.ahmedsoliman.asmusic.core.Artwork.version
    var color by remember(song.id) { mutableStateOf(fallback) }
    LaunchedEffect(song.id, version) {
        val c = withContext(Dispatchers.IO) {
            runCatching {
                val bmp = com.ahmedsoliman.asmusic.core.Artwork.cached(song.id)
                    ?: com.ahmedsoliman.asmusic.core.Artwork.load(song.id)
                    ?: return@runCatching null
                val px = android.graphics.Bitmap.createScaledBitmap(bmp, 1, 1, true).getPixel(0, 0)
                androidx.compose.ui.graphics.Color(px)
            }.getOrNull()
        }
        if (c != null) color = c
    }
    return color
}

@Composable
private fun FullPlayer(app: AsMusicApp, onClose: () -> Unit) {
    val song by app.player.current.collectAsState()
    val isPlaying by app.player.isPlaying.collectAsState()
    val position by app.player.position.collectAsState()
    val duration by app.player.duration.collectAsState()
    val shuffle by app.player.shuffle.collectAsState()
    val repeat by app.player.repeat.collectAsState()
    val speed by app.player.speed.collectAsState()
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(0f) }

    val s = song ?: return

    val artColor = rememberArtColor(s)
    val tint by androidx.compose.animation.animateColorAsState(artColor, label = "art tint")
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(
                            tint.copy(alpha = 0.55f),
                            tint.copy(alpha = 0.18f),
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(AsIcons.Down, contentDescription = "Close") }
                Spacer(Modifier.weight(1f))
                Text("Now Playing", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { app.library.toggleFavorite(s) }) {
                    Icon(
                        AsIcons.Heart,
                        contentDescription = "Favourite",
                        tint = if (app.library.isFavorite(s)) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Artwork, or synced lyrics in its place — tap either to switch.
            var showLyrics by remember { mutableStateOf(false) }
            var lyrics by remember(s.id) { mutableStateOf<List<com.ahmedsoliman.asmusic.core.Lyrics.Line>?>(null) }
            var lyricNote by remember(s.id) { mutableStateOf("Loading lyrics…") }
            var showTr by remember { mutableStateOf(false) }
            var translation by remember(s.id) { mutableStateOf<List<String>?>(null) }
            var trBusy by remember(s.id) { mutableStateOf(false) }
            LaunchedEffect(s.id, showTr, lyrics) {
                val l = lyrics
                if (showTr && translation == null && !l.isNullOrEmpty()) {
                    trBusy = true
                    translation = withContext(Dispatchers.IO) {
                        runCatching { com.ahmedsoliman.asmusic.core.Lyrics.translate(s.id, l, app.ai) }.getOrNull()
                    }
                    trBusy = false
                    if (translation == null) showTr = false
                }
            }
            LaunchedEffect(s.id, showLyrics, duration) {
                if (showLyrics && lyrics == null) {
                    val got = withContext(Dispatchers.IO) {
                        com.ahmedsoliman.asmusic.core.Lyrics.fetch(s, duration)
                    }
                    lyrics = got ?: emptyList()
                    lyricNote = if (got.isNullOrEmpty()) "No lyrics found for this track" else ""
                }
            }

            if (!showLyrics) {
                val artSize = (LocalConfiguration.current.screenWidthDp - 72).coerceIn(200, 340)
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
                    shadowElevation = 18.dp,
                    color = androidx.compose.ui.graphics.Color.Transparent,
                    modifier = Modifier.clickable { showLyrics = true }
                ) {
                    SongArt(song = s, size = artSize, rounded = 28)
                }
            } else {
                val lines = lyrics
                val currentIndex = remember(position, lines) {
                    lines?.indexOfLast { it.atMs in 0..position } ?: -1
                }
                val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                LaunchedEffect(currentIndex) {
                    if (currentIndex >= 0) listState.animateScrollToItem(maxOf(0, currentIndex - 2))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .clickable { showLyrics = false }
                ) {
                    if (lines.isNullOrEmpty()) {
                        Text(
                            lyricNote,
                            modifier = Modifier.align(Alignment.Center),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        androidx.compose.foundation.lazy.LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            itemsIndexed(lines) { i, line ->
                                val active = i == currentIndex
                                val tr = if (showTr) translation?.getOrNull(i) else null
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    line.text,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = line.atMs >= 0) { app.player.seekTo(line.atMs) }
                                        .padding(horizontal = 8.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    style = if (active) MaterialTheme.typography.titleMedium
                                    else MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    color = if (active) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (!tr.isNullOrBlank() && tr != "·") Text(
                                    tr,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                )
                                }
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (showLyrics) "Tap to show cover" else "Tap cover for lyrics",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (showLyrics && !lyrics.isNullOrEmpty()) {
                    TextButton(onClick = { showTr = !showTr }) {
                        Text(
                            when {
                                trBusy -> "Translating…"
                                showTr -> "Hide translation"
                                else -> "Translate"
                            },
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))

            Text(
                s.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                s.artist,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val total = if (duration > 0) duration.toFloat() else 1f
            Slider(
                value = if (dragging) dragValue else position.toFloat().coerceIn(0f, total),
                onValueChange = { dragging = true; dragValue = it },
                onValueChangeFinished = {
                    app.player.seekTo(dragValue.toLong())
                    dragging = false
                },
                valueRange = 0f..total
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatTime(if (dragging) dragValue.toLong() else position), style = MaterialTheme.typography.labelSmall)
                Text(formatTime(duration), style = MaterialTheme.typography.labelSmall)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { app.player.toggleShuffle() }) {
                    Icon(
                        AsIcons.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { app.player.previous() }) {
                    Icon(AsIcons.Prev, contentDescription = "Previous", modifier = Modifier.size(34.dp))
                }
                Surface(
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    shadowElevation = 10.dp,
                    modifier = Modifier.size(76.dp)
                ) {
                    IconButton(onClick = { app.player.toggle() }) {
                        Icon(
                            if (isPlaying) AsIcons.Pause else AsIcons.Play,
                            contentDescription = "Play/Pause",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(38.dp)
                        )
                    }
                }
                IconButton(onClick = { app.player.next() }) {
                    Icon(AsIcons.Next, contentDescription = "Next", modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = { app.player.cycleRepeat() }) {
                    Icon(
                        if (repeat == RepeatMode.ONE) AsIcons.RepeatOne else AsIcons.Repeat,
                        contentDescription = "Repeat",
                        tint = if (repeat == RepeatMode.OFF) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.primary
                    )
                }
            }

            var showKaraoke by remember { mutableStateOf(false) }
            var showEdit by remember { mutableStateOf(false) }
            val karaokeOn by com.ahmedsoliman.asmusic.core.Karaoke.on.collectAsState()
            if (showKaraoke) KaraokeDialog(app) { showKaraoke = false }
            if (showEdit) AudioEditDialog(app, s) { showEdit = false }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { app.player.cycleSpeed() }) {
                    Text("${"%.2f".format(speed)}×", style = MaterialTheme.typography.labelLarge)
                }
                TextButton(onClick = { showKaraoke = true }) {
                    Icon(AsIcons.Mic, contentDescription = null, modifier = Modifier.size(16.dp),
                        tint = if (karaokeOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(" Karaoke", style = MaterialTheme.typography.labelLarge)
                }
                if (!s.id.startsWith("stream:")) TextButton(onClick = { showEdit = true }) {
                    Icon(AsIcons.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(" Edit", style = MaterialTheme.typography.labelLarge)
                }
            }

            if (duration <= 0) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
