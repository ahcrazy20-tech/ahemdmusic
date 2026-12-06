package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Catalog
import com.ahmedsoliman.asmusic.core.ForYou
import com.ahmedsoliman.asmusic.core.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Whole-album downloads. Finds each track of the album (or the artist's top songs),
 * skips the ones you already have, and queues the rest at your download quality,
 * all into one playlist named after the album. Keeps going if the dialog closes.
 */
object AlbumStore {
    val status = MutableStateFlow<String?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.ahmedsoliman.asmusic.core.CrashLog.handler("AlbumsDialog"))

    // One album at a time. This used to be judged from the status text: the top-songs
    // button wrote "Finding top songs…" and then download() saw "Finding" and quit, so
    // nothing happened and the stuck text blocked every album button after it.
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The artist's top songs: looked up here, then downloaded like an album. */
    fun downloadTop(app: AsMusicApp, artist: Catalog.Artist) {
        val name = "${artist.name} · Top songs"
        run(name) {
            status.value = "Finding top songs you don't have yet…"
            // Walk the artist's chart past what is already downloaded: a second tap gets
            // the next 25 new songs, not the same 25 again.
            val notFound = HashSet<String>()
            val ready = ArrayList<com.ahmedsoliman.asmusic.core.SearchResult>()
            var skipped = 0
            var exhausted = false
            val pageSize = 50
            var rounds = 0
            while (ready.size < TOP_WANT && !exhausted && rounds < 3) {
                rounds++
                val pick = com.ahmedsoliman.asmusic.core.FreshPick.pick(
                    want = TOP_WANT - ready.size,
                    owned = { t: Catalog.Track ->
                        "${t.artist}\u0000${t.title}" in notFound ||
                            ready.any { it.title == t.title } ||
                            app.downloads.isOwned(t.title, t.artist, null, t.durationSec)
                    },
                    key = { t -> com.ahmedsoliman.asmusic.core.DupMatch.Item("", t.title, t.artist, null, t.durationSec) },
                    maxPages = 6
                ) { p -> Catalog.topTracks(artist, pageSize, p * pageSize) }
                if (rounds == 1) skipped = pick.skippedOwned
                exhausted = pick.exhausted
                if (pick.picked.isEmpty()) break
                status.value = "Finding ${pick.picked.size} new songs online…"
                val found = java.util.concurrent.atomic.AtomicInteger(0)
                val gate = Semaphore(3)
                val res = pick.picked.map { t ->
                    async {
                        gate.withPermit {
                            val r = runCatching { Catalog.toPlayable(t, 10) }.getOrNull()
                            status.value = "Finding new songs… ${found.incrementAndGet()}/${pick.picked.size}"
                            if (r == null) synchronized(notFound) { notFound.add("${t.artist}\u0000${t.title}") }
                            r
                        }
                    }
                }.awaitAll()
                res.filterNotNull().forEach { if (ready.size < TOP_WANT) ready.add(it) }
            }
            if (ready.isEmpty()) {
                status.value = if (skipped > 0) "You have all of ${artist.name}'s top songs (checked ${skipped})"
                else "Couldn't get the top songs right now. Try again in a minute."
                return@run
            }
            val queued = withContext(Dispatchers.Main) {
                val pl = app.library.playlists.value.firstOrNull { it.name.equals(name, true) } ?: app.library.createPlaylist(name)
                app.downloads.enqueueAll(ready, pl.id).first
            }
            status.value = buildString {
                append("$queued new top songs downloading")
                if (skipped > 0) append(" · skipped $skipped you already have")
                if (notFound.isNotEmpty()) append(" · ${notFound.size} not found online")
                if (exhausted && queued < TOP_WANT) append(" · that's all of ${artist.name}'s top songs")
            }
        }
    }

    private const val TOP_WANT = 25

    fun download(app: AsMusicApp, name: String, tracks: List<Catalog.Track>) {
        run(name) { work(app, name, tracks) }
    }

    private fun run(name: String, block: suspend CoroutineScope.() -> Unit) {
        if (!busy.compareAndSet(false, true)) {
            status.value = "Still preparing the last one, wait a moment… (${status.value ?: name})"
            return
        }
        scope.launch {
            try { block() } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                status.value = "Something went wrong with \"$name\". Try again."
                com.ahmedsoliman.asmusic.core.CrashLog.note("album download failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally { busy.set(false) }
        }
    }

    private suspend fun CoroutineScope.work(app: AsMusicApp, name: String, tracks: List<Catalog.Track>) {
        val owned = ForYou.Owned(app.library)
        val todo = tracks.filterNot { owned.has(it.title, it.artist) }
        if (todo.isEmpty()) { status.value = "All ${tracks.size} songs of \"$name\" are already in your library"; return }
        val found = java.util.concurrent.atomic.AtomicInteger(0)
        status.value = "Finding $name… 0/${todo.size}"
        val gate = Semaphore(3)
        val results = todo.map { t ->
            async {
                gate.withPermit {
                    val r = runCatching { Catalog.toPlayable(t, 10) }.getOrNull()
                    status.value = "Finding $name… ${found.incrementAndGet()}/${todo.size}"
                    r
                }
            }
        }.awaitAll()
        // keep album order
        val ok = results.filterNotNull()
        val (queued, dup) = withContext(Dispatchers.Main) {
            val pl = app.library.playlists.value.firstOrNull { it.name.equals(name, true) } ?: app.library.createPlaylist(name)
            app.downloads.enqueueAll(ok, pl.id)
        }
        val have = tracks.size - todo.size + dup
        val missing = todo.size - ok.size
        status.value = buildString {
            append("$queued downloading")
            if (have > 0) append(" · $have already in your library or downloads")
            if (missing > 0) append(" · $missing not found online")
            if (queued == 0 && missing == 0) append(" · nothing new to download")
        }
    }
}

@Composable
fun AlbumsDialog(app: AsMusicApp, artistName: String, onClose: () -> Unit) {
    var artist by remember { mutableStateOf<Catalog.Artist?>(null) }
    var releases by remember { mutableStateOf<List<Catalog.Release>?>(null) }
    var open by remember { mutableStateOf<Catalog.Release?>(null) }
    var tracks by remember { mutableStateOf<List<Catalog.Track>?>(null) }
    var loadingTracks by remember { mutableStateOf(false) }
    val status by AlbumStore.status.collectAsState()
    val owned = remember { ForYou.Owned(app.library) }

    LaunchedEffect(artistName) {
        val a = withContext(Dispatchers.IO) { Catalog.findArtist(artistName) }
        artist = a
        releases = if (a == null) emptyList() else withContext(Dispatchers.IO) { Catalog.releases(a, 40) }
    }
    LaunchedEffect(open) {
        val r = open ?: return@LaunchedEffect
        tracks = null; loadingTracks = true
        tracks = withContext(Dispatchers.IO) { Catalog.albumTracks(r, 60) }
        loadingTracks = false
    }

    AlertDialog(
        onDismissRequest = { if (open != null) open = null else onClose() },
        title = { Text(open?.title ?: "Albums · $artistName", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
                val r = open
                if (r == null) {
                    val list = releases
                    when {
                        list == null -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        artist == null -> Text("Couldn't find $artistName in the music catalogue.")
                        else -> {
                            OutlinedButton(onClick = {
                                val a = artist ?: return@OutlinedButton
                                AlbumStore.downloadTop(app, a)
                            }, modifier = Modifier.fillMaxWidth()) { Text("Download all top songs") }
                            if (list.isEmpty()) Text("No albums listed.")
                            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                                items(list, key = { it.id }) { rel ->
                                    Row(
                                        Modifier.fillMaxWidth().clickable { open = rel }.padding(vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        SongArt(Song(id = "album:${rel.id}", title = rel.title, artist = artistName, path = "", artworkUrl = rel.cover), size = 52)
                                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                            Text(rel.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "${rel.type.replaceFirstChar { it.uppercase() }} · ${rel.date.take(4)}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val t = tracks
                    if (t == null || loadingTracks) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    else {
                        val have = t.count { owned.has(it.title, it.artist) }
                        Button(enabled = t.size > have, onClick = { AlbumStore.download(app, r.title, t) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (have == t.size) "You have the whole album" else "Download album (${t.size - have} songs)")
                        }
                        LazyColumn(Modifier.heightIn(max = 380.dp)) {
                            items(t) { tr ->
                                val got = owned.has(tr.title, tr.artist)
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(tr.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (got) Text("✓", color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (open != null) open = null else onClose() }) { Text(if (open != null) "Back" else "Close") }
        }
    )
}
