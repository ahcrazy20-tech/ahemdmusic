@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Lyrics
import com.ahmedsoliman.asmusic.core.PlaybackRules
import com.ahmedsoliman.asmusic.core.RepeatMode
import com.ahmedsoliman.asmusic.core.Song
import com.ahmedsoliman.asmusic.core.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** The cover's average colour, made vivid enough to use as the player's accent. */
@Composable
internal fun rememberArtAccent(song: Song): Color {
    val fallback = MaterialTheme.colorScheme.primary
    val version = com.ahmedsoliman.asmusic.core.Artwork.version
    var color by remember(song.id) { mutableStateOf(fallback) }
    LaunchedEffect(song.id, version) {
        val c = withContext(Dispatchers.IO) {
            runCatching {
                val bmp = com.ahmedsoliman.asmusic.core.Artwork.cached(song.id)
                    ?: com.ahmedsoliman.asmusic.core.Artwork.load(song.id)
                    ?: return@runCatching null
                // Weight colourful regions without allocating another bitmap.
                var red = 0; var green = 0; var blue = 0; var weight = 0
                for (y in 0..6) for (x in 0..6) {
                    val pixel = bmp.getPixel((2 * x + 1) * bmp.width / 14, (2 * y + 1) * bmp.height / 14)
                    val r = android.graphics.Color.red(pixel)
                    val g = android.graphics.Color.green(pixel)
                    val b = android.graphics.Color.blue(pixel)
                    val w = 1 + (maxOf(r, g, b) - minOf(r, g, b)) / 16
                    red += r * w; green += g * w; blue += b * w; weight += w
                }
                coverAccent(android.graphics.Color.rgb(red / weight, green / weight, blue / weight))
            }.getOrNull()
        }
        if (c != null) color = c
    }
    return color
}

/**
 * The full-screen player. Blurred, slowly moving cover behind everything, colours
 * taken from the artwork, a live visualizer, and gestures: swipe the cover sideways
 * to skip, drag down to close, tap it for synced lyrics, double tap a side to jump 10 s.
 */
