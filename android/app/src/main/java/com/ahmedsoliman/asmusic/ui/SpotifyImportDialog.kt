@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.SpotifyImport
import com.ahmedsoliman.asmusic.core.SpotifyParse
import com.ahmedsoliman.asmusic.core.TrackMatch
import com.ahmedsoliman.asmusic.core.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private enum class Stage { INPUT, PICK, MATCHING, REVIEW }

/** One list being imported: what Spotify had and what Tarab found for it. */
private class Job(val list: SpotifyParse.SpList, val targetName: String?) {
    val matches = mutableStateListOf<SpotifyImport.Match>()
}

/**
 * Bring a playlist over from Spotify (public link, or the data file Spotify e-mails,
 * which includes private playlists and Liked Songs) or from any text list. Every
 * song is matched (library first, then search), the user checks the matches, then
 * plays them right away or saves them as a Tarab playlist.
 */
@Composable
fun ImportListDialog(app: AsMusicApp, initialText: String? = null, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var stage by remember { mutableStateOf(Stage.INPUT) }
    var text by remember { mutableStateOf(initialText.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val found = remember { mutableStateListOf<SpotifyParse.SpList>() }
    val chosen = remember { mutableStateListOf<String>() }
    val jobs = remember { mutableStateListOf<Job>() }
    var progress by remember { mutableStateOf(0 to 0) }
    val cancel = remember { AtomicBoolean(false) }
    DisposableEffect(Unit) { onDispose { cancel.set(true) } }

    fun startMatching(lists: List<SpotifyParse.SpList>) {
        cancel.set(false)
        jobs.clear()
        lists.forEach { jobs.add(Job(it, SpotifyImport.existingPlaylist(ctx, app.library, it)?.name)) }
        stage = Stage.MATCHING; note = ""
        val total = lists.sumOf { it.tracks.size }
        progress = 0 to total
        scope.launch {
            var before = 0
            for (job in jobs.toList()) {
                if (cancel.get()) break
                val base = before
                val result = withContext(Dispatchers.IO) {
                    SpotifyImport.match(app.library, job.list.tracks, cancel) { d, _ -> progress = (base + d) to total }
                }
                job.matches.addAll(result)
                before += job.list.tracks.size
            }
            stage = Stage.REVIEW
        }
    }

    fun gotLists(lists: List<SpotifyParse.SpList>) {
        found.clear(); found.addAll(lists)
        chosen.clear(); chosen.addAll(lists.filter { it.key != "export:most-played" }.map { it.key })
        if (lists.size == 1) startMatching(lists) else stage = Stage.PICK
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; note = "Reading the Spotify file…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { SpotifyImport.readExport(ctx, uri) } }
            busy = false
            r.onSuccess { note = ""; gotLists(it) }.onFailure { note = it.message ?: "Couldn't read that file." }
        }
    }

    fun readTyped() {
        busy = true; note = "Reading the list…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { SpotifyImport.readText(text) } }
            busy = false
            r.onSuccess { note = ""; gotLists(it) }.onFailure { note = it.message ?: "Something went wrong." }
        }
    }
    LaunchedEffect(Unit) { if (!initialText.isNullOrBlank()) readTyped() }

    FullSheet("Import a playlist", { cancel.set(true); onClose() }) {
        when (stage) {
            Stage.INPUT -> Column(
                Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Paste a Spotify link (playlist, album, song or artist) or song names one per line, " +
                        "\"Artist - Title\" (from Anghami, YouTube Music, Apple Music or a spreadsheet).",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    label = { Text("Spotify link or song list") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp)
                )
                Button(enabled = !busy && text.isNotBlank(), onClick = { readTyped() }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Reading…" else "Find the songs") }

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Everything from your Spotify account", fontWeight = FontWeight.Bold)
                        Text(
                            "Private playlists, Liked Songs and the songs you played most. Spotify sends them as a file:\n" +
                                "1. Open Spotify's privacy page and sign in.\n" +
                                "2. Tick \"Account data\" and tap Request data.\n" +
                                "3. Confirm the e-mail. The file (my_spotify_data.zip) usually arrives within a few days.\n" +
                                "4. Pick that .zip here (or Playlist1.json from inside it).",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.spotify.com/account/privacy/"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                            }) { Text("Privacy page") }
                            Button(enabled = !busy, onClick = {
                                filePicker.launch(arrayOf("application/zip", "application/json", "application/octet-stream", "text/plain", "*/*"))
                            }) { Text("Choose the file") }
                        }
                    }
                }
                if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary)
            }

            Stage.PICK -> Column(Modifier.fillMaxSize()) {
                Text(
                    "${found.size} lists in your Spotify file. Pick the ones to bring over.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium
                )
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(found, key = { _, l -> l.key }) { _, l ->
                        val on = l.key in chosen
                        Row(
                            Modifier.fillMaxWidth().clickable { if (on) chosen.remove(l.key) else chosen.add(l.key) }
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = on, onCheckedChange = { if (it) chosen.add(l.key) else chosen.remove(l.key) })
                            Column(Modifier.weight(1f)) {
                                Text(l.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val again = SpotifyImport.existingPlaylist(ctx, app.library, l)
                                Text(
                                    "${l.tracks.size} songs" + (again?.let { " · updates \"${it.name}\"" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                val picked = found.filter { it.key in chosen }
                val songs = picked.sumOf { it.tracks.size }
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (songs > 300) Text(
                        "$songs songs can take a while to match. You can leave the app open in the background.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            if (chosen.size == found.size) chosen.clear() else { chosen.clear(); chosen.addAll(found.map { it.key }) }
                        }) { Text(if (chosen.size == found.size) "None" else "All") }
                        Button(enabled = picked.isNotEmpty(), onClick = { startMatching(picked) }, modifier = Modifier.weight(1f)) {
                            Text("Find $songs songs")
                        }
                    }
                }
            }

            Stage.MATCHING -> Column(
                Modifier.fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val (d, t) = progress
                Text("Finding your songs…", style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(progress = { if (t == 0) 0f else d.toFloat() / t }, modifier = Modifier.fillMaxWidth())
                Text("$d of $t · checking your library first, then searching", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { cancel.set(true) }) { Text("Stop and show what's found") }
            }

            Stage.REVIEW -> LazyColumn(Modifier.fillMaxSize()) {
                jobs.forEach { job ->
                    item(key = "h" + job.list.key) {
                        ReviewHeader(app, job, onNote = { note = it }, onCopyMissing = { missing ->
                            clipboard.setText(AnnotatedString(missing))
                            note = "Copied the songs that weren't found."
                        })
                    }
                    itemsIndexed(job.matches, key = { i, _ -> job.list.key + "#" + i }) { i, m ->
                        MatchRow(m, onToggle = { job.matches[i] = m.copy(include = !m.include) }, onPlay = {
                            m.result?.let { app.player.playOnline(listOf(it), 0) }
                        })
                    }
                }
                item {
                    Column(Modifier.padding(16.dp)) {
                        if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary)
                        TextButton(onClick = { stage = Stage.INPUT; note = ""; jobs.clear() }) { Text("Import something else") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewHeader(app: AsMusicApp, job: Job, onNote: (String) -> Unit, onCopyMissing: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val ms = job.matches
    val owned = ms.count { it.songId != null }
    val sure = ms.count { it.result != null && it.confidence == TrackMatch.Confidence.SURE }
    val maybe = ms.count { it.result != null && it.confidence == TrackMatch.Confidence.MAYBE }
    val missing = ms.filter { !it.found }
    val picked = ms.count { it.include && it.found }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(job.list.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "${ms.size} songs · $owned already yours · $sure found · $maybe to check · ${missing.size} not found",
            style = MaterialTheme.typography.bodySmall
        )
        if (job.list.partial) Text(
            "Spotify only showed the first ${job.list.tracks.size} songs of this playlist. For all of them, use the Spotify file.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error
        )
        if (maybe > 0) Text(
            "Songs marked ? might be a different version: tap one to listen, untick it to leave it out.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !saving && picked > 0, onClick = {
                saving = true
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        runCatching { SpotifyImport.save(ctx, app.library, app.downloads, job.list, ms.toList()) }
                    }
                    saving = false
                    onNote(r.fold(
                        { (pl, added, queued) -> "\"${pl.name}\": $added added from your library, $queued downloading into it." },
                        { "Couldn't save: ${it.message}" }
                    ))
                }
            }, modifier = Modifier.weight(1f)) {
                Text(if (job.targetName != null) "Update \"${job.targetName}\"" else "Save as playlist", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(enabled = SpotifyImport.streamable(ms).isNotEmpty(), onClick = {
                app.player.playOnline(SpotifyImport.streamable(ms), 0)
            }) { Text("Play now") }
        }
        if (missing.isNotEmpty()) TextButton(onClick = {
            onCopyMissing(missing.joinToString("\n") { it.track.query })
        }) { Text("Copy the ${missing.size} not found") }
        HorizontalDivider()
    }
}

@Composable
private fun MatchRow(m: SpotifyImport.Match, onToggle: () -> Unit, onPlay: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = m.result != null) { onPlay() }.padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = m.include && m.found, enabled = m.found, onCheckedChange = { onToggle() })
        Column(Modifier.weight(1f)) {
            Text(m.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            val (line, color) = when {
                m.songId != null -> "✓ In your library" to MaterialTheme.colorScheme.primary
                m.result != null -> {
                    val r = m.result
                    val mark = if (m.confidence == TrackMatch.Confidence.SURE) "✓" else "?"
                    "$mark ${r.title}" + (if (r.durationSec > 0) " · ${formatDuration(r.durationSec)}" else "") to
                        (if (m.confidence == TrackMatch.Confidence.SURE) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary)
                }
                else -> "✗ Not found" to MaterialTheme.colorScheme.error
            }
            Text(
                listOf(m.track.artist.ifBlank { null }, if (m.track.durationSec > 0) formatDuration(m.track.durationSec) else null)
                    .filterNotNull().joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(line, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
