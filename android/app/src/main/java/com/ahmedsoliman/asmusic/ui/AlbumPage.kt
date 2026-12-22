package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Catalog
import com.ahmedsoliman.asmusic.core.CrashLog
import com.ahmedsoliman.asmusic.core.ForYou
import com.ahmedsoliman.asmusic.core.SearchResult
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.formatDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Any screen sets [open] to show an album. Playing one goes on after the page is closed. */
object AlbumPageStore {
    val open = MutableStateFlow<Catalog.Album?>(null)
    val note = MutableStateFlow("")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("album"))
    private var job: Job? = null

    /**
     * Listen to [tracks] in order from [start], without downloading. Each has to be found
     * online first, so the first one plays at once and the rest join the queue as they turn up.
     */
    fun listen(app: AsMusicApp, tracks: List<Catalog.Track>, start: Int) {
        job?.cancel()
        job = scope.launch {
            var last: SearchResult? = null
            for (t in tracks.drop(start)) {
                if (last == null) note.value = "Finding ${t.title}…"
                val r = withContext(Dispatchers.IO) { Catalog.toPlayable(t, 10) } ?: continue
                if (last == null) {
                    note.value = ""
                    // the album comes first; the radio joins in only after its last song
                    app.player.setRadioMode(false)
                    app.player.playOnline(listOf(r), 0)
                } else {
                    // something else was put on meanwhile: leave it alone
                    if (app.player.streamQueue.value.lastOrNull()?.vid != last.vid) return@launch
                    app.player.appendOnline(listOf(r))
                    if (app.player.streamQueue.value.lastOrNull()?.vid != r.vid) continue     // same video twice
                }
                last = r
            }
            if (last == null) note.value = "Couldn't find these songs online"
            else app.player.setRadioMode(true)
        }
    }
}

/** An album: cover, songs in order, listen to it or download it. */
@Composable
fun AlbumPage(app: AsMusicApp, album: Catalog.Album, onClose: () -> Unit) {
    val rel = album.release
    var tracks by remember(rel.id) { mutableStateOf<List<Catalog.Track>?>(null) }
    val songs by app.library.songs.collectAsState()
    val owned = remember(songs) { ForYou.Owned(app.library) }
    val note by AlbumPageStore.note.collectAsState()
    val status by AlbumStore.status.collectAsState()

    LaunchedEffect(rel.id) {
        AlbumPageStore.note.value = ""
        tracks = withContext(Dispatchers.IO) { Catalog.albumTracks(rel, 80) }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                val cover = remember(rel.id) { Song(id = "album:${rel.id}", title = rel.title, artist = album.artist, path = "", artworkUrl = rel.cover) }
                CoverBackdrop(cover, Modifier.fillMaxSize().height(420.dp), dim = 0.35f)
                LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(bottom = 32.dp)) {
                    item {
                        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(Modifier.fillMaxWidth()) {
                                IconButton(onClick = onClose) { Icon(AsIcons.Down, "Close", tint = Color.White, modifier = Modifier.size(30.dp)) }
                            }
                            SongArt(cover, size = 200, rounded = 24)
                            RawText(
                                rel.title, style = MaterialTheme.typography.headlineSmall, color = Color.White, textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 14.dp, start = 20.dp, end = 20.dp), maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                            RawText(
                                album.artist, style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.clip(CircleShape).clickable { onClose(); ArtistPageStore.open.value = album.artist }.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                            if (rel.date.isNotBlank()) RawText(rel.date.take(4), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f))
                            val t = tracks.orEmpty()
                            if (t.isNotEmpty()) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                GradientButton("Play", icon = AsIcons.Play) { AlbumPageStore.listen(app, t, 0) }
                                val left = t.count { !owned.has(it.title, it.artist) }
                                FilledTonalButton(enabled = left > 0, onClick = { AlbumStore.download(app, rel.title, t) }) {
                                    Icon(if (left > 0) AsIcons.Download else AsIcons.Check, null, modifier = Modifier.size(18.dp))
                                    Text(if (left > 0) " Download" else " In your library")
                                }
                            }
                            listOf(note, status.orEmpty()).filter { it.isNotBlank() }.forEach {
                                Text(it, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, start = 20.dp, end = 20.dp))
                            }
                        }
                    }
                    val t = tracks
                    if (t == null) items(6) { SkeletonRow() }
                    else if (t.isEmpty()) item { FancyEmpty(AsIcons.Search, "No catalogue info", "Try again in a moment.") }
                    else items(t.size) { i ->
                        val tr = t[i]
                        Row(
                            Modifier.fillMaxWidth().clickable { AlbumPageStore.listen(app, t, i) }.padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RawText("${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(30.dp))
                            RawText(tr.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            if (owned.has(tr.title, tr.artist)) Icon(AsIcons.Check, "In your library", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            if (tr.durationSec > 0) RawText(" " + formatDuration(tr.durationSec), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** A sideways row of albums; a tap opens the album. */
@Composable
fun AlbumRow(albums: List<Catalog.Album>, showArtist: Boolean, size: Int = 140) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(albums, key = { it.release.id }) { a ->
            val rel = a.release
            Column(Modifier.width(size.dp).bounceClick { AlbumPageStore.open.value = a }) {
                SongArt(Song(id = "album:${rel.id}", title = rel.title, artist = a.artist, path = "", artworkUrl = rel.cover), size = size, rounded = 20)
                RawText(rel.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                RawText(if (showArtist) a.artist else rel.date.take(4), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A sideways row of singers; a tap opens the singer's page. */
@Composable
fun ArtistRow(artists: List<Catalog.Artist>, size: Int = 88) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(artists, key = { it.id }) { a ->
            Column(Modifier.width(size.dp).bounceClick { ArtistPageStore.open.value = a.name }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(size.dp).clip(CircleShape)) {
                    if (a.picture != null) ResultArt(SearchResult(vid = "artist-${a.name}", title = a.name, artist = a.name, thumbnail = a.picture), size = size)
                    else ArtTile(seed = a.name, size = size)
                }
                RawText(a.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}
