@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Content
import com.ahmedsoliman.asmusic.core.SearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Full-screen sheet with a title and a close button. */
@Composable
fun FullSheet(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(AsIcons.Close, contentDescription = "Close") }
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                content()
            }
        }
    }
}

@Composable
private fun StreamRows(app: AsMusicApp, items: List<SearchResult>, radio: Boolean, download: Boolean) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(items.size, key = { items[it].vid + it }) { i ->
            val r = items[i]
            Row(
                Modifier.fillMaxWidth()
                    .clickable { app.player.setRadioMode(radio); app.player.playOnline(items, i) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ResultArt(r, size = 48)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(r.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (download) IconButton(onClick = { app.downloads.enqueue(r) }) {
                    Icon(AsIcons.Download, contentDescription = "Download", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/** Online radio stations, searchable, with quick groups (Quran, news, Arabic, Egypt…). */
@Composable
fun RadioDialog(app: AsMusicApp, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(0) }
    var items by remember { mutableStateOf<List<SearchResult>?>(null) }
    // label, tag, country
    val groups = listOf(
        Triple("Quran", "quran", ""), Triple("Arabic", "arabic", ""), Triple("Egypt", "", "EG"),
        Triple("Saudi", "", "SA"), Triple("News", "news", ""), Triple("Pop", "pop", ""), Triple("Classical", "classical", "")
    )
    LaunchedEffect(query, group) {
        items = null
        delay(if (query.isBlank()) 0 else 450)
        val g = groups[group]
        items = withContext(Dispatchers.IO) {
            runCatching { if (query.isBlank()) Content.radio("", g.second, g.third) else Content.radio(query) }.getOrDefault(emptyList())
        }
    }
    FullSheet("Radio", onClose) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true, placeholder = { Text("Search stations") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEachIndexed { i, g -> FilterChip(selected = group == i && query.isBlank(), onClick = { query = ""; group = i }, label = { Text(g.first) }) }
        }
        val list = items
        when {
            list == null -> CircularProgressIndicator(Modifier.padding(24.dp).size(28.dp), strokeWidth = 2.dp)
            list.isEmpty() -> Text("No stations found (or no connection).", Modifier.padding(20.dp))
            else -> StreamRows(app, list, radio = true, download = false)
        }
    }
}

/** Quran recitations: pick a reciter, then a surah. Plays from the reciter's server, can be downloaded. */
@Composable
fun QuranDialog(app: AsMusicApp, onClose: () -> Unit) {
    var reciters by remember { mutableStateOf<List<Content.Reciter>?>(null) }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<Content.Reciter?>(null) }
    var surahs by remember { mutableStateOf<List<SearchResult>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { reciters = withContext(Dispatchers.IO) { runCatching { Content.reciters() }.getOrDefault(emptyList()) } }
    FullSheet(picked?.let { "${it.name}" } ?: "Quran recitations", { if (picked != null) { picked = null; surahs = null } else onClose() }) {
        val r = picked
        if (r == null) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true, placeholder = { Text("Search a reciter") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            )
            val all = reciters
            if (all == null) CircularProgressIndicator(Modifier.padding(24.dp).size(28.dp), strokeWidth = 2.dp)
            else if (all.isEmpty()) Text("Couldn't load the reciters (no connection?).", Modifier.padding(20.dp))
            else {
                val shown = all.filter { query.isBlank() || it.name.contains(query.trim(), true) }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(shown.size, key = { shown[it].id }) { i ->
                        val rc = shown[i]
                        Column(Modifier.fillMaxWidth().clickable {
                            picked = rc; surahs = null
                            scope.launch {
                                surahs = withContext(Dispatchers.IO) { rc.surahs.map { Content.surahResult(rc, it) } }
                            }
                        }.padding(horizontal = 20.dp, vertical = 10.dp)) {
                            Text(rc.name, fontWeight = FontWeight.SemiBold)
                            Text("${rc.riwaya} · ${rc.surahs.size} surahs", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        } else {
            val list = surahs
            if (list == null) CircularProgressIndicator(Modifier.padding(24.dp).size(28.dp), strokeWidth = 2.dp)
            else StreamRows(app, list, radio = false, download = true)
        }
    }
}

/** Podcasts: search the directory, open a show, play or download an episode. */
@Composable
fun PodcastDialog(app: AsMusicApp, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var shows by remember { mutableStateOf<List<Content.Podcast>?>(null) }
    var picked by remember { mutableStateOf<Content.Podcast?>(null) }
    var eps by remember { mutableStateOf<List<SearchResult>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(query) {
        if (query.isBlank()) { shows = emptyList(); return@LaunchedEffect }
        delay(500); shows = null
        shows = withContext(Dispatchers.IO) { runCatching { Content.podcasts(query) }.getOrDefault(emptyList()) }
    }
    FullSheet(picked?.title ?: "Podcasts", { if (picked != null) { picked = null; eps = null } else onClose() }) {
        val p = picked
        if (p == null) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true, placeholder = { Text("Search podcasts (Arabic or English)") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            )
            val list = shows
            if (list == null) CircularProgressIndicator(Modifier.padding(24.dp).size(28.dp), strokeWidth = 2.dp)
            else if (list.isEmpty()) Text(if (query.isBlank()) "Type a show name." else "Nothing found.", Modifier.padding(20.dp))
            else LazyColumn(Modifier.fillMaxSize()) {
                items(list.size, key = { list[it].feed }) { i ->
                    val s = list[i]
                    Row(Modifier.fillMaxWidth().clickable {
                        picked = s; eps = null
                        scope.launch { eps = withContext(Dispatchers.IO) { runCatching { Content.episodes(s) }.getOrDefault(emptyList()) } }
                    }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        ResultArt(SearchResult(vid = "pc" + s.feed.hashCode(), title = s.title, artist = s.author, thumbnail = s.art), size = 52)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(s.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            Text(s.author, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else {
            val list = eps
            if (list == null) CircularProgressIndicator(Modifier.padding(24.dp).size(28.dp), strokeWidth = 2.dp)
            else if (list.isEmpty()) Text("No episodes could be read from this feed.", Modifier.padding(20.dp))
            else StreamRows(app, list, radio = false, download = true)
        }
    }
}
