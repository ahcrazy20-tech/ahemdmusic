package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.MixDeck
import com.ahmedsoliman.asmusic.core.ShareKit
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.SortMode
import com.ahmedsoliman.asmusic.core.Studio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What of the studio is on the screen; anything in the app may set it. */
sealed interface StudioPage {
    data object Home : StudioPage
    data class Sing(val song: Song) : StudioPage
    /** [sung] = make it of a recording instead of the song itself. */
    data class Video(val song: Song, val atMs: Long = -1, val sung: Studio.Sung? = null) : StudioPage
    data object Guess : StudioPage
    data object Hum : StudioPage
    data object Party : StudioPage
    /** [singer] = the song whose singer it should be, when that is already chosen. */
    data class Mash(val singer: Song? = null) : StudioPage
    /** Null = the song is picked on the page. */
    data class Mixer(val song: Song? = null) : StudioPage
    data class Clean(val song: Song? = null) : StudioPage
    data class Players(val song: Song? = null) : StudioPage
    data class Tale(val singer: String? = null) : StudioPage
}

object StudioStore {
    val open = MutableStateFlow<StudioPage?>(null)
}

/** The colours of the karaoke screen, which the whole studio shares. */
internal val StudioBack = Brush.verticalGradient(listOf(Color(0xFF1B0B2E), Color(0xFF3A0F4F), Color(0xFF0B0B14)))
internal val StudioPink = Color(0xFFFF7AD9)
internal val StudioGold = Color(0xFFFFE066)

@Composable
fun StudioHost(app: AsMusicApp) {
    val page by StudioStore.open.collectAsState()
    // the page you came from is where Back leads
    var home by remember { mutableStateOf(false) }
    val p = page ?: return
    LaunchedEffect(p) { if (p == StudioPage.Home) home = true }
    val back = { StudioStore.open.value = if (home && p != StudioPage.Home) StudioPage.Home else { home = false; null } }
    when (p) {
        StudioPage.Home -> StudioHome(app, back)
        is StudioPage.Sing -> SingScreen(app, p.song, back)
        is StudioPage.Video -> StoryScreen(app, p, back)
        StudioPage.Guess -> GuessScreen(app, back)
        StudioPage.Hum -> HumScreen(app, back)
        StudioPage.Party -> PartyScreen(app, back)
        is StudioPage.Mash -> MashScreen(app, p.singer, back)
        is StudioPage.Mixer -> BandScreen(app, p.song, back)
        is StudioPage.Clean -> CleanScreen(app, p.song, back)
        is StudioPage.Players -> PlayersScreen(app, p.song, back)
        is StudioPage.Tale -> TaleScreen(app, p.singer, back)
    }
}

@Composable
internal fun StudioFrame(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    FullDialog(onDismissRequest = onClose) {
        // white words on a dark stage, in the light theme too
        Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0B14), contentColor = Color.White) {
            Column(Modifier.fillMaxSize().background(StudioBack).statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(AsIcons.Down, "Close", tint = Color.White, modifier = Modifier.size(28.dp)) }
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = StudioPink)
                }
                content()
            }
        }
    }
}

