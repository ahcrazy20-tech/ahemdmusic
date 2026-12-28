package com.ahmedsoliman.asmusic.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Band
import com.ahmedsoliman.asmusic.core.BandDeck
import com.ahmedsoliman.asmusic.core.Bench
import com.ahmedsoliman.asmusic.core.Chords
import com.ahmedsoliman.asmusic.core.Maqam
import com.ahmedsoliman.asmusic.core.OldSound
import com.ahmedsoliman.asmusic.core.PlayAlong
import com.ahmedsoliman.asmusic.core.Revive
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.SortMode
import com.ahmedsoliman.asmusic.core.Story
import com.ahmedsoliman.asmusic.core.Tr
import com.ahmedsoliman.asmusic.core.formatTime
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * The pages of the studio whose work is done on the [Bench]: instruments apart, old recordings,
 * chords for players, and the story of a singer.
 */

private val soft = Color.White.copy(alpha = 0.7f)

/** What the bench is doing for [key], or why it couldn't; [idle] when it does nothing. */
@Composable
private fun BenchState(kind: Bench.Kind, key: String, idle: @Composable () -> Unit) {
    val jobs by Bench.jobs.collectAsState()
    val problem by Bench.problem.collectAsState()
    val j = jobs.firstOrNull { it.kind == kind && it.key == key }
    if (j == null) {
        problem?.takeIf { it.kind == kind && it.key == key }?.let { StudioCard { Text(it.text, color = StudioGold) } }
        idle()
        return
    }
    StudioCard {
        Text(j.text, color = Color.White, fontWeight = FontWeight.Bold)
        if (j.progress < 0) LinearProgressIndicator(Modifier.fillMaxWidth(), color = StudioPink)
        else LinearProgressIndicator(progress = { j.progress }, modifier = Modifier.fillMaxWidth(), color = StudioPink)
        if (j.leftSec >= 60) Text("About ${j.leftSec / 60 + 1} min left", color = soft, style = MaterialTheme.typography.bodySmall)
        Text("You can leave this page or lock the phone; it goes on by itself.", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { Bench.cancel(kind, key) }) { Text("Cancel", color = StudioPink) }
    }
}