@Composable
fun NowPlaying(app: AsMusicApp, onClose: () -> Unit, onQueue: () -> Unit) {
    val song by app.player.current.collectAsState()
    val isPlaying by app.player.isPlaying.collectAsState()
    val position by app.player.position.collectAsState()
    val duration by app.player.duration.collectAsState()
    val shuffle by app.player.shuffle.collectAsState()
    val repeat by app.player.repeat.collectAsState()
    val speed by app.player.speed.collectAsState()
    val streaming by app.player.streaming.collectAsState()
    val karaokeOn by com.ahmedsoliman.asmusic.core.Karaoke.on.collectAsState()
    val scope = rememberCoroutineScope()
    val s = song ?: return

    val modern = TarabStyle.current.value
    val themeMode by app.prefs.themeMode.collectAsState()
    val accentRaw = rememberArtAccent(s)
    val accent by animateColorAsState(accentRaw, tween(700), label = "acc")
    val accent2 = accent.lighten(0.35f)

    val dragY = remember { Animatable(0f) }
    val dragX = remember { Animatable(0f) }
    var showLyrics by remember { mutableStateOf(false) }
    var showKaraoke by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showParts by remember { mutableStateOf(false) }
    val parts = if (streaming) null else rememberParts(s)
    var pickPlaylist by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    // which side was double tapped (-1, 1; 0 = nothing to show) and how many times
    var jump by remember { mutableStateOf(0) }
    var jumps by remember { mutableStateOf(0) }
    LaunchedEffect(jumps) { if (jumps > 0) { kotlinx.coroutines.delay(700); jump = 0 } }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    if (showSpeed) SpeedSheet(app, speed) { showSpeed = false }
    if (showMore) PlayerMoreSheet(app, s, streaming, onDismiss = { showMore = false }, onPlaylist = { showMore = false; pickPlaylist = true }, onParts = { showMore = false; showParts = true }, onClosePlayer = onClose)
    if (showParts) PartsSheet(app, s) { showParts = false }
    if (pickPlaylist) PlaylistPickerSheet(app, s) { pickPlaylist = false }
    if (showKaraoke) KaraokeDialog(app) { showKaraoke = false }
    if (showEdit) AudioEditDialog(app, s) { showEdit = false }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = dragY.value.coerceAtLeast(0f)
                val p = (dragY.value / 1400f).coerceIn(0f, 0.4f)
                scaleX = 1f - p * 0.25f; scaleY = 1f - p * 0.25f
                alpha = 1f - p
            }
            .clip(RoundedCornerShape(if (dragY.value > 1f) 28.dp else 0.dp))
            .background(MaterialTheme.colorScheme.background)
            // swallow taps so nothing underneath the player reacts
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}
    ) {
        CoverBackdrop(s, Modifier.fillMaxSize(), dim = if (modern && themeMode == ThemeMode.AMOLED.name) 0.78f else 0.5f)
        // accent glow from the top
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.radialGradient(listOf(accent.copy(alpha = 0.35f), Color.Transparent), center = center.copy(y = size.height * 0.28f), radius = size.width))
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.28f), Color.Transparent, Color.Black.copy(alpha = 0.68f))))
        })

        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // ---- header (drag down here too)
            Row(
                Modifier.fillMaxWidth().pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = { scope.launch { if (dragY.value > 220f) onClose() else dragY.animateTo(0f, spring()) } },
                        onDragCancel = { scope.launch { dragY.animateTo(0f) } }
                    ) { ch, d -> ch.consume(); scope.launch { dragY.snapTo((dragY.value + d.y).coerceAtLeast(0f)) } }
                },
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) { Icon(AsIcons.Down, "Close", tint = Color.White, modifier = Modifier.size(30.dp)) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("NOW PLAYING", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall, letterSpacing = 2.sp)
                    val castStatus = app.player.cast?.status?.collectAsState()?.value
                    Text(
                        when {
                            castStatus != null && !castStatus.connecting -> "Playing on ${castStatus.device}"
                            castStatus != null -> "Connecting to ${castStatus.device}…"
                            streaming -> "Streaming"
                            else -> "From your library"
                        },
                        color = if (castStatus != null) accent else Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1
                    )
                }
                CastButton(app, tint = Color.White.copy(alpha = 0.7f), activeTint = accent)
                var favTick by remember { mutableStateOf(0) }
                // streamed songs can be hearted too: the like teaches recommendations
                val fav = remember(s.id, streaming, favTick) {
                    if (streaming) com.ahmedsoliman.asmusic.core.TasteStore.isLiked(s.title, s.artist) else app.library.isFavorite(s)
                }
                val favScale by animateFloatAsState(if (favTick % 2 == 1) 1.35f else 1f, spring(Spring.DampingRatioHighBouncy), label = "fav",
                    finishedListener = { if (favTick % 2 == 1) favTick++ })
                IconButton(onClick = {
                    if (streaming) com.ahmedsoliman.asmusic.core.TasteStore.toggleLike(s.title, s.artist)
                    else app.library.toggleFavorite(s)
                    favTick++
                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                }) {
                    Icon(
                        AsIcons.Heart, "Favourite",
                        tint = if (fav) accent else Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(26.dp).graphicsLayer { scaleX = favScale; scaleY = favScale }
                    )
                }
                IconButton(onClick = { showMore = true }) {
                    Icon(AsIcons.More, "More", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(24.dp))
                }
            }

            // ---- cover or lyrics
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val side = minOf(maxWidth, maxHeight) * (if (modern) 0.99f else 0.94f)
                if (modern && !showLyrics && side > 0.dp) Box(Modifier.size(side).drawBehind {
                    drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.48f), Color.Transparent), radius = size.minDimension * 0.78f), radius = size.minDimension * 0.78f)
                })
                AnimatedContent(targetState = showLyrics, transitionSpec = { fadeIn(tween(350)) togetherWith fadeOut(tween(250)) }, label = "lyr") { lyr ->
                    if (!lyr) {
                        val coverScale by animateFloatAsState(if (isPlaying) 1f else if (modern) 0.96f else 0.86f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow), label = "cs")
                        Box(
                            Modifier
                                .size(side)
                                .graphicsLayer {
                                    translationX = dragX.value
                                    rotationZ = dragX.value / 40f
                                    scaleX = coverScale; scaleY = coverScale
                                    alpha = 1f - (abs(dragX.value) / 900f).coerceIn(0f, 0.6f)
                                }
                                .shadow(40.dp, RoundedCornerShape(30.dp), ambientColor = accent, spotColor = accent)
                                .clip(RoundedCornerShape(30.dp))
                                .border(1.dp, Color.White.copy(alpha = 0.17f), RoundedCornerShape(30.dp))
                                .pointerInput(s.id) {
                                    var dx = 0f; var dy = 0f
                                    detectDragGestures(
                                        onDragStart = { dx = 0f; dy = 0f },
                                        onDragEnd = {
                                            scope.launch {
                                                when {
                                                    abs(dy) > abs(dx) && dy > 220f -> onClose()
                                                    abs(dx) > 160f -> {
                                                        val dir = if (dx < 0) -1f else 1f
                                                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                                        dragX.animateTo(dir * 1400f, tween(220))
                                                        // RTL-neutral: swipe left = next, right = previous
                                                        if (dir < 0) app.player.next() else app.player.previous()
                                                        dragX.snapTo(-dir * 600f)
                                                        dragX.animateTo(0f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessLow))
                                                    }
                                                    else -> dragX.animateTo(0f, spring(Spring.DampingRatioMediumBouncy))
                                                }
                                                dragY.animateTo(0f, spring())
                                            }
                                        },
                                        onDragCancel = { scope.launch { dragX.animateTo(0f); dragY.animateTo(0f) } }
                                    ) { ch, d ->
                                        ch.consume()
                                        dx += d.x; dy += d.y
                                        scope.launch {
                                            if (abs(dy) > abs(dx)) dragY.snapTo(dy.coerceAtLeast(0f)) else dragX.snapTo(dx)
                                        }
                                    }
                                }
                                .pointerInput(Unit) {
                                    // tap = lyrics, two taps on a side = 10 seconds that way
                                    detectTapGestures(
                                        onDoubleTap = { o ->
                                            val ahead = o.x > size.width / 2
                                            app.player.jumpBy(if (ahead) PlaybackRules.JUMP_MS else -PlaybackRules.JUMP_MS)
                                            jump = if (ahead) 1 else -1; jumps++
                                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                        },
                                        onTap = { showLyrics = true }
                                    )
                                }
                        ) {
                            androidx.compose.animation.Crossfade(targetState = s, animationSpec = tween(300), label = "albumChange") { track ->
                                SongArt(song = track, size = side.value.toInt().coerceAtLeast(1), rounded = 30)
                            }
                            if (jump != 0) RawText(
                                if (jump > 0) "+10" else "−10",
                                color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black,
                                modifier = Modifier
                                    .align(if (jump > 0) androidx.compose.ui.AbsoluteAlignment.CenterRight else androidx.compose.ui.AbsoluteAlignment.CenterLeft)
                                    .padding(20.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f))
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }
                    } else {
                        LyricsPane(app, s, position, duration, accent) { showLyrics = false }
                    }
                }
            }

            // ---- title
            Spacer(Modifier.height(14.dp))
            AnimatedContent(
                targetState = s.title,
                transitionSpec = {
                    (fadeIn(tween(320)) + androidx.compose.animation.slideInVertically(tween(320)) { it / 2 }) togetherWith
                        (fadeOut(tween(180)) + androidx.compose.animation.slideOutVertically(tween(180)) { -it / 2 })
                },
                label = "title"
            ) { title ->
                RawText(
                    title,
                    color = Color.White,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    modifier = Modifier.fillMaxWidth().basicMarquee(),
                    textAlign = TextAlign.Center
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                VerifiedMark(s.id, Modifier.size(18.dp))
                RawText(
                    s.artist, color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !s.artist.startsWith("Unknown")) {
                        ArtistPageStore.open.value = s.artist; onClose()
                    }
                )
            }

            AudioBars(
                sessionId = runCatching { app.player.player.audioSessionId }.getOrDefault(0),
                playing = isPlaying,
                bars = if (modern) 48 else 32,
                colors = listOf(accent, accent2),
                modifier = Modifier.fillMaxWidth().height(40.dp).padding(vertical = 6.dp)
            )

            // ---- seek (left to right in every language, like the clock under it)
            Ltr {
            var dragging by remember(s.id, duration) { mutableStateOf(false) }
            var dragValue by remember(s.id, duration) { mutableStateOf(0f) }
            val preview = com.ahmedsoliman.asmusic.core.UiRules.preview(position, duration, if (dragging) dragValue else null)
            val total = if (duration > 0) duration.toFloat() else 1f
            val part by app.player.part.collectAsState()
            SeekBar(
                marks = remember(parts, total) { parts.orEmpty().drop(1).map { (it.from * 1000f / total).coerceIn(0f, 1f) } },
                part = part?.let { (it.start / total).coerceIn(0f, 1f)..((if (it.end > 0) it.end else position).coerceAtLeast(it.start) / total).coerceIn(0f, 1f) },
                progress = if (duration > 0) preview / total else 0f,
                accent = accent,
                accent2 = accent2,
                onDrag = { f -> dragging = duration > 0; dragValue = f * total },
                onDone = { f ->
                    dragging = false
                    if (duration > 0) {
                        app.player.seekTo((f.coerceIn(0f, 1f) * total).toLong())
                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    }
                },
                modifier = Modifier.padding(top = 4.dp)
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatTime(preview), color = Color.White, style = MaterialTheme.typography.labelLarge)
                if (dragging && duration > 0) Text("${(preview * 100 / duration)}%", color = Color.White, fontWeight = FontWeight.Bold)
                Text(if (duration > 0) "−" + formatTime(duration - preview) else "—", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge)
            }

            if (part == null && !parts.isNullOrEmpty()) PartsLine(app, parts, (preview / 1000).toInt()) { showParts = true }

            part?.let { p ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (p.end > 0) "Repeating ${formatTime(p.start)} to ${formatTime(p.end)}" else "Starts at ${formatTime(p.start)}",
                        color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge
                    )
                    if (p.end <= 0) SheetChip("End it here", accent, on = true) { app.player.partEnd() }
                    else SheetChip("New start", accent) { app.player.partStart() }
                    SheetChip("Stop", Color.White) { app.player.partOff() }
                }
            }

            // ---- transport
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { app.player.toggleShuffle() },
                    modifier = Modifier.clip(CircleShape)
                        .background(if (shuffle) accent.copy(alpha = 0.28f) else Color.Transparent)
                ) {
                    Icon(AsIcons.Shuffle, "Shuffle", tint = if (shuffle) accent else Color.White.copy(alpha = 0.68f))
                }
                Box(Modifier.size(56.dp).clip(CircleShape).bounceClick { app.player.previous() }, contentAlignment = Alignment.Center) {
                    Icon(AsIcons.Prev, "Previous", tint = Color.White, modifier = Modifier.size(36.dp))
                }
                val glow by animateFloatAsState(if (isPlaying) 1f else 0.4f, tween(500), label = "g")
                Box(
                    Modifier
                        .size(if (modern) 88.dp else 84.dp)
                        .drawBehind {
                            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.55f * glow), Color.Transparent)), radius = size.minDimension * 0.85f)
                        }
                        .then(if (modern) Modifier.border(1.dp, accent2.copy(alpha = 0.55f), CircleShape) else Modifier)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(accent2, accent)))
                        .bounceClick { app.player.toggle() },
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(targetState = isPlaying, transitionSpec = {
                        (fadeIn(tween(160)) + androidx.compose.animation.scaleIn(initialScale = 0.6f)) togetherWith fadeOut(tween(120))
                    }, label = "pp") { p ->
                        Icon(if (p) AsIcons.Pause else AsIcons.Play, "Play/Pause", tint = Color.Black.copy(alpha = 0.85f), modifier = Modifier.size(40.dp))
                    }
                }
                Box(Modifier.size(56.dp).clip(CircleShape).bounceClick { app.player.next() }, contentAlignment = Alignment.Center) {
                    Icon(AsIcons.Next, "Next", tint = Color.White, modifier = Modifier.size(36.dp))
                }
                IconButton(
                    onClick = { app.player.cycleRepeat() },
                    modifier = Modifier.clip(CircleShape)
                        .background(if (repeat != RepeatMode.OFF) accent.copy(alpha = 0.28f) else Color.Transparent)
                ) {
                    Icon(
                        if (repeat == RepeatMode.ONE) AsIcons.RepeatOne else AsIcons.Repeat, "Repeat",
                        tint = if (repeat == RepeatMode.OFF) Color.White.copy(alpha = 0.4f) else accent
                    )
                }
            }

            }

            // ---- actions
            Row(
                Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp)).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PillAction(null, "${"%.2f".format(speed).trimEnd('0').trimEnd('.')}×", false) { showSpeed = true }
                if (!app.player.casting) PillAction(AsIcons.Tv, "Clip", false) { com.ahmedsoliman.asmusic.ClipActivity.open(app, s) }
                PillAction(AsIcons.Mic, "Karaoke", karaokeOn, accent) { showKaraoke = true }
                PillAction(AsIcons.Info, "Lyrics", showLyrics, accent) { showLyrics = !showLyrics }
                if (!streaming) PillAction(AsIcons.Tune, "Edit", false) { showEdit = true }
                PillAction(AsIcons.Playlist, "Queue", false) { onQueue() }
            }
            NextUpLine(app, s, shuffle, repeat, streaming, onQueue)
            Spacer(Modifier.height(6.dp))
        }
    }
}