@Composable
internal fun StudioCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Column(modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
internal fun StudioChip(label: String, on: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        Modifier.bounceClick(onClick = onClick).background(if (on) StudioPink else Color.White.copy(alpha = 0.12f), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val c = if (on) Color(0xFF1B0B2E) else Color.White
        if (icon != null) Icon(icon, null, tint = c, modifier = Modifier.size(18.dp))
        Text(label, color = c, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** How far a song is, with a way out. Used on the studio page and on the song's own page. */
@Composable
internal fun JobCard(j: Studio.Job) = StudioCard {
    RawText(j.song.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    val left = j.leftSec
    Text(
        when (j.step) {
            Studio.Step.WAITING -> "Waiting for its turn"
            Studio.Step.MODEL -> "Getting the voice model (30 MB, once only)"
            Studio.Step.CUTTING -> when {
                left < 0 || j.progress < 0.05f -> "Taking the singer out of the song…"
                left < 60 -> "Taking the singer out of the song… less than a minute left"
                else -> "Taking the singer out of the song… about ${left / 60 + 1} min left"
            }
        },
        color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall
    )
    if (j.step == Studio.Step.WAITING) LinearProgressIndicator(Modifier.fillMaxWidth(), color = StudioPink)
    else LinearProgressIndicator(progress = { j.progress }, modifier = Modifier.fillMaxWidth(), color = StudioPink)
    TextButton(onClick = { Studio.cancel(j.song.id) }) { Text("Cancel", color = StudioPink) }
}

@Composable
private fun StudioHome(app: AsMusicApp, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val songs by app.library.songs.collectAsState()
    val jobs by Studio.jobs.collectAsState()
    val ready by Studio.ready.collectAsState()
    val sung by Studio.sung.collectAsState()
    val problem by Studio.problem.collectAsState()
    var query by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var bytes by remember { mutableStateOf(0L) }
    var playing by remember { mutableStateOf<Studio.Sung?>(null) }
    var removing by remember { mutableStateOf<Studio.Sung?>(null) }
    LaunchedEffect(ready) { withContext(Dispatchers.IO) { Studio.load(); bytes = Studio.bytes() } }

    playing?.let { s ->
        val deck = remember(s) { app.player.pause(); MixDeck(app, s.file.path).also { it.mix.music = 1f; it.play() } }
        val over by deck.ended.collectAsState()
        val broken by deck.failed.collectAsState()
        DisposableEffect(deck) { onDispose { deck.close() } }
        LaunchedEffect(over, broken) { if (over || broken) playing = null }
    }
    removing?.let { s ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Delete this recording?") },
            text = { RawText(s.title) },
            confirmButton = { TextButton(onClick = { if (playing == s) playing = null; Studio.deleteSung(s); removing = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } }
        )
    }

    StudioFrame("Tarab studio", onClose) {
        val done = remember(ready, songs) { songs.filter { it.id in ready } }
        val rest = remember(ready, songs, query) { app.library.sorted(if (query.isBlank()) SortMode.MOST_PLAYED else SortMode.TITLE, query).filter { it.id !in ready }.take(60) }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(
                    "The singer's voice comes out of the song, on this phone. Then you sing in their place, get a score and share it.",
                    color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium
                )
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioChip("Instrument mixer", false, AsIcons.Tune) { StudioStore.open.value = StudioPage.Mixer() }
                    StudioChip("Chords and maqam", false, AsIcons.LibraryMusic) { StudioStore.open.value = StudioPage.Players() }
                    StudioChip("Bring old recordings back", false, AsIcons.Sparkles) { StudioStore.open.value = StudioPage.Clean() }
                    StudioChip("The story of a singer", false, AsIcons.Person) { StudioStore.open.value = StudioPage.Tale() }
                    StudioChip("Party DJ", false, AsIcons.Equalizer) { StudioStore.open.value = StudioPage.Party }
                    StudioChip("Hum it", false, AsIcons.Search) { StudioStore.open.value = StudioPage.Hum }
                    StudioChip("One singer, another music", false, AsIcons.Shuffle) { StudioStore.open.value = StudioPage.Mash() }
                    StudioChip("Guess the song", false, AsIcons.Sparkles) { StudioStore.open.value = StudioPage.Guess }
                    app.player.current.value?.takeIf { !it.id.startsWith("stream:") }?.let { s ->
                        StudioChip("Sing what's playing", false, AsIcons.Mic) { StudioStore.open.value = StudioPage.Sing(s) }
                    }
                }
            }
            problem?.let { p -> item { StudioCard { Text(p, color = StudioGold) } } }
            items(jobs, key = { "j" + it.song.id }) { JobCard(it) }
            if (sung.isNotEmpty()) item { Head("My recordings") }
            items(sung, key = { "r" + it.file.name }) { r ->
                StudioCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { playing = if (playing == r) null else r }) {
                            Icon(if (playing == r) AsIcons.Pause else AsIcons.Play, if (playing == r) "Pause" else "Play", tint = StudioPink, modifier = Modifier.size(32.dp))
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            RawText(r.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (r.score >= 0) Text("Score ${r.score}", color = StudioGold, style = MaterialTheme.typography.labelMedium)
                        }
                        IconButton(onClick = { scope.launch(Dispatchers.IO) { shareSung(app, r) } }) { Icon(AsIcons.Share, "Share", tint = Color.White) }
                        IconButton(onClick = {
                            playing = null
                            val s = app.library.song(r.songId) ?: Song(r.songId, r.title, r.artist, r.file.path)
                            StudioStore.open.value = StudioPage.Video(s, 0, r)
                        }) { Icon(AsIcons.Tv, "Status video", tint = Color.White) }
                        IconButton(onClick = { removing = r }) { Icon(AsIcons.Delete, "Delete", tint = Color.White.copy(alpha = 0.7f)) }
                    }
                }
            }
            if (done.isNotEmpty()) item { Head("Ready to sing") }
            items(done, key = { "d" + it.id }) { s ->
                StudioCard(Modifier.bounceClick { StudioStore.open.value = StudioPage.Sing(s) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SongArt(s, size = 48)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            RawText(s.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            RawText(s.artist, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                        IconButton(onClick = { scope.launch(Dispatchers.IO) { Studio.forget(s.id) } }) { Icon(AsIcons.Close, "Remove from the studio", tint = Color.White.copy(alpha = 0.6f)) }
                    }
                }
            }
            if (bytes > 0) item { Text("The studio uses ${bytes / 1_048_576} MB. Removing a song here leaves it in your library.", color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.labelMedium) }
            item { Head("Pick a song") }
            item {
                StudioSearch(query) { query = it }
            }
            if (rest.isEmpty()) item { Text("No songs here", color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(20.dp)) }
            items(rest, key = { "s" + it.id }) { s ->
                Row(Modifier.fillMaxWidth().bounceClick { StudioStore.open.value = StudioPage.Sing(s) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    SongArt(s, size = 44)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        RawText(s.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        RawText(s.artist, color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    Icon(AsIcons.Mic, null, tint = StudioPink, modifier = Modifier.size(22.dp))
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
internal fun Head(text: String) = Text(text, color = StudioPink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))

/** A copy under a name people understand goes to the share sheet. Blocking. */
internal fun shareSung(app: AsMusicApp, r: Studio.Sung) = runCatching {
    val f = java.io.File(ShareKit.shareDir(app), com.ahmedsoliman.asmusic.core.TitleCleaner.safeFileName(r.title) + ".m4a")
    r.file.copyTo(f, overwrite = true)
    ShareKit.shareFile(app, f, "audio/mp4")
}
