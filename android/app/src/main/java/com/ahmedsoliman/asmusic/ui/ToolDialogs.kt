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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.CrashLog
import com.ahmedsoliman.asmusic.core.Dedupe
import com.ahmedsoliman.asmusic.core.LibraryHealth
import com.ahmedsoliman.asmusic.core.PlayHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
            BetterCopies(app)
        }
    }
}

/** Songs saved in weak sound, and the button that gets better copies of them. */
@Composable
private fun BetterCopies(app: AsMusicApp) {
    val scope = rememberCoroutineScope()
    val job by com.ahmedsoliman.asmusic.core.Better.job.collectAsState()
    val last by com.ahmedsoliman.asmusic.core.Better.last.collectAsState()
    var weak by remember { mutableStateOf<List<com.ahmedsoliman.asmusic.core.Song>?>(null) }
    var looking by remember { mutableStateOf(false) }
    Text("Songs with weak sound", fontWeight = FontWeight.Bold)
    Text(
        "Finds songs saved in low quality and downloads a better copy of the same recording. The old file goes to Recently deleted; lists, hearts and plays stay.",
        style = MaterialTheme.typography.bodySmall
    )
    val j = job
    val w = weak
    when {
        j != null -> {
            Text("Song ${j.done + 1} of ${j.of} · ${j.improved} improved")
            Text("♪ ${j.title}", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { com.ahmedsoliman.asmusic.core.Better.stop() }, modifier = Modifier.fillMaxWidth()) { Text("Stop") }
        }
        looking -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        w == null -> OutlinedButton(onClick = {
            looking = true
            scope.launch {
                weak = withContext(Dispatchers.IO) { runCatching { com.ahmedsoliman.asmusic.core.Better.weak(app.library) }.getOrDefault(emptyList()) }
                looking = false
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("Find weak songs") }
        w.isEmpty() -> Text("All your songs have good sound ✓", color = MaterialTheme.colorScheme.primary)
        else -> Button(onClick = { com.ahmedsoliman.asmusic.core.Better.start(app, w); weak = null }, modifier = Modifier.fillMaxWidth()) { Text("Improve ${w.size} songs") }
    }
    last?.let { (n, of) -> if (j == null) Text("Improved $n of $of songs. For the others there was no better copy, or they were in the player's queue.", style = MaterialTheme.typography.bodySmall) }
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
