package com.ahmedsoliman.asmusic.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Lyrics
import com.ahmedsoliman.asmusic.core.Melody
import com.ahmedsoliman.asmusic.core.MixDeck
import com.ahmedsoliman.asmusic.core.PitchEar
import com.ahmedsoliman.asmusic.core.SingScore
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.Studio
import com.ahmedsoliman.asmusic.core.Take
import com.ahmedsoliman.asmusic.core.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One song in the studio: separate it, turn the singer up or down, sing instead of them, hear the result. */
@Composable
fun SingScreen(app: AsMusicApp, song: Song, onClose: () -> Unit) {
    val ready by Studio.ready.collectAsState()
    var stems by remember(song.id) { mutableStateOf<Studio.Stems?>(null) }
    var looked by remember(song.id) { mutableStateOf(false) }
    LaunchedEffect(song.id, ready) { stems = withContext(Dispatchers.IO) { Studio.stems(song.id) }; looked = true }
    StudioFrame("Sing it", onClose) {
        val s = stems
        if (s != null) Stage(app, song, s) else if (looked) Prepare(song)
    }
}

@Composable
private fun Prepare(song: Song) {
    val jobs by Studio.jobs.collectAsState()
    val problem by Studio.problem.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SongArt(song, size = 220, rounded = 28)
        RawText(song.title, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2)
        RawText(song.artist, color = Color.White.copy(alpha = 0.7f))
        val job = jobs.firstOrNull { it.song.id == song.id }
        if (job != null) {
            JobCard(job)
            Text("You can leave this page or lock the phone; it goes on by itself.", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        } else {
            StudioCard {
                Text("Tarab listens to the whole song and splits it in two: the singer alone, and the music alone.", color = Color.White)
                Text("It happens on this phone and takes a few minutes, once per song.", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
            }
            problem?.let { Text(it, color = StudioGold, textAlign = TextAlign.Center) }
            GradientButton("Separate the voice", icon = AsIcons.Mic) { Studio.prepare(song) }
        }
    }
}

private enum class Act { MIX, COUNT, SING, JUDGE, RESULT }

@Composable
private fun Stage(app: AsMusicApp, song: Song, stems: Studio.Stems) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val deck = remember(song.id) { app.player.pause(); MixDeck(app, stems.music.path, stems.voice.path).also { it.mix.music = 1f; it.mix.guide = 0f } }
    DisposableEffect(deck) { onDispose { deck.close() } }
    val view = LocalView.current
    DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }

    val playing by deck.playing.collectAsState()
    val positionState = deck.position.collectAsState()
    val duration by deck.duration.collectAsState()
    val over by deck.ended.collectAsState()
    val broken by deck.failed.collectAsState()
    var act by remember { mutableStateOf(Act.MIX) }
    var count by remember { mutableIntStateOf(3) }
    var take by remember { mutableStateOf<Take?>(null) }
    var result by remember { mutableStateOf<SingScore.Result?>(null) }
    var saved by remember { mutableStateOf<Studio.Sung?>(null) }
    var saving by remember { mutableFloatStateOf(-1f) }
    var note by remember { mutableStateOf("") }
    var guide by remember { mutableFloatStateOf(0f) }
    var music by remember { mutableFloatStateOf(1f) }
    var mine by remember { mutableFloatStateOf(1f) }
    var echo by remember { mutableFloatStateOf(0.35f) }
    var nudge by remember { mutableFloatStateOf(0f) }
    var headphones by remember { mutableStateOf(true) }
    LaunchedEffect(guide, music, mine, echo, nudge) { deck.mix.guide = guide; deck.mix.music = music; deck.mix.voice = mine; deck.mix.echo = echo; deck.nudge = nudge.toInt() }
    LaunchedEffect(act) { headphones = MixDeck.headphones(app) }

    var lines by remember(song.id) { mutableStateOf<List<Lyrics.Line>?>(null) }
    LaunchedEffect(song.id, duration) {
        if (lines.isNullOrEmpty() && duration > 0) lines = withContext(Dispatchers.IO) { runCatching { Lyrics.fetch(song, duration) }.getOrNull() } ?: emptyList()
    }

    rememberWordTimes(song, lines) { lines = it }
    val smooth = rememberSmooth(positionState, playing)

    fun begin() {
        // "Again" sings the same part; otherwise from the start, unless they moved to a later place themselves
        val from = take?.takeIf { act == Act.RESULT }?.let { it.from * 1000 / 44_100 } ?: if (over || positionState.value < 3000) 0L else positionState.value
        note = ""; take = null; result = null; saved = null; deck.take = null; nudge = 0f
        deck.pause()
        act = Act.COUNT
        scope.launch {
            for (i in 3 downTo 1) { count = i; delay(700) }
            if (withContext(Dispatchers.IO) { deck.record(from) }) act = Act.SING
            else { act = Act.MIX; note = "The microphone is busy or not allowed" }
        }
    }
    fun finish() {
        if (act != Act.SING) return
        act = Act.JUDGE
        scope.launch {
            val r = withContext(Dispatchers.Default) {
                val t = deck.finishRecording() ?: return@withContext null
                deck.take = t
                val first = Math.floorDiv(t.start, 1024L).toInt()
                val notes = if (first < 0) t.notes.copyOfRange(minOf(-first, t.notes.size), t.notes.size) else t.notes
                t to SingScore.judge(stems.melody, notes, maxOf(0, first), frames(lines, duration))
            }
            if (r == null) { act = Act.MIX; note = "Nothing was recorded" }
            else {
                take = r.first; result = r.second
                guide = 0f; music = 0.85f
                // what the ears were late, the recording is too: this puts it back in time
                nudge = -r.second.lateMs.toFloat().coerceIn(0f, 400f)
                deck.seek(r.first.from * 1000 / 44_100)
                act = Act.RESULT
            }
        }
    }
    LaunchedEffect(over) { if (over && act == Act.SING) finish() }
    LaunchedEffect(broken) { if (broken) { if (act == Act.SING) finish(); note = "This song can't be played here" } }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin() else note = "Tarab needs the microphone to hear you"
    }
    val start = {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
        else ask.launch(Manifest.permission.RECORD_AUDIO)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SongArt(song, size = 44)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                RawText(song.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                RawText(song.artist, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            if (act == Act.SING) LiveScore(deck, stems.melody, positionState)
        }
        if (act == Act.RESULT) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                result?.let { Verdict(it, lines) }
                StudioCard {
                    Level("My voice", mine, 0f..2f) { mine = it }
                    Level("Music", music, 0f..1.2f) { music = it }
                    Level("The singer with me", guide, 0f..1f) { guide = it }
                    Level("Echo", echo, 0f..1f) { echo = it }
                    Level("My voice earlier or later", nudge, -500f..500f) { nudge = it }
                }
            }
        } else {
            Spacer(Modifier.height(10.dp))
            Lane(stems.melody, deck, positionState, act == Act.SING, Modifier.fillMaxWidth().height(150.dp))
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (act) {
                    Act.COUNT -> RawText("$count", color = StudioGold, fontSize = 120.sp, fontWeight = FontWeight.Black)
                    Act.JUDGE -> Text("Listening to you…", color = Color.White, style = MaterialTheme.typography.titleLarge)
                    else -> Words(lines, smooth) { if (act == Act.MIX) deck.seek(it) }
                }
            }
            if (act == Act.MIX) WordTimesLine(song, lines, StudioGold)
            if (act == Act.MIX) StudioCard {
                Level("The singer", guide, 0f..1f) { guide = it }
                Level("Music", music, 0f..1f) { music = it }
            }
        }
        if (!headphones && act == Act.MIX) Text("Put on headphones, or the microphone records the music too", color = StudioGold, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        if (note.isNotEmpty()) Text(note, color = StudioGold, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))

        if (act == Act.MIX || act == Act.RESULT) {
            Ltr {
                val from = take?.takeIf { act == Act.RESULT }?.let { it.from * 1000 / 44_100 } ?: 0L
                val to = (take?.takeIf { act == Act.RESULT }?.let { it.to * 1000 / 44_100 } ?: duration).coerceAtLeast(from + 1)
                // the recording may stop long before the song does
                LaunchedEffect(act, to) { if (act == Act.RESULT) deck.position.collect { if (it >= to && deck.playing.value) { deck.pause(); deck.seek(from) } } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { deck.toggle() }, modifier = Modifier.size(64.dp)) {
                        Icon(if (playing) AsIcons.Pause else AsIcons.Play, if (playing) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(48.dp))
                    }
                    var drag by remember { mutableStateOf<Float?>(null) }
                    Slider(
                        value = drag ?: positionState.value.toFloat().coerceIn(from.toFloat(), to.toFloat()), valueRange = from.toFloat()..to.toFloat(),
                        onValueChange = { drag = it }, onValueChangeFinished = { drag?.let { deck.seek(it.toLong()) }; drag = null },
                        colors = sliderColors(), modifier = Modifier.weight(1f)
                    )
                    RawText(formatTime(positionState.value), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            when (act) {
                Act.MIX -> {
                    GradientButton("Sing and record", icon = AsIcons.Mic) { start() }
                    StudioChip("Save music only", false, AsIcons.Download) {
                        scope.launch { note = if (withContext(Dispatchers.IO) { Studio.saveMusicOnly(song) }) "The song without its singer is in your library" else "Couldn't save it" }
                    }
                }
                Act.SING -> GradientButton("I'm done", icon = AsIcons.Check) { finish() }
                Act.RESULT -> {
                    val t = take; val s = saved
                    if (saving >= 0) Column(Modifier.weight(1f)) {
                        Text("Mixing your voice with the music…", color = Color.White, style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { saving }, modifier = Modifier.fillMaxWidth(), color = StudioPink)
                    } else {
                        StudioChip("Again", false, AsIcons.Refresh) { start() }
                        if (s == null) GradientButton("Save", icon = AsIcons.Check) {
                            if (t != null) {
                                deck.pause(); saving = 0f; note = ""
                                scope.launch {
                                    saved = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val f = Studio.newSungFile()
                                            deck.render(f, t) { saving = it }
                                            Studio.Sung(f, song.title, song.artist, song.id, result?.score ?: -1, System.currentTimeMillis(), t.from * 1000 / 44_100).also { Studio.addSung(it) }
                                        }.onFailure { com.ahmedsoliman.asmusic.core.CrashLog.note("studio render: ${it.javaClass.simpleName} ${it.message}") }.getOrNull()
                                    }
                                    saving = -1f
                                    note = if (saved != null) "Saved in your recordings" else "Couldn't save it"
                                }
                            }
                        } else {
                            StudioChip("Share", true, AsIcons.Share) { scope.launch(Dispatchers.IO) { shareSung(app, s) } }
                            StudioChip("Status video", false, AsIcons.Tv) { StudioStore.open.value = StudioPage.Video(song, 0, s) }
                        }
                    }
                }
                else -> Spacer(Modifier.height(44.dp))
            }
        }
    }
}