/** Where we are in the song, and past the introduction or on to the next verse with one tap. */
@Composable
private fun PartsLine(app: AsMusicApp, parts: List<com.ahmedsoliman.asmusic.core.SongMap.Part>, sec: Int, onList: () -> Unit) {
    val map = com.ahmedsoliman.asmusic.core.SongMap
    val now = parts[map.at(parts, sec)]
    val ahead = map.jump(parts, sec, true)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        SheetChip(com.ahmedsoliman.asmusic.core.SongParts.name(now), Color.White, onClick = onList)
        if (ahead != null) SheetChip(if (now.kind == com.ahmedsoliman.asmusic.core.SongMap.Kind.INTRO) "Skip the introduction" else "Next verse", Color.White) { app.player.seekTo((ahead - 1).coerceAtLeast(0) * 1000L) }
    }
}

/** "Next: …" under the buttons; opens the queue. */
@Composable
private fun NextUpLine(app: AsMusicApp, s: Song, shuffle: Boolean, repeat: RepeatMode, streaming: Boolean, onQueue: () -> Unit) {
    val local by app.player.queue.collectAsState()
    val online by app.player.streamQueue.collectAsState()
    val radio by app.player.radioMode.collectAsState()
    val next = remember(s.id, shuffle, repeat, streaming, local, online, radio) { runCatching { app.player.nextUp() }.getOrNull() } ?: return
    if (TarabStyle.current.value) {
        val track = remember(next, local, online, streaming) {
            if (!streaming) local.firstOrNull { it.title == next.first && it.artist == next.second }
            else online.firstOrNull { it.vid.isNotBlank() && it.title == next.first && it.artist == next.second }?.let {
                Song(id = "stream:" + it.vid, title = it.title, artist = it.artist, path = "", artworkUrl = it.thumbnail)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.09f)).clickable(onClick = onQueue).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (track != null) SongArt(song = track, size = 38, rounded = 10)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text("Next:", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.labelSmall)
                RawText(next.first, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            if (next.second.isNotBlank() && !next.second.startsWith("Unknown")) RawText(next.second,
                modifier = Modifier.weight(0.65f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.8f))
            Icon(AsIcons.Playlist, "Queue", tint = Color.White, modifier = Modifier.size(20.dp))
        }
        return
    }
    Row(
        Modifier.padding(top = 6.dp).clip(RoundedCornerShape(50)).clickable(onClick = onQueue).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Next:", color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.labelMedium)
        RawText(
            if (next.second.isBlank() || next.second.startsWith("Unknown")) next.first else "${next.first} · ${next.second}",
            color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp)
        )
    }
}

