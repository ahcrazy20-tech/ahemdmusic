package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.AskTarab
import com.ahmedsoliman.asmusic.core.SearchResult

/** "Ask Tarab": say or type anything about music, in Arabic or English. */
@Composable
fun AskScreen(app: AsMusicApp, onClose: () -> Unit) {
    val chat by AskTarab.chat.collectAsState()
    val busy by AskTarab.busy.collectAsState()
    var text by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(chat.size, busy != null) { if (chat.isNotEmpty()) list.animateScrollToItem(chat.size) }

    fun send(q: String) { if (q.isNotBlank() && busy == null) { AskTarab.ask(app, q); text = "" } }

    val mic = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { send(it) }
    }

    FullSheet("Ask Tarab", onClose) {
        Column(Modifier.fillMaxSize().imePadding()) {
            LazyColumn(
                state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (chat.isEmpty()) item(key = "hello") {
                    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        GlowIcon(AsIcons.Sparkles)
                        Text("Ask for anything", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Play, download, make a playlist, stop after a while, or ask about a song.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp)
                        )
                    }
                }
                items(chat.size) { i -> Bubble(app, chat[i]) }
                busy?.let { b ->
                    item(key = "busy") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(b, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(IDEAS) { idea ->
                    Text(
                        idea, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.bounceClick(enabled = busy == null) { send(com.ahmedsoliman.asmusic.core.tr(idea)) }
                            .glass(CircleShape).padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    placeholder = { Text("Say or type…") },
                    shape = RoundedCornerShape(28.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send(text) }),
                    modifier = Modifier.weight(1f)
                )
                if (text.isBlank()) IconButton(onClick = {
                    runCatching {
                        mic.launch(
                            android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
                                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-EG")
                        )
                    }
                }) { Icon(AsIcons.Mic, contentDescription = "Speak", tint = MaterialTheme.colorScheme.primary) }
                else IconButton(onClick = { send(text) }, enabled = busy == null) {
                    Icon(AsIcons.Arrow, contentDescription = "Go", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

private val IDEAS = listOf(
    "Play something calm", "Something like this song", "What's playing?", "Make a playlist for the road",
    "Stop after half an hour", "What is my taste?", "Download this song"
)

@Composable
private fun Bubble(app: AsMusicApp, m: AskTarab.Msg) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 320.dp)
                .then(
                    if (m.mine) Modifier.clip(RoundedCornerShape(20.dp)).background(brandBrush())
                    else Modifier.glass(RoundedCornerShape(20.dp))
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (m.mine) RawText(m.text, color = Color.White, fontWeight = FontWeight.Medium) else Text(m.text)
            m.songs.forEachIndexed { i, r ->
                SongLine(r, r.artist, onDownload = if (r.vid.isBlank() && r.directUrl == null) null else ({ app.downloads.enqueue(r) })) {
                    AskTarab.play(app, m, i)
                }
            }
            m.local.forEach { s ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { app.player.playSong(s, m.local) }.padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SongArt(song = s, size = 38, rounded = 10)
                    Column(Modifier.weight(1f)) {
                        RawText(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                        RawText(s.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun SongLine(r: SearchResult, sub: String, onDownload: (() -> Unit)?, onPlay: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onPlay).padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(AsIcons.Play, contentDescription = "Play", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            RawText(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            RawText(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
        }
        if (onDownload != null) IconButton(onClick = onDownload, modifier = Modifier.size(34.dp)) {
            Icon(AsIcons.Download, contentDescription = "Download", modifier = Modifier.size(18.dp))
        }
    }
}
