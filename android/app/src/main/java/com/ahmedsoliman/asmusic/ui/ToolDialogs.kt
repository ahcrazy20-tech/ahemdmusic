@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Content
import com.ahmedsoliman.asmusic.core.CrashLog
import com.ahmedsoliman.asmusic.core.Dedupe
import com.ahmedsoliman.asmusic.core.LibraryHealth
import com.ahmedsoliman.asmusic.core.PlayHistory
import com.ahmedsoliman.asmusic.core.SearchEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Bring a playlist over: a public Spotify link, or text lines ("Artist - Title") from any app. */
@Composable
fun ImportListDialog(app: AsMusicApp, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    FullSheet("Import a playlist", onClose) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Paste a public Spotify playlist link, or the song names one per line (copy them from Anghami, YouTube Music or a spreadsheet). " +
                    "Tarab finds each song, skips what you already have, and downloads the rest.",
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                label = { Text("Link or song list") }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp)
            )
            Button(enabled = !busy && text.isNotBlank(), onClick = {
                busy = true; note = "Reading the list…"
                scope.launch {
                    val msg = withContext(Dispatchers.IO) {
                        runCatching {
                            val t = text.trim()
                            val lines = if (t.contains("spotify.com") && t.contains("playlist"))
                                Content.spotifyLines(t) ?: return@runCatching "Couldn't read that Spotify link (it must be public). Paste the song names instead."
                            else Content.linesFrom(t)
                            if (lines.isEmpty()) return@runCatching "No songs found in that text."
                            val pool = Executors.newFixedThreadPool(3)
                            val found = try {
                                pool.invokeAll(lines.map { line -> Callable { SearchEngine.search(line, budgetSec = 8).firstOrNull { it.durationSec == 0 || it.durationSec in 60..720 } } })
                                    .mapNotNull { runCatching { it.get() }.getOrNull() }
                            } finally { pool.shutdown() }
                            val (added, skipped) = app.downloads.enqueueAll(found)
                            "${lines.size} songs read · ${found.size} found · $added queued · $skipped already yours · ${lines.size - found.size} not found"
                        }.getOrElse { "Something went wrong: ${it.message}" }
                    }
                    note = msg; busy = false
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Working…" else "Find and download") }
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary)
            Text(
                "Limits: Spotify, Anghami and YouTube Music don't offer an export to apps, so private playlists can't be read, and matches are by name (the best result is picked).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Scan for songs that can't play and for extra copies, then repair in one tap. */
@Composable
fun HealthDialog(app: AsMusicApp, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<LibraryHealth.Report?>(null) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0 to 0) }
    var note by remember { mutableStateOf("") }
    fun scan() {
        busy = true; note = ""
        scope.launch {
            report = withContext(Dispatchers.IO) { runCatching { LibraryHealth.scan(app.library) { d, t -> progress = d to t } }.getOrNull() }
            busy = false
        }
    }
    FullSheet("Library health", onClose) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Looks for files that won't play (empty, damaged or missing) and extra copies of the same song.")
            if (busy) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Text("Checking… ${progress.first} of ${progress.second}")
            }
            val r = report
            if (r == null && !busy) Button(onClick = { scan() }, modifier = Modifier.fillMaxWidth()) { Text("Check ${app.library.songs.value.size} songs") }
            if (r != null && !busy) {
                Text("${r.broken.size} songs can't play", fontWeight = FontWeight.Bold)
                r.broken.take(8).forEach { Text("• ${it.artist} — ${it.title}", style = MaterialTheme.typography.bodySmall) }
                Text("${r.extraCopies} extra copies in ${r.duplicateGroups} groups · ${Dedupe.humanSize(r.wastedBytes)} wasted", fontWeight = FontWeight.Bold)
                if (r.broken.isEmpty() && r.extraCopies == 0) Text("Everything looks healthy ✓", color = MaterialTheme.colorScheme.primary)
                else Button(onClick = {
                    busy = true
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { runCatching { LibraryHealth.repair(app.library, r) }.getOrDefault(0) }
                        note = "Repaired $n files. They are in Recently Deleted if you need them back."
                        report = null; busy = false
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Repair now (keeps the best copy)") }
                OutlinedButton(onClick = { scan() }, modifier = Modifier.fillMaxWidth()) { Text("Check again") }
            }
            if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** What your listening says about you, from the local play history only. */
@Composable
fun TasteDialog(app: AsMusicApp, onClose: () -> Unit) {
    val entries = remember { PlayHistory.all() }
    FullSheet("Your taste", onClose) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (entries.size < 5) {
                Text("Play a few songs and your taste profile appears here.")
            } else {
                val byArtist = entries.groupingBy { it.artist }.eachCount().filterKeys { it.isNotBlank() && it != "Unknown artist" }
                    .entries.sortedByDescending { it.value }.take(8)
                val max = byArtist.firstOrNull()?.value ?: 1
                Text("Top artists", fontWeight = FontWeight.Bold)
                byArtist.forEach { (a, n) ->
                    Text("$a  ·  $n")
                    androidx.compose.material3.LinearProgressIndicator(progress = { n.toFloat() / max }, modifier = Modifier.fillMaxWidth())
                }
                val hours = entries.groupingBy { java.util.Calendar.getInstance().apply { timeInMillis = it.at }.get(java.util.Calendar.HOUR_OF_DAY) }.eachCount()
                val peak = hours.maxByOrNull { it.value }?.key
                if (peak != null) Text("You listen most around ${"%02d".format(peak)}:00", Modifier.padding(top = 8.dp))
                val ar = entries.count { (it.title + it.artist).any { c -> c in '؀'..'ۿ' } } * 100 / entries.size
                Text("Arabic songs: $ar% · other languages: ${100 - ar}%")
                Text("${entries.size} plays · ${entries.map { it.songId }.distinct().size} different songs")
            }
        }
    }
}

/** Crashes and warnings, kept on the phone only. Nothing is sent anywhere. */
@Composable
fun AppHealthDialog(onClose: () -> Unit) {
    var log by remember { mutableStateOf(CrashLog.read()) }
    val t = com.ahmedsoliman.asmusic.core.ReportText.tally(log)
    FullSheet("App health", onClose) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${t.crashes} crashes · ${t.freezes} freezes · ${t.kills} times stopped by the phone", fontWeight = FontWeight.SemiBold)
            Text(
                "Kept on this phone only. \"Share report\" sends a .txt file to whoever you pick; stream links and keys are blanked out." +
                    if (t.kills > 0) "\nStopped by the phone? Settings → Keep running in the background → Unrestricted." else "",
                style = MaterialTheme.typography.bodySmall
            )
            val hctx = androidx.compose.ui.platform.LocalContext.current
            val hclip = androidx.compose.ui.platform.LocalClipboardManager.current
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { CrashLog.share(hctx) }) { Text("Share report") }
                OutlinedButton(onClick = { hclip.setText(androidx.compose.ui.text.AnnotatedString(CrashLog.report())) }) { Text("Copy") }
                OutlinedButton(onClick = { CrashLog.clear(); log = "" }) { Text("Clear") }
            }
            Text(log.takeLast(4000).ifBlank { "Nothing recorded. All good ✓" }, style = MaterialTheme.typography.bodySmall)
        }
    }
}
