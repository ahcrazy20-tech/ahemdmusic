@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.ui.draw.shadow

import androidx.compose.ui.draw.clip

import androidx.compose.foundation.background

import androidx.compose.foundation.layout.Box

import androidx.compose.foundation.layout.width

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import kotlinx.coroutines.launch
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.SortMode

@Composable
fun LibraryScreen(app: AsMusicApp, openPlayer: () -> Unit) {
    val songs by app.library.songs.collectAsState()
    val favorites by app.library.favorites.collectAsState()
    val current by app.player.current.collectAsState()
    val sort by app.prefs.sort.collectAsState()
    val playlists by app.library.playlists.collectAsState()

    var query by remember { mutableStateOf("") }
    var menuFor by remember { mutableStateOf<Song?>(null) }
    var renaming by remember { mutableStateOf<Song?>(null) }
    var addingTo by remember { mutableStateOf<Song?>(null) }
    var onlyFavorites by remember { mutableStateOf(false) }
    // 0 = Songs, 1 = Artists, 2 = Genres, 3 = Albums. Picking a group narrows Songs to it.
    var view by remember { mutableStateOf(0) }
    var pickedArtist by remember { mutableStateOf<String?>(null) }
    var pickedGenre by remember { mutableStateOf<String?>(null) }
    var pickedAlbum by remember { mutableStateOf<List<Song>?>(null) }
    var pickedAlbumName by remember { mutableStateOf("") }
    var albumGroups by remember { mutableStateOf<List<Pair<String, List<Song>>>?>(null) }

    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var langFilter by remember { mutableStateOf<String?>(null) }
    var decade by remember { mutableStateOf<String?>(null) }
    var verifiedOnly by remember { mutableStateOf(false) }
    var lyricsMode by remember { mutableStateOf(false) }
    var bulkAdd by remember { mutableStateOf(false) }
    var bulkEdit by remember { mutableStateOf(false) }
    var bulkDelete by remember { mutableStateOf(false) }
    var bulkField by remember { mutableStateOf("artist") }
    var bulkValue by remember { mutableStateOf("") }
    val verifiedIds by com.ahmedsoliman.asmusic.core.Verify.verified.collectAsState()

    var smartResult by remember { mutableStateOf<List<com.ahmedsoliman.asmusic.core.Song>?>(null) }
    var smartBusy by remember { mutableStateOf(false) }
    var smartNote by remember { mutableStateOf("") }
    var showOptions by remember { mutableStateOf(false) }
    var showHighlights by remember { mutableStateOf(false) }
    var showFixer by remember { mutableStateOf(false) }
    var ringtoneFor by remember { mutableStateOf<Song?>(null) }
    val followed by app.follow.followed.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    fun langOf(s: Song): String =
        if ((s.title + s.artist).any { it in '\u0600'..'\u06FF' }) "ar" else "en"
    fun yearOf(s: Song): Int? = app.library.tag(s.id, "year")?.take(4)?.toIntOrNull()
    val decades = remember(songs) {
        songs.mapNotNull { yearOf(it) }.filter { it in 1950..2100 }.map { "${it / 10 * 10}s" }.distinct().sortedDescending()
    }
    val visible = remember(songs, query, sort, onlyFavorites, favorites, smartResult, pickedArtist, pickedGenre, pickedAlbum, langFilter, decade, verifiedOnly, lyricsMode, verifiedIds) {
        smartResult?.let { return@remember it }
        pickedAlbum?.let { album -> return@remember album.filter { s -> songs.any { it.id == s.id } } }
        (if (lyricsMode && query.isNotBlank()) {
            val ids = com.ahmedsoliman.asmusic.core.Lyrics.searchCached(query)
            songs.filter { it.id in ids }
        } else app.library.sorted(sort, query)).let { list ->
            list.filter { s ->
                (langFilter == null || langOf(s) == langFilter) &&
                    (decade == null || yearOf(s)?.let { "${it / 10 * 10}s" } == decade) &&
                    (!verifiedOnly || s.id in verifiedIds)
            }
        }.let { list ->
            if (onlyFavorites) list.filter { favorites.contains(it.id) } else list
        }.let { list ->
            pickedArtist?.let { a -> list.filter { artistOf(it) == a } } ?: list
        }.let { list ->
            pickedGenre?.let { g -> list.filter { genreOf(it) == g } } ?: list
        }
    }
    val artistGroups = remember(songs) {
        songs.groupBy { artistOf(it) }.toList().sortedByDescending { it.second.size }
    }
    val genreGroups = remember(songs) {
        songs.groupBy { genreOf(it) }.toList().sortedByDescending { it.second.size }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        // Import songs already on the phone: the system folder picker grants access
        // to just that folder, so no storage permission is needed.
        val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            smartNote = "Importing…"
            scope.launch {
                val (n, skipped) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        app.library.importFolder(ctx, uri) { done -> smartNote = "Importing… $done copied" }
                    }.getOrDefault(0 to 0)
                }
                smartNote = "Imported $n songs" + if (skipped > 0) " · $skipped already here" else ""
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).height(40.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                    .padding(start = 12.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(AsIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                androidx.compose.foundation.text.BasicTextField(
                    value = query,
                    onValueChange = { query = it; smartResult = null; smartNote = "" },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) Text("Search your library", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            inner()
                        }
                    }
                )
                if (query.isNotEmpty()) IconButton(
                    modifier = Modifier.size(36.dp),
                    onClick = { query = ""; smartResult = null; smartNote = "" }
                ) { Icon(AsIcons.Close, contentDescription = if (com.ahmedsoliman.asmusic.core.Tr.arabic) "مسح البحث" else "Clear search", modifier = Modifier.size(18.dp)) }
                IconButton(
                    enabled = !smartBusy && query.isNotBlank(),
                    modifier = Modifier.size(36.dp),
                    onClick = {
                        val requested = query
                        smartBusy = true; smartNote = "Thinking…"
                        scope.launch {
                            val hits = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.ahmedsoliman.asmusic.core.AiBrain.findInLibrary(requested, app.library, app.ai)
                            }
                            smartBusy = false
                            if (query != requested) return@launch
                            smartResult = hits.ifEmpty { null }
                            smartNote = if (hits.isEmpty()) "Nothing matched that description"
                            else "${hits.size} matches · tap ✕ to clear"
                        }
                    }
                ) { Icon(AsIcons.Sparkles, contentDescription = "Ask in your own words", modifier = Modifier.size(18.dp)) }
            }
            IconButton(onClick = { showOptions = !showOptions }, modifier = Modifier.size(40.dp)) {
                Icon(AsIcons.Tune, contentDescription = "Sort and filter",
                    tint = if (showOptions) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { runCatching { folderPicker.launch(null) } }, modifier = Modifier.size(40.dp)) {
                Icon(AsIcons.Add, contentDescription = "Import from phone")
            }
        }
        if (smartNote.isNotBlank()) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    smartNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (smartResult != null) TextButton(onClick = { smartResult = null; smartNote = "" }) {
                    Text("✕")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 0.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("Songs", "Artists", "Albums", "Genres").forEachIndexed { pos, label ->
                // chip order on screen vs. the view ids used below
                val i = when (pos) { 0 -> 0; 1 -> 1; 2 -> 3; else -> 2 }
                FilterChip(
                    selected = view == i,
                    onClick = { view = i },
                    label = { Text(label, fontWeight = FontWeight.SemiBold) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
            }
        }
        if (view == 3) {
            androidx.compose.runtime.LaunchedEffect(songs) {
                albumGroups = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { com.ahmedsoliman.asmusic.core.Albums.groups(songs) }.getOrDefault(emptyList())
                }
            }
        }
        if (view == 1 || view == 2 || view == 3) {
            val groups = when (view) {
                1 -> artistGroups
                2 -> genreGroups
                else -> albumGroups ?: emptyList()
            }
            if (view == 3 && albumGroups == null) {
                EmptyState("Reading album tags…", "Only the first time.")
                return@Column
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                if (view == 1) item {
                    var unknown by remember { mutableStateOf(0) }
                    LaunchedEffect(songs) {
                        unknown = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            songs.count { com.ahmedsoliman.asmusic.core.TagFixer.suspicious(it.artist, it.title) }
                        }
                    }
                    androidx.compose.material3.Surface(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                if (unknown > 0) "$unknown songs have no real artist" else "Artist names look good",
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Find the real singer for every song, then make a playlist per artist.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { showFixer = true }) {
                                    Icon(AsIcons.Sparkles, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Fix names")
                                }
                                androidx.compose.material3.OutlinedButton(onClick = {
                                    val (c, u) = com.ahmedsoliman.asmusic.core.ArtistPlaylists.syncAll(ctx, app.library)
                                    smartNote = "Artist playlists: $c new, $u updated"
                                }) { Text("Playlist per artist") }
                            }
                            if (smartNote.isNotBlank()) Text(smartNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                items(groups, key = { it.first }) { (name, list) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                pickedArtist = null; pickedGenre = null; pickedAlbum = null
                                when (view) {
                                    1 -> pickedArtist = name
                                    2 -> pickedGenre = name
                                    else -> { pickedAlbum = list; pickedAlbumName = name }
                                }
                                view = 0
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SongArt(song = list.first(), size = 52, rounded = if (view == 1) 26 else 10)
                        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            RawText(if (name == "No genre" || name == com.ahmedsoliman.asmusic.core.Albums.SINGLES) com.ahmedsoliman.asmusic.core.tr(name) else name, maxLines = 1, fontWeight = FontWeight.SemiBold,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(
                                "${list.size} song${if (list.size == 1) "" else "s"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { app.player.play(list, 0); openPlayer() }) {
                            Icon(AsIcons.Play, contentDescription = "Play", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                item { Column(Modifier.height(24.dp)) {} }
            }
            return@Column
        }
        (pickedArtist ?: pickedGenre ?: pickedAlbum?.let { pickedAlbumName })?.let { picked ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                androidx.compose.material3.InputChip(
                    selected = true,
                    onClick = { pickedArtist = null; pickedGenre = null; pickedAlbum = null },
                    label = { RawText(picked, maxLines = 1) },
                    trailingIcon = { Icon(AsIcons.Close, contentDescription = "Show all", modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f, fill = false)
                )
                // Artist page: keep listening beyond what is downloaded.
                if (pickedArtist != null) TextButton(onClick = {
                    startRadio(app, scope, picked) { smartNote = it }
                }) {
                    Icon(AsIcons.Sparkles, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(" Radio")
                }
            }
            pickedArtist?.let { artist ->
                val following = followed.any { it.equals(artist, true) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = following,
                        onClick = {
                            app.follow.toggle(artist)
                            smartNote = if (following) "Stopped following $artist"
                            else "Following $artist · new songs show up in Discover"
                        },
                        leadingIcon = {
                            Icon(if (following) AsIcons.Check else AsIcons.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(if (following) "Following" else "Follow") }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            val p = com.ahmedsoliman.asmusic.core.ArtistPlaylists.sync(ctx, app.library, artist)
                            smartNote = if (p == null) "No songs to add" else "Playlist \"${p.name}\" · ${p.songIds.size} songs"
                        },
                        leadingIcon = { Icon(AsIcons.Playlist, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Make playlist") }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            smartNote = "Finding more by $artist…"
                            scope.launch {
                                val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    runCatching {
                                        val owned = com.ahmedsoliman.asmusic.core.ForYou.Owned(app.library)
                                        com.ahmedsoliman.asmusic.core.ForYou.songsOf(
                                            artist, com.ahmedsoliman.asmusic.core.Catalog.findArtist(artist), owned, 10
                                        )
                                    }.getOrDefault(emptyList())
                                }
                                if (found.isEmpty()) smartNote = "Nothing new found online"
                                else {
                                    app.player.setRadioMode(true)
                                    app.player.playOnline(found, 0)
                                    smartNote = "Playing ${found.size} new songs by $artist"
                                }
                            }
                        },
                        leadingIcon = { Icon(AsIcons.Globe, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Songs I don't have") }
                    )
                    FilterChip(
                        selected = false,
                        onClick = { ArtistPageStore.open.value = artist },
                        leadingIcon = { Icon(AsIcons.Heart, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Artist page") }
                    )
                    var showAlbums by remember { mutableStateOf(false) }
                    if (showAlbums) AlbumsDialog(app, artist) { showAlbums = false }
                    FilterChip(
                        selected = false,
                        onClick = { showAlbums = true },
                        leadingIcon = { Icon(AsIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Albums") }
                    )
                }
            }
        }
        if (showOptions) Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SortMode.entries.forEach { mode ->
                FilterChip(
                    selected = sort == mode,
                    onClick = { app.prefs.setSort(mode) },
                    label = { Text(mode.label) }
                )
            }
            FilterChip(
                selected = onlyFavorites,
                onClick = { onlyFavorites = !onlyFavorites },
                label = { Text("♥ Favourites") }
            )
            FilterChip(
                selected = showHighlights,
                onClick = { showHighlights = !showHighlights },
                label = { Text("Highlights") }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${visible.size} song${if (visible.size == 1) "" else "s"}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { if (visible.isNotEmpty()) { app.player.play(visible, 0); openPlayer() } }, modifier = Modifier.size(36.dp)) {
                Icon(AsIcons.Play, contentDescription = "Play", tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { if (visible.isNotEmpty()) { app.player.play(visible.shuffled(), 0); openPlayer() } }, modifier = Modifier.size(36.dp)) {
                Icon(AsIcons.Shuffle, contentDescription = "Shuffle", tint = MaterialTheme.colorScheme.primary)
            }
        }

        if (selected.isNotEmpty()) {
            val chosen = songs.filter { it.id in selected }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${selected.size} selected", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { selected = visible.map { it.id }.toSet() }) { Text("All") }
                TextButton(onClick = { bulkAdd = true }) { Text("Playlist") }
                TextButton(onClick = { app.library.addFavorites(selected); selected = emptySet() }) { Text("♥") }
                TextButton(onClick = { bulkField = "artist"; bulkValue = ""; bulkEdit = true }) { Text("Tag") }
                TextButton(onClick = { bulkDelete = true }) { Text("Delete") }
                TextButton(onClick = { selected = emptySet() }) { Text("✕") }
            }
            if (bulkAdd) androidx.compose.material3.AlertDialog(
                onDismissRequest = { bulkAdd = false },
                title = { Text("Add ${chosen.size} songs to…") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (playlists.isEmpty()) Text("No playlists yet. Create one in Lists.")
                        playlists.forEach { p ->
                            MenuRow("${p.name}  ·  ${p.songIds.size}") {
                                chosen.forEach { app.library.addToPlaylist(it, p) }
                                bulkAdd = false; selected = emptySet()
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { bulkAdd = false }) { Text("Close") } }
            )
            if (bulkEdit) androidx.compose.material3.AlertDialog(
                onDismissRequest = { bulkEdit = false },
                title = { Text("Set for ${chosen.size} songs") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("artist", "album", "genre", "year").forEach { f ->
                                androidx.compose.material3.FilterChip(selected = bulkField == f, onClick = { bulkField = f }, label = { Text(f) })
                            }
                        }
                        OutlinedTextField(value = bulkValue, onValueChange = { bulkValue = it }, singleLine = true, label = { Text("New $bulkField") })
                    }
                },
                confirmButton = {
                    TextButton(enabled = bulkValue.isNotBlank(), onClick = {
                        app.library.applyTags(chosen.associate { it.id to mapOf(bulkField to bulkValue.trim()) })
                        bulkEdit = false; selected = emptySet()
                    }) { Text("Apply") }
                },
                dismissButton = { TextButton(onClick = { bulkEdit = false }) { Text("Cancel") } }
            )
            if (bulkDelete) androidx.compose.material3.AlertDialog(
                onDismissRequest = { bulkDelete = false },
                title = { Text("Delete ${chosen.size} songs?") },
                text = { Text("They go to Recently Deleted, where you can restore them.") },
                confirmButton = {
                    TextButton(onClick = {
                        bulkDelete = false; selected = emptySet()
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) { chosen.forEach { app.library.deleteSong(it) } }
                    }) { Text("Delete") }
                },
                dismissButton = { TextButton(onClick = { bulkDelete = false }) { Text("Cancel") } }
            )
        } else if (showOptions && songs.size >= 4) {
            androidx.compose.foundation.lazy.LazyRow(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item { androidx.compose.material3.FilterChip(selected = langFilter == "ar", onClick = { langFilter = if (langFilter == "ar") null else "ar" }, label = { Text("عربي") }) }
                item { androidx.compose.material3.FilterChip(selected = langFilter == "en", onClick = { langFilter = if (langFilter == "en") null else "en" }, label = { Text("English") }) }
                item { androidx.compose.material3.FilterChip(selected = verifiedOnly, onClick = { verifiedOnly = !verifiedOnly }, label = { Text("✓ Verified") }) }
                items(decades.size) { i ->
                    val d = decades[i]
                    androidx.compose.material3.FilterChip(selected = decade == d, onClick = { decade = if (decade == d) null else d }, label = { Text(d) })
                }
                item { androidx.compose.material3.FilterChip(selected = lyricsMode, onClick = { lyricsMode = !lyricsMode }, label = { Text("Search lyrics") }) }
            }
        }

        if (visible.isEmpty()) {
            EmptyState(
                title = if (songs.isEmpty()) "Your library is empty" else "Nothing matches that search",
                subtitle = if (songs.isEmpty())
                    "Find songs in Discover and tap ↓."
                else "Try a different word."
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                val browsing = query.isBlank() && smartResult == null && pickedArtist == null && pickedGenre == null && pickedAlbum == null && !onlyFavorites
                if (browsing && showHighlights && songs.size >= 6) item(key = "\u0000carousels") {
                    val recent = remember(songs.size, current?.id) {
                        val seen = LinkedHashSet<String>()
                        com.ahmedsoliman.asmusic.core.PlayHistory.all().asReversed()
                            .mapNotNull { e -> app.library.song(e.songId) }
                            .filter { seen.add(it.id) }.take(12)
                    }
                    val counts by app.library.playCounts.collectAsState()
                    val top = remember(songs.size, counts.size) {
                        songs.filter { (counts[it.id] ?: 0) > 1 }.sortedByDescending { counts[it.id] ?: 0 }.take(12)
                    }
                    val fresh = remember(songs.size) { songs.sortedByDescending { it.addedAt }.take(12) }
                    Column {
                        if (recent.size >= 3) LibCarousel("Jump back in", recent, current?.id) { app.player.playSong(it, recent); openPlayer() }
                        if (top.size >= 3) LibCarousel("On repeat", top, current?.id) { app.player.playSong(it, top); openPlayer() }
                        LibCarousel("Just added", fresh, current?.id) { app.player.playSong(it, fresh); openPlayer() }
                        Text(
                            "All songs",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 4.dp)
                        )
                    }
                }
                items(visible, key = { it.id }) { song ->
                    SongRow(
                        song = song,
                        playing = current?.id == song.id,
                        favorite = favorites.contains(song.id),
                        onClick = {
                            if (selected.isNotEmpty()) selected = if (song.id in selected) selected - song.id else selected + song.id
                            else { app.player.playSong(song, visible); openPlayer() }
                        },
                        onMenu = { menuFor = song },
                        selected = song.id in selected,
                        onLongClick = { selected = selected + song.id }
                    )
                }
                item { Column(Modifier.height(24.dp)) {} }
            }
        }
    }

    if (showFixer) TagFixerDialog(app) { showFixer = false }
    ringtoneFor?.let { RingtoneDialog(it) { ringtoneFor = null } }

    menuFor?.let { song ->
        val fav = favorites.contains(song.id)
        val close = { menuFor = null }
        TarabSheet(onDismiss = close) {
            SheetSongHeader(song, listOfNotNull(song.artist, song.genre?.takeIf { it.isNotBlank() }).joinToString("  ·  "))
            SheetQuickRow {
                SheetTile(AsIcons.PlayNext, "Play next") { app.player.playNext(song); close() }
                SheetTile(AsIcons.PlaylistAdd, "Queue") { app.player.addToQueue(song); close() }
                SheetTile(AsIcons.Heart, if (fav) "Loved" else "Love", on = fav) { app.library.toggleFavorite(song) }
                SheetTile(AsIcons.Playlist, "Playlist") { addingTo = song; close() }
            }
            SheetItem(AsIcons.Equalizer, "Sounds like this", "Your own songs with the same feel, works offline") {
                val s = song
                scope.launch {
                    val like = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.ahmedsoliman.asmusic.core.SongSense.learnOne(s)
                        com.ahmedsoliman.asmusic.core.Smart.soundsLike(s, app.library)
                    }
                    if (like.isEmpty()) android.widget.Toast.makeText(app, com.ahmedsoliman.asmusic.core.tr(com.ahmedsoliman.asmusic.core.SongSense.wait(app)), android.widget.Toast.LENGTH_LONG).show()
                    else app.player.playAfterThis(s, like)
                }
                close()
            }
            SheetItem(AsIcons.Mic, "Sing it in the studio", "Without the singer's voice, with a score") { StudioStore.open.value = StudioPage.Sing(song); close() }
            SheetItem(AsIcons.Tv, "Status video", "A part of the song with its words, for WhatsApp") { StudioStore.open.value = StudioPage.Video(song); close() }
            SheetItem(AsIcons.Tune, "Instrument mixer", "Drums, bass, voice and the rest, each with its own volume") { StudioStore.open.value = StudioPage.Mixer(song); close() }
            SheetItem(AsIcons.Sparkles, "Bring old recordings back", "Takes out hiss and crackle, your file stays") { StudioStore.open.value = StudioPage.Clean(song); close() }
            SheetItem(AsIcons.Radio, "Play similar songs", "Online radio that keeps going") {
                close()
                startRadio(app, scope, "${song.artist} ${song.title}") { smartNote = it }
            }
            SheetItem(AsIcons.Person, "Go to artist", song.artist) {
                pickedArtist = artistOf(song); pickedGenre = null; pickedAlbum = null; view = 0; close()
            }
            SheetItem(AsIcons.Info, "About this song", "Who wrote and composed it, album, meaning") { SongInfoStore.open.value = song; close() }
            SheetDivider()
            SheetItem(AsIcons.Edit, "Edit info & cover") { renaming = song; close() }
            SheetItem(AsIcons.Bell, "Make ringtone") { ringtoneFor = song; close() }
            SheetItem(AsIcons.Delete, "Delete", "Moves to Recently Deleted", danger = true) {
                app.library.deleteSong(song); close()
            }
        }
    }

    renaming?.let { song ->
        var title by remember(song.id) { mutableStateOf(song.title) }
        var artist by remember(song.id) { mutableStateOf(song.artist) }
        var genre by remember(song.id) { mutableStateOf(song.genre ?: "") }
        var artNote by remember(song.id) { mutableStateOf("") }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val picker = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.GetContent()
        ) { uri ->
            if (uri != null) {
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val ok = com.ahmedsoliman.asmusic.core.Artwork.saveFromUri(app, song.id, uri)
                    artNote = if (ok) "Cover updated" else "Could not read that image"
                }
            }
        }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Edit info & artwork") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SongArt(song = song, size = 72, rounded = 12)
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            TextButton(onClick = { picker.launch("image/*") }) { Text("Pick image") }
                            TextButton(onClick = {
                                artNote = "Searching…"
                                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                    com.ahmedsoliman.asmusic.core.Artwork.forget(song.id)
                                    com.ahmedsoliman.asmusic.core.Artwork.ensure(song)
                                    artNote = "Looking up cover art…"
                                }
                            }) { Text("Find cover online") }
                        }
                    }
                    if (artNote.isNotBlank()) Text(artNote, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") })
                    OutlinedTextField(value = artist, onValueChange = { artist = it }, label = { Text("Artist") })
                    OutlinedTextField(value = genre, onValueChange = { genre = it }, label = { Text("Genre") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    app.library.setSongInfo(song, title, artist, genre)
                    renaming = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } }
        )
    }

    addingTo?.let { song ->
        PlaylistPickerSheet(app, song) { addingTo = null }
    }
}

