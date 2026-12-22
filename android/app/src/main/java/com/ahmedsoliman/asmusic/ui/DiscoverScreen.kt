@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.AiBrain
import com.ahmedsoliman.asmusic.core.SearchEngine
import com.ahmedsoliman.asmusic.core.SearchResult
import com.ahmedsoliman.asmusic.core.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    var aiMode by mutableStateOf(false)
    var filter by mutableStateOf(0)
    // singers and albums for the same words, shown above the songs
    var artists by mutableStateOf<List<com.ahmedsoliman.asmusic.core.Catalog.Artist>>(emptyList())
    var albums by mutableStateOf<List<com.ahmedsoliman.asmusic.core.Catalog.Album>>(emptyList())

    fun clear() {
        artists = emptyList(); albums = emptyList()
        query = ""; results = emptyList(); aiPrompt = ""; aiNote = null; error = null; lastQuery = ""
        filter = 0
    }
}

/** Result filters: label and test. */
private val resultFilters: List<Pair<String, (SearchResult) -> Boolean>> = listOf(
    "All" to { _ -> true },
    "Songs" to { r -> r.durationSec == 0 || r.durationSec in 60..600 },
    "Long mixes" to { r -> r.durationSec > 600 },
    "Direct download" to { r -> r.source == "SoundCloud" || r.source == "Archive" || r.source == "cnv.cx" }
)

