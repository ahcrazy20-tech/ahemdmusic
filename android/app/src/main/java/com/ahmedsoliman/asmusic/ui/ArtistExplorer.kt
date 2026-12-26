package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.ArtistDiscovery
import com.ahmedsoliman.asmusic.core.ArtistRanker
import com.ahmedsoliman.asmusic.core.Catalog
import com.ahmedsoliman.asmusic.core.DlState
import com.ahmedsoliman.asmusic.core.ForYou
import com.ahmedsoliman.asmusic.core.SearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Set [open] to true from anywhere to show the full artist finder. */
object ArtistExplorerStore {
    val open = MutableStateFlow(false)
    /** Filter id to start on (see [ArtistRanker.FILTERS]). */
    var filter = "all"
}

/** Round artist photo; fetches one lazily (off the main thread) when the source had none. */
@Composable
fun ArtistAvatar(c: ArtistRanker.Candidate, size: Int) {
    var pic by remember(c.key) { mutableStateOf(c.picture) }
    LaunchedEffect(c.key) {
        if (pic == null) pic = withContext(Dispatchers.IO) { runCatching { ArtistDiscovery.picture(c.name) }.getOrNull() }
    }
    Box(Modifier.size(size.dp).clip(CircleShape)) {
        val p = pic
        if (p != null) ResultArt(SearchResult(vid = "artist-" + c.key + "-" + p.hashCode(), title = c.name, artist = c.name, thumbnail = p), size = size)
        else ArtTile(seed = c.name, size = size)
    }
}

/** Starts streaming one new song from each artist (nothing you own, queued or hid). */
internal fun playArtistsMix(
    app: AsMusicApp,
    scope: kotlinx.coroutines.CoroutineScope,
    artists: List<ArtistRanker.Candidate>,
    note: (String) -> Unit
) {
    if (artists.isEmpty()) return
    note("Building a mix from ${artists.size} new artists…")
    scope.launch {
        val found = withContext(Dispatchers.IO) {
            val owned = ownedNow(app)
            ArtistDiscovery.songsFrom(artists, owned, 1) { n -> note("Finding songs… $n/${artists.size}") }
        }
        if (found.isEmpty()) { note("Couldn't reach the music sources right now"); return@launch }
        app.player.setRadioMode(false)
        app.player.playOnline(found, 0)
        note("Playing ${found.size} songs from new artists")
    }
}

/** Downloads one or two songs you don't have from each artist ("starter pack"). */
internal fun downloadArtistsStarter(
    app: AsMusicApp,
    scope: kotlinx.coroutines.CoroutineScope,
    artists: List<ArtistRanker.Candidate>,
    perArtist: Int,
    note: (String) -> Unit
) {
    if (artists.isEmpty()) return
    note("Picking songs from ${artists.size} artists…")
    scope.launch {
        val found = withContext(Dispatchers.IO) {
            ArtistDiscovery.songsFrom(artists, ownedNow(app), perArtist) { n -> note("Picking songs… $n/${artists.size}") }
        }
        note("")
        app.downloads.downloadNew(found, found.size.coerceAtLeast(1), "the starter pack")
    }
}

/** "Do I have it?" for a page. It reads the whole library, so it is built off the main thread; until then the answer is no. */
internal class OwnedCheck(private val o: ForYou.Owned?) {
    fun has(title: String, artist: String) = o?.has(title, artist) == true
}

@Composable
internal fun rememberOwned(app: AsMusicApp, key: Any?): OwnedCheck {
    var now by remember { mutableStateOf(OwnedCheck(null)) }
    LaunchedEffect(key) { now = withContext(Dispatchers.Default) { OwnedCheck(ForYou.Owned(app.library)) } }
    return now
}

/** Library + live queue + hidden songs, as one "do I have it" check. Blocking. */
internal fun ownedNow(app: AsMusicApp): ForYou.Owned {
    val live = app.downloads.tasks.value.filter { it.state != DlState.FAILED && it.state != DlState.CANCELLED }
    return ForYou.Owned(app.library, live.map { it.title to it.artist }, live.map { it.vid })
}

