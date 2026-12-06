package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Catalog
import com.ahmedsoliman.asmusic.core.SearchResult
import com.ahmedsoliman.asmusic.core.ShareKit
import com.ahmedsoliman.asmusic.core.ShareLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun QrImage(link: String) {
    val bmp = remember(link) { ShareLinks.qr(link) }
    if (bmp != null) Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = bmp.asImageBitmap(), contentDescription = "QR code",
            modifier = Modifier.size(240.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(8.dp)
        )
    }
}

/** Share a playlist: QR to scan, or a link + track list for chat apps. */
@Composable
fun ShareListDialog(name: String, items: List<ShareLinks.Item>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val qrLink = remember(items) { ShareLinks.encode("list", name, items.take(ShareLinks.MAX_QR)) }
    val fullLink = remember(items) { ShareLinks.encode("list", name, items) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Share \"$name\"") },
        text = {
            Column {
                Text(
                    "Scan with a phone that has Tarab." + if (items.size > ShareLinks.MAX_QR) " QR holds the first ${ShareLinks.MAX_QR}; the link has all ${items.size}." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                QrImage(qrLink)
            }
        },
        confirmButton = {
            TextButton(onClick = { ShareKit.shareText(ctx, ShareLinks.message(name, items, fullLink)) }) { Text("Share link") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    ShareLinks.qr(qrLink, 1080)?.let { ShareKit.shareBitmap(ctx, it, "tarab-playlist-qr.png", "$name · open with Tarab") }
                }) { Text("Share QR") }
                TextButton(onClick = onClose) { Text("Close") }
            }
        }
    )
}

/** Resolve shared items that came without a video id, by searching for them. Blocking. */
private fun playable(rs: List<SearchResult>): List<SearchResult> = rs.mapNotNull { r ->
    if (r.vid.isNotBlank()) r else Catalog.toPlayable(Catalog.Track(r.title, r.artist))
}

/** Something opened from a tarab:// link: a playlist, a party queue or a song request. */
@Composable
fun SharedLinkDialog(app: AsMusicApp, shared: ShareLinks.Shared, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val (owned, missing) = remember(shared) { ShareLinks.resolve(app.library, shared.items) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val title = when (shared.kind) {
        "party" -> "Party queue · ${shared.name.ifBlank { "Tarab" }}"
        "req" -> "Song request"
        else -> shared.name.ifBlank { "Shared playlist" }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "${shared.items.size} songs · ${owned.size} already in your library",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                shared.items.take(60).forEach {
                    Text("${it.artist} – ${it.title}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp), maxLines = 1)
                }
                if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            when (shared.kind) {
                "req" -> Button(enabled = !busy, onClick = {
                    owned.forEach { app.player.playNext(it) }
                    if (missing.isNotEmpty()) {
                        busy = true; note = "Finding the song…"
                        scope.launch {
                            val rs = withContext(Dispatchers.IO) { playable(missing) }
                            app.downloads.enqueueAll(rs)
                            busy = false; onClose()
                        }
                    } else onClose()
                }) { Text(if (owned.isNotEmpty()) "Play next" else "Download") }

                "party" -> Button(enabled = !busy, onClick = {
                    busy = true; note = "Joining…"
                    scope.launch {
                        val rs = withContext(Dispatchers.IO) {
                            playable(shared.items.map { SearchResult(vid = it.vid, title = it.title, artist = it.artist, source = "Party") })
                        }
                        busy = false
                        if (rs.isEmpty()) note = "Couldn't find these songs online" else {
                            app.player.setRadioMode(false); app.player.playOnline(rs, 0); onClose()
                        }
                    }
                }) { Text("Listen along") }

                else -> Button(enabled = !busy, onClick = {
                    val pl = app.library.createPlaylist(shared.name.ifBlank { "Shared playlist" })
                    owned.forEach { app.library.addToPlaylist(it, pl) }
                    if (missing.isEmpty()) onClose() else {
                        busy = true; note = "Finding ${missing.size} missing songs…"
                        scope.launch {
                            val rs = withContext(Dispatchers.IO) { playable(missing) }
                            app.downloads.enqueueAll(rs, pl.id)
                            busy = false; onClose()
                        }
                    }
                }) { Text(if (missing.isEmpty()) "Save playlist" else "Save + download ${missing.size}") }
            }
        },
        dismissButton = {
            Row {
                if (shared.kind == "list" && owned.isNotEmpty()) TextButton(onClick = { app.player.play(owned, 0); onClose() }) { Text("Play") }
                TextButton(onClick = onClose) { Text("Close") }
            }
        }
    )
}

/**
 * Party mode without a server. Host: guests scan the QR to get the current queue and
 * listen along; requests come back as links pasted here. Guest: find a song and send
 * the request link to the host.
 */
@Composable
fun PartyDialog(app: AsMusicApp, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    val queue by app.player.queue.collectAsState()
    val streamQueue by app.player.streamQueue.collectAsState()
    val streaming by app.player.streaming.collectAsState()
    var pasted by remember { mutableStateOf("") }
    var request by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val items = remember(queue, streamQueue, streaming) {
        val idx = if (streaming) app.player.currentStreamIndex() else app.player.currentQueueIndex()
        val list = if (streaming) ShareLinks.fromResults(streamQueue) else ShareLinks.fromSongs(queue)
        list.drop(idx.coerceAtLeast(0)).take(ShareLinks.MAX_QR)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Party mode", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Host") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Guest") })
                }
                if (tab == 0) {
                    if (items.isEmpty()) Text("Start playing something first.", modifier = Modifier.padding(top = 12.dp))
                    else {
                        Text("Guests scan to get your queue (${items.size} songs).", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp))
                        QrImage(ShareLinks.encode("party", "Party", items))
                    }
                    OutlinedTextField(
                        value = pasted, onValueChange = { pasted = it },
                        label = { Text("Paste a guest's request") }, maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FilledTonalButton(enabled = pasted.isNotBlank(), onClick = {
                        val s = ShareLinks.decode(pasted)
                        if (s == null) note = "No Tarab link in that text"
                        else { ShareLinks.pending.value = s.copy(kind = "req"); pasted = ""; note = "" }
                    }) { Text("Add request") }
                } else {
                    Text("Find a song and send the link to the host.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp))
                    OutlinedTextField(
                        value = request, onValueChange = { request = it },
                        label = { Text("Song or artist") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FilledTonalButton(enabled = request.isNotBlank() && !busy, onClick = {
                        busy = true; note = "Searching…"
                        scope.launch {
                            val hit = withContext(Dispatchers.IO) {
                                runCatching { com.ahmedsoliman.asmusic.core.SearchEngine.search(request, budgetSec = 10).firstOrNull() }.getOrNull()
                            }
                            busy = false
                            if (hit == null) note = "Nothing found" else {
                                val link = ShareLinks.encode("req", "Request", ShareLinks.fromResults(listOf(hit)))
                                note = "Sending: ${hit.title}"
                                ShareKit.shareText(ctx, "🎶 Request: ${hit.artist} – ${hit.title}\n$link")
                            }
                        }
                    }) { Text("Send request") }
                }
                if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                Text(
                    "No server needed, so requests travel as links instead of live.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } }
    )
}