private fun frames(lines: List<Lyrics.Line>?, duration: Long): List<IntRange> {
    val t = lines.orEmpty()
    return t.indices.map { i ->
        if (t[i].atMs < 0) IntRange.EMPTY
        else Melody.frameAt(t[i].atMs)..Melody.frameAt(minOf(t.getOrNull(i + 1)?.atMs?.takeIf { it > 0 } ?: duration, t[i].atMs + 12_000))
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(thumbColor = StudioPink, activeTrackColor = StudioPink, inactiveTrackColor = Color.White.copy(alpha = 0.2f))

@Composable
private fun Level(label: String, value: Float, range: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(118.dp))
        Ltr { Slider(value, set, valueRange = range, colors = sliderColors(), modifier = Modifier.weight(1f).height(36.dp)) }
    }
}

@Composable
private fun LiveScore(deck: MixDeck, ref: ShortArray, position: State<Long>) {
    // counted as it goes, every note once; the final verdict is more careful
    val sum = remember(deck) { floatArrayOf(0f, 0f) }
    var last by remember(deck) { mutableIntStateOf(-1) }
    var shown by remember { mutableIntStateOf(0) }
    LaunchedEffect(deck) {
        while (true) {
            val now = Melody.frameAt(position.value) - 14
            if (last < 0 || now < last) last = now
            while (last < now) {
                val r = ref.getOrElse(last) { 0 }
                if (r > 0) { val s = deck.sungAt(last); if (s >= 0) { sum[1] += 1f; sum[0] += (0..8).maxOf { SingScore.points(ref, last, deck.sungAt(last + it).coerceAtLeast(0), 1) } } }
                last++
            }
            shown = if (sum[1] < 20) 0 else (sum[0] / sum[1] * 100).toInt()
            delay(250)
        }
    }
    RawText("$shown", color = StudioGold, fontSize = 34.sp, fontWeight = FontWeight.Black)
}