@Composable
fun ArtistExplorer(app: AsMusicApp, onClose: () -> Unit) {
    val all by ArtistDiscovery.list.collectAsState()
    val busy by ArtistDiscovery.busy.collectAsState()
    val followed by app.follow.followed.collectAsState()
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf(ArtistExplorerStore.filter) }
    var note by remember { mutableStateOf("") }
    var limit by remember { mutableStateOf(40) }

    LaunchedEffect(Unit) {
        if (ArtistDiscovery.stale() || all.isEmpty()) withContext(Dispatchers.IO) {
            ArtistDiscovery.refresh(app.library, app.ai, app.follow, force = all.isEmpty())
        }
    }
    val counts = remember(all) { ArtistRanker.FILTERS.associate { f -> f.id to all.count(f.test) } }
    val shown = remember(all, filter) {
        val f = ArtistRanker.FILTERS.firstOrNull { it.id == filter } ?: ArtistRanker.FILTERS.first()
        all.filter(f.test)
    }
    val listState = rememberLazyListState()
    // endless list: show more as the end comes into view
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 6
        }
    }
    LaunchedEffect(nearEnd, shown.size) { if (nearEnd && limit < shown.size) limit += 30 }

    FullDialog(onDismissRequest = onClose) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(AsIcons.Back, contentDescription = "Back") }
                    Column(Modifier.weight(1f)) {
                        Text("Artists you might like", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(
                            busy ?: note.ifBlank { "${all.size} artists from your taste" },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (busy != null || note.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (busy != null) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = {
                        scope.launch(Dispatchers.IO) { ArtistDiscovery.refresh(app.library, app.ai, app.follow, force = true) }
                    }) { Icon(AsIcons.Refresh, contentDescription = "Refresh") }
                }

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(ArtistRanker.FILTERS.filter { it.id == "all" || (counts[it.id] ?: 0) > 0 }, key = { it.id }) { f ->
                        FilterChip(
                            selected = filter == f.id,
                            onClick = { filter = f.id; ArtistExplorerStore.filter = f.id; limit = 40; scope.launch { listState.scrollToItem(0) } },
                            label = { Text("${f.label} · ${counts[f.id] ?: 0}", style = MaterialTheme.typography.labelMedium) },
                            shape = CircleShape,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { playArtistsMix(app, scope, shown.take(20)) { note = it } },
                        enabled = shown.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.weight(1f).height(36.dp)
                    ) {
                        Icon(AsIcons.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" Discovery mix", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { downloadArtistsStarter(app, scope, shown.take(10), 1) { note = it } },
                        enabled = shown.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.weight(1f).height(36.dp)
                    ) {
                        Icon(AsIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" Starter pack", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }

                if (shown.isEmpty()) {
                    if (busy != null) Column(Modifier.fillMaxWidth()) { repeat(6) { SkeletonRow() } }
                    else FancyEmpty(
                        AsIcons.Sparkles,
                        if (all.isEmpty()) "No suggestions yet" else "Nothing in this filter",
                        if (all.isEmpty()) "Play or download a few songs, then tap refresh." else "Try another filter or Find more."
                    )
                } else LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(shown.take(limit), key = { it.key }) { c ->
                        val following = followed.any { Catalog.sameName(it, c.name) }
                        ArtistRow(
                            c = c,
                            following = following,
                            onOpen = { ArtistPageStore.open.value = c.name },
                            onFollow = { app.follow.toggle(c.name) },
                            onRadio = { startRadio(app, scope, c.name) { note = it } },
                            onHide = {
                                ArtistDiscovery.notInterested(c.name)
                                note = "Won't suggest ${c.name} again"
                            }
                        )
                    }
                    item(key = "\u0000more") {
                        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (limit < shown.size) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            else if (ArtistDiscovery.canGoDeeper()) OutlinedButton(
                                enabled = busy == null,
                                onClick = { scope.launch(Dispatchers.IO) { ArtistDiscovery.refresh(app.library, app.ai, app.follow, deeper = true) } }
                            ) { Text(if (busy != null) "Searching…" else "Find more artists") }
                            else Text(
                                "That's everyone for now. More come as your taste grows.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistRow(
    c: ArtistRanker.Candidate,
    following: Boolean,
    onOpen: () -> Unit,
    onFollow: () -> Unit,
    onRadio: () -> Unit,
    onHide: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtistAvatar(c, 46)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RawText(
                    com.ahmedsoliman.asmusic.core.ArabArtists.shown(c.name), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f, fill = false)
                )
                c.alt?.let {
                    Text(
                        "  $it", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                buildString {
                    append(ArtistRanker.reason(c))
                    c.region?.let { append(" · ").append(it.label) }
                    if (c.sources.size >= 2) append(" · ${c.sources.size} sources agree")
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onFollow, modifier = Modifier.size(36.dp)) {
            Icon(
                if (following) AsIcons.Check else AsIcons.Add,
                contentDescription = if (following) "Following" else "Follow",
                tint = if (following) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
        }
        IconButton(onClick = onRadio, modifier = Modifier.size(36.dp)) {
            Icon(AsIcons.Sparkles, contentDescription = "Radio", modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onHide, modifier = Modifier.size(36.dp)) {
            Icon(AsIcons.Close, contentDescription = "Not interested", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

/** Compact row for the For you panel: the top picks, plus "See all". */
@Composable
fun ArtistSuggestionsRow(app: AsMusicApp, onNote: (String) -> Unit) {
    val all by ArtistDiscovery.list.collectAsState()
    val followed by app.follow.followed.collectAsState()
    val scope = rememberCoroutineScope()
    if (all.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("Artists you might like", style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(
                "${all.size} found · Egyptian, Gulf, Levantine and more",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
            )
        }
        IconButton(onClick = { playArtistsMix(app, scope, all.take(20), onNote) }) {
            Icon(AsIcons.Play, contentDescription = "Discovery mix", tint = MaterialTheme.colorScheme.primary)
        }
        androidx.compose.material3.TextButton(onClick = { ArtistExplorerStore.filter = "all"; ArtistExplorerStore.open.value = true }) {
            Text("See all")
        }
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(all.take(18), key = { "sug" + it.key }) { c ->
            val following = followed.any { Catalog.sameName(it, c.name) }
            Column(
                Modifier.width(76.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                    .bounceClick(onLongClick = { ArtistDiscovery.notInterested(c.name); onNote("Won't suggest ${c.name} again") }) {
                        ArtistPageStore.open.value = c.name
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box {
                    ArtistAvatar(c, 60)
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(22.dp).clip(CircleShape)
                            .bounceClick { app.follow.toggle(c.name) },
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(shape = CircleShape, color = if (following) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant) {
                            Icon(
                                if (following) AsIcons.Check else AsIcons.Add,
                                contentDescription = if (following) "Following" else "Follow",
                                tint = if (following) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(3.dp).size(14.dp)
                            )
                        }
                    }
                }
                RawText(
                    com.ahmedsoliman.asmusic.core.ArabArtists.shown(c.name), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Text(
                    c.because.firstOrNull()?.let { "like $it" } ?: c.region?.label ?: "",
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item(key = "sug-all") {
            Column(
                Modifier.width(76.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                    .clickable { ArtistExplorerStore.filter = "all"; ArtistExplorerStore.open.value = true },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f), modifier = Modifier.size(60.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("+${(all.size - 18).coerceAtLeast(0)}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Text("See all", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
    // region shortcuts straight into the finder
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val chips = ArtistRanker.FILTERS.filter { f -> f.id != "all" && f.id != "ar" && all.count(f.test) >= 3 }
        items(chips, key = { "sugf" + it.id }) { f ->
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.clip(CircleShape).clickable { ArtistExplorerStore.filter = f.id; ArtistExplorerStore.open.value = true }
            ) {
                Text(f.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
    }
    Spacer(Modifier.height(4.dp))
}