/** A menu choice inside dialogs: full-width rounded tap area, optional icon badge. */
@Composable
fun MenuRow(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            androidx.compose.foundation.layout.Box(
                Modifier.size(30.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp)) }
            androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
        }
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(
            AsIcons.Chevron, null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(18.dp)
        )
    }
}

/** Artist used for grouping: trimmed, and the placeholder artist shown as Unknown. */
private fun artistOf(s: Song): String =
    s.artist.trim().ifBlank { "Unknown artist" }.let { if (it.equals("AS Music", true)) "Unknown artist" else it }

private fun genreOf(s: Song): String = s.genre?.trim()?.ifBlank { null } ?: "No genre"

/** Similar songs: search online and start an endless radio from the results. */
internal fun startRadio(
    app: AsMusicApp,
    scope: kotlinx.coroutines.CoroutineScope,
    seed: String,
    note: (String) -> Unit
) {
    note("Finding songs like \"${seed.take(40)}\"…")
    scope.launch {
        val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val owned = runCatching { com.ahmedsoliman.asmusic.core.ForYou.Owned(app.library) }.getOrNull()
            runCatching { com.ahmedsoliman.asmusic.core.SearchEngine.search(seed, budgetSec = 10) }
                .getOrDefault(emptyList())
                .filter { owned == null || !owned.has(it) }
        }
        if (found.isEmpty()) { note("Nothing found online right now"); return@launch }
        app.player.setRadioMode(true)
        app.player.playOnline(found, 0)
        note("Radio started from \"${seed.take(40)}\" — it keeps going")
    }
}


/** A row of big covers ("Jump back in", "On repeat"…). */
@Composable
private fun LibCarousel(title: String, list: List<Song>, playingId: String?, onPlay: (Song) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 6.dp))
    androidx.compose.foundation.lazy.LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        items(list, key = { title + it.id }) { song ->
            val shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)
            Column(Modifier.width(148.dp).bounceClick { onPlay(song) }) {
                Box(
                    Modifier
                        .size(148.dp)
                        .shadow(10.dp, shape)
                        .clip(shape)
                ) {
                    SongArt(song = song, size = 148, rounded = 22)
                    if (song.id == playingId) Box(
                        Modifier.matchParentSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f)),
                        contentAlignment = Alignment.Center
                    ) { MiniBars(Modifier.size(30.dp)) }
                }
                RawText(
                    song.title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)
                )
                RawText(
                    song.artist, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
