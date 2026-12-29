package com.ahmedsoliman.asmusic.ui

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.lazy.items

import androidx.compose.foundation.border

import androidx.compose.ui.graphics.Brush

import androidx.compose.ui.draw.shadow

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.DlState
import com.ahmedsoliman.asmusic.core.ArtistDiscovery
import com.ahmedsoliman.asmusic.core.Catalog
import com.ahmedsoliman.asmusic.core.Dismissed
import com.ahmedsoliman.asmusic.core.ForYou
import com.ahmedsoliman.asmusic.core.SearchResult
import com.ahmedsoliman.asmusic.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The "For you" part of Discover: new releases from followed artists, the daily mix,
 * "Because you play X", artist radio and artists you might like.
 */
fun LazyListScope.forYouItems(app: AsMusicApp, onSearch: (String) -> Unit) {
    item(key = "\u0000foryou-panel") { ForYouContent(app, onSearch) }
}

@Composable
private fun ForYouContent(app: AsMusicApp, onSearch: (String) -> Unit) {
    val feed by ForYou.feed.collectAsState()
    val busy by ForYou.busy.collectAsState()
    val rawReleases by app.follow.feed.collectAsState()
    val followed by app.follow.followed.collectAsState()
    val songs by app.library.songs.collectAsState()
    // only changes when a download is added/removed/fails, not on every progress tick
    val live by remember {
        app.downloads.tasks
            .map { list -> list.filter { it.state != DlState.FAILED && it.state != DlState.CANCELLED }.map { Triple(it.vid, it.title, it.artist) } }
            .distinctUntilChanged()
    }.collectAsState(initial = emptyList())
    val current by app.player.current.collectAsState()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var topArtists by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(songs.size) {
        topArtists = withContext(Dispatchers.IO) {
            runCatching { ForYou.confirmedArtists(app.library, 8) }.getOrDefault(emptyList())
        }
        if (ForYou.stale()) withContext(Dispatchers.IO) { ForYou.refresh(app.library, app.ai, app.follow) }
    }
    // the wide artist finder runs on its own, so a slow catalogue never holds up the mix
    LaunchedEffect(Unit) {
        delay(1500)
        if (ArtistDiscovery.stale()) withContext(Dispatchers.IO) { ArtistDiscovery.refresh(app.library, app.ai, app.follow) }
    }
    val wideArtists by ArtistDiscovery.list.collectAsState()
    // Seeing the feed clears its "new" marks (and the notification count).
    LaunchedEffect(rawReleases.count { it.fresh }) {
        if (rawReleases.any { it.fresh }) { delay(4000); app.follow.markFeedSeen() }
    }

    // built off the main thread: it reads every song in the library
    var ownedNow by remember { mutableStateOf<ForYou.Owned?>(null) }
    val dv by Dismissed.version.collectAsState()
    LaunchedEffect(songs, live, dv) {
        delay(400)
        ownedNow = withContext(Dispatchers.Default) {
            ForYou.Owned(app.library, live.map { it.second to it.third }, live.map { it.first })
        }
    }
    val releases = remember(rawReleases, ownedNow) { rawReleases.filterNot { ownedNow?.has(it.result) == true } }
    // everything shown was downloaded: go and find the next songs
    LaunchedEffect(releases.isEmpty(), followed.size, songs.size) {
        if (releases.isEmpty() && followed.isNotEmpty() && !checking &&
            System.currentTimeMillis() - app.follow.lastCheck() > 10 * 60_000L
        ) {
            checking = true
            withContext(Dispatchers.IO) { runCatching { app.follow.checkReleases(app.library) { } } }
            checking = false
        }
    }
    val nowVid = (app.player.currentStreamResult?.vid).takeIf { current?.id?.startsWith("stream:") == true }
    val queued = remember(live) { live.map { it.first }.toHashSet() }
    fun dismissSong(r: SearchResult) {
        Dismissed.add(r.title, r.artist, r.vid)
        android.widget.Toast.makeText(app, tr("Won't suggest \"${r.title}\" again (Settings > Library to undo)"), android.widget.Toast.LENGTH_SHORT).show()
    }
    fun play(list: List<SearchResult>, i: Int) { app.player.setRadioMode(true); app.player.playOnline(list, i) }

    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                BrandTitle("For you", style = MaterialTheme.typography.titleLarge)
                busy?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (busy != null) CircularProgressIndicator(modifier = Modifier.size(22.dp).padding(end = 4.dp), strokeWidth = 2.dp)
            else IconButton(onClick = {
                scope.launch(Dispatchers.IO) { ForYou.refresh(app.library, app.ai, app.follow, force = true) }
            }) { Icon(AsIcons.Refresh, contentDescription = "Refresh suggestions") }
        }

        // ---- quick tools
        var tool by remember { mutableStateOf(0) }
        var albumsFor by remember { mutableStateOf<String?>(null) }
        albumsFor?.let { n -> AlbumsDialog(app, n) { albumsFor = null } }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val tools = listOf(
                "Identify" to AsIcons.Mic, "Live stats" to AsIcons.Chart, "Wrapped" to AsIcons.Sparkles,
                "Car mode" to AsIcons.Car, "Listen together" to AsIcons.Person, "Sync" to AsIcons.Cloud,
                "Ask Tarab" to AsIcons.Sparkles, "Weekly picks" to AsIcons.Sparkles
            )
            itemsIndexed(tools, key = { _, t -> "tool" + t.first }) { i, (label, icon) ->
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clip(CircleShape).clickable { tool = i + 1 }
                ) {
                    Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Text(" $label", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        when (tool) {
            1 -> IdentifyDialog(app) { tool = 0 }
            2 -> LiveStatsDialog(app) { tool = 0 }
            3 -> WrappedDialog(app) { tool = 0 }
            4 -> CarModeDialog(app) { tool = 0 }
            5 -> RoomScreen(app) { tool = 0 }
            6 -> SyncDialog(app) { tool = 0 }
            7 -> AskScreen(app) { tool = 0 }
            8 -> WeeklyPicksDialog(app) { tool = 0 }
        }

        // ---- new releases from followed artists
        if (followed.isNotEmpty() || releases.isNotEmpty()) {
            SectionTitle(
                title = "New releases",
                subtitle = if (checking) note else "",
                action = {
                    TextButton(enabled = !checking, onClick = {
                        checking = true
                        scope.launch {
                            val fresh = withContext(Dispatchers.IO) {
                                runCatching { app.follow.checkReleases(app.library) { note = it } }.getOrDefault(emptyList())
                            }
                            checking = false
                            note = if (fresh.isEmpty()) "Nothing new right now" else "${fresh.size} new songs"
                        }
                    }) { Text(if (checking) "…" else "Check") }
                }
            )
            if (releases.isNotEmpty()) {
                val list = releases.map { it.result }
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(onClick = { play(list, 0) }, contentPadding = PaddingValues(horizontal = 14.dp)) {
                        Icon(AsIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp)); Text(" Play all")
                    }
                    FilledTonalButton(onClick = { app.downloads.downloadNew(list, 20, "the new releases") }, contentPadding = PaddingValues(horizontal = 14.dp)) {
                        Icon(AsIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp)); Text(" Download all")
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(releases, key = { i, fi -> "rel" + fi.result.vid + i }) { i, item ->
                        ForYouCard(
                            r = item.result,
                            badge = when {
                                item.fresh -> "NEW"
                                item.date.isNotBlank() -> item.date
                                else -> null
                            },
                            playing = nowVid != null && item.result.vid == nowVid,
                            queued = item.result.vid in queued,
                            onPlay = { play(list, i) },
                            onDownload = { app.downloads.enqueue(item.result) },
                            onDismiss = { dismissSong(item.result) }
                        )
                    }
                }
            }
        }

        // ---- artist radio from your top artists
        if (topArtists.isNotEmpty()) {
            SectionTitle("Artist radio", "", null)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(topArtists, key = { _, a -> "radio$a" }) { _, a ->
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.clip(CircleShape).clickable {
                            startRadio(app, scope, a) { note = it }
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(AsIcons.Sparkles, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Text(" $a", maxLines = 1, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        ArtistSuggestionsRow(app) { note = it }
        val f = feed
        if (f == null) {
            if (busy != null) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    userScrollEnabled = false
                ) { items(4) { SkeletonCard(112.dp) } }
            } else FancyEmpty(
                AsIcons.Sparkles,
                if (songs.isEmpty()) "Your mix starts here" else "Suggestions",
                if (songs.isEmpty()) "Play a few songs and Tarab learns your taste." else "Tap refresh to build them."
            )
        } else {
            f.sections.map { it.copy(items = it.items.filterNot { r -> ownedNow?.has(r) == true }) }.filter { it.items.isNotEmpty() }.forEach { sec ->
                SectionTitle(sec.title, sec.subtitle) {
                    Row {
                        IconButton(onClick = { play(sec.items, 0) }) {
                            Icon(AsIcons.Play, contentDescription = "Play all", tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { app.downloads.downloadNew(sec.items, 20, "\"${sec.title}\"") }) {
                            Icon(AsIcons.Download, contentDescription = "Download all")
                        }
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(sec.items, key = { i, r -> sec.id + r.vid + i }) { i, r ->
                        ForYouCard(
                            r = r, badge = null,
                            playing = nowVid != null && r.vid == nowVid,
                            queued = r.vid in queued,
                            onPlay = { play(sec.items, i) },
                            onDownload = { app.downloads.enqueue(r) },
                            onDismiss = { dismissSong(r) }
                        )
                    }
                }
            }
            if (wideArtists.isEmpty() && f.artists.isNotEmpty()) {
                SectionTitle("Artists you might like", "", null)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    itemsIndexed(f.artists, key = { _, a -> "art" + a.name }) { _, a ->
                        val following = followed.any { Catalog.sameName(it, a.name) }
                        Column(
                            modifier = Modifier.width(84.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(modifier = Modifier.clip(CircleShape).clickable { ArtistPageStore.open.value = a.name }) {
                                ResultArt(SearchResult(vid = "artist-" + a.name.hashCode(), title = a.name, artist = a.name, thumbnail = a.picture), size = 64)
                            }
                            RawText(
                                a.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                            Text(
                                "like ${a.because}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row {
                                IconButton(onClick = { app.follow.toggle(a.name) }, modifier = Modifier.size(36.dp)) {
                                    Icon(
                                        if (following) AsIcons.Check else AsIcons.Add,
                                        contentDescription = if (following) "Following" else "Follow",
                                        tint = if (following) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(onClick = { startRadio(app, scope, a.name) { note = it } }, modifier = Modifier.size(36.dp)) {
                                    Icon(AsIcons.Sparkles, contentDescription = "Radio", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { albumsFor = a.name }, modifier = Modifier.size(36.dp)) {
                                    Icon(AsIcons.Download, contentDescription = "Albums", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        if (note.isNotBlank() && !checking) Text(
            note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        )
        Spacer(Modifier.height(8.dp))
    }
}

/** A compact row of library songs (local, plays offline). */
@Composable
internal fun SongShelf(app: AsMusicApp, title: String, subtitle: String, list: List<com.ahmedsoliman.asmusic.core.Song>) {
    SectionTitle(title, subtitle) {
        IconButton(onClick = { app.player.play(list, 0) }) {
            Icon(AsIcons.Play, contentDescription = "Play all", tint = MaterialTheme.colorScheme.primary)
        }
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        itemsIndexed(list, key = { _, s -> title + s.id }) { i, s ->
            Column(Modifier.width(96.dp).bounceClick { app.player.play(list, i) }) {
                SongArt(song = s, size = 96, rounded = 14)
                RawText(
                    s.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp)
                )
                RawText(
                    s.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun SectionTitle(title: String, subtitle: String, action: (@Composable () -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(
                subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        action?.invoke()
    }
}

@Composable
internal fun ForYouCard(
    r: SearchResult,
    badge: String?,
    playing: Boolean,
    queued: Boolean,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onDismiss: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(16.dp)
    var explain by remember(r.vid, r.title) { mutableStateOf(false) }
    val ar = com.ahmedsoliman.asmusic.core.Tr.arabic
    if (explain) {
        var reason by remember { mutableStateOf("…") }
        LaunchedEffect(r) {
            reason = withContext(Dispatchers.Default) {
                val p = com.ahmedsoliman.asmusic.core.TasteStore.profile()
                val a = com.ahmedsoliman.asmusic.core.TasteModel.artistKey(r.artist)
                val track = p.songs[com.ahmedsoliman.asmusic.core.TasteModel.songKey(r.title, r.artist)]
                when {
                    track?.liked == true -> if (ar) "الأغنية ضمن إعجاباتك." else "You liked this track."
                    (track?.repeats ?: 0) > 0 -> if (ar) "رجعت للأغنية دي في أيام مختلفة." else "You returned to this track on different days."
                    a in p.weekdayBoost -> if (ar) "سمعت الفنان ده في نفس يوم الأسبوع أكتر من مرة." else "You often listen to this artist on this weekday."
                    p.partLift(a, com.ahmedsoliman.asmusic.core.TasteStore.partNow()) > 1.2 -> if (ar) "بتسمع الفنان ده أكتر في الوقت ده من اليوم." else "You play this artist more at this time of day."
                    (p.artists[a] ?: 0.0) > 0 -> if (ar) "سجلّك فيه تفاعل إيجابي مع الفنان ده." else "Your history shows interest in this artist."
                    else -> if (ar) "مفيش سجل كفاية لتحديد سبب شخصي للأغنية دي." else "There is not enough history to identify a personal match."
                }
            }
        }
        androidx.compose.material3.AlertDialog(onDismissRequest = { explain = false },
            title = { RawText(r.title) }, text = { Text(reason) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { explain = false }) { Text(if (ar) "تمام" else "OK") } },
            dismissButton = { if (onDismiss != null) androidx.compose.material3.TextButton(onClick = { explain = false; onDismiss() }) {
                Text(if (ar) "مش مهتم" else "Not interested")
            } })
    }
    Box(
        modifier = Modifier
            .width(112.dp)
            .height(144.dp)
            .shadow(if (playing) 12.dp else 4.dp, shape, ambientColor = MaterialTheme.colorScheme.primary, spotColor = MaterialTheme.colorScheme.primary)
            .clip(shape)
            .bounceClick(onLongClick = { explain = true }, onClick = onPlay)
    ) {
        ResultArt(r.copy(durationSec = 0), size = 144)
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.88f))
            )
        )
        if (playing) Box(Modifier.matchParentSize().border(2.dp, brandBrush(), shape))
        if (badge != null) Text(
            badge,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(brandBrush())
                .padding(horizontal = 5.dp, vertical = 1.dp)
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(5.dp)
                .size(26.dp)
                .clip(CircleShape)
                .background(if (queued) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f))
                .bounceClick(enabled = !queued, onClick = onDownload),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (queued) AsIcons.Check else AsIcons.Download,
                contentDescription = if (queued) "Queued" else "Download",
                tint = Color.White,
                modifier = Modifier.size(14.dp)
            )
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                RawText(
                    r.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White
                )
                RawText(
                    r.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f)
                )
            }
            if (playing) MiniBars(Modifier.size(18.dp))
        }
    }
}

private fun ago(at: Long): String {
    val m = (System.currentTimeMillis() - at) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 48 * 60 -> "${m / 60} h ago"
        else -> "${m / 1440} days ago"
    }
}
