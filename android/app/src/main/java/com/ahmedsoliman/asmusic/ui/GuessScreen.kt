package com.ahmedsoliman.asmusic.ui

import android.content.Context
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.ahmedsoliman.asmusic.core.GuessRules
import com.ahmedsoliman.asmusic.core.MixDeck
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.Studio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** Guess the song: a clip from your own library, four names, a clock. Alone or up to four people with one phone. */
@Composable
fun GuessScreen(app: AsMusicApp, onClose: () -> Unit) {
    val prefs = remember { app.getSharedPreferences("asmusic_guess", Context.MODE_PRIVATE) }
    var players by remember { mutableIntStateOf(1) }
    var rounds by remember { mutableStateOf<List<GuessRules.Round>>(emptyList()) }
    var at by remember { mutableIntStateOf(-1) }
    var scores by remember { mutableStateOf(List(4) { 0 }) }
    var best by remember { mutableIntStateOf(prefs.getInt("best", 0)) }
    var streak by remember { mutableIntStateOf(0) }
    var record by remember { mutableStateOf(false) }

    fun begin() {
        app.player.pause()
        rounds = GuessRules.game(app.library.songs.value.filter { java.io.File(it.path).exists() }, if (players == 1) 10 else players * 5, Studio.ready.value, Random(System.nanoTime()))
        scores = List(4) { 0 }; streak = 0; record = false
        at = if (rounds.isEmpty()) -1 else 0
    }

    StudioFrame("Guess the song", onClose) {
        when {
            at < 0 -> Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                GlowIcon(AsIcons.Sparkles, 96.dp)
                Text("A few seconds from one of your songs. Who knows it first?", color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Text("Songs you separated in the studio come as music only, or the voice alone.", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..4).forEach { n -> StudioChip(if (n == 1) "Alone" else "$n players", players == n) { players = n } }
                }
                if (best > 0) Text("Your best alone: $best", color = StudioGold, fontWeight = FontWeight.Bold)
                val enough = remember { GuessRules.pool(app.library.songs.value).size >= GuessRules.CHOICES }
                if (enough) GradientButton("Start", icon = AsIcons.Play) { begin() }
                else Text("You need at least 4 songs on the phone to play", color = StudioGold, textAlign = TextAlign.Center)
            }
            at >= rounds.size -> Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                if (players == 1) {
                    Text("Your score", color = Color.White, style = MaterialTheme.typography.titleLarge)
                    RawText("${scores[0]}", color = StudioGold, fontSize = 84.sp, fontWeight = FontWeight.Black)
                    if (record) Text("A new record!", color = StudioPink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    else Text("Your best alone: $best", color = Color.White.copy(alpha = 0.7f))
                } else {
                    val top = scores.take(players).max()
                    scores.take(players).withIndex().sortedByDescending { it.value }.forEach { (i, s) ->
                        StudioCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Player ${i + 1}", color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                if (s == top) Text("Winner", color = StudioPink, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp))
                                RawText("$s", color = StudioGold, fontSize = 28.sp, fontWeight = FontWeight.Black)
                            }
                        }
                    }
                }
                GradientButton("Play again", icon = AsIcons.Refresh) { begin() }
                StudioChip("Change the players", false) { at = -1 }
            }
            else -> Question(app, rounds[at], at, rounds.size, if (players > 1) at % players + 1 else 0, scores[at % players]) { right, seconds ->
                val who = at % players
                streak = if (right) streak + 1 else 0
                scores = scores.toMutableList().also { it[who] += GuessRules.points(right, seconds, if (players == 1) streak else 0) }
                if (at + 1 >= rounds.size && players == 1 && scores[0] > best) { best = scores[0]; record = true; prefs.edit().putInt("best", best).apply() }
                at++
            }
        }
    }
}

@Composable
private fun Question(app: AsMusicApp, q: GuessRules.Round, number: Int, of: Int, player: Int, score: Int, next: (Boolean, Float) -> Unit) {
    var deck by remember(number) { mutableStateOf<MixDeck?>(null) }
    var picked by remember(number) { mutableStateOf<Song?>(null) }
    var spent by remember(number) { mutableFloatStateOf(0f) }
    var over by remember(number) { mutableStateOf(false) }
    DisposableEffect(number) { onDispose { deck?.close() } }
    LaunchedEffect(number) {
        val stems = if (q.sound == GuessRules.Sound.SONG) null else withContext(Dispatchers.IO) { Studio.stems(q.answer.id) }
        val path = when { stems == null -> q.answer.path; q.sound == GuessRules.Sound.MUSIC -> stems.music.path; else -> stems.voice.path }
        val d = MixDeck(app, path).also { it.mix.music = 1f }
        deck = d
        // the length is known once the file is open; a file that can't be opened still gets its question
        var waited = 0
        while (d.duration.value <= 0 && !d.failed.value && waited++ < 60) delay(50)
        d.seek((d.duration.value * q.at).toLong()); d.play()
        waited = 0
        while (!d.failed.value && d.position.value <= (d.duration.value * q.at).toLong() && waited++ < 40) delay(50)
        val t0 = System.nanoTime()
        while (picked == null && !over) {
            spent = (System.nanoTime() - t0) / 1e9f
            if (spent >= GuessRules.SECONDS) over = true
            delay(50)
        }
        // the answer stays a moment, with the song still playing
        delay(if (picked == q.answer) 1600 else 2600)
        next(picked == q.answer, spent)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (player > 0) Text("Player $player", color = StudioPink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Song ${number + 1} of $of", color = Color.White.copy(alpha = 0.8f))
            RawText("$score", color = StudioGold, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(8.dp))
        val shown = picked != null || over
        Box(Modifier.size(190.dp), contentAlignment = Alignment.Center) {
            if (shown) SongArt(q.answer, size = 180, rounded = 28)
            else {
                CircularProgressIndicator(progress = { 1f - spent / GuessRules.SECONDS }, modifier = Modifier.size(190.dp), color = StudioPink, trackColor = Color.White.copy(alpha = 0.12f), strokeWidth = 10.dp)
                RawText("${(GuessRules.SECONDS - spent).toInt() + 1}", color = Color.White, fontSize = 64.sp, fontWeight = FontWeight.Black)
            }
        }
        Text(
            when {
                shown && picked == q.answer -> "Right!"
                over -> "Time's up"
                shown -> "Not this time"
                q.sound == GuessRules.Sound.MUSIC -> "Music only: what's the song?"
                q.sound == GuessRules.Sound.VOICE -> "The voice alone: what's the song?"
                else -> "What's the song?"
            }, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold
        )
        q.choices.forEach { s ->
            val color = when {
                !shown -> Color.White.copy(alpha = 0.10f)
                s == q.answer -> Color(0xFF1F9D61)
                s == picked -> Color(0xFFB3364A)
                else -> Color.White.copy(alpha = 0.05f)
            }
            Row(
                Modifier.fillMaxWidth().bounceClick(enabled = !shown) { picked = s }.background(color, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    RawText(s.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    RawText(s.artist, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                if (shown && s == q.answer) Box(Modifier.size(26.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) { Icon(AsIcons.Check, null, tint = color, modifier = Modifier.size(18.dp)) }
            }
        }
    }
}
