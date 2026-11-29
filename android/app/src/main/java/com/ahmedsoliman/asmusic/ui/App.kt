package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
fun AppRoot(app: AsMusicApp) {
    var tab by remember { mutableStateOf(0) }
    var showPlayer by remember { mutableStateOf(false) }
    var showUpNext by remember { mutableStateOf(false) }

    val current by app.player.current.collectAsState()
    val isPlaying by app.player.isPlaying.collectAsState()
    val flash by app.downloads.flash.collectAsState()
    val tasks by app.downloads.tasks.collectAsState()
    val snackbar = remember { SnackbarHostState() }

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
        Triple("Magic", AsIcons.Download, 3),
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
                val buffering by app.player.buffering.collectAsState()
                val streaming by app.player.streaming.collectAsState()
                if (buffering != null) {
                    Surface(color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)) {
                        Text(
                            buffering!!,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                } else if (streaming && current != null) {
                    Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (app.player.saveCurrentStream(app.downloads)) tab = 3
                                }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Streaming · not saved",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                "UP NEXT",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier
                                    .clickable { showUpNext = true }
                                    .padding(horizontal = 10.dp)
                            )
                            Text(
                                "TAP TO KEEP IT",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                val sleepLeft by app.player.sleepLeft.collectAsState()
                if (sleepLeft > 0) {
                    Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)) {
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
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f), tonalElevation = 3.dp) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showPlayer = true }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SongArt(song = song, size = 40)
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 10.dp)
                            ) {
                                Text(
                                    song.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    song.artist,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { app.player.toggle() }) {
                                Icon(
                                    if (isPlaying) AsIcons.Pause else AsIcons.Play,
                                    contentDescription = "Play/Pause",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(onClick = { app.player.next() }) {
                                Icon(AsIcons.Next, contentDescription = "Next")
                            }
                            IconButton(onClick = { showUpNext = true }) {
                                Icon(AsIcons.Playlist, contentDescription = "Queue")
                            }
                        }
                    }
                }
                if (!wide) NavigationBar(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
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
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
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
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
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
        val nowIndex = if (isStreaming) app.player.currentStreamIndex()
        else app.player.currentQueueIndex()
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showUpNext = false },
            title = { Text(if (isStreaming) "Up next · online" else "Up next · ${localQ.size} in queue") },
            text = {
                Column(modifier = Modifier.heightIn(max = 420.dp)) {
                    if (isStreaming) Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Endless radio", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Keep finding similar songs when the queue runs out",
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

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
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
                Box(modifier = Modifier.clickable { showLyrics = true }) {
                    SongArt(song = s, size = 220, rounded = 22)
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
                        .height(240.dp)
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
                            }
                        }
                    }
                }
            }
            Text(
                if (showLyrics) "tap to show artwork" else "tap artwork for lyrics",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
                    modifier = Modifier.size(68.dp)
                ) {
                    IconButton(onClick = { app.player.toggle() }) {
                        Icon(
                            if (isPlaying) AsIcons.Pause else AsIcons.Play,
                            contentDescription = "Play/Pause",
                            tint = androidx.compose.ui.graphics.Color.Black,
                            modifier = Modifier.size(34.dp)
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { app.player.cycleSpeed() }
                    .padding(8.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    "Speed  ${"%.2f".format(speed)}×   (tap to change)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (duration <= 0) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
