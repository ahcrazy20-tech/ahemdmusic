package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Room
import com.ahmedsoliman.asmusic.core.SearchEngine
import com.ahmedsoliman.asmusic.core.SearchResult
import com.ahmedsoliman.asmusic.core.ShareKit
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Listen together": start a room or join one. [invited] = the code from a link that was opened. */
@Composable
fun RoomScreen(app: AsMusicApp, invited: String? = null, onClose: () -> Unit) {
    val room by Room.ui.collectAsState()
    FullSheet("Listen together", onClose) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val r = room
            when {
                r == null || (invited != null && invited != r.code) -> Lobby(app, invited)
                r.hosting -> HostRoom(app, r)
                else -> GuestRoom(app, r)
            }
        }
    }
}

@Composable
private fun Lobby(app: AsMusicApp, invited: String?) {
    val lastWord by Room.lastWord.collectAsState()
    val current by app.player.current.collectAsState()
    var name by remember { mutableStateOf(Room.name(app)) }
    var pasted by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }

    if (lastWord.isNotBlank()) Text(lastWord, color = MaterialTheme.colorScheme.primary)
    Text("Friends hear the same song at the same second, each on their own phone. Everyone needs Tarab and internet.", style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        value = name, onValueChange = { name = it.take(30); Room.setName(app, name) },
        label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth()
    )
    if (invited != null) {
        Button(onClick = { Room.join(app, invited) }, modifier = Modifier.fillMaxWidth()) { Text("Join the room") }
    } else {
        Button(onClick = { Room.host(app) }, modifier = Modifier.fillMaxWidth()) { Text("Start a room") }
        if (current == null) Text("Then play any song, and your friends hear it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        OutlinedTextField(
            value = pasted, onValueChange = { pasted = it; bad = false },
            label = { Text("Paste the invite you got") }, maxLines = 3, modifier = Modifier.fillMaxWidth()
        )
        if (bad) Text("No room link in that text", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        FilledTonalButton(enabled = pasted.isNotBlank(), modifier = Modifier.fillMaxWidth(), onClick = {
            val code = Room.codeIn(pasted)
            if (code == null) bad = true else Room.join(app, code)
        }) { Text("Join the room") }
    }
    Text(
        "Only the song's name and time are sent, locked with a key that is in the invite, through the free ntfy.sh service.",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun NowInRoom(r: Room.Ui) {
    val t = r.track
    if (t != null) Row(verticalAlignment = Alignment.CenterVertically) {
        SongArt(Song(id = "stream:room-" + t.vid.ifBlank { t.title }, title = t.title, artist = t.artist, path = "", artworkUrl = t.art.ifBlank { null }), size = 64)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            RawText(t.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            RawText(t.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val line = if (!r.connected) "Connecting to the room…" else r.note
    if (line.isNotBlank()) Text(line, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun HostRoom(app: AsMusicApp, r: Room.Ui) {
    val ctx = LocalContext.current
    val link = Room.link(r.code)
    if (r.track == null) Text("Play any song, and your friends hear it.")
    NowInRoom(r)
    QrImage(link)
    Button(modifier = Modifier.fillMaxWidth(), onClick = {
        ShareKit.shareText(ctx, tr("Listen with me on Tarab. Copy this message, open Tarab, Listen together, and paste it:") + "\n" + link)
    }) { Text("Invite friends") }
    if (r.guests.isNotEmpty()) {
        Text("In the room", style = MaterialTheme.typography.titleMedium)
        RawText(r.guests.joinToString("، "))
    }
    if (r.asks.isNotEmpty()) {
        Text("Requests", style = MaterialTheme.typography.titleMedium)
        r.asks.forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    RawText(a.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    RawText(listOf(a.who, a.track.artist).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { Room.decline(a) }) { Text("No") }
                FilledTonalButton(onClick = { Room.accept(app, a) }) { Text("Play next") }
            }
        }
    }
    OutlinedButton(onClick = { Room.leave(app) }, modifier = Modifier.fillMaxWidth()) { Text("End the room") }
}

@Composable
private fun GuestRoom(app: AsMusicApp, r: Room.Ui) {
    val scope = rememberCoroutineScope()
    var want by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    if (r.track == null) Text("Waiting for the host to play something…")
    NowInRoom(r)
    if (r.held) {
        Text("You paused. Press play to catch up with the room.")
        Button(onClick = { app.player.toggle() }) { Text("Play") }
    }
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
    OutlinedTextField(
        value = want, onValueChange = { want = it },
        label = { Text("Ask the host for a song") }, singleLine = true, modifier = Modifier.fillMaxWidth()
    )
    FilledTonalButton(enabled = want.isNotBlank() && !busy, onClick = {
        busy = true; note = "Searching…"; hits = emptyList()
        scope.launch {
            hits = withContext(Dispatchers.IO) { runCatching { SearchEngine.search(want, budgetSec = 10) }.getOrDefault(emptyList()) }
                .filter { it.vid.length == 11 }.take(5)
            note = if (hits.isEmpty()) "Nothing found" else ""
            busy = false
        }
    }) { Text("Search") }
    hits.forEach { h ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                RawText(h.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                RawText(h.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { Room.ask(app, h) }
                    note = if (ok) "Request sent" else "Couldn't send it, try again"
                    if (ok) { hits = emptyList(); want = "" }
                    busy = false
                }
            }) { Text("Ask") }
        }
    }
    if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = { Room.leave(app) }, modifier = Modifier.fillMaxWidth()) { Text("Leave the room") }
}
