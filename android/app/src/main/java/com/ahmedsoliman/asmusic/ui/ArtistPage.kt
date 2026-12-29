package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Dedupe
import com.ahmedsoliman.asmusic.core.Catalog
import com.ahmedsoliman.asmusic.core.ForYou
import com.ahmedsoliman.asmusic.core.SearchResult
import com.ahmedsoliman.asmusic.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Any screen sets [open] to an artist's name to show their page. */
object ArtistPageStore { val open = MutableStateFlow<String?>(null) }

/**
 * An artist's page: photo, how many fans, their top songs and albums (from the
 * catalogue), what you already have of theirs, and one-tap follow, radio and downloads.
 */
@Composable
fun ArtistPage(app: AsMusicApp, name: String, onClose: () -> Unit) {
    var artist by remember(name) { mutableStateOf<Catalog.Artist?>(null) }
    var top by remember(name) { mutableStateOf<List<Catalog.Track>?>(null) }
    var albums by remember(name) { mutableStateOf<List<Catalog.Release>?>(null) }
    var note by remember { mutableStateOf("") }
    var similar by remember(name) { mutableStateOf<List<Catalog.Artist>>(emptyList()) }
    var allTop by remember(name) { mutableStateOf(false) }
    var showAlbums by remember { mutableStateOf(false) }
    var bio by remember(name) { mutableStateOf<com.ahmedsoliman.asmusic.core.SongFacts.Bio?>(null) }
    val scope = rememberCoroutineScope()
    val followed by app.follow.followed.collectAsState()
    val songs by app.library.songs.collectAsState()
    val mine = remember(songs, name) { songs.filter { Catalog.sameName(it.artist, name) || it.artist.equals(name, true) } }
    val counts by app.library.playCounts.collectAsState()
    val favouritesHere = remember(mine, counts) {
        mine.filter { (counts[it.id] ?: 0) > 0 }.sortedByDescending { counts[it.id] ?: 0 }.take(6)
    }
    val owned = rememberOwned(app, songs)
    val following = followed.any { Catalog.sameName(it, name) }

    LaunchedEffect(name) {
        launch(Dispatchers.IO) { bio = runCatching { com.ahmedsoliman.asmusic.core.SongFacts.bio(name) }.getOrNull() }
        withContext(Dispatchers.IO) {
            val a = Catalog.findArtist(name)
            artist = a
            if (a != null) {
                top = Catalog.topTracks(a, 40)
                albums = Catalog.releases(a, 40)
                similar = Catalog.related(a, 12)
            } else { top = emptyList(); albums = emptyList() }
        }
    }

    fun resolve(t: Catalog.Track, then: (SearchResult) -> Unit) {
        note = "Finding ${t.title}…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { Catalog.toPlayable(t, 10) }
            note = if (r == null) "Couldn't find ${t.title}" else ""
            r?.let(then)
        }
    }

    if (showAlbums) AlbumsDialog(app, name) { showAlbums = false }

    FullDialog(onDismissRequest = onClose) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                val pic = artist?.picture
                val pseudo = remember(pic, name) {
                    Song(id = "stream:artist-" + name.hashCode(), title = name, artist = name, path = "", artworkUrl = pic)
                }
                CoverBackdrop(pseudo, Modifier.fillMaxSize().height(420.dp), dim = 0.35f)
                LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(Modifier.fillMaxWidth()) {
                                IconButton(onClick = onClose) { Icon(AsIcons.Down, "Close", tint = Color.White, modifier = Modifier.size(30.dp)) }
                            }
                            Box(
                                Modifier.size(180.dp).shadow(26.dp, CircleShape, ambientColor = MaterialTheme.colorScheme.primary, spotColor = MaterialTheme.colorScheme.primary).clip(CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (pic != null) ResultArt(SearchResult(vid = "artist-$name", title = name, artist = name, thumbnail = pic), size = 180)
                                else ArtTile(seed = name, size = 180)
                            }
                            RawText(name, style = MaterialTheme.typography.headlineMedium, color = Color.White, modifier = Modifier.padding(top = 14.dp, start = 20.dp, end = 20.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                buildString {
                                    artist?.fans?.takeIf { it > 0 }?.let { append("%,d fans".format(it)) }
                                    if (mine.isNotEmpty()) { if (isNotEmpty()) append(" · "); append("${mine.size} in your library") }
                                },
                                style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.75f)
                            )
                            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                GradientButton("Radio", icon = AsIcons.Sparkles) {
                                    startRadio(app, scope, name) { note = it }
                                }
                                Row(
                                    Modifier.clip(RoundedCornerShape(50)).bounceClick { app.follow.toggle(name) }
                                        .background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 20.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(if (following) AsIcons.Check else AsIcons.Add, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Text(if (following) " Following" else " Follow", color = Color.White, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            if (note.isNotBlank()) Text(note, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                        }
                    }

                    if (favouritesHere.isNotEmpty()) item {
                        Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                            Text(if (com.ahmedsoliman.asmusic.core.Tr.arabic) "الأكثر استماعًا عندك" else "Your most played",
                                modifier = Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge)
                            LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(favouritesHere) { track ->
                                    Column(Modifier.width(120.dp).bounceClick { app.player.playSong(track, mine) }) {
                                        SongArt(song = track, size = 120, rounded = 18)
                                        RawText(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                        Text(if (com.ahmedsoliman.asmusic.core.Tr.arabic) "${counts[track.id]} مرة" else "${counts[track.id]} plays",
                                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }
                    bio?.let { b -> item { BioCard(b, Modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp)) } }

                    if (mine.isNotEmpty()) item {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("In your library", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            GradientButton("Play", icon = AsIcons.Play) { app.player.play(mine, 0) }
                        }
                    }

                    item { Text("Top songs", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp, top = 22.dp, bottom = 6.dp)) }
                    val t = top?.filterNot { owned.has(it.title, it.artist) }
                    if (t == null) items(5) { SkeletonRow() }
                    else if (t.isEmpty()) item { FancyEmpty(AsIcons.Search, "No catalogue info", "Couldn't find $name online.") }
                    else items(if (allTop) t.size else minOf(t.size, 8)) { i ->
                        val tr = t[i]
                        val have = owned.has(tr.title, tr.artist)
                        Row(
                            Modifier.fillMaxWidth().clickable { resolve(tr) { r -> app.player.setRadioMode(true); app.player.playOnline(listOf(r), 0) } }
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(28.dp))
                            Column(Modifier.weight(1f)) {
                                RawText(tr.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                (tr.album?.takeIf { Dedupe.normalize(it) != Dedupe.normalize(tr.title) } ?: name).let { RawText(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            if (have) Icon(AsIcons.Check, "In your library", tint = MaterialTheme.colorScheme.primary)
                            else IconButton(onClick = { resolve(tr) { r -> app.downloads.enqueue(r); note = "Downloading ${tr.title}" } }) {
                                Icon(AsIcons.Download, "Download", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }

                    if (!allTop && t != null && t.size > 8) item {
                        androidx.compose.material3.TextButton(onClick = { allTop = true }, modifier = Modifier.padding(start = 12.dp)) { Text("Show all") }
                    }

                    val a = albums
                    if (a == null) item {
                        LazyRow(Modifier.padding(top = 22.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), userScrollEnabled = false) { items(3) { SkeletonCard(140.dp) } }
                    } else {
                        val (singles, full) = a.partition { it.type == "single" }
                        listOf("Albums" to full, "Singles" to singles).forEach { (title, list) ->
                            if (list.isNotEmpty()) item {
                                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 22.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                    if (title == "Albums") androidx.compose.material3.TextButton(onClick = { showAlbums = true }) { Text("Download") }
                                }
                                AlbumRow(list.map { Catalog.Album(it, artist?.name ?: name) }, showArtist = false)
                            }
                        }
                    }
                    if (similar.isNotEmpty()) item {
                        Text("Similar singers", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp, top = 22.dp, bottom = 8.dp))
                        ArtistRow(similar)
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}
