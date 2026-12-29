package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.core.Lyrics
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.WordSheet
import com.ahmedsoliman.asmusic.core.WordSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The player says where it is four times a second; words need it for every picture on the screen. */
@Composable
internal fun rememberSmooth(position: State<Long>, playing: Boolean, speed: Float = 1f): State<Long> {
    val out = remember { mutableLongStateOf(position.value) }
    LaunchedEffect(playing, speed) {
        if (!playing) { androidx.compose.runtime.snapshotFlow { position.value }.collect { out.longValue = it }; return@LaunchedEffect }
        var said = -1L; var at = 0L
        while (true) withFrameMillis { t ->
            val p = position.value
            if (p != said) { said = p; at = t }
            val now = said + ((t - at) * speed).toLong().coerceAtMost(600)
            // a small step back is only the player and the clock disagreeing
            if (now > out.longValue || out.longValue - now > 350) out.longValue = now
        }
    }
    return out
}

/** One line of a song whose words fill with colour as they are sung, from the side they are read from. */
@Composable
internal fun LitText(line: Lyrics.Line, next: Long?, now: State<Long>, lit: Color, rest: Color, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    var layout by remember(line.text) { mutableStateOf<TextLayoutResult?>(null) }
    // where each word stands in the line
    val spans = remember(line.text) {
        var from = 0
        WordSheet.words(line.text).map { w -> val a = line.text.indexOf(w, from); from = a + w.length; a until from }
    }
    androidx.compose.material3.Text(
        line.text, color = rest, style = style, maxLines = maxLines, onTextLayout = { layout = it },
        modifier = modifier.drawWithContent {
            drawContent()
            val l = layout ?: return@drawWithContent
            if (spans.isEmpty() || l.layoutInput.text.length != line.text.length) return@drawWithContent
            val n = WordSheet.lit(line, now.value, next)
            val whole = n.toInt().coerceAtMost(spans.size)
            if (whole > 0) clipPath(l.getPathForRange(0, spans[whole - 1].last + 1)) { drawText(l, lit) }
            if (line.words.isNotEmpty() && whole in spans.indices && n > 0f) {
                val word = spans[whole]
                if (word.first >= 0 && word.last < line.text.length) {
                    val path = l.getPathForRange(word.first, word.last + 1)
                    drawPath(path, lit.copy(alpha = 0.22f))
                    clipPath(path) { drawText(l, Color.White) }
                }
            }
            val part = n - whole
            if (whole < spans.size && part > 0.02f) {
                val s = spans[whole]; val r: Rect = l.getPathForRange(s.first, s.last + 1).getBounds()
                val rtl = l.getBidiRunDirection(s.first) == ResolvedTextDirection.Rtl
                val w = r.width * part
                clipRect(if (rtl) r.right - w else r.left, r.top, if (rtl) r.right else r.left + w, r.bottom) { drawText(l, lit) }
            }
        }
    )
}

/** Goes up whenever [WordSync] finished a song, so a page reads the words of [song] again; asks for them by itself once the listener is on the phone. */
@Composable
internal fun rememberWordTimes(song: Song?, lines: List<Lyrics.Line>?, reload: (List<Lyrics.Line>) -> Unit) {
    val done by WordSync.done.collectAsState()
    LaunchedEffect(song?.id, done) {
        val s = song ?: return@LaunchedEffect
        if (done > 0) withContext(Dispatchers.IO) { if (Lyrics.hasWords(s.id)) Lyrics.cached(s.id) else null }?.takeIf { l -> l.any { it.words.isNotEmpty() } }?.let(reload)
    }
    LaunchedEffect(song?.id, lines) {
        val s = song ?: return@LaunchedEffect
        if (withContext(Dispatchers.IO) { WordSync.hasModel() && WordSync.can(s, lines) }) WordSync.ask(s)
    }
}

/** Offers to light up the words, and shows how far it is. Nothing when there is nothing to do. */
@Composable
internal fun WordTimesLine(song: Song, lines: List<Lyrics.Line>?, accent: Color, modifier: Modifier = Modifier) {
    val work by WordSync.work.collectAsState()
    val problem by WordSync.problem.collectAsState()
    val done by WordSync.done.collectAsState()
    var can by remember(song.id) { mutableStateOf(false) }
    LaunchedEffect(song.id, lines, done, problem) { can = withContext(Dispatchers.IO) { WordSync.can(song, lines) } }
    val w = work?.takeIf { it.songId == song.id }
    when {
        w != null -> Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
            Text(if (w.step == WordSync.Step.MODEL) "Getting the word listener (72 MB, once only)" else "Listening to the singer to light up the words…", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium)
            LinearProgressIndicator(progress = { w.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp), color = accent)
        }
        problem?.first == song.id -> Text(problem!!.second, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium, modifier = modifier.padding(4.dp))
        can -> LyricChip("Light up every word (72 MB, once)", accent) { WordSync.ask(song) }
    }
}
