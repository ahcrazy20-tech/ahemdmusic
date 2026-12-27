package com.ahmedsoliman.asmusic.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.AiProvider
import com.ahmedsoliman.asmusic.core.BackendHealth
import com.ahmedsoliman.asmusic.core.CrashLog
import com.ahmedsoliman.asmusic.core.EqPreset
import com.ahmedsoliman.asmusic.core.Resolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope

/** "What song is this?": checks what this phone is playing, else listens through the mic. */
@Composable
fun IdentifyDialog(app: AsMusicApp, onDismiss: () -> Unit) {
        val ctxLocal = androidx.compose.ui.platform.LocalContext.current
        var result by remember { mutableStateOf<com.ahmedsoliman.asmusic.core.Recognizer.Match?>(null) }
        var stage by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val micPermission = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { }
        val token by app.prefs.auddToken.collectAsState()

        AlertDialog(
            onDismissRequest = { onDismiss() },
            title = { Text("What song is this?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Songs playing on this phone are found instantly. Songs around you are heard through the mic (a free AudD token makes it reliable).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!com.ahmedsoliman.asmusic.core.Recognizer.hasNotificationAccess(ctxLocal)) {
                        TextButton(onClick = {
                            com.ahmedsoliman.asmusic.core.Recognizer.openNotificationAccess(ctxLocal)
                        }) { Text("Allow reading what other apps play") }
                    }
                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true; stage = "Checking this phone…"; result = null
                            scope.launch {
                                val onPhone = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.ahmedsoliman.asmusic.core.Recognizer.nowPlayingOnPhone(ctxLocal)
                                }
                                if (onPhone != null) { result = onPhone; busy = false; stage = ""; return@launch }
                                if (!com.ahmedsoliman.asmusic.core.Recognizer.canUseMic(ctxLocal)) {
                                    micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                                    stage = "Grant the microphone, then tap again."
                                    busy = false; return@launch
                                }
                                val heard = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.ahmedsoliman.asmusic.core.Recognizer.listen(ctxLocal, token) { stage = it }
                                }
                                result = heard
                                stage = when {
                                    heard != null -> ""
                                    token.isBlank() -> "Couldn't identify it. A free AudD token makes the mic far more reliable."
                                    else -> "Couldn't identify that. Hold the phone closer and try again."
                                }
                                busy = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (busy) stage.ifBlank { "Working…" } else "Identify now") }

                    if (!busy) TextButton(onClick = { onDismiss(); StudioStore.open.value = StudioPage.Hum }) { Text("Or hum the tune yourself") }
                    if (stage.isNotBlank() && !busy) Text(
                        stage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    result?.let { m ->
                        Text("${m.artist} — ${m.title}", fontWeight = FontWeight.Bold)
                        Text(
                            "found via ${m.source}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                scope.launch {
                                    val hits = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        com.ahmedsoliman.asmusic.core.SearchEngine
                                            .search("${m.artist} ${m.title}", budgetSec = 10)
                                    }
                                    if (hits.isNotEmpty()) app.player.playOnline(hits, 0)
                                }
                                onDismiss()
                            }) { Text("Play it") }
                            androidx.compose.material3.OutlinedButton(onClick = {
                                scope.launch {
                                    val hits = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        com.ahmedsoliman.asmusic.core.SearchEngine
                                            .search("${m.artist} ${m.title}", budgetSec = 10)
                                    }
                                    hits.firstOrNull()?.let { app.downloads.enqueue(it) }
                                }
                                onDismiss()
                            }) { Text("Download") }
                        }
                    }
                    var tok by remember(token) { mutableStateOf(token) }
                    OutlinedTextField(
                        value = tok,
                        onValueChange = { tok = it; app.prefs.setAuddToken(it) },
                        label = { Text("AudD token (free at audd.io)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = { TextButton(onClick = { onDismiss() }) { Text("Close") } }
        )
}
