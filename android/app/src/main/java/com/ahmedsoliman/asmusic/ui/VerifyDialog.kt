package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Keeps a verification run going after its dialog closes. */
object VerifyStore {
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)
    val result = MutableStateFlow("")
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.ahmedsoliman.asmusic.core.CrashLog.handler("VerifyDialog"))

    fun start(app: AsMusicApp) {
        if (job?.isActive == true) return
        val todo = Verify.pending(app.library)
        if (todo.isEmpty()) { result.value = "Everything is already verified"; return }
        result.value = ""
        progress.value = 0 to todo.size
        job = scope.launch {
            val me = coroutineContext[Job]
            val (ok, miss) = Verify.run(app.library, todo, { me?.isActive != true }) { d, t -> progress.value = d to t }
            progress.value = null
            result.value = "$ok verified" + if (miss > 0) " · $miss couldn't be confirmed" else ""
        }
    }

    fun stop() { job?.cancel(); progress.value = null }
}

@Composable
fun VerifyDialog(app: AsMusicApp, onClose: () -> Unit) {
    val progress by VerifyStore.progress.collectAsState()
    val result by VerifyStore.result.collectAsState()
    val verified by Verify.verified.collectAsState()
    val songs by app.library.songs.collectAsState()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Verify song info") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Checks every song's title, singer and length against Deezer and Apple Music. Songs that match get a ✓ badge, and missing album, year and genre are filled in. Nothing already set is changed.")
                Text(
                    "${songs.count { it.id in verified }} of ${songs.size} verified",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                progress?.let { (d, t) ->
                    LinearProgressIndicator(progress = { if (t == 0) 0f else d.toFloat() / t }, modifier = Modifier.fillMaxWidth())
                    Text("$d / $t · keeps going if you close this", style = MaterialTheme.typography.bodySmall)
                }
                if (result.isNotBlank()) Text(result, color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = {
            if (progress == null) Button(onClick = { VerifyStore.start(app) }) { Text("Verify now") }
            else TextButton(onClick = { VerifyStore.stop() }) { Text("Stop") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

/** The little ✓ next to a verified song. */
@Composable
fun VerifiedMark(id: String, modifier: Modifier = Modifier) {
    val v by Verify.verified.collectAsState()
    if (id in v) androidx.compose.material3.Icon(
        AsIcons.Check, contentDescription = "Verified",
        tint = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(end = 4.dp).size(14.dp)
    )
}