/** The tune as a moving ribbon; the glowing dot is the voice in the microphone. */
@Composable
private fun Lane(ref: ShortArray, deck: MixDeck, position: State<Long>, live: Boolean, modifier: Modifier) {
    val range = remember(ref) {
        val v = ref.filter { it > 0 }.sorted()
        if (v.isEmpty()) 1000f to 2400f else {
            val lo = v[v.size / 20].toFloat() - 150; val hi = v[v.size * 19 / 20].toFloat() + 150
            if (hi - lo < 900) (lo + hi) / 2 - 450 to (lo + hi) / 2 + 450 else lo to hi
        }
    }
    Ltr {
        Canvas(modifier.background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(22.dp)).padding(vertical = 10.dp)) {
            val exact = position.value / PitchEar.HOP_MS
            val now = exact.toInt()
            val step = size.width / 190f
            val nowX = size.width * 0.3f
            fun y(c: Int) = size.height * (1f - ((c - range.first) / (range.second - range.first)).coerceIn(0f, 1f))
            for (f in now - 60..now + 135) {
                val c = ref.getOrElse(f) { 0 }.toInt()
                if (c <= 0) continue
                val x = nowX + (f - exact) * step
                drawRoundRect(if (f <= now) StudioPink.copy(alpha = 0.55f) else StudioPink, Offset(x, y(c) - 5.dp.toPx()), Size(step + 1.5f, 10.dp.toPx()), CornerRadius(4f, 4f))
            }
            drawLine(Color.White.copy(alpha = 0.35f), Offset(nowX, 0f), Offset(nowX, size.height), 2f)
            if (live) {
                var newest: Offset? = null
                for (f in now - 60..now) {
                    val s = deck.sungAt(f)
                    if (s <= 0) continue
                    val near = (f downTo f - 40).firstNotNullOfOrNull { ref.getOrNull(it)?.toInt()?.takeIf { r -> r > 0 } } ?: ((range.first + range.second) / 2).toInt()
                    val good = SingScore.points(ref, f, s, 6)
                    val at = Offset(nowX + (f - exact) * step, y(Melody.beside(s, near)))
                    drawCircle(if (good > 0.5f) Color(0xFF7CFFB2) else Color(0xFFFFB26B), 3.dp.toPx(), at)
                    newest = at
                }
                newest?.let { drawCircle(Color.White.copy(alpha = 0.25f), 12.dp.toPx(), it); drawCircle(Color.White, 5.dp.toPx(), it) }
            }
        }
    }
}