/** A page about one song: first the song is picked, unless it is already known. */
@Composable
private fun SongPage(app: AsMusicApp, title: String, about: String, first: Song?, onClose: () -> Unit, content: @Composable (Song) -> Unit) {
    var song by remember(first?.id) { mutableStateOf(first) }
    StudioFrame(title, onClose) {
        val s = song
        if (s != null) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SongArt(s, size = 54)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        RawText(s.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        RawText(s.artist, color = soft, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    StudioChip("Another song", false) { song = null }
                }
                content(s)
                Spacer(Modifier.height(24.dp))
            }
            return@StudioFrame
        }
        val songs by app.library.songs.collectAsState()
        var query by remember { mutableStateOf("") }
        val now = app.player.current.collectAsState().value?.takeIf { !it.id.startsWith("stream:") }
        val list = remember(songs, query, now?.id) { (listOfNotNull(now.takeIf { query.isBlank() }) + app.library.sorted(if (query.isBlank()) SortMode.MOST_PLAYED else SortMode.TITLE, query)).distinctBy { it.id }.take(80) }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(about, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium) }
            item { StudioSearch(query) { query = it } }
            items(list, key = { it.id }) { PickRow(it, AsIcons.Chevron, StudioPink) { song = it } }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun DeckBar(deck: BandDeck) = Ltr {
    val playing by deck.playing.collectAsState()
    val position by deck.position.collectAsState()
    val duration by deck.duration.collectAsState()
    val most = duration.toFloat().coerceAtLeast(1f)
    var drag by remember { mutableStateOf<Float?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { deck.toggle() }, modifier = Modifier.size(60.dp)) { Icon(if (playing) AsIcons.Pause else AsIcons.Play, if (playing) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(46.dp)) }
        Slider(drag ?: position.toFloat().coerceIn(0f, most), { drag = it }, valueRange = 0f..most, onValueChangeFinished = { drag?.let { deck.seek(it.toLong()) }; drag = null }, colors = deckColors(), modifier = Modifier.weight(1f))
        RawText(formatTime(drag?.toLong() ?: position), color = soft, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun deckColors() = SliderDefaults.colors(thumbColor = StudioPink, activeTrackColor = StudioPink, inactiveTrackColor = Color.White.copy(alpha = 0.2f))

/** A deck for as long as the page shows these files; the music of the main player waits. */
@Composable
private fun rememberDeck(app: AsMusicApp, files: List<File>): BandDeck {
    val deck = remember(files) { app.player.pause(); BandDeck(app, files.map { it.path }) }
    DisposableEffect(deck) { onDispose { deck.close() } }
    return deck
}

// ------------------------------------------------------------------- instruments

private val PARTS = listOf("The singer", "Drums", "Bass", "The rest of the band")

@Composable
fun BandScreen(app: AsMusicApp, first: Song?, onClose: () -> Unit) =
    SongPage(app, "Instrument mixer", "The singer, the drums, the bass and the rest of the band, each with its own volume.", first, onClose) { s ->
        val version by Band.version.collectAsState()
        val files by produceState<Pair<String, List<File>?>?>(null, s.id, version) { value = s.id to withContext(Dispatchers.IO) { Band.of(s.id) } }
        val f = files?.takeIf { it.first == s.id } ?: return@SongPage
        if (f.second != null) BandDeckCard(app, s, f.second!!)
        else BenchState(Bench.Kind.BAND, s.id) {
            StudioCard {
                Text("The song is taken apart on this phone. It takes several minutes, once per song.", color = Color.White)
                GradientButton("Take the band apart", icon = AsIcons.Tune) { Band.split(s) }
            }
        }
    }

@Composable
private fun BandDeckCard(app: AsMusicApp, s: Song, files: List<File>) {
    val scope = rememberCoroutineScope()
    val deck = rememberDeck(app, files)
    LaunchedEffect(deck) { deck.play() }
    val broken by deck.failed.collectAsState()
    var levels by remember(s.id) { mutableStateOf(List(files.size) { 1f }) }
    var alone by remember(s.id) { mutableStateOf(-1) }
    var around by remember(s.id) { mutableStateOf(false) }
    var saving by remember { mutableFloatStateOf(-1f) }
    var note by remember(s.id) { mutableStateOf("") }
    val heard = levels.mapIndexed { i, l -> if (alone >= 0 && alone != i) 0f else l }
    LaunchedEffect(deck, heard, around) { heard.forEachIndexed { i, l -> deck.mix.level[i] = l }; deck.mix.around = around }

    if (broken) StudioCard { Text("That didn't work with this song", color = StudioGold) }
    StudioCard {
        DeckBar(deck)
        PARTS.forEachIndexed { i, name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, color = if (heard[i] > 0f) Color.White else Color.White.copy(alpha = 0.45f), modifier = Modifier.weight(1f))
                StudioChip("Only this", alone == i) { alone = if (alone == i) -1 else i }
            }
            Ltr { Slider(levels[i], { v -> levels = levels.toMutableList().also { it[i] = if (v < 0.04f) 0f else v } }, valueRange = 0f..1.5f, colors = deckColors(), modifier = Modifier.height(32.dp)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("The band around me", color = Color.White)
                Text("For headphones: the singer in front, the drums behind you", color = soft, style = MaterialTheme.typography.bodySmall)
            }
            Switch(around, { around = it })
        }
    }
    if (note.isNotEmpty()) Text(note, color = StudioGold)
    if (saving >= 0) LinearProgressIndicator(progress = { saving }, modifier = Modifier.fillMaxWidth(), color = StudioPink)
    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        GradientButton("Save it as a song", icon = AsIcons.Check) {
            saving = 0f; note = ""
            scope.launch {
                val ok = withContext(Dispatchers.IO) { Band.keep(s, files, heard.toFloatArray(), around, "My mix") { saving = it } }
                saving = -1f; note = if (ok != null) "Saved in your library" else "Couldn't save it"
            }
        }
        StudioChip("Remove from the studio", false) { deck.close(); scope.launch(Dispatchers.IO) { Band.forget(s.id) } }
    }
}

