package com.ahmedsoliman.asmusic.ui

import com.ahmedsoliman.asmusic.core.formatTime
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.ForYou
import com.ahmedsoliman.asmusic.core.PlayHistory
import com.ahmedsoliman.asmusic.core.SearchResult
import com.ahmedsoliman.asmusic.core.Smart
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.TasteModel
import com.ahmedsoliman.asmusic.core.TasteStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The first screen: carry on with what you were playing, then things to press play on
 * without searching. It only reads what other parts already worked out (history, taste,
 * daily mix, followed artists), so it opens instantly and works offline.
 */
@Composable
fun HomeScreen(app: AsMusicApp, state: androidx.compose.foundation.lazy.LazyListState, openPlayer: () -> Unit, openQueue: () -> Unit, go: (Int) -> Unit) {
    val modern = TarabStyle.current.value
    val songs by app.library.songs.collectAsState()
    val current by app.player.current.collectAsState()
    val feed by ForYou.feed.collectAsState()
    val releases by app.follow.feed.collectAsState()
    var sheet by remember { mutableStateOf("") }

    var recent by remember { mutableStateOf<List<Song>>(emptyList()) }
    var rightNow by remember { mutableStateOf<List<Song>>(emptyList()) }
    var forgotten by remember { mutableStateOf<List<Song>>(emptyList()) }
    var unplayed by remember { mutableStateOf<List<Song>>(emptyList()) }
    var smart by remember { mutableStateOf<List<Smart.SmartList>>(emptyList()) }
    LaunchedEffect(songs, current?.id) {
        recent = withContext(Dispatchers.Default) {
            runCatching {
                PlayHistory.all().asReversed().asSequence().map { it.songId }.distinct()
                    .mapNotNull { app.library.song(it) }.take(8).toList()
            }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(songs) {
        withContext(Dispatchers.Default) {
            rightNow = runCatching { ForYou.rightNow(app.library) }.getOrDefault(emptyList())
            smart = runCatching { Smart.all(app.library).filter { it.songs.size >= 3 }.take(8) }.getOrDefault(emptyList())
            forgotten = runCatching { ForYou.forgotten(app.library) }.getOrDefault(emptyList())
            unplayed = runCatching { ForYou.neverPlayed(app.library) }.getOrDefault(emptyList())
        }
        // the first screen comes first; the online part can wait a moment
        delay(2500)
        if (!app.safeMode && ForYou.stale()) withContext(Dispatchers.IO) {
            runCatching { ForYou.refresh(app.library, app.ai, app.follow) }
        }
    }
    val owned = remember(songs) { songs.map { it.title.lowercase() to it.artist.lowercase() }.toHashSet() }
    fun fresh(l: List<SearchResult>) = l.filterNot { (it.title.lowercase() to it.artist.lowercase()) in owned }
    val news = remember(releases, owned) { fresh(releases.map { it.result }) }
    val mix = remember(feed, owned) { fresh(feed?.sections?.firstOrNull { it.id == "mix" }?.items.orEmpty()) }

    when (sheet) {
        "radio" -> RadioDialog(app) { sheet = "" }
        "quran" -> QuranDialog(app) { sheet = "" }
        "podcast" -> PodcastDialog(app) { sheet = "" }
        "voice" -> AskScreen(app) { sheet = "" }
        "taste" -> TasteDialog(app) { sheet = "" }
        "car" -> CarModeDialog(app) { sheet = "" }
        "identify" -> IdentifyDialog(app) { sheet = "" }
    }

    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    val greeting = when (hour) {
        in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..21 -> "Good evening"; else -> "Late night"
    }

    val mode by app.prefs.themeMode.collectAsState()
    val base = if (mode == ThemeMode.AMOLED.name) Color.Black else MaterialTheme.colorScheme.background
    val shade by animateColorAsState(if (modern) current?.let { rememberArtAccent(it) } ?: MaterialTheme.colorScheme.primary else base, tween(650), label = "homeWash")
    LazyColumn(Modifier.fillMaxSize().then(if (modern) Modifier.background(Brush.verticalGradient(
        0f to lerp(base, shade, 0.21f), 0.48f to lerp(base, shade, 0.045f), 1f to base
    )) else Modifier), state = state) {
        item(key = "head") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (modern) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(brandBrush()), contentAlignment = Alignment.Center) {
                        RawText("طرب", color = Color.White, fontWeight = FontWeight.Black, style = MaterialTheme.typography.labelLarge)
                    }
                    Spacer(Modifier.width(10.dp))
                }
                BrandTitle(greeting, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = { go(TAB_DISCOVER) }) { Icon(AsIcons.Search, contentDescription = "Search") }
                IconButton(onClick = { go(TAB_SETTINGS) }) { Icon(AsIcons.Settings, contentDescription = "Settings") }
            }
        }
        val featured = current ?: recent.firstOrNull()
        if (featured != null) item(key = "resume") {
            ResumeCard(app, featured, current != null, openPlayer, openQueue) { go(3) }
        }
        item(key = "listen") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(LISTEN, key = { it.second }) { (icon, label, id) -> HomePill(icon, label) { sheet = id } }
            }
        }
        item(key = "offline") { OfflineNote() }
        if (songs.isEmpty() && featured == null) item(key = "empty") {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                FancyEmpty(AsIcons.LibraryMusic, "Your mix starts here", "Tarab learns from every song you play")
                GradientButton("Search for your first song", icon = AsIcons.Search) { go(TAB_DISCOVER) }
            }
        }
        if (recent.isNotEmpty()) {
            val others = recent.filterNot { it.id == featured?.id }.take(6)
            if (others.isNotEmpty()) item(key = "recent") {
                HomeTitle("Jump back in", "")
                RecentGrid(others, current?.id) { app.player.playSong(it, songs) }
            }
        }
        if (mix.isNotEmpty()) item(key = "mix") {
            HomeTitle("Your daily mix", "") {
                PlayAll { app.player.setRadioMode(true); app.player.playOnline(mix, 0) }
            }
            OnlineRow(app, "mix", mix)
        }
        if (songs.isNotEmpty()) item(key = "now") { NowRadioCard(app) }
        if (news.isNotEmpty()) item(key = "news") {
            HomeTitle("New from your artists", "") {
                PlayAll { app.player.setRadioMode(true); app.player.playOnline(news, 0) }
            }
            OnlineRow(app, "news", news.take(20))
        }
        if (rightNow.isNotEmpty()) item(key = "rightnow") {
            SongShelf(
                app, "Right now · " + TasteModel.PART_NAMES[TasteStore.partNow()].replaceFirstChar { it.uppercase() },
                "What you finish and replay at this time of day", rightNow
            )
        }
        if (smart.isNotEmpty()) item(key = "smart") {
            HomeTitle("Made for you", "")
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(smart, key = { it.key }) { l ->
                    Column(Modifier.width(120.dp).bounceClick { app.player.play(l.songs, 0) }) {
                        SongArt(song = l.songs.first(), size = 120, rounded = 18)
                        Text(
                            l.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp)
                        )
                        Text(
                            "${l.songs.size} songs", maxLines = 1,
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        if (forgotten.isNotEmpty()) item(key = "forgotten") {
            SongShelf(app, "Forgotten favourites", "Songs you loved and haven't played in a month", forgotten)
        }
        if (unplayed.isNotEmpty()) item(key = "unplayed") {
            SongShelf(app, "Downloaded, never played", "Give these a first listen", unplayed)
        }
        if (songs.size >= 5) item(key = "surprise") {
            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                GradientButton("Surprise me", icon = AsIcons.Shuffle) {
                    // songs you rarely play come first, so it really is a surprise
                    val counts = app.library.playCounts.value
                    val rare = songs.filter { (counts[it.id] ?: 0) <= 1 }.ifEmpty { songs }.shuffled()
                    app.player.play(rare.take(50), 0)
                }
            }
        }
        item(key = "end") { Spacer(Modifier.height(12.dp)) }
    }
}

