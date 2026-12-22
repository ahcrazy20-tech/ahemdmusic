package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.AiBrain
import com.ahmedsoliman.asmusic.core.Dismissed
import com.ahmedsoliman.asmusic.core.ForYou
import com.ahmedsoliman.asmusic.core.LiveStats
import com.ahmedsoliman.asmusic.core.PlayHistory
import com.ahmedsoliman.asmusic.core.TasteModel
import com.ahmedsoliman.asmusic.core.TasteStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Your taste": what Tarab thinks you like, this week against last week, and the way to
 * correct it. Built only from the history on this phone.
 */
@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun TasteDialog(app: AsMusicApp, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val entries = remember { PlayHistory.all() }
    var week by remember { mutableStateOf<LiveStats.Snapshot?>(null) }
    var profile by remember { mutableStateOf(TasteModel.EMPTY) }
    var words by remember { mutableStateOf("") }
    var thinking by remember { mutableStateOf(false) }
    val dv by Dismissed.version.collectAsState()
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            profile = runCatching { TasteStore.profile() }.getOrDefault(TasteModel.EMPTY)
            week = runCatching { LiveStats.build(app.library) }.getOrNull()
        }
    }
    FullSheet("Your taste", onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (entries.size < 5) {
                FancyEmpty(AsIcons.Sparkles, "Your taste", "Play a few songs and your taste profile appears here.")
                return@Column
            }
            // ---- this week
            week?.let { w ->
                Card {
                    Text("This week", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(duration(w.weekMin), style = MaterialTheme.typography.headlineMedium)
                    val diff = w.weekMin - w.lastWeekMin
                    if (w.lastWeekMin > 0 && diff != 0) Text(
                        if (diff > 0) "+${duration(diff)} vs last week" else "−${duration(-diff)} vs last week",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (w.topArtistsWeek.isNotEmpty()) Text(
                        "Most played: ${w.topArtistsWeek.take(3).joinToString(" + ") { it.first }}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    HourBars(w.hours)
                }
            }
            // ---- in words
            Card {
                if (words.isBlank()) TextButton(enabled = !thinking, onClick = {
                    thinking = true
                    scope.launch {
                        words = withContext(Dispatchers.IO) { runCatching { AiBrain.tasteSummary(app.ai) }.getOrDefault("Something went wrong.") }
                        thinking = false
                    }
                }) {
                    if (thinking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text("What does my taste say?")
                } else Text(words)
            }
            // ---- artists you love, by what you finish and replay (not only by plays)
            val hidden = remember(dv) { Dismissed.artists() }
            val loved = remember(profile, dv) {
                profile.artists.entries.filter { it.value > 0 }.sortedByDescending { it.value }
                    .mapNotNull { (k, v) -> profile.artistNames[k]?.let { it to v } }
                    .filter { (n, _) -> n != "Unknown artist" && hidden.none { it.equals(n, true) } }.take(8)
            }
            if (loved.isNotEmpty()) Card {
                Text("Top artists", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Tap ✕ if Tarab got it wrong and it stops suggesting them.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val max = loved.first().second
                loved.forEach { (name, score) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { ArtistPageStore.open.value = name; onClose() }.padding(vertical = 4.dp)) {
                            RawText(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))) {
                                Box(Modifier.fillMaxWidth((score / max).toFloat().coerceIn(0.04f, 1f)).height(6.dp).clip(CircleShape).background(brandBrush()))
                            }
                        }
                        Box(Modifier.size(34.dp).clip(CircleShape).clickable {
                            Dismissed.addArtist(name)
                            scope.launch(Dispatchers.IO) { runCatching { ForYou.refresh(app.library, app.ai, app.follow, force = true) } }
                        }, contentAlignment = Alignment.Center) {
                            Icon(AsIcons.Close, contentDescription = "Not interested", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
            // ---- what it leaves out, and how to take that back
            val avoided = remember(profile) { profile.artists.keys.filter { profile.avoided(it) }.mapNotNull { profile.artistNames[it] }.take(8) }
            if (hidden.isNotEmpty() || avoided.isNotEmpty()) Card {
                Text("Not suggested", style = MaterialTheme.typography.titleMedium)
                if (avoided.isNotEmpty()) Text("You often skip: ${avoided.joinToString(" + ")}", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    hidden.forEach { n ->
                        Row(
                            Modifier.bounceClick { Dismissed.removeArtist(n) }.glass(CircleShape).padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            RawText(n, style = MaterialTheme.typography.labelLarge)
                            Icon(AsIcons.Add, contentDescription = "Show again", modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
            val ar = entries.count { (it.title + it.artist).any { c -> c in '\u0600'..'\u06FF' } } * 100 / entries.size
            Text(
                "Arabic songs: $ar% · other languages: ${100 - ar}%",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "${entries.size} plays · ${entries.map { it.songId }.distinct().size} different songs",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().glass().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }

private fun duration(min: Int): String = if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"

/** When in the day you listen: 24 small bars, midnight first. */
@Composable
private fun HourBars(hours: IntArray) {
    val max = (hours.maxOrNull() ?: 0).coerceAtLeast(1)
    if (hours.all { it == 0 }) return
    Ltr {
        Row(Modifier.fillMaxWidth().height(44.dp).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
            hours.forEach { h ->
                Box(
                    Modifier.weight(1f).fillMaxHeight((h.toFloat() / max).coerceAtLeast(0.05f))
                        .clip(RoundedCornerShape(3.dp)).background(brandBrush(if (h == 0) 0.25f else 1f))
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("12", "6", "12", "6", "12").forEach { RawText(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