// ---------------------------------------------------------------- old recordings

@Composable
fun CleanScreen(app: AsMusicApp, first: Song?, onClose: () -> Unit) =
    SongPage(app, "Bring old recordings back", "Takes the hiss and the crackle out of old recordings. Your file stays as it is.", first, onClose) { s ->
        val version by Revive.version.collectAsState()
        val found by produceState<Pair<String, Revive.Done?>?>(null, s.id, version) { value = s.id to withContext(Dispatchers.IO) { Revive.of(s.id) } }
        val f = found?.takeIf { it.first == s.id } ?: return@SongPage
        var how by remember(s.id, f.second?.strength) { mutableStateOf(f.second?.strength ?: OldSound.Strength.NORMAL) }
        f.second?.let { CleanDeck(app, s, it) }
        BenchState(Bench.Kind.CLEAN, s.id) {
            StudioCard {
                Text("How strongly?", color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(OldSound.Strength.SOFT to "Gently", OldSound.Strength.NORMAL to "Normal", OldSound.Strength.STRONG to "Strongly").forEach { (k, l) -> StudioChip(l, how == k) { how = k } }
                }
                Text("Stronger takes more hiss away, but the music may sound a little duller.", color = soft, style = MaterialTheme.typography.bodySmall)
                if (f.second?.strength != how) GradientButton("Clean it", icon = AsIcons.Sparkles) { Revive.clean(s, how) }
            }
        }
    }

@Composable
private fun CleanDeck(app: AsMusicApp, s: Song, d: Revive.Done) {
    val scope = rememberCoroutineScope()
    val deck = rememberDeck(app, remember(s.id, d) { listOf(File(s.path), d.file) })
    LaunchedEffect(deck) { deck.play() }
    var cleaned by remember(d) { mutableStateOf(true) }
    var note by remember(d) { mutableStateOf("") }
    LaunchedEffect(deck, cleaned) { deck.mix.level[0] = if (cleaned) 0f else 1f; deck.mix.level[1] = if (cleaned) 1f else 0f }
    StudioCard {
        DeckBar(deck)
        Text("Switch while it plays and hear the difference:", color = soft, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioChip("Before", !cleaned) { cleaned = false }
            StudioChip("After", cleaned) { cleaned = true }
        }
        Text(
            when {
                d.clicks < 0.3f && d.noisy > 45f -> "This recording was already clean, so there is little to hear"
                d.clicks >= 0.3f -> "Hiss lowered, and about ${(d.clicks * 60).toInt()} crackles a minute mended"
                else -> "Hiss lowered; there were hardly any crackles"
            }, color = Color.White, style = MaterialTheme.typography.bodySmall
        )
    }
    if (note.isNotEmpty()) Text(note, color = StudioGold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        GradientButton("Save it as a song", icon = AsIcons.Check) { scope.launch { note = if (withContext(Dispatchers.IO) { Revive.keep(s) } != null) "Saved in your library" else "Couldn't save it" } }
        StudioChip("Remove from the studio", false) { deck.close(); scope.launch(Dispatchers.IO) { Revive.forget(s.id) } }
    }
}

// ----------------------------------------------------------------------- players