@Composable
private fun Words(lines: List<Lyrics.Line>?, position: State<Long>, jump: (Long) -> Unit) {
    val l = lines
    when {
        l == null -> LinearProgressIndicator(color = StudioPink)
        l.isEmpty() -> Text("No words found for this song. Follow the pink line.", color = Color.White.copy(alpha = 0.8f), textAlign = TextAlign.Center)
        l.none { it.atMs >= 0 } -> Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            l.forEach { RawText(it.text, color = Color.White, fontSize = 20.sp, lineHeight = 30.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
        }
        else -> {
            val at by remember(l) { androidx.compose.runtime.derivedStateOf { l.indexOfLast { it.atMs in 0..position.value } } }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (i in at - 1..at + 2) {
                    val line = l.getOrNull(i) ?: continue
                    if (i == at && line.text.isNotBlank()) LitText(
                        line, l.getOrNull(i + 1)?.atMs, position, StudioGold, Color.White,
                        MaterialTheme.typography.titleLarge.copy(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center),
                        Modifier.fillMaxWidth().bounceClick { jump(line.atMs) }, maxLines = 3
                    ) else RawText(
                        line.text, color = if (i == at) StudioGold else Color.White.copy(alpha = if (i < at) 0.35f else 0.7f),
                        fontSize = if (i == at) 28.sp else 19.sp, lineHeight = if (i == at) 36.sp else 26.sp, fontWeight = if (i == at) FontWeight.Black else FontWeight.Medium,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().bounceClick(enabled = line.atMs >= 0) { jump(line.atMs) }
                    )
                }
            }
        }
    }
}

@Composable
private fun Verdict(r: SingScore.Result, lines: List<Lyrics.Line>?) {
    if (r.score < 0) {
        StudioCard { Text("That was too short to judge. Your recording is still here, listen to it.", color = Color.White, textAlign = TextAlign.Center) }
        return
    }
    Box(Modifier.size(132.dp).background(StudioGold.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
        RawText("${r.score}", color = StudioGold, fontSize = 58.sp, fontWeight = FontWeight.Black)
    }
    Ltr { RawText("★".repeat(r.stars) + "☆".repeat(5 - r.stars), color = StudioGold, fontSize = 26.sp) }
    Text(
        when (r.stars) {
            5 -> "The stage is yours!"
            4 -> "Beautiful, very close to the singer"
            3 -> "Good! A little more practice"
            2 -> "Nice try, follow the pink line"
            else -> "Try it with the singer turned up a little"
        }, color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center
    )
    StudioCard {
        Text("Right notes: ${r.tune}%", color = Color.White)
        Text("Sang along: ${r.along}% of the song's singing", color = Color.White)
        lines?.getOrNull(r.bestLine)?.let { Text("Your best line:", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall); RawText(it.text, color = StudioPink, fontWeight = FontWeight.Bold) }
    }
}