@Composable
fun DiscoverScreen(app: AsMusicApp) {
    var query by DiscoverStore::query
    var results by DiscoverStore::results
    var aiPrompt by DiscoverStore::aiPrompt
    var aiNote by DiscoverStore::aiNote
    var error by DiscoverStore::error
    var aiMode by DiscoverStore::aiMode
    var filter by DiscoverStore::filter
    var searching by remember { mutableStateOf(false) }
    var aiBusy by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var focused by remember { mutableStateOf(false) }
    // progress ticks must not recompose the whole screen: only the set of queued ids matters
    val queuedVids by remember {
        app.downloads.tasks.map { l -> l.map { it.vid }.toHashSet() as Set<String> }.distinctUntilChanged()
    }.collectAsState(initial = emptySet())
    val history by app.prefs.searchHistory.collectAsState()
    val current by app.player.current.collectAsState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl

    fun runSearch(text: String = query) {
        val q = text.trim()
        if (q.isEmpty() || searching) return
        query = q
        searching = true
        error = null
        filter = 0
        app.prefs.addSearch(q)
        DiscoverStore.artists = emptyList(); DiscoverStore.albums = emptyList()
        // the catalogue answers on its own time and never holds up the songs
        scope.launch {
            val found = withContext(Dispatchers.IO) { com.ahmedsoliman.asmusic.core.Catalog.searchArtists(q) }
            if (query == q) DiscoverStore.artists = found
        }
        scope.launch {
            val found = withContext(Dispatchers.IO) { com.ahmedsoliman.asmusic.core.Catalog.searchAlbums(q) }
            if (query == q) DiscoverStore.albums = found
        }
        scope.launch {
            // Results appear as each engine answers (YouTube's own API is usually
            // first, in about a second); the final list replaces them when all are in.
            val found = withContext(Dispatchers.IO) {
                SearchEngine.searchProgressive(q) { partial ->
                    scope.launch(Dispatchers.Main) { if (searching) results = partial }
                }
            }
            results = found
            DiscoverStore.lastQuery = q
            searching = false
            if (found.isEmpty()) error = "No results. Try again in a moment."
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
        DiscoverStore.artists = emptyList(); DiscoverStore.albums = emptyList()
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

    // Live suggestions while typing (debounced; only in search mode).
    LaunchedEffect(query, aiMode, focused) {
        if (aiMode || !focused || query.trim().length < 2) { suggestions = emptyList(); return@LaunchedEffect }
        delay(250)
        suggestions = withContext(Dispatchers.IO) { SearchEngine.suggest(query) }
    }

    fun submit() {
        focus.clearFocus()
        suggestions = emptyList()
        if (aiMode) runAi() else runSearch()
    }

    // Speak the command instead of typing it — the recogniser is the system one,
    // so it handles Arabic and English without any extra permission.
    val speech = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val said = res.data
            ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
        if (!said.isNullOrBlank()) {
            if (aiMode) { aiPrompt = said; runAi() } else runSearch(said)
        }
    }

    val shown = remember(results, filter) { results.filter(resultFilters[filter].second) }
    val nowVid = current?.id?.removePrefix("stream:")

    Column(modifier = Modifier.fillMaxSize()) {
        // ---------------------------------------------------------------- header
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrandTitle("Discover", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (results.isNotEmpty() || query.isNotEmpty() || aiNote != null) {
                TextButton(onClick = { DiscoverStore.clear(); suggestions = emptyList() }) { Text("Clear") }
            }
        }

        // Search / Ask AI switch
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ModeChip("Search", AsIcons.Search, !aiMode) { aiMode = false }
            ModeChip("Ask AI", AsIcons.Sparkles, aiMode) { aiMode = true }
        }

        // ---------------------------------------------------------------- search bar
        val text = if (aiMode) aiPrompt else query
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(56.dp)
        ) {
            Row(
                modifier = Modifier.padding(start = 18.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (aiMode) AsIcons.Sparkles else AsIcons.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Box(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    if (text.isEmpty()) {
                        Text(
                            if (aiMode) "شغّل حاجة هادية · download El Ayam" else "Songs, artists, أغاني…",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = { if (aiMode) aiPrompt = it else query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused }
                    )
                }
                if (text.isNotEmpty()) {
                    IconButton(onClick = { if (aiMode) aiPrompt = "" else query = "" }) {
                        Icon(AsIcons.Close, contentDescription = "Clear the box", modifier = Modifier.size(20.dp))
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
                    Icon(AsIcons.Mic, contentDescription = "Speak", tint = MaterialTheme.colorScheme.primary)
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(44.dp).clip(CircleShape).clickable(enabled = !searching && !aiBusy) { submit() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (searching || aiBusy) CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        ) else Icon(
                            AsIcons.Arrow,
                            contentDescription = "Go",
                            // point the other way when the phone is in Arabic (RTL)
                            modifier = Modifier.size(22.dp).graphicsLayer {
                                scaleX = if (rtl) -1f else 1f
                            }
                        )
                    }
                }
            }
        }

        // Autocomplete
        AnimatedVisibility(visible = suggestions.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Column {
                    suggestions.forEach { s ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { focus.clearFocus(); suggestions = emptyList(); runSearch(s) }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                AsIcons.Search, contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            RawText(s, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        aiNote?.let {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        AsIcons.Sparkles, contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (aiBusy || (searching && results.isNotEmpty())) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(CircleShape)
            )
        }

        when {
            searching && results.isEmpty() -> Column(
                modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                CircularProgressIndicator()
                Text(
                    "Searching YouTube, SoundCloud, Archive and mirrors…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            error != null && results.isEmpty() -> EmptyState("Nothing came back", error!!)

            results.isEmpty() -> StartPanel(
                app = app,
                history = history,
                onPick = { runSearch(it) },
                onRemove = { app.prefs.removeSearch(it) },
                onClearAll = { app.prefs.clearSearchHistory() }
            )

            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    // Pre-resolve the first few hits in the background: tapping one
                    // then starts playing immediately instead of resolving on demand.
                    LaunchedEffect(results.firstOrNull()?.vid) {
                        results.take(3).forEach { r ->
                            if (r.directUrl == null) com.ahmedsoliman.asmusic.core.Resolver.prefetch(r.vid)
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        resultFilters.forEachIndexed { i, (label, test) ->
                            val n = results.count(test)
                            if (i == 0 || n > 0) FilterChip(
                                selected = filter == i,
                                onClick = { filter = i },
                                label = { Text(if (i == 0) "$label · ${results.size}" else "$label · $n") },
                                shape = CircleShape,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                )
                            )
                        }
                    }
                    if (filter == 0 && DiscoverStore.artists.isNotEmpty()) {
                        SectionTitle("Artists", "", null)
                        Spacer(Modifier.height(6.dp))
                        ArtistRow(DiscoverStore.artists)
                    }
                    if (filter == 0 && DiscoverStore.albums.isNotEmpty()) {
                        SectionTitle("Albums", "", null)
                        Spacer(Modifier.height(6.dp))
                        AlbumRow(DiscoverStore.albums, showArtist = true, size = 112)
                    }
                    if (filter == 0 && (DiscoverStore.artists.isNotEmpty() || DiscoverStore.albums.isNotEmpty())) SectionTitle("Songs", "", null)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { app.player.playOnline(shown, 0) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(AsIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("  Play all")
                        }
                        OutlinedButton(onClick = { app.downloads.downloadNew(shown, 10, "these results") }) {
                            Icon(AsIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(" Top 10")
                        }
                        OutlinedButton(onClick = { app.downloads.downloadNew(shown, 20, "these results") }) {
                            Text("All")
                        }
                    }
                    Text(
                        "Tap to listen · ↓ to download",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )
                }
                itemsIndexed(shown, key = { i, r -> r.vid + "#" + i }) { rowIndex, r ->
                    val queued = r.vid in queuedVids
                    ResultRow(
                        r = r,
                        playing = r.vid == nowVid,
                        queued = queued,
                        onPlay = { app.player.playOnline(shown, rowIndex) },
                        onDownload = { app.downloads.enqueue(r) }
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun ModeChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontWeight = FontWeight.SemiBold) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
        shape = CircleShape,
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
        )
    )
}

/** What Discover shows before a search: recent searches and a short how-to. */
@Composable
private fun StartPanel(
    app: AsMusicApp,
    history: List<String>,
    onPick: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        forYouItems(app, onSearch = onPick)
        if (history.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Recent searches",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onClearAll) { Text("Clear all") }
                }
            }
            itemsIndexed(history, key = { _, h -> h }) { _, h ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPick(h) }
                        .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        AsIcons.History, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(16.dp))
                    RawText(h, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { onRemove(h) }) {
                        Icon(
                            AsIcons.Close, contentDescription = "Remove",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Find any song", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Searches YouTube, SoundCloud and more at once. Arabic spellings match.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Or use Ask AI: \"شغّل حاجة هادية\", \"radio Amr Diab\".",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultRow(
    r: SearchResult,
    playing: Boolean,
    queued: Boolean,
    onPlay: () -> Unit,
    onDownload: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (playing) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                else androidx.compose.ui.graphics.Color.Transparent
            )
            .clickable(onClick = onPlay)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ResultArt(r, size = 56)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            RawText(
                r.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyLarge,
                color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                RawText(
                    r.artist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (r.source.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    SourceBadge(r.source)
                }
            }
        }
        Surface(
            shape = CircleShape,
            color = if (queued) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
            else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (queued) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(42.dp).clip(CircleShape).clickable(enabled = !queued, onClick = onDownload)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    if (queued) AsIcons.Check else AsIcons.Download,
                    contentDescription = if (queued) "Queued" else "Download",
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun SourceBadge(source: String) {
    val direct = source == "SoundCloud" || source == "Archive" || source == "cnv.cx"
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (direct) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        contentColor = if (direct) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    ) {
        Text(
            source,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
            maxLines = 1
        )
    }
}