@Composable
fun PlayersScreen(app: AsMusicApp, first: Song?, onClose: () -> Unit) =
    SongPage(app, "Chords and maqam", "For whoever plays an instrument: the chords as the song goes, its maqam, and a key that suits you.", first, onClose) { s ->
        val version by PlayAlong.version.collectAsState()
        val sheet by produceState<Pair<String, PlayAlong.Sheet?>?>(null, s.id, version) { value = s.id to withContext(Dispatchers.IO) { PlayAlong.of(s.id) } }
        val f = sheet?.takeIf { it.first == s.id } ?: return@SongPage
        if (f.second != null) ChordSheet(app, s, f.second!!)
        else BenchState(Bench.Kind.CHORDS, s.id) {
            StudioCard {
                Text("Tarab listens to the whole song once. It takes about a minute.", color = Color.White)
                GradientButton("Find the chords", icon = AsIcons.Equalizer) { PlayAlong.listen(s) }
            }
        }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChordSheet(app: AsMusicApp, s: Song, sheet: PlayAlong.Sheet) {
    val current by app.player.current.collectAsState()
    val here = current?.id == s.id
    val playing by app.player.isPlaying.collectAsState()
    val speed by app.player.speed.collectAsState()
    val key = app.player.key.collectAsState().value.takeIf { here } ?: 0
    val smooth = rememberSmooth(app.player.position.collectAsState(), playing && here, speed)
    var plain by remember { mutableStateOf(true) }
    val chords = sheet.chords
    // looked up on every frame, but the page is only drawn again when the chord changes
    val at by remember(chords, here) { androidx.compose.runtime.derivedStateOf { if (here && chords.isNotEmpty()) Chords.at(chords, smooth.value.toLong()) else 0 } }

    if (chords.isEmpty()) StudioCard { Text("No chords could be heard in this song", color = StudioGold) }
    else StudioCard {
        val c = chords[at]; val next = chords.drop(at + 1).firstOrNull { it.root >= 0 }
        Ltr {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    RawText(Chords.name(c, key, plain), color = StudioGold, fontSize = 64.sp, fontWeight = FontWeight.Black, maxLines = 1)
                    RawText(Chords.arabic(c, key, plain), color = Color.White, style = MaterialTheme.typography.titleMedium)
                }
                if (next != null) Column(horizontalAlignment = Alignment.End) {
                    Text("Next", color = soft, style = MaterialTheme.typography.labelMedium)
                    RawText(Chords.name(next, key, plain), color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                }
            }
            val state = rememberLazyListState()
            LaunchedEffect(at) { state.animateScrollToItem((at - 1).coerceAtLeast(0)) }
            LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(chords) { i, x ->
                    // a chord that lasts longer is wider, so the row can be read like time
                    Box(
                        Modifier.width(((x.toMs - x.fromMs) / 28).coerceIn(44, 150).dp).height(48.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (i == at) StudioPink else Color.White.copy(alpha = 0.1f)).bounceClick { if (here) app.player.seekTo(x.fromMs.toLong()) },
                        contentAlignment = Alignment.Center
                    ) { RawText(Chords.name(x, key, plain), color = if (i == at) Color(0xFF1B0B2E) else Color.White, fontWeight = FontWeight.Bold, maxLines = 1) }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!here) StudioChip("Play the song", true, AsIcons.Play) { app.player.play(listOf(s), 0) }
            else StudioChip(if (playing) "Pause" else "Play", true, if (playing) AsIcons.Pause else AsIcons.Play) { app.player.toggle() }
            StudioChip("Simple chords", plain) { plain = !plain }
            if (here) listOf(0.75f, 1f).forEach { v -> StudioChip(if (v == 1f) "Normal speed" else "Slower", speed == v) { app.player.setSpeed(v) } }
        }
    }
    StudioCard {
        val m = sheet.maqam
        if (m != null) {
            Text("Maqam ${if (Tr.arabic) m.arabic else m.english}, from ${Chords.note(sheet.tonic + key, Tr.arabic)}", color = StudioGold, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (sheet.sure < 0.5f && sheet.other != null) Text("Not sure; it may be ${name(sheet.other)}", color = Color.White)
            Text(
                if (sheet.fromVoice) "Heard from the singer's voice alone" else "A guess from the whole sound. Take the singer out in the studio and look again for a better one.",
                color = soft, style = MaterialTheme.typography.bodySmall
            )
            if (!sheet.fromVoice) StudioChip("Listen again", false, AsIcons.Refresh) { PlayAlong.forget(s.id); PlayAlong.listen(s) }
        } else Text("No maqam could be made out", color = Color.White)
        if (sheet.bpm > 0) Text("${sheet.bpm} beats a minute", color = Color.White)
        Text(
            when {
                kotlin.math.abs(sheet.off) < 8 -> "In concert pitch: a tuned instrument fits"
                sheet.off > 0 -> "The recording is ${sheet.off} cents high: tune your instrument up by that much"
                else -> "The recording is ${-sheet.off} cents low: tune your instrument down by that much"
            }, color = Color.White, style = MaterialTheme.typography.bodySmall
        )
    }
    if (here) StudioCard {
        Text("Another key", color = Color.White, fontWeight = FontWeight.Bold)
        Text("The song itself moves, and the chords with it", color = soft, style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioChip("Lower", false, AsIcons.Down) { app.player.setKey(key - 1) }
            StudioChip(if (key == 0) "As recorded" else if (key > 0) "$key half steps up" else "${-key} half steps down", key == 0) { app.player.setKey(0) }
            StudioChip("Higher", false, AsIcons.Up) { app.player.setKey(key + 1) }
            val easy = remember(chords) { Chords.easier(chords) }
            if (easy != 0) StudioChip("Easiest on a guitar", key == easy) { app.player.setKey(if (key == easy) 0 else easy) }
        }
    }
}

private fun name(m: Maqam.Kind) = if (Tr.arabic) m.arabic else m.english

// ------------------------------------------------------------- story of a singer

@Composable
fun TaleScreen(app: AsMusicApp, first: String?, onClose: () -> Unit) {
    val songs by app.library.songs.collectAsState()
    val made by Story.made.collectAsState()
    val jobs by Bench.jobs.collectAsState()
    var singer by remember(first) { mutableStateOf(first) }
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Story.load() } }
    val here = remember(made, songs) { made.filter { m -> songs.any { it.id == m.id } } }
    val singers = remember(songs, query) { app.library.artists().filter { (n, c) -> c >= 2 && !n.startsWith("Unknown") && (query.isBlank() || n.contains(query.trim(), true)) }.sortedByDescending { it.second }.take(60) }
    // one that is being made is shown when the page is opened again
    val busy = jobs.firstOrNull { it.kind == Bench.Kind.STORY }?.key
    val who = singer ?: busy

    StudioFrame("The story of a singer", onClose) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text("An episode like on the radio: the life of a singer in a few minutes, with their songs from your phone in between. The facts come from Wikipedia.", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium) }
            if (who != null) item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RawText(who, color = StudioGold, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                    BenchState(Bench.Kind.STORY, who) {
                        val got = here.firstOrNull { it.singer == who }
                        if (got == null) GradientButton("Make the episode", icon = AsIcons.Sparkles) { Story.make(who) }
                        else StudioChip("Make it again", false, AsIcons.Refresh) { Story.make(who) }
                    }
                }
            }
            if (here.isNotEmpty()) item { Head("Your episodes") }
            items(here, key = { "e" + it.id }) { m ->
                val s = songs.firstOrNull { it.id == m.id } ?: return@items
                StudioCard(Modifier.bounceClick { open = if (open == m.id) null else m.id }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { app.player.play(listOf(s), 0) }) { Icon(AsIcons.Play, "Play", tint = StudioPink, modifier = Modifier.size(34.dp)) }
                        RawText(s.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                        Icon(if (open == m.id) AsIcons.Up else AsIcons.Down, null, tint = soft)
                    }
                    if (open == m.id) {
                        RawText(m.text, color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium)
                        StudioChip("Source: Wikipedia", false, AsIcons.Globe) { runCatching { app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(m.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                    }
                }
            }
            item { Head("Pick a singer") }
            item { StudioSearch(query) { query = it } }
            items(singers, key = { "a" + it.first }) { (n, c) ->
                Row(Modifier.fillMaxWidth().bounceClick { singer = n }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(AsIcons.Person, null, tint = StudioPink, modifier = Modifier.background(Color.White.copy(alpha = 0.1f), CircleShape).padding(8.dp))
                    RawText(n, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                    Text("$c songs", color = soft, style = MaterialTheme.typography.bodySmall)
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
