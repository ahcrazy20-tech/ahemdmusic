package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.AiBrain
import com.ahmedsoliman.asmusic.core.SearchEngine
import com.ahmedsoliman.asmusic.core.SearchResult
import com.ahmedsoliman.asmusic.core.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Discover keeps its state here instead of inside the composable.
 *
 * The tab host swaps screens with a `when (tab)`, which disposes the previous screen —
 * so anything held in `remember` (the query and the results) was thrown away the moment
 * you looked at another tab. Snapshot state at object scope survives that, and is
 * cleared only when the user asks for it with the Clear button.
 */
private object DiscoverStore {
    var query by mutableStateOf("")
    var results by mutableStateOf<List<SearchResult>>(emptyList())
    var aiPrompt by mutableStateOf("")
    var aiNote by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var lastQuery by mutableStateOf("")

    fun clear() {
        query = ""; results = emptyList(); aiPrompt = ""; aiNote = null; error = null; lastQuery = ""
    }
}

@Composable
fun DiscoverScreen(app: AsMusicApp) {
    var query by DiscoverStore::query
    var results by DiscoverStore::results
    var aiPrompt by DiscoverStore::aiPrompt
    var aiNote by DiscoverStore::aiNote
    var error by DiscoverStore::error
    var searching by remember { mutableStateOf(false) }
    var aiBusy by remember { mutableStateOf(false) }
    val tasks by app.downloads.tasks.collectAsState()
    val scope = rememberCoroutineScope()

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty() || searching) return
        searching = true
        error = null
        scope.launch {
            val found = withContext(Dispatchers.IO) { SearchEngine.search(q) }
            results = found
            DiscoverStore.lastQuery = q
            searching = false
            if (found.isEmpty()) error = "No results — every mirror was busy or blocked. Try again."
        }
    }

    /**
     * The assistant now *acts*. One sentence is classified into an action
     * (play / stream / download / playlist / radio / stats) and carried out — in Arabic
     * or English — instead of only returning suggestions.
     */
    fun runAi() {
        val q = aiPrompt.trim()
        if (q.isEmpty() || aiBusy) return
        aiBusy = true
        aiNote = null
        scope.launch {
            val cmd = withContext(Dispatchers.IO) { AiBrain.route(q, app.ai) }
            when (cmd.action) {
                "play_library" -> {
                    val songs = withContext(Dispatchers.IO) {
                        AiBrain.findInLibrary(cmd.query, app.library, app.ai)
                    }
                    aiBusy = false
                    if (songs.isEmpty()) aiNote = "Nothing in your library matches that."
                    else { app.player.play(songs, 0); aiNote = "Playing ${songs.size} songs from your library" }
                    return@launch
                }
                "stats" -> {
                    val text = withContext(Dispatchers.IO) { AiBrain.tasteSummary(app.ai) }
                    aiBusy = false; aiNote = text
                    return@launch
                }
                "radio", "play_online" -> {
                    val found = withContext(Dispatchers.IO) { SearchEngine.search(cmd.query, budgetSec = 12) }
                    aiBusy = false
                    results = found
                    if (found.isEmpty()) aiNote = "Found nothing for \"${cmd.query}\""
                    else {
                        app.player.setRadioMode(cmd.action == "radio")
                        app.player.playOnline(found, 0)
                        aiNote = if (cmd.action == "radio") "Radio started — it will keep going"
                        else "Streaming \"${found.first().title}\""
                    }
                    return@launch
                }
                "download" -> {
                    val found = withContext(Dispatchers.IO) { SearchEngine.search(cmd.query, budgetSec = 12) }
                    aiBusy = false
                    results = found
                    if (found.isEmpty()) aiNote = "Found nothing to download."
                    else { app.downloads.enqueue(found.first()); aiNote = "Queued \"${found.first().title}\"" }
                    return@launch
                }
                "playlist" -> {
                    val res = withContext(Dispatchers.IO) {
                        com.ahmedsoliman.asmusic.core.AiPlaylist.build(
                            cmd.query, app.library, app.ai, app.downloads, true
                        ) { stage -> aiNote = stage }
                    }
                    aiBusy = false; aiNote = res.note
                    return@launch
                }
            }
            val picks = withContext(Dispatchers.IO) {
                app.ai.suggestSongs(q, app.library.songs.value)
            }
            if (picks.isEmpty()) {
                aiNote = "The assistant had nothing to add."
            } else {
                aiNote = "${app.ai.lastStatus.value} · searching ${picks.size} picks…"
                val found = withContext(Dispatchers.IO) {
                    picks.flatMap { (t, a) -> SearchEngine.search("$a $t").take(2) }
                        .distinctBy { it.vid }
                }
                results = found
                aiNote = if (found.isEmpty()) "Found nothing for those picks."
                else "${app.ai.lastStatus.value} · ${found.size} tracks ready"
            }
            aiBusy = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = aiPrompt,
                onValueChange = { aiPrompt = it },
                singleLine = true,
                label = { Text("Ask AI: \"شغّل حاجة هادية\" · \"download El Ayam\"") },
                modifier = Modifier.weight(1f)
            )
            // Speak the command instead of typing it — the recogniser is the system
            // one, so it handles Arabic and English without any extra permission.
            val speech = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
            ) { res ->
                val said = res.data
                    ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    ?.trim()
                if (!said.isNullOrBlank()) {
                    aiPrompt = said
                    runAi()
                }
            }
            IconButton(onClick = {
                val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(
                        android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "قول أمرك…")
                runCatching { speech.launch(i) }
            }) {
                Icon(AsIcons.Search, contentDescription = "Speak a command")
            }
            Button(onClick = { runAi() }, enabled = !aiBusy) {
                Icon(AsIcons.Sparkles, contentDescription = "Ask AI")
            }
        }
        aiNote?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }
        if (aiBusy) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                label = { Text("Search songs to download") },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                        Icon(AsIcons.Close, contentDescription = "Clear the box")
                    }
                },
                modifier = Modifier.weight(1f)
            )
            Button(onClick = { runSearch() }, enabled = !searching) {
                Icon(AsIcons.Search, contentDescription = "Search")
            }
            // Results now survive leaving the tab, so there is an explicit way to drop them.
            if (results.isNotEmpty() || query.isNotEmpty()) {
                OutlinedButton(onClick = { DiscoverStore.clear() }) { Text("Clear") }
            }
        }

        if (results.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${results.size} results",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = { app.downloads.enqueueAll(results.take(10)) }) {
                    Text("Download top 10")
                }
            }
        }

        when {
            searching -> Column(
                modifier = Modifier.fillMaxWidth().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator()
                Text("Racing mirrors…", style = MaterialTheme.typography.bodyMedium)
            }

            error != null -> EmptyState("Nothing came back", error!!)

            results.isEmpty() -> EmptyState(
                "Discover",
                "Type an artist or a song and hit search — results come from YouTube's own API " +
                    "with Piped, Invidious and mp3juice racing alongside it. Or ask the AI for ideas " +
                    "and it will queue the searches for you."
            )

            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    // Pre-resolve the first few hits in the background: tapping one
                    // then starts playing immediately instead of resolving on demand.
                    androidx.compose.runtime.LaunchedEffect(results.firstOrNull()?.vid) {
                        results.take(3).forEach { r ->
                            if (r.directUrl == null) com.ahmedsoliman.asmusic.core.Resolver.prefetch(r.vid)
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(onClick = { app.player.playOnline(results, 0) }) {
                            Icon(AsIcons.Play, contentDescription = null)
                            Text("  Play all online")
                        }
                        OutlinedButton(onClick = { app.downloads.enqueueAll(results.take(20)) }) {
                            Icon(AsIcons.Download, contentDescription = null)
                            Text("  Download all")
                        }
                    }
                    Text(
                        "Tap a song to listen instantly — nothing is saved unless you tap ↓.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                    )
                }
                itemsIndexed(results, key = { i, r -> r.vid + "#" + i }) { rowIndex, r ->
                    val queued = tasks.any { it.vid == r.vid }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { app.player.playOnline(results, rowIndex) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ArtTile(seed = r.title, size = 46)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp)
                        ) {
                            Text(
                                r.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Medium,
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                if (r.durationSec > 0) "${r.artist} · ${formatDuration(r.durationSec)}" else r.artist,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            // Which source this came from — SoundCloud and Archive
                            // results download directly, with no converter involved.
                            if (r.source == "SoundCloud" || r.source == "Archive") {
                                Text(
                                    "${r.source} · direct download",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        IconButton(onClick = { app.player.playOnline(results, rowIndex) }) {
                            Icon(
                                AsIcons.Play,
                                contentDescription = "Play online",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = { app.downloads.enqueue(r) }, enabled = !queued) {
                            Icon(
                                if (queued) AsIcons.Check else AsIcons.Download,
                                contentDescription = "Download",
                                tint = if (queued) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                item { Column(Modifier.height(24.dp)) {} }
            }
        }
    }
}