const val TAB_DISCOVER = 1
const val TAB_SETTINGS = 5
/** Last on purpose: widgets and shortcuts already open tabs 0–6 by number. */
const val TAB_HOME = 7

private val LISTEN: List<Triple<ImageVector, String, String>> = listOf(
    Triple(AsIcons.Sparkles, "Ask Tarab", "voice"),
    Triple(AsIcons.LibraryMusic, "Quran", "quran"),
    Triple(AsIcons.Radio, "Radio", "radio"),
    Triple(AsIcons.Playlist, "Podcasts", "podcast"),
    Triple(AsIcons.Chart, "Your taste", "taste"),
    Triple(AsIcons.Search, "Identify a song", "identify"),
    Triple(AsIcons.Car, "Car mode", "car")
)

@Composable
private fun HomePill(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.bounceClick(onClick = onClick).glass(CircleShape).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun HomeTitle(title: String, subtitle: String, action: (@Composable () -> Unit)? = null) = SectionTitle(title, subtitle, action)

@Composable
private fun PlayAll(onClick: () -> Unit) = IconButton(onClick = onClick) {
    Icon(AsIcons.Play, contentDescription = "Play all", tint = MaterialTheme.colorScheme.primary)
}

/** The last song, one tap to carry on. */
@Composable
private fun ResumeCard(app: AsMusicApp, s: Song, playing: Boolean, openPlayer: () -> Unit, openQueue: () -> Unit, showDownloads: () -> Unit) {
    val modern = TarabStyle.current.value
    val streaming by app.player.streaming.collectAsState()
    val toggle: () -> Unit = { if (playing) app.player.toggle() else app.player.playSong(s, app.library.songs.value) }
    val isPlaying by app.player.isPlaying.collectAsState()
    val accent by animateColorAsState(rememberArtAccent(s), tween(550), label = "homeAccent")
    val ink = Color(0xFF10121B)
    val tint = lerp(accent, Color.White, 0.52f)
    val shape = RoundedCornerShape(26.dp)
    val active = playing && isPlaying
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
        .clip(shape).background(Brush.linearGradient(listOf(lerp(ink, accent, 0.38f), ink)))
        .border(1.dp, tint.copy(alpha = 0.23f), shape)
        .then(if (modern) Modifier.background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Transparent))) else Modifier)
        .bounceClick { if (modern && playing) openPlayer() else toggle() }.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.animation.Crossfade(targetState = s, animationSpec = tween(320), label = "homeCover") { track ->
                SongArt(song = track, size = 84, rounded = 18)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(if (active) "Now playing" else "Continue where you left off",
                    style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                RawText(s.title, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                RawText(s.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = 0.78f),
                    style = MaterialTheme.typography.bodyMedium)
            }
            Box(Modifier.size(48.dp).clip(CircleShape).background(tint).bounceClick { toggle() }, contentAlignment = Alignment.Center) {
                Icon(if (active) AsIcons.Pause else AsIcons.Play, if (active) "Pause" else "Resume",
                    tint = ink, modifier = Modifier.size(26.dp))
            }
        }
        if (playing && modern) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { HomeProgress(app, tint) }
                if (streaming) IconButton(onClick = { if (app.player.saveCurrentStream(app.downloads)) showDownloads() }) {
                    Icon(AsIcons.Download, "Download", tint = tint)
                }
                IconButton(onClick = openQueue) { Icon(AsIcons.Playlist, "Queue", tint = tint) }
            }
        } else if (playing) HomeProgress(app, tint)
    }
}

