package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.LiveStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun hm(min: Int): String = if (min >= 60) "${min / 60}h ${min % 60}m" else "${min}m"

/** Today, this week, the last 7 days as bars, and your top moods. Refreshes while open. */
@Composable
fun LiveStatsDialog(app: AsMusicApp, onClose: () -> Unit) {
    var snap by remember { mutableStateOf<LiveStats.Snapshot?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            snap = withContext(Dispatchers.IO) { runCatching { LiveStats.build(app.library) }.getOrNull() }
            delay(20_000)
        }
    }
    val primary = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Live stats") },
        text = {
            val s = snap
            if (s == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Today", hm(s.todayMin), "${s.playsToday} plays", Modifier.weight(1f))
                    val diff = s.weekMin - s.lastWeekMin
                    StatTile(
                        "This week", hm(s.weekMin),
                        when {
                            s.lastWeekMin == 0 -> "last 7 days"
                            diff >= 0 -> "+${hm(diff)} vs last week"
                            else -> "−${hm(-diff)} vs last week"
                        },
                        Modifier.weight(1f)
                    )
                }

                val ar = com.ahmedsoliman.asmusic.core.Tr.arabic
                StatTile(if (ar) "الشهر الحالي" else "This month", hm(s.monthMin),
                    if (ar) "${s.monthPlays} مرة تشغيل · ${s.monthTracks} أغنية مختلفة" else "${s.monthPlays} plays · ${s.monthTracks} distinct tracks",
                    Modifier.fillMaxWidth())
                Text("Last 7 days", fontWeight = FontWeight.Bold)
                val max = (s.days.maxOfOrNull { it.minutes } ?: 0).coerceAtLeast(10)
                Canvas(Modifier.fillMaxWidth().height(120.dp)) {
                    val n = s.days.size
                    val slot = size.width / n
                    val bw = slot * 0.6f
                    s.days.forEachIndexed { i, d ->
                        val h = (d.minutes.toFloat() / max) * size.height
                        drawRoundRect(
                            color = if (d.isToday) primary else dim,
                            topLeft = Offset(i * slot + (slot - bw) / 2, size.height - h.coerceAtLeast(3f)),
                            size = Size(bw, h.coerceAtLeast(3f)),
                            cornerRadius = CornerRadius(8f, 8f)
                        )
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    s.days.forEach { d ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(d.label, style = MaterialTheme.typography.labelSmall, fontWeight = if (d.isToday) FontWeight.Bold else FontWeight.Normal)
                            Text(hm(d.minutes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        }
                    }
                }

                if (s.moods.isNotEmpty()) {
                    Text("Top moods this week", fontWeight = FontWeight.Bold)
                    val total = s.moods.sumOf { it.second }.coerceAtLeast(1)
                    s.moods.take(5).forEach { (mood, m) ->
                        Column {
                            Row {
                                Text(mood, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Text("${m * 100 / total}% · ${hm(m)}", style = MaterialTheme.typography.labelMedium)
                            }
                            LinearProgressIndicator(progress = { m.toFloat() / total }, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
                        }
                    }
                }
                if (s.topArtistsWeek.isNotEmpty()) {
                    Text("Most played artists this week", fontWeight = FontWeight.Bold)
                    s.topArtistsWeek.forEachIndexed { i, (a, m) ->
                        Row {
                            Text("${i + 1}. $a", modifier = Modifier.weight(1f), maxLines = 1)
                            Text(hm(m), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                val peak = s.hours.indices.maxByOrNull { s.hours[it] } ?: 0
                if (s.hours[peak] > 0) Text(
                    "You listen most around %02d:00.".format(peak),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (s.weekMin == 0) Text("Play some songs and this fills up live.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

@Composable
private fun StatTile(title: String, value: String, sub: String, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), modifier = modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Suppress("unused")
@Composable
private fun Spacer8() = Box(Modifier.width(8.dp))
