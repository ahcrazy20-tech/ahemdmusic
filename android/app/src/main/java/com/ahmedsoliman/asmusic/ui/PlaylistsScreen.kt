package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.ahmedsoliman.asmusic.core.Playlist
import com.ahmedsoliman.asmusic.core.AiPlaylist
import com.ahmedsoliman.asmusic.core.Smart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PlaylistsScreen(app: AsMusicApp) {
    val playlists by app.library.playlists.collectAsState()
    val favorites by app.library.favorites.collectAsState()
    val songs by app.library.songs.collectAsState()
    val current by app.player.current.collectAsState()

    var creating by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Playlist?>(null) }
    var renaming by remember { mutableStateOf<Playlist?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var m3uNote by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf<Playlist?>(null) }
    val m3uExporter = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("audio/x-mpegurl")
    ) { uri ->
        val p = exporting
        if (uri != null && p != null) {
            val text = com.ahmedsoliman.asmusic.core.M3u.export(app.library, p)
            m3uNote = if (com.ahmedsoliman.asmusic.core.M3u.write(ctx, uri, text))
                "Exported \"${p.name}\"" else "Could not write that file"
        }
        exporting = null
    }
    val m3uImporter = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) m3uNote = com.ahmedsoliman.asmusic.core.M3u.import(ctx, uri, app.library)
    }

    var djMood by remember { mutableStateOf("") }
    var djBusy by remember { mutableStateOf(false) }
    var djNote by remember { mutableStateOf("") }
    var makeMood by remember { mutableStateOf("") }
    var makeBusy by remember { mutableStateOf(false) }
    var makeNote by remember { mutableStateOf("") }
    var fillGaps by remember { mutableStateOf(true) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val smartLists = remember(songs, favorites) { Smart.all(app.library) }

    val opened = open?.let { o -> playlists.firstOrNull { it.id == o.id } }

    if (opened == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BrandTitle("Playlists", style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            val text = clipboard.getText()?.text.orEmpty()
                            val shared = com.ahmedsoliman.asmusic.core.ShareLinks.decode(text)
                            if (shared != null) com.ahmedsoliman.asmusic.core.ShareLinks.pending.value = shared
                            else m3uImporter.launch(arrayOf("*/*"))
                        }
                    ) { Text("Import") }
                    Button(onClick = { creating = true }) {
                        Icon(AsIcons.Add, contentDescription = "New playlist")
                        Text("  New")
                    }
                }
            }

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    // ---- AI DJ: describe a mood, get a set built from your own files
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(AsIcons.Sparkles, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    "  AI DJ",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                "Type a mood. The DJ builds a set from your songs.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            run {
                                var voice by remember { mutableStateOf(com.ahmedsoliman.asmusic.core.DjVoice.enabled) }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("DJ voice", style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "Short spoken intro before each song",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    androidx.compose.material3.Switch(checked = voice, onCheckedChange = {
                                        voice = it
                                        com.ahmedsoliman.asmusic.core.DjVoice.setEnabled(ctx, it)
                                    })
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = djMood,
                                    onValueChange = { djMood = it },
                                    placeholder = { Text("late night drive, gym, study…") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    enabled = !djBusy && songs.isNotEmpty(),
                                    onClick = {
                                        djBusy = true; djNote = "Building your set…"
                                        scope.launch {
                                            val set = withContext(Dispatchers.IO) {
                                                Smart.dj(djMood.ifBlank { "anything good" }, app.library, app.ai) {
                                                    djNote = it
                                                }
                                            }
                                            djBusy = false
                                            if (set.isEmpty()) djNote = "No songs to work with yet"
                                            else {
                                                djNote = "Playing ${set.size} tracks"
                                                app.player.play(set, 0)
                                            }
                                        }
                                    }
                                ) {
                                    if (djBusy) CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    ) else Text("Start")
                                }
                            }
                            if (djNote.isNotBlank()) Text(
                                djNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    // ---- AI playlist builder: saves a real playlist, and can go get
                    // the songs you don't own yet
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.12f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(AsIcons.Add, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Text(
                                    "  Create a playlist with AI",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            OutlinedTextField(
                                value = makeMood,
                                onValueChange = { makeMood = it },
                                placeholder = { Text("\"sad arabic songs for a rainy night\"") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.Checkbox(
                                    checked = fillGaps,
                                    onCheckedChange = { fillGaps = it }
                                )
                                Text(
                                    "Also hunt and download songs I don't have",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Button(
                                enabled = !makeBusy,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    makeBusy = true; makeNote = "Starting…"
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            AiPlaylist.build(
                                                request = makeMood.ifBlank { "my favourite songs" },
                                                library = app.library,
                                                ai = app.ai,
                                                downloads = app.downloads,
                                                fillGaps = fillGaps
                                            ) { makeNote = it }
                                        }
                                        makeBusy = false
                                        makeNote = res.note
                                        makeMood = ""
                                    }
                                }
                            ) {
                                if (makeBusy) CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                ) else Text("Build playlist")
                            }
                            if (makeNote.isNotBlank()) Text(
                                makeNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }

                    // ---- Smart playlists, rebuilt from your habits every time you look
                    if (smartLists.isNotEmpty()) {
                        Text(
                            "Made for you",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            smartLists.forEach { sl ->
                                val hue = AsThemes[(sl.key.hashCode().let { if (it < 0) -it else it }) % AsThemes.size]
                                Box(
                                    modifier = Modifier
                                        .width(148.dp)
                                        .height(96.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Brush.linearGradient(listOf(hue.primary, hue.secondary)))
                                        .clickable { app.player.play(sl.songs, 0) }
                                        .padding(12.dp)
                                ) {
                                    Column {
                                        Text(
                                            sl.name,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.Black,
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            sl.subtitle,
                                            color = Color.Black.copy(alpha = 0.7f),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            "${sl.songs.size} songs",
                                            color = Color.Black.copy(alpha = 0.85f),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            "Your playlists",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
                        )
                    }
                }
                item {
                    // The built-in "Favourites" collection, same as the iOS smart list.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val favs = songs.filter { favorites.contains(it.id) }
                                if (favs.isNotEmpty()) app.player.play(favs, 0)
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ArtTile(seed = "Favourites", size = 50, label = "♥")
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            Text("Favourites", fontWeight = FontWeight.SemiBold)
                            Text(
                                "${favorites.size} songs · tap to play",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (playlists.isEmpty()) {
                    item {
                        EmptyState(
                            "No playlists yet",
                            "Tap New, then add songs from Library ⋮."
                        )
                    }
                }

                if (m3uNote.isNotBlank()) item {
                    Text(
                        m3uNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                items(playlists, key = { it.id }) { p ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { open = p }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PlaylistCover(app, p, size = 50)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp)
                        ) {
                            Text(p.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(
                                "${p.songIds.size} songs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = {
                            exporting = p
                            m3uExporter.launch(com.ahmedsoliman.asmusic.core.M3u.fileName(p))
                        }) {
                            Icon(AsIcons.Download, contentDescription = "Export as .m3u")
                        }
                        IconButton(onClick = { renaming = p }) {
                            Icon(AsIcons.More, contentDescription = "Menu")
                        }
                    }
                }
                item { Column(Modifier.height(24.dp)) {} }
            }
        }
    } else {
        val list = app.library.songsOf(opened)
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { open = null }) { Icon(AsIcons.Back, contentDescription = "Back") }
                Column(modifier = Modifier.weight(1f)) {
                    Text(opened.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "${list.size} songs",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                var sharing by remember { mutableStateOf(false) }
                TextButton(enabled = list.isNotEmpty(), onClick = { sharing = true }) { Text("Share") }
                Button(onClick = { if (list.isNotEmpty()) app.player.play(list, 0) }) { Text("Play") }
                if (sharing) ShareListDialog(opened.name, com.ahmedsoliman.asmusic.core.ShareLinks.fromSongs(list)) { sharing = false }
            }

            var songMenu by remember(opened.id) { mutableStateOf<com.ahmedsoliman.asmusic.core.Song?>(null) }
            var pickFor by remember(opened.id) { mutableStateOf<com.ahmedsoliman.asmusic.core.Song?>(null) }
            if (list.isEmpty()) {
                EmptyState("Empty playlist", "Add songs from Library ⋮.")
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(list, key = { it.id }) { song ->
                        SongRow(
                            song = song,
                            playing = current?.id == song.id,
                            favorite = favorites.contains(song.id),
                            onClick = { app.player.playSong(song, list) },
                            onMenu = { songMenu = song }
                        )
                    }
                    item { Column(Modifier.height(24.dp)) {} }
                }
            }
            // The ⋮ used to remove the song at once; now it opens the song menu.
            songMenu?.let { song ->
                val close = { songMenu = null }
                val fav = favorites.contains(song.id)
                TarabSheet(onDismiss = close) {
                    SheetSongHeader(song, "${song.artist}  ·  ${opened.name}")
                    SheetQuickRow {
                        SheetTile(AsIcons.PlayNext, "Play next") { app.player.playNext(song); close() }
                        SheetTile(AsIcons.PlaylistAdd, "Queue") { app.player.addToQueue(song); close() }
                        SheetTile(AsIcons.Heart, if (fav) "Loved" else "Love", on = fav) { app.library.toggleFavorite(song) }
                        SheetTile(AsIcons.Playlist, "Other list") { pickFor = song; close() }
                    }
                    SheetItem(AsIcons.Delete, "Remove from this playlist", opened.name, danger = true) {
                        app.library.removeFromPlaylist(song.id, opened); close()
                    }
                }
            }
            pickFor?.let { song -> PlaylistPickerSheet(app, song) { pickFor = null } }
        }
    }

    if (creating) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text("New playlist") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") })
            },
            confirmButton = {
                Button(onClick = {
                    app.library.createPlaylist(name)
                    creating = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("Cancel") } }
        )
    }

    renaming?.let { p ->
        var name by remember(p.id) { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") })
                    MenuRow("Delete this playlist") {
                        app.library.deletePlaylist(p)
                        renaming = null
                        open = null
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    app.library.renamePlaylist(p, name)
                    renaming = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } }
        )
    }
}
