package com.ahmedsoliman.asmusic.ui

import androidx.compose.ui.draw.clip

import androidx.compose.foundation.background

import androidx.compose.foundation.layout.Box

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import com.ahmedsoliman.asmusic.core.Bulk
import com.ahmedsoliman.asmusic.core.DlState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DownloadsScreen(app: AsMusicApp) {
    val tasks by app.downloads.tasks.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                BrandTitle("Downloads", style = MaterialTheme.typography.titleLarge)
                val speed = app.downloads.totalSpeedBps()
                Text(
                    "${app.downloads.activeCount()} active · ${tasks.count { it.state == DlState.DONE }} saved" +
                        if (speed > 0) " · ${"%.1f".format(speed / 1_048_576.0)} MB/s" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(onClick = { app.downloads.clearCompleted() }) { Text("Clear finished") }
        }

        if (tasks.isEmpty()) {
            FancyEmpty(AsIcons.Download, "No downloads yet", "Search in Discover and tap ↓.")
        } else {
            var link by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var note by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
            )
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Import a whole playlist", fontWeight = FontWeight.Bold)
                Text(
                    "YouTube playlist, SoundCloud set or archive.org link.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = link,
                        onValueChange = { link = it },
                        placeholder = { Text("https://…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = !busy && link.isNotBlank(),
                        onClick = {
                            busy = true; note = "Reading…"
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    Bulk.import(link) { note = it }
                                }
                                busy = false
                                if (res.items.isEmpty()) {
                                    note = "Nothing found in that link"
                                } else {
                                    app.downloads.enqueueAll(res.items)
                                    note = "Queued ${res.items.size} tracks from \"${res.name}\""
                                    link = ""
                                }
                            }
                        }
                    ) {
                        if (busy) CircularProgressIndicator(
                            modifier = Modifier.size(18.dp), strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        ) else Text("Import")
                    }
                }

                val followed = remember(note, busy) { app.follow.artists() }
                if (followed.isNotEmpty()) {
                    Text(
                        "Following: ${followed.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy && followed.isNotEmpty(),
                        onClick = {
                            busy = true; note = "Checking followed artists…"
                            scope.launch {
                                val found = withContext(Dispatchers.IO) {
                                    app.follow.check(app.library) { note = it }
                                }
                                busy = false
                                if (found.isEmpty()) note = "Nothing new from your artists"
                                else {
                                    val queued = app.downloads.downloadNew(found, 10, "the new songs from your artists")
                                    app.follow.markSeen(found.map { it.vid })
                                    note = if (queued == 0) "You already have everything new from your artists" else "Queued $queued new songs"
                                }
                            }
                        }
                    ) { Text("Check followed artists") }
                }
                if (note.isNotBlank()) Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (tasks.isNotEmpty()) {
            val active = tasks.count {
                it.state == DlState.QUEUED || it.state == DlState.RESOLVING || it.state == DlState.DOWNLOADING
            }
            val stopped = tasks.count { it.state == DlState.CANCELLED || it.state == DlState.FAILED }
            val done = tasks.count { it.state == DlState.DONE }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(androidx.compose.foundation.rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (active > 0) androidx.compose.material3.FilledTonalButton(onClick = { app.downloads.pauseAll() }) {
                    Icon(AsIcons.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(" Pause all ($active)")
                }
                if (stopped > 0) androidx.compose.material3.FilledTonalButton(onClick = { app.downloads.resumeAll() }) {
                    Icon(AsIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(" Resume / retry ($stopped)")
                }
                if (done > 0) androidx.compose.material3.OutlinedButton(onClick = { app.downloads.clearCompleted() }) {
                    Text("Clear finished ($done)")
                }
            }
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(tasks, key = { it.id }) { t ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                            .glass(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ResultArt(
                                com.ahmedsoliman.asmusic.core.SearchResult(
                                    vid = t.vid, title = t.title, artist = t.artist, thumbnail = t.thumbnail
                                ),
                                size = 48
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 12.dp)
                            ) {
                                RawText(
                                    t.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    if (t.state == DlState.DOWNLOADING && t.speedBps > 0) {
                                        val doneMb = "%.1f".format(t.bytesDone / 1_048_576.0)
                                        val size = if (t.bytesTotal > 0)
                                            "$doneMb/${"%.1f".format(t.bytesTotal / 1_048_576.0)} MB"
                                        else "$doneMb MB"
                                        val eta = t.etaSeconds
                                        "$size · ${"%.1f".format(t.speedBps / 1_048_576.0)} MB/s" +
                                            (if (t.threads > 1) " · ${t.threads} streams" else "") +
                                            (if (eta >= 0) " · ${eta}s left" else "")
                                    } else t.message,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when (t.state) {
                                        DlState.DONE -> MaterialTheme.colorScheme.primary
                                        DlState.FAILED -> MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            when (t.state) {
                                DlState.FAILED, DlState.CANCELLED -> IconButton(onClick = { app.downloads.retry(t) }) {
                                    Icon(AsIcons.Refresh, contentDescription = "Retry")
                                }
                                DlState.DONE -> IconButton(onClick = { app.downloads.remove(t) }) {
                                    Icon(AsIcons.Close, contentDescription = "Remove")
                                }
                                else -> Row {
                                    if (t.state == DlState.QUEUED) IconButton(onClick = { app.downloads.first(t) }) {
                                        Icon(AsIcons.Up, contentDescription = "Download this first")
                                    }
                                    IconButton(onClick = { app.downloads.pause(t) }) {
                                        Icon(AsIcons.Pause, contentDescription = "Pause")
                                    }
                                    IconButton(onClick = { app.downloads.cancel(t) }) {
                                        Icon(AsIcons.Close, contentDescription = "Cancel")
                                    }
                                }
                            }
                        }
                        if (t.state == DlState.DOWNLOADING || t.state == DlState.RESOLVING) {
                            if (t.state == DlState.DOWNLOADING && t.progress > 0f) {
                                Box(
                                    Modifier.fillMaxWidth().padding(top = 10.dp).height(5.dp)
                                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                ) {
                                    Box(
                                        Modifier.fillMaxWidth(t.progress.coerceIn(0f, 1f)).height(5.dp)
                                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                            .background(brandBrush())
                                    )
                                }
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp)
                                )
                            }
                        }
                    }
                }
                item { Column(Modifier.height(24.dp)) {} }
            }
        }
    }
}
