package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.MixDeck
import com.ahmedsoliman.asmusic.core.Party
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.SortMode
import com.ahmedsoliman.asmusic.core.Studio
import com.ahmedsoliman.asmusic.core.formatTime
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.mutableFloatStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pick songs, or let Tarab pick, and get one long mix that never stops. */
@Composable
fun PartyScreen(app: AsMusicApp, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val songs by app.library.songs.collectAsState()
    val work by Party.work.collectAsState()
    val problem by Party.problem.collectAsState()
    val made by Party.made.collectAsState()
    val skipped by Party.skipped.collectAsState()
    var picked by remember { mutableStateOf<List<Song>>(emptyList()) }
    var seconds by remember { mutableStateOf(60) }
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Party.load() } }
    // a party that was just finished shows its songs
    LaunchedEffect(made.firstOrNull()?.id) { made.firstOrNull()?.let { if (System.currentTimeMillis() - it.at < 60_000) open = it.id } }

    StudioFrame("Party DJ", onClose) {
        val here = remember(made, songs) { made.filter { m -> songs.any { it.id == m.id } } }
        val list = remember(songs, query) { app.library.sorted(if (query.isBlank()) SortMode.MOST_PLAYED else SortMode.TITLE, query).filter { !Party.mine(it.id) }.take(80) }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(
                    "Your songs become one long party: each one comes in on the beat of the one before, without a gap. Saved in your library, for the car or the speaker.",
                    color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium
                )
            }
            item { StudioChip("One singer over another song's music", false, AsIcons.Mic) { StudioStore.open.value = StudioPage.Mash() } }
            val w = work
            if (w != null) item { PartyWork(w) }
            else item {
                StudioCard {
                    Text("How long is each song heard?", color = Color.White, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(40 to "Short", 60 to "Medium", 110 to "Long").forEach { (s, l) -> StudioChip(l, seconds == s) { seconds = s } }
                    }
                    if (picked.isEmpty()) {
                        GradientButton("Surprise me with a party", icon = AsIcons.Sparkles) { scope.launch { picked = withContext(Dispatchers.IO) { Party.pick(12) } } }
                        Text("or pick the songs yourself below", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("${picked.size} songs picked", color = StudioGold, fontWeight = FontWeight.Bold)
                        picked.forEach { s ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RawText("${s.title} · ${s.artist}", color = Color.White, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                IconButton(onClick = { picked = picked - s }, modifier = Modifier.size(32.dp)) { Icon(AsIcons.Close, "Remove", tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(18.dp)) }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            GradientButton("Make the party", icon = AsIcons.Sparkles) {
                                if (picked.size >= 2 && Party.make(picked, seconds)) picked = emptyList()
                            }
                            StudioChip("Clear", false) { picked = emptyList() }
                        }
                        if (picked.size == 1) Text("Pick at least two songs", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            problem?.let { p -> item { StudioCard { Text(p, color = StudioGold) } } }
            if (w == null && skipped.isNotEmpty()) item {
                StudioCard { Text("Left out, because they have no steady beat:", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall); RawText(skipped.joinToString(" · "), color = Color.White, style = MaterialTheme.typography.bodySmall) }
            }
            if (here.isNotEmpty()) item { Head("Your parties") }
            items(here, key = { "p" + it.id }) { m ->
                val s = songs.firstOrNull { it.id == m.id } ?: return@items
                StudioCard(Modifier.bounceClick { open = if (open == m.id) null else m.id }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { app.player.play(listOf(s), 0) }) { Icon(AsIcons.Play, "Play", tint = StudioPink, modifier = Modifier.size(34.dp)) }
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            RawText(s.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${m.rows.size} songs", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(if (open == m.id) AsIcons.Up else AsIcons.Down, null, tint = Color.White.copy(alpha = 0.6f))
                    }
                    if (open == m.id) m.rows.forEach { r ->
                        Row(Modifier.fillMaxWidth().bounceClick { app.player.play(listOf(s), 0); app.player.seekTo(r.atMs) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RawText(formatTime(r.atMs), color = StudioGold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 10.dp))
                            RawText("${r.title} · ${r.artist}", color = Color.White, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (w == null) {
                item { Head("Pick the songs") }
                item { StudioSearch(query) { query = it } }
                items(list, key = { "s" + it.id }) { s ->
                    val on = s in picked
                    PickRow(s, if (on) AsIcons.Check else AsIcons.Add, if (on) StudioGold else StudioPink) { picked = if (on) picked - s else if (picked.size < 30) picked + s else picked }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
internal fun StudioSearch(query: String, set: (String) -> Unit) = OutlinedTextField(
    query, set, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(18.dp),
    placeholder = { Text("Search your songs", color = Color.White.copy(alpha = 0.6f)) },
    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = StudioPink,
        focusedBorderColor = StudioPink, unfocusedBorderColor = Color.White.copy(alpha = 0.3f)
    )
)

@Composable
internal fun PickRow(s: Song, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, tap: () -> Unit) =
    Row(Modifier.fillMaxWidth().bounceClick(onClick = tap).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        SongArt(s, size = 44)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            RawText(s.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            RawText(s.artist, color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
    }

@Composable
private fun PartyWork(w: Party.Work) = StudioCard {
    Text(
        when (w.step) {
            Party.Step.MODEL -> "Getting the beat listener (10 MB, once only)"
            Party.Step.LISTENING -> "Listening for the beat"
            Party.Step.MIXING -> if (w.mash) "Putting the singer on the other music" else "Mixing your party"
        }, color = Color.White, fontWeight = FontWeight.Bold
    )
    if (w.title.isNotEmpty()) RawText(w.title, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    LinearProgressIndicator(progress = { w.progress }, modifier = Modifier.fillMaxWidth(), color = StudioPink)
    Text("You can leave this page or lock the phone; it goes on by itself.", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
    StudioChip("Cancel", false) { Party.cancel() }
}

/** The singer of one song over the music of another, both cut apart by the studio. */
@Composable
fun MashScreen(app: AsMusicApp, first: Song?, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val songs by app.library.songs.collectAsState()
    val ready by Studio.ready.collectAsState()
    val jobs by Studio.jobs.collectAsState()
    val cutProblem by Studio.problem.collectAsState()
    val work by Party.work.collectAsState()
    val problem by Party.problem.collectAsState()
    val mash by Party.mash.collectAsState()
    var a by remember { mutableStateOf(first ?: mash?.a) }
    var b by remember { mutableStateOf(if (first == null) mash?.b else null) }
    var query by remember { mutableStateOf("") }
    var tried by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Studio.load(); Party.load() } }
    val x = a; val y = b; val m = mash?.takeIf { it.a.id == x?.id && it.b.id == y?.id }
    // as soon as both are cut apart they are laid on each other
    LaunchedEffect(x?.id, y?.id, ready, work == null) {
        if (x != null && y != null && x.id in ready && y.id in ready && m == null && work == null && tried != x.id to y.id) {
            if (Party.over(x, y, null, 0)) tried = x.id to y.id
        }
    }

    StudioFrame("One singer, another music", onClose) {
        if (x != null && y != null) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StudioCard {
                Chosen("The singer from", x) { a = null }
                Chosen("The music from", y) { b = null }
                StudioChip("Swap them", false, AsIcons.Repeat) { a = y; b = x }
            }
            val missing = listOf(x, y).filter { it.id !in ready }
            val running = jobs.filter { it.song.id == x.id || it.song.id == y.id }
            when {
                running.isNotEmpty() -> running.forEach { JobCard(it) }
                missing.isNotEmpty() -> StudioCard {
                    Text("First the singer has to come out of the song. It takes a few minutes, once per song.", color = Color.White)
                    cutProblem?.let { Text(it, color = StudioGold) }
                    GradientButton("Separate the voice", icon = AsIcons.Mic) { missing.forEach { Studio.prepare(it) } }
                }
            }
            work?.let { PartyWork(it) }
            if (work == null) problem?.let { StudioCard { Text(it, color = StudioGold) } }
            if (m != null) MashDeck(app, m, work == null) { key, later -> Party.over(x, y, key, later) }
            Spacer(Modifier.height(24.dp))
        } else {
            val list = remember(songs, query, ready, x) {
                val s = app.library.sorted(if (query.isBlank()) SortMode.MOST_PLAYED else SortMode.TITLE, query).filter { it.id != x?.id && !Party.mine(it.id) }
                (s.filter { it.id in ready } + s.filter { it.id !in ready }).take(80)
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text("The voice of one singer over the music of another song, on the same beat and in the same key.", color = Color.White.copy(alpha = 0.8f)) }
                if (x != null) item { StudioCard { Chosen("The singer from", x) { a = null } } }
                if (y != null) item { StudioCard { Chosen("The music from", y) { b = null } } }
                item { Head(if (x == null) "Whose voice do you want?" else "Over which song's music?") }
                item { StudioSearch(query) { query = it } }
                items(list, key = { it.id }) { s ->
                    PickRow(s, if (s.id in ready) AsIcons.Check else AsIcons.Add, if (s.id in ready) StudioGold else StudioPink) { if (x == null) a = s else b = s; query = "" }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun Chosen(label: String, s: Song, change: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    SongArt(s, size = 46)
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
        Text(label, color = StudioPink, style = MaterialTheme.typography.labelMedium)
        RawText(s.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        RawText(s.artist, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
    IconButton(onClick = change) { Icon(AsIcons.Edit, "Change", tint = Color.White.copy(alpha = 0.7f)) }
}

@Composable
private fun MashDeck(app: AsMusicApp, m: Party.Mash, free: Boolean, again: (Int, Int) -> Unit) {
    val scope = rememberCoroutineScope()
    val deck = remember(m) { app.player.pause(); MixDeck(app, m.music.path, m.voice.path).also { it.play() } }
    DisposableEffect(deck) { onDispose { deck.close() } }
    val playing by deck.playing.collectAsState()
    val position by deck.position.collectAsState()
    val duration by deck.duration.collectAsState()
    var voice by remember(m.a.id, m.b.id) { mutableFloatStateOf(m.level) }
    var music by remember(m.a.id, m.b.id) { mutableFloatStateOf(0.8f) }
    var saving by remember { mutableFloatStateOf(-1f) }
    var note by remember(m) { mutableStateOf("") }
    LaunchedEffect(deck, voice, music) { deck.mix.guide = voice; deck.mix.music = music }
    val colors = SliderDefaults.colors(thumbColor = StudioPink, activeTrackColor = StudioPink, inactiveTrackColor = Color.White.copy(alpha = 0.2f))

    if (m.speed !in 0.87..1.15) Text("These two songs are far apart in speed, so the voice may sound hurried or stretched", color = StudioGold, style = MaterialTheme.typography.bodySmall)
    StudioCard {
        Ltr {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { deck.toggle() }, modifier = Modifier.size(60.dp)) { Icon(if (playing) AsIcons.Pause else AsIcons.Play, if (playing) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(46.dp)) }
                var drag by remember { mutableStateOf<Float?>(null) }
                Slider(
                    drag ?: position.toFloat().coerceIn(0f, duration.toFloat().coerceAtLeast(1f)), { drag = it }, valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
                    onValueChangeFinished = { drag?.let { deck.seek(it.toLong()) }; drag = null }, colors = colors, modifier = Modifier.weight(1f)
                )
                RawText(formatTime(position), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp))
            }
        }
        Text("The singer", color = Color.White, style = MaterialTheme.typography.bodySmall)
        Ltr { Slider(voice, { voice = it }, valueRange = 0f..2f, colors = colors, modifier = Modifier.height(32.dp)) }
        Text("Music", color = Color.White, style = MaterialTheme.typography.bodySmall)
        Ltr { Slider(music, { music = it }, valueRange = 0f..1.2f, colors = colors, modifier = Modifier.height(32.dp)) }
    }
    if (free) StudioCard {
        Text("If it doesn't sit right, move the singer:", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioChip("Higher", false, AsIcons.Up) { again(m.key + 100, m.later) }
            StudioChip("Lower", false, AsIcons.Down) { again(m.key - 100, m.later) }
            StudioChip("A bar earlier", false) { again(m.key, m.later - 1) }
            StudioChip("A bar later", false) { again(m.key, m.later + 1) }
        }
    }
    if (note.isNotEmpty()) Text(note, color = StudioGold)
    if (saving >= 0) LinearProgressIndicator(progress = { saving }, modifier = Modifier.fillMaxWidth(), color = StudioPink)
    else GradientButton("Save it as a song", icon = AsIcons.Check) {
        saving = 0f; note = ""
        scope.launch {
            val ok = withContext(Dispatchers.IO) { Party.keep(m, voice, music) { saving = it } }
            saving = -1f; note = if (ok) "Saved in your library" else "Couldn't save it"
        }
    }
}