@Composable
private fun HomeProgress(app: AsMusicApp, tint: Color) {
    val duration by app.player.duration.collectAsState()
    if (duration <= 0L) return
    val position by app.player.position.collectAsState()
    Ltr {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((position.toFloat() / duration).coerceIn(0f, 1f)).background(tint))
            }
            Text(formatTime(position.coerceIn(0L, duration)) + " / " + formatTime(duration),
                color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(start = 12.dp))
        }
    }
}

/** Two columns of small tiles: the songs played lately. */
@Composable
private fun RecentGrid(list: List<Song>, playingId: String?, onPlay: (Song) -> Unit) {
    if (TarabStyle.current.value) {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { it.id }) { song ->
                Column(Modifier.width(132.dp).bounceClick { onPlay(song) }.glass(RoundedCornerShape(18.dp)).padding(8.dp)) {
                    SongArt(song = song, size = 116, rounded = 13)
                    Spacer(Modifier.height(8.dp))
                    RawText(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    RawText(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        list.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { s ->
                    Row(
                        Modifier.weight(1f).bounceClick { onPlay(s) }.glass(RoundedCornerShape(14.dp)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SongArt(song = s, size = 52, rounded = 12)
                        RawText(
                            s.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                            color = if (s.id == playingId) MaterialTheme.colorScheme.primary else Color.Unspecified,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                        )
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A row of songs that play from the internet. */
@Composable
private fun OnlineRow(app: AsMusicApp, id: String, list: List<SearchResult>) {
    val current by app.player.current.collectAsState()
    val nowVid = app.player.currentStreamResult?.vid.takeIf { current?.id?.startsWith("stream:") == true }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        itemsIndexed(list, key = { i, r -> id + r.vid + i }) { i, r ->
            ForYouCard(
                r = r, badge = null, playing = nowVid != null && r.vid == nowVid, queued = false,
                onPlay = { app.player.setRadioMode(true); app.player.playOnline(list, i) },
                onDownload = { app.downloads.enqueue(r) }
            )
        }
    }
}
