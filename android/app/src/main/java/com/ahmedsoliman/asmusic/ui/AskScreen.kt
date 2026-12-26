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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import com.ahmedsoliman.asmusic.core.Talk

/** "Ask Tarab": say or type anything about music, in Arabic or English. */
@Composable
fun AskScreen(app: AsMusicApp, onClose: () -> Unit) {
    LaunchedEffect(Unit) { AskTarab.load(app) }
    val chat by AskTarab.chat.collectAsState()
    val busy by AskTarab.busy.collectAsState()
    val meant by AskTarab.meant.collectAsState()
    var text by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(chat.size, busy != null) { if (chat.isNotEmpty()) list.animateScrollToItem(chat.size) }

    fun send(q: String) { if (q.isNotBlank() && busy == null) { AskTarab.ask(app, q); text = "" } }

    val mic = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { send(it) }
    }

    // "open the settings": the chat steps aside for the page
    val going by com.ahmedsoliman.asmusic.core.AppNav.go.collectAsState()
    LaunchedEffect(going) { if (going != null) onClose() }

    val talk by Talk.state.collectAsState()
    val heard by Talk.heard.collectAsState()
    val talkNote by Talk.note.collectAsState()
    val waiting by AskTarab.waiting.collectAsState()
    val options by AskTarab.options.collectAsState()
    val canUndo by AskTarab.canUndo.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Talk.finish() } }
    androidx.compose.runtime.DisposableEffect(talk != Talk.State.OFF) {
        view.keepScreenOn = talk != Talk.State.OFF
        onDispose { view.keepScreenOn = false }
    }
    var offerButton by remember { mutableStateOf(com.ahmedsoliman.asmusic.widget.TalkWidget.canAdd(ctx)) }
    // the microphone must not stay open behind another app
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { Talk.stop() }

    fun dictate() {
        runCatching {
            mic.launch(
                android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-EG")
            )
        }
    }
    val micPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { ok -> if (ok) Talk.start(app) else dictate() }
    fun talkNow() {
        val allowed = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        when {
            !Talk.available(ctx) -> dictate()
            allowed -> Talk.start(app)
            else -> micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
        }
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
                            "Control the whole app: play, download, playlists, sound, settings. You can ask for several things at once.",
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
                            Column {
                                Text(b, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (meant.isNotBlank()) Text("Understood: $meant", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (talkNote.isNotEmpty()) Text(
                talkNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            )
            if (talk != Talk.State.OFF) TalkBar(talk, heard)
            else LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (waiting.isNotEmpty()) items(listOf("Yes, delete", "No, leave it")) { a ->
                    Text(
                        a, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                        modifier = Modifier.bounceClick(enabled = busy == null) { send(com.ahmedsoliman.asmusic.core.tr(a)) }
                            .glass(CircleShape).padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
                if (canUndo && busy == null && waiting.isEmpty()) item(key = "undo") {
                    Text(
                        "Undo", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.bounceClick { send(com.ahmedsoliman.asmusic.core.tr("Undo")) }.glass(CircleShape).padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
                if (offerButton && waiting.isEmpty()) item(key = "button") {
                    Text(
                        "Put a talk button on the home screen", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.bounceClick { com.ahmedsoliman.asmusic.widget.TalkWidget.add(ctx); offerButton = false }
                            .glass(CircleShape).padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
                if (chat.isNotEmpty() && busy == null && waiting.isEmpty() && options.isEmpty()) item(key = "new") {
                    Text(
                        "New conversation", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.bounceClick { AskTarab.clear() }.glass(CircleShape).padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
                if (options.isNotEmpty()) items(options) { o ->
                    RawText(
                        o.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                        modifier = Modifier.bounceClick(enabled = busy == null) { send(o.label) }.glass(CircleShape).padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
                else items(IDEAS) { idea ->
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
                if (text.isBlank()) IconButton(onClick = { if (talk == Talk.State.OFF) talkNow() else Talk.stop() }) {
                    if (talk == Talk.State.OFF) Icon(AsIcons.Mic, contentDescription = "Speak", tint = MaterialTheme.colorScheme.primary)
                    else Icon(AsIcons.Close, contentDescription = "End the conversation", tint = MaterialTheme.colorScheme.primary)
                }
                else IconButton(onClick = { send(text) }, enabled = busy == null) {
                    Icon(AsIcons.Arrow, contentDescription = "Go", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

private val IDEAS = listOf(
    "Play something calm", "Something like this song", "What's playing?", "Make a playlist for the road",
    "Stop after half an hour", "Turn up the bass and repeat this song", "What is my taste?", "Download this song"
)

/** The conversation outside the app (TalkActivity): the last exchange and what it is doing, at the bottom of the screen. */
@Composable
fun TalkCard(app: AsMusicApp, onTalk: () -> Unit, onOpenApp: () -> Unit, onClose: () -> Unit) {
    val chat by AskTarab.chat.collectAsState()
    val waiting by AskTarab.waiting.collectAsState()
    val options by AskTarab.options.collectAsState()
    val state by Talk.state.collectAsState()
    val heard by Talk.heard.collectAsState()
    val note by Talk.note.collectAsState()
    // only what was said since the card opened
    val from = remember { chat.lastOrNull() }
    val fresh = chat.drop(chat.indexOfLast { it === from } + 1).takeLast(2)
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(state != Talk.State.OFF) {
        view.keepScreenOn = state != Talk.State.OFF
        onDispose { view.keepScreenOn = false }
    }
    Box(Modifier.fillMaxSize().clickable(onClick = onClose), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.navigationBarsPadding().padding(12.dp).widthIn(max = 520.dp).fillMaxWidth()
                .clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surface).clickable(enabled = false) {}
                .padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ask Tarab", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                Text(
                    "Open Tarab", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.bounceClick(onClick = onOpenApp).padding(10.dp)
                )
                IconButton(onClick = onClose) { Icon(AsIcons.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onSurface) }
            }
            fresh.forEach { m -> Box(Modifier.padding(horizontal = 16.dp)) { Bubble(app, m) } }
            if (note.isNotEmpty()) Text(
                note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            if (state != Talk.State.OFF) TalkBar(state, heard)
            if (options.isNotEmpty() && state == Talk.State.OFF) Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { o ->
                    RawText(
                        o.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.bounceClick { AskTarab.ask(app, o.label) }.glass(CircleShape).padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
            if (state == Talk.State.OFF) Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (if (waiting.isNotEmpty()) listOf("Yes, delete", "No, leave it") else listOf("Speak again")).forEach { a ->
                    Text(
                        a, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.bounceClick {
                            if (a == "Speak again") onTalk() else AskTarab.ask(app, com.ahmedsoliman.asmusic.core.tr(a))
                        }.glass(CircleShape).padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

/** What the conversation is doing, and the words as they are heard. Tap it to cut an answer short. */
@Composable
private fun TalkBar(state: Talk.State, heard: String) {
    val busy by AskTarab.busy.collectAsState()
    val meant by AskTarab.meant.collectAsState()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).bounceClick { Talk.interrupt() }.glass(RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state == Talk.State.THINKING) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        else Icon(if (state == Talk.State.LISTENING) AsIcons.Mic else AsIcons.Speaker, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(
                when (state) {
                    Talk.State.LISTENING -> "I'm listening. Tap when you finish, or say \"that's all\" to close"
                    Talk.State.THINKING -> busy ?: "Thinking…"
                    else -> "Tap to interrupt"
                },
                style = MaterialTheme.typography.labelLarge
            )
            if (state == Talk.State.THINKING && meant.isNotBlank()) Text("Understood: $meant", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (heard.isNotBlank()) RawText(heard, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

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