/** Pick any speed directly instead of tapping through all of them. */
@Composable
private fun SpeedSheet(app: AsMusicApp, speed: Float, onDismiss: () -> Unit) {
    TarabSheet(onDismiss) {
        SheetTitle("Playback speed")
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(0.5f, 0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f).forEach { v ->
                SheetChip(if (v == 1f) "Normal" else "$v×", on = v == speed) { com.ahmedsoliman.asmusic.core.StepPace.set(false); app.player.setSpeed(v); onDismiss() }
            }
        }
        WalkCard(app)
    }
}

/** The song walks at the pace of whoever carries the phone. */
@Composable
private fun WalkCard(app: AsMusicApp) {
    val pace = com.ahmedsoliman.asmusic.core.StepPace
    if (!pace.possible()) return
    val on by pace.on.collectAsState()
    val steps by pace.steps.collectAsState()
    val fits by pace.fits.collectAsState()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("The song follows my steps", style = MaterialTheme.typography.bodyLarge)
                Text("Walk or run with the phone on you; the speed follows and the voice stays the same", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            androidx.compose.material3.Switch(on, { pace.set(it) })
        }
        if (on) {
            Text(
                when { steps == 0 -> "Waiting for your steps…"; fits -> "$steps steps a minute"; else -> "$steps steps a minute. This song is too far from your pace" },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary
            )
            if (steps > 0) SheetChip("Play songs for my pace", on = true) {
                scope.launch {
                    val l = withContext(Dispatchers.IO) { pace.songs(steps) }
                    if (l.isEmpty()) note = "No song on the phone fits this pace yet" else { app.player.play(l, 0); note = "" }
                }
            }
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PillAction(icon: androidx.compose.ui.graphics.vector.ImageVector?, label: String, on: Boolean, accent: Color = Color.White, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) accent.copy(alpha = 0.19f) else Color.Transparent).bounceClick(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (icon != null) Icon(icon, null, tint = if (on) accent else Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
        else Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge, modifier = Modifier.height(20.dp))
        if (icon != null) Text(label, color = if (on) accent else Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
        else Text("Speed", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun LyricsPane(app: AsMusicApp, s: Song, position: Long, duration: Long, accent: Color, onClose: () -> Unit) {
    var lines by remember(s.id) { mutableStateOf<List<Lyrics.Line>?>(null) }
    var showTr by remember { mutableStateOf(false) }
    var translation by remember(s.id) { mutableStateOf<List<String>?>(null) }
    var trBusy by remember(s.id) { mutableStateOf(false) }
    LaunchedEffect(s.id, duration) {
        if (lines == null) lines = withContext(Dispatchers.IO) { runCatching { Lyrics.fetch(s, duration) }.getOrNull() } ?: emptyList()
    }
    LaunchedEffect(s.id, showTr, lines) {
        val l = lines
        if (showTr && translation == null && !l.isNullOrEmpty()) {
            trBusy = true
            translation = withContext(Dispatchers.IO) { runCatching { Lyrics.translate(s.id, l, app.ai) }.getOrNull() }
            trBusy = false
            if (translation == null) showTr = false
        }
    }
    rememberWordTimes(s, lines) { lines = it; translation = null }
    val playing by app.player.isPlaying.collectAsState()
    val speed by app.player.speed.collectAsState()
    val smooth = rememberSmooth(app.player.position.collectAsState(), playing, speed)
    val l = lines
    val idx by remember(l, smooth) { androidx.compose.runtime.derivedStateOf {
        val at = smooth.value
        if (l.isNullOrEmpty() || l.first().atMs < 0L) l?.indexOfLast { it.atMs in 0..at } ?: -1
        else {
            var lo = 0
            var hi = l.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (l[mid].atMs <= at) lo = mid + 1 else hi = mid
            }
            lo - 1
        }
    } }
    val state = rememberLazyListState()
    LaunchedEffect(idx) { if (idx >= 0) state.animateScrollToItem(maxOf(0, idx - 2)) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().clickable { onClose() }, contentAlignment = Alignment.Center) {
            when {
                l == null -> SkeletonLyrics()
                l.isEmpty() -> Text("No lyrics for this song", color = Color.White.copy(alpha = 0.7f))
                else -> LazyColumn(state = state, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(l) { i, line ->
                        val active = i == idx
                        val c by animateColorAsState(
                            when { active -> Color.White; i < idx -> Color.White.copy(alpha = 0.35f); else -> Color.White.copy(alpha = 0.6f) },
                            tween(300), label = "lc"
                        )
                        val sc by animateFloatAsState(if (active) 1.025f else 1f, spring(Spring.DampingRatioMediumBouncy), label = "ls")
                        Column(Modifier.fillMaxWidth().graphicsLayer { scaleX = sc; scaleY = sc }.clickable(enabled = line.atMs >= 0) { app.player.seekTo(line.atMs) }) {
                            val look = MaterialTheme.typography.titleLarge.copy(
                                fontSize = 24.sp, lineHeight = 32.sp, fontWeight = if (active) FontWeight.Black else FontWeight.Bold, textAlign = TextAlign.Start
                            )
                            // the words of the active line light up as they are sung
                            if (active && line.text.isNotBlank()) LitText(line, l.getOrNull(i + 1)?.atMs, smooth, accent, Color.White.copy(alpha = 0.75f), look, Modifier.fillMaxWidth())
                            else RawText(line.text.ifBlank { "♪" }, color = c, style = look, modifier = Modifier.fillMaxWidth())
                            val tr = if (showTr) translation?.getOrNull(i) else null
                            if (!tr.isNullOrBlank() && tr != "·") Text(tr, color = accent.copy(alpha = if (active) 1f else 0.6f), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
        var editing by remember { mutableStateOf(false) }
        var off by remember(s.id) { mutableStateOf(Lyrics.offset(s.id)) }
        fun nudge(d: Long) {
            off += d; Lyrics.setOffset(s.id, off)
            lines = lines?.map { it.moved(d) }
        }
        if (editing) LyricsEditDialog(s, onClose = { editing = false }) {
            editing = false; lines = null; translation = null
        }
        WordTimesLine(s, l, accent, Modifier.align(Alignment.CenterHorizontally))
        Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            if (!l.isNullOrEmpty()) {
                LyricChip(if (off == 0L) "Sync −" else "−0.5s") { nudge(-500) }
                LyricChip(if (off == 0L) "Sync +" else "+0.5s") { nudge(500) }
                LyricChip(when { trBusy -> "Translating…"; showTr -> "Hide translation"; else -> "Translate" }, accent) { showTr = !showTr }
            }
            LyricChip("Edit", accent) { editing = true }
        }
    }
}

@Composable
private fun SkeletonLyrics() {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        listOf(0.8f, 0.6f, 0.9f, 0.5f, 0.7f).forEach { w ->
            Box(Modifier.fillMaxWidth(w).height(22.dp).shimmer(RoundedCornerShape(10.dp)))
        }
    }
}

@Composable
internal fun LyricChip(text: String, color: Color = Color.White.copy(alpha = 0.8f), onClick: () -> Unit) {
    Text(
        text, color = color, style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.clip(RoundedCornerShape(50)).bounceClick(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

/** Paste or fix lyrics by hand; `[mm:ss.xx]` lines keep them in sync. */
@Composable
fun LyricsEditDialog(song: Song, onClose: () -> Unit, onChanged: () -> Unit) {
    var text by remember(song.id) { mutableStateOf(Lyrics.raw(song.id)) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Edit lyrics") },
        text = {
            Column {
                Text(
                    "Plain text, or lines like [01:23.40] words to keep them in time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                androidx.compose.material3.OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().height(280.dp).padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { Lyrics.saveRaw(song.id, text); onChanged() }) { Text("Save") }
        },
        dismissButton = {
            Row {
                androidx.compose.material3.TextButton(onClick = { Lyrics.reset(song.id); onChanged() }) { Text("Fetch again") }
                androidx.compose.material3.TextButton(onClick = onClose) { Text("Cancel") }
            }
        }
    )
}

/**
 * Seek bar drawn by hand: a slim track that thickens and grows a glowing thumb
 * while you drag it. Tap anywhere to jump there. Follows right-to-left layouts.
 */
@Composable
private fun SeekBar(
    progress: Float,
    accent: Color,
    accent2: Color,
    onDrag: (Float) -> Unit,
    onDone: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /** The part being repeated, drawn as a brighter stretch with two marks. */
    part: ClosedFloatingPointRange<Float>? = null,
    /** Where the parts of the song begin ([SongMap]). */
    marks: List<Float> = emptyList()
) {
    val modernSeek = TarabStyle.current.value
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val drag by androidx.compose.runtime.rememberUpdatedState(onDrag)
    val done by androidx.compose.runtime.rememberUpdatedState(onDone)
    var active by remember { mutableStateOf(false) }
    var local by remember { mutableStateOf(0f) }
    val grow by animateFloatAsState(if (active) 1f else 0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "seek")
    fun frac(x: Float, w: Int): Float {
        val f = (x / w.coerceAtLeast(1)).coerceIn(0f, 1f)
        return if (rtl) 1f - f else f
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(30.dp)
            .pointerInput(rtl) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> active = true; local = frac(o.x, size.width); drag(local) },
                    onDragEnd = { done(local); active = false },
                    onDragCancel = { active = false }
                ) { ch, _ -> ch.consume(); local = frac(ch.position.x, size.width); drag(local) }
            }
            .pointerInput(rtl) {
                detectTapGestures { o -> done(frac(o.x, size.width)) }
            }
    ) {
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            val p = progress.coerceIn(0f, 1f)
            val h = ((if (modernSeek) 6.dp else 4.dp).toPx() + 6.dp.toPx() * grow)
            val cy = size.height / 2
            val r = androidx.compose.ui.geometry.CornerRadius(h / 2, h / 2)
            drawRoundRect(
                Color.White.copy(alpha = 0.18f),
                topLeft = androidx.compose.ui.geometry.Offset(0f, cy - h / 2),
                size = androidx.compose.ui.geometry.Size(size.width, h), cornerRadius = r
            )
            part?.let { q ->
                val w = size.width * (q.endInclusive - q.start)
                val px = if (rtl) size.width * (1f - q.endInclusive) else size.width * q.start
                val tall = h + 8.dp.toPx()
                drawRoundRect(
                    Color.White.copy(alpha = 0.30f), topLeft = androidx.compose.ui.geometry.Offset(px, cy - tall / 2),
                    size = androidx.compose.ui.geometry.Size(w.coerceAtLeast(3.dp.toPx()), tall), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx())
                )
            }
            val fill = size.width * p
            val x0 = if (rtl) size.width - fill else 0f
            if (fill > 0f) drawRoundRect(
                Brush.horizontalGradient(if (rtl) listOf(accent, accent2) else listOf(accent2, accent), startX = x0, endX = x0 + fill),
                topLeft = androidx.compose.ui.geometry.Offset(x0, cy - h / 2),
                size = androidx.compose.ui.geometry.Size(fill.coerceAtLeast(h), h), cornerRadius = r
            )
            marks.forEach { m ->
                val x = if (rtl) size.width * (1f - m) else size.width * m
                drawLine(Color.White.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(x, cy - h / 2 - 2.dp.toPx()), androidx.compose.ui.geometry.Offset(x, cy + h / 2 + 2.dp.toPx()), 1.5.dp.toPx())
            }
            val tx = if (rtl) size.width - fill else fill
            val tr = 6.dp.toPx() + 3.dp.toPx() * grow
            drawCircle(
                Brush.radialGradient(listOf(accent.copy(alpha = 0.55f * (if (modernSeek) 0.4f + 0.6f * grow else grow)), Color.Transparent), center = androidx.compose.ui.geometry.Offset(tx, cy), radius = tr * 2.6f),
                radius = tr * 2.6f, center = androidx.compose.ui.geometry.Offset(tx, cy)
            )
            drawCircle(Color.White, radius = tr, center = androidx.compose.ui.geometry.Offset(tx, cy))
        }
    }
}

/** The player's "more" sheet: love, playlists, radio, artist, sleep timer. */
@Composable
private fun PlayerMoreSheet(
    app: AsMusicApp,
    s: Song,
    streaming: Boolean,
    onDismiss: () -> Unit,
    onPlaylist: () -> Unit,
    onParts: () -> Unit,
    onClosePlayer: () -> Unit
) {
    val favs by app.library.favorites.collectAsState()
    val sleepLeft by app.player.sleepLeft.collectAsState()
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var sleepOpen by remember { mutableStateOf(false) }
    var eqOpen by remember { mutableStateOf(false) }
    val eq by app.prefs.eq.collectAsState()
    TarabSheet(onDismiss) {
        SheetSongHeader(s, if (streaming) "${s.artist}  ·  Streaming" else s.artist)
        SheetQuickRow {
            if (!streaming) {
                val fav = s.id in favs
                SheetTile(AsIcons.Heart, if (fav) "Loved" else "Love", on = fav) { app.library.toggleFavorite(s) }
                SheetTile(AsIcons.PlaylistAdd, "Playlist") { onPlaylist() }
            } else {
                SheetTile(AsIcons.Download, "Save") {
                    if (app.player.saveCurrentStream(app.downloads)) {
                        android.widget.Toast.makeText(ctx, com.ahmedsoliman.asmusic.core.tr("Saving to your library"), android.widget.Toast.LENGTH_SHORT).show()
                    }
                    onDismiss()
                }
            }
            SheetTile(AsIcons.Radio, "Radio") {
                onDismiss()
                startRadio(app, scope, "${s.artist} ${s.title}") { note ->
                    android.widget.Toast.makeText(ctx, com.ahmedsoliman.asmusic.core.tr(note), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (!s.artist.startsWith("Unknown")) SheetItem(AsIcons.Person, "Go to artist", s.artist) {
            ArtistPageStore.open.value = s.artist; onDismiss(); onClosePlayer()
        }
        if (!app.player.casting && (!streaming || com.ahmedsoliman.asmusic.core.SongFacts.vidOf(s).isNotEmpty()))
            SheetItem(AsIcons.Tv, "Watch the clip", "Here or in a small window over other apps") { com.ahmedsoliman.asmusic.ClipActivity.open(ctx, s); onDismiss() }
        if (!streaming && !app.player.casting) SheetItem(AsIcons.Playlist, "Parts of the song", "Jump to a verse, or skip the introduction") { onParts() }
        val part by app.player.part.collectAsState()
        if (!app.player.casting) SheetItem(
            AsIcons.Repeat, "Repeat a part", if (part != null) "On. Tap to stop" else "Tap where it starts, then where it ends"
        ) {
            if (part != null) app.player.partOff()
            else if (!app.player.partStart()) android.widget.Toast.makeText(ctx, com.ahmedsoliman.asmusic.core.tr("Nothing playing"), android.widget.Toast.LENGTH_SHORT).show()
            onDismiss()
        }
        // a station or a surah has no composer
        if (!streaming || com.ahmedsoliman.asmusic.core.SongFacts.vidOf(s).isNotEmpty()) SheetItem(AsIcons.Info, "About this song", "Who wrote and composed it, album, meaning") { SongInfoStore.open.value = s; onDismiss() }
        if (!streaming) {
            SheetItem(AsIcons.Mic, "Sing it in the studio", "Without the singer's voice, with a score") { StudioStore.open.value = StudioPage.Sing(s); onDismiss() }
            SheetItem(AsIcons.Tv, "Status video", "A part of the song with its words, for WhatsApp") { StudioStore.open.value = StudioPage.Video(s, app.player.position.value); onDismiss() }
            SheetItem(AsIcons.Tune, "Instrument mixer", "Drums, bass, voice and the rest, each with its own volume") { StudioStore.open.value = StudioPage.Mixer(s); onDismiss() }
            SheetItem(AsIcons.LibraryMusic, "Chords and maqam", "For whoever plays an instrument") { StudioStore.open.value = StudioPage.Players(s); onDismiss() }
            SheetItem(AsIcons.Sparkles, "Bring old recordings back", "Takes out hiss and crackle, your file stays") { StudioStore.open.value = StudioPage.Clean(s); onDismiss() }
        }
        SheetItem(AsIcons.Equalizer, "Equalizer", eq.label) { eqOpen = !eqOpen }
        // stays open while you try them, the sound changes at once
        androidx.compose.animation.AnimatedVisibility(eqOpen) {
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(start = 58.dp, end = 8.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                com.ahmedsoliman.asmusic.core.EqPreset.entries.forEach { p ->
                    SheetChip(p.label, on = p == eq) { app.prefs.setEq(p); app.player.applyAudioSettings() }
                }
            }
        }
        SheetItem(
            AsIcons.History, "Sleep timer",
            when {
                sleepLeft <= 0 -> "Off"
                sleepLeft == 1 -> "On, about a minute left"
                else -> "On, $sleepLeft min left"
            }
        ) { sleepOpen = !sleepOpen }
        androidx.compose.animation.AnimatedVisibility(sleepOpen) {
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(start = 58.dp, end = 8.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(15, 30, 45, 60).forEach { m ->
                    SheetChip("$m min") { app.player.startSleepTimer(m); onDismiss() }
                }
                SheetChip("End of song") { app.player.sleepAtEndOfTrack(); onDismiss() }
                if (sleepLeft > 0) SheetChip("Turn off", MaterialTheme.colorScheme.error) { app.player.cancelSleepTimer(); onDismiss() }
            }
        }
    }
}

@Composable
private fun SheetChip(label: String, color: Color = MaterialTheme.colorScheme.primary, on: Boolean = false, onClick: () -> Unit) {
    Text(
        label, color = if (on) MaterialTheme.colorScheme.onPrimary else color, style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) color else color.copy(alpha = 0.14f))
            .bounceClick(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp)
    )
}
