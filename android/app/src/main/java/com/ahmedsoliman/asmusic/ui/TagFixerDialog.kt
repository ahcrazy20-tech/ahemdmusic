@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.ArtistPlaylists
import com.ahmedsoliman.asmusic.core.TagFixer
import kotlin.concurrent.thread

/** Survives closing the dialog, so a long scan keeps going and its results wait for you. */
private object TagFixerStore {
    var scanning by mutableStateOf(false)
    var progress by mutableStateOf(0 to 0)
    var fixes by mutableStateOf<List<TagFixer.Fix>?>(null)
    var unchecked by mutableStateOf<Set<String>>(emptySet())
    var note by mutableStateOf("")
    var phase by mutableStateOf("")
    var choice by mutableStateOf<Map<String, String>>(emptyMap())
}

/**
 * "Fix artist names": scan every song, review what would change (untick anything
 * wrong), apply, undo the whole batch if needed, then make one playlist per artist.
 */
@Composable
fun TagFixerDialog(app: AsMusicApp, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val s = TagFixerStore
    var online by remember { mutableStateOf(true) }
    var useAi by remember { mutableStateOf(app.ai.isConfigured()) }
    var undoCount by remember { mutableStateOf(TagFixer.undoInfo(ctx)) }
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    fun startScan() {
        s.scanning = true; s.fixes = null; s.unchecked = emptySet(); s.note = ""; s.phase = ""; s.choice = emptyMap()
        s.progress = 0 to app.library.songs.value.size
        thread(isDaemon = true, name = "tag-fixer") {
            val result = runCatching {
                TagFixer.scan(app.library, if (useAi) app.ai else null, online, onPhase = { p -> main.post { s.phase = p } }) { d, t ->
                    if (d % 5 == 0 || d == t) main.post { s.progress = d to t }
                }
            }.getOrDefault(emptyList())
            main.post {
                s.fixes = result
                // disputes wait for the person: off until an option is chosen
                s.unchecked = result.filter { it.options.isNotEmpty() }.map { it.songId }.toSet()
                s.scanning = false
                s.note = if (result.isEmpty()) "All songs already look good." else ""
            }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onClose) { Icon(AsIcons.Close, contentDescription = "Close") }
                    Text(
                        "Fix artist names", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                    )
                }
                val fixes = s.fixes
                when {
                    s.scanning -> Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val (d, t) = s.progress
                        Text("Checking every song… $d of $t", style = MaterialTheme.typography.bodyLarge)
                        LinearProgressIndicator(
                            progress = { if (t == 0) 0f else d.toFloat() / t },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        )
                        if (s.phase.isNotBlank()) Text(s.phase, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "The first scan takes a few minutes (sources are asked politely). You can close this; it keeps going.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    fixes == null || fixes.isEmpty() -> Column(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            "Finds the real singer, title and album for every song. You review before anything changes.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        OptionRow("Check online sources", "MusicBrainz, Wikidata, Deezer, iTunes + your keys; two agreeing sources = verified", online) { online = it }
                        OptionRow(
                            "Ask the AI for the rest",
                            if (app.ai.isConfigured()) "For songs the catalogue doesn't know" else "Set up AI in Settings to use this",
                            useAi && app.ai.isConfigured()
                        ) { useAi = it }
                        Button(onClick = { startScan() }, modifier = Modifier.fillMaxWidth()) {
                            Icon(AsIcons.Sparkles, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("  Scan ${app.library.songs.value.size} songs")
                        }
                        if (undoCount > 0) OutlinedButton(
                            onClick = {
                                val n = TagFixer.undo(ctx, app.library)
                                undoCount = 0
                                s.note = "Restored the previous names of $n songs"
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Undo last fix ($undoCount songs)") }
                        FilledTonalButton(
                            onClick = {
                                val (c, u) = ArtistPlaylists.syncAll(ctx, app.library)
                                s.note = "Artist playlists: $c new, $u updated"
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Make a playlist for every artist") }
                        if (s.note.isNotBlank()) Text(s.note, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                    }

                    else -> {
                        val picked = fixes.filter { it.songId !in s.unchecked }.map { f ->
                            val c = s.choice[f.songId]
                            if (c != null) f.copy(newArtist = c, options = emptyList(), verified = false) else f
                        }
                        val artistFixes = fixes.count { it.artistChanged }
                        val disputes = fixes.count { it.options.isNotEmpty() && s.choice[it.songId] == null }
                        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                            Text(
                                "${fixes.size} songs to fix · $artistFixes new artists" +
                                    (if (disputes > 0) " · $disputes need your choice" else "") + ". Untick any mistakes.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { s.unchecked = emptySet() }) { Text("Select all") }
                                TextButton(onClick = { s.unchecked = fixes.map { it.songId }.toSet() }) { Text("Select none") }
                                TextButton(onClick = { s.fixes = null }) { Text("Discard") }
                            }
                        }
                        LazyColumn(modifier = Modifier.weight(1f)) {
                            items(fixes, key = { it.songId }) { f ->
                                val on = f.songId !in s.unchecked
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            s.unchecked = if (on) s.unchecked + f.songId else s.unchecked - f.songId
                                        }
                                        .padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(checked = on, onCheckedChange = {
                                        s.unchecked = if (on) s.unchecked + f.songId else s.unchecked - f.songId
                                    })
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "${f.oldArtist} — ${f.oldTitle}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            "${f.newArtist} — ${f.newTitle}", maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                                            color = if (f.artistChanged) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                        )
                                        val extra = listOfNotNull(
                                            if (f.verified) "✓ verified" else null,
                                            f.newAlbum?.let { "Album: $it" }, "via ${f.source}"
                                        ).joinToString(" · ")
                                        Text(extra, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (f.options.isNotEmpty()) {
                                            Text("Sources disagree. Who sings it?", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                f.options.forEach { o ->
                                                    androidx.compose.material3.FilterChip(
                                                        selected = s.choice[f.songId] == o,
                                                        onClick = {
                                                            s.choice = s.choice + (f.songId to o)
                                                            s.unchecked = s.unchecked - f.songId
                                                        },
                                                        label = { Text(o, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            var makeLists by remember { mutableStateOf(true) }
                            OptionRow("Then make artist playlists", "One playlist per singer with 2+ songs", makeLists) { makeLists = it }
                            Button(
                                enabled = picked.isNotEmpty(),
                                onClick = {
                                    val n = TagFixer.apply(ctx, app.library, picked)
                                    undoCount = n
                                    var msg = "Fixed $n songs. Undo is here if needed."
                                    if (makeLists) {
                                        val (c, u) = ArtistPlaylists.syncAll(ctx, app.library)
                                        msg += " Playlists: $c new, $u updated."
                                    }
                                    s.fixes = null
                                    s.note = msg
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Apply ${picked.size} changes") }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun OptionRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
