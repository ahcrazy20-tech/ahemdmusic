package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.sp
import com.ahmedsoliman.asmusic.core.Song

/**
 * Real cover art for a song, falling back to the gradient tile while (or if) no
 * artwork can be found. Loading is kicked off lazily the first time a song scrolls
 * into view, then cached on disk and in memory by [com.ahmedsoliman.asmusic.core.Artwork].
 */
@Composable
fun SongArt(song: Song, size: Int = 48, rounded: Int = size / 6) {
    // Start from the in-memory cache (free), then decode from disk on IO if needed.
    var bitmap by androidx.compose.runtime.remember(song.id) {
        androidx.compose.runtime.mutableStateOf(
            com.ahmedsoliman.asmusic.core.Artwork.cached(song.id)
        )
    }
    androidx.compose.runtime.LaunchedEffect(song.id) {
        if (bitmap == null) {
            bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.ahmedsoliman.asmusic.core.Artwork.load(song.id)
            }
        }
        if (bitmap == null) com.ahmedsoliman.asmusic.core.Artwork.ensure(song)
        // Watch the artwork counter from a flow instead of composition: reading it in
        // composition recomposed every visible cover each time any one of them loaded.
        androidx.compose.runtime.snapshotFlow { com.ahmedsoliman.asmusic.core.Artwork.version }.collect {
            com.ahmedsoliman.asmusic.core.Artwork.cached(song.id)?.let { if (it !== bitmap) bitmap = it }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        androidx.compose.foundation.Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = song.title,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier
                .size(size.dp)
                .clip(RoundedCornerShape(rounded.dp))
        )
    } else {
        ArtTile(seed = song.title, size = size)
    }
}

/**
 * Thumbnail for a search result. It goes through the same [SongArt] cache the player
 * uses for streams (id `stream:<vid>`), so the cover is already there when you tap it.
 * The track length sits on the corner like on YouTube.
 */
@Composable
fun ResultArt(r: com.ahmedsoliman.asmusic.core.SearchResult, size: Int = 56) {
    val pseudo = remember(r.vid) {
        Song(
            id = "stream:" + r.vid.ifBlank { r.title.hashCode().toString() },
            title = r.title,
            artist = r.artist,
            path = "",
            artworkUrl = r.thumbnail
        )
    }
    Box {
        SongArt(song = pseudo, size = size, rounded = size / 5)
        if (r.durationSec > 0) {
            Text(
                com.ahmedsoliman.asmusic.core.formatDuration(r.durationSec),
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.7f))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
    }
}

/** Artwork stand-in: a gradient tile with the first letter, keyed off the title. */
@Composable
fun ArtTile(seed: String, size: Int = 48, label: String? = null) {
    val palette = listOf(
        Color(0xFFFF5C8A) to Color(0xFFFFB25C), Color(0xFF8B5CF6) to Color(0xFFFF7AD9),
        Color(0xFF4DA3FF) to Color(0xFF7FFFD4), Color(0xFFFF7A45) to Color(0xFFFFD36B),
        Color(0xFF2FD3A5) to Color(0xFF4DA3FF), Color(0xFFB45CFF) to Color(0xFF5C8AFF)
    )
    val i = (seed.hashCode().let { if (it < 0) -it else it }) % palette.size
    val (c, c2) = palette[i]
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size / 6).dp))
            .background(Brush.linearGradient(listOf(c, c2))),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = (label ?: seed).trim().take(1).uppercase(),
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size / 2.4).sp
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    song: Song,
    playing: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null
) {
    val primary = MaterialTheme.colorScheme.primary
    // Fades in and out instead of snapping when the playing song or selection changes.
    val rowBg by androidx.compose.animation.animateColorAsState(
        when {
            selected -> primary.copy(alpha = 0.30f)
            playing -> primary.copy(alpha = 0.13f)
            else -> primary.copy(alpha = 0f)
        },
        androidx.compose.animation.core.tween(320), label = "row"
    )
    val brand = LocalBrand.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(rowBg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Brand bar on the left edge of the playing row.
        androidx.compose.animation.AnimatedVisibility(
            visible = playing || selected,
            enter = androidx.compose.animation.expandHorizontally() + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkHorizontally() + androidx.compose.animation.fadeOut()
        ) {
            Box(
                Modifier.padding(end = 6.dp).size(width = 3.dp, height = 30.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Brush.verticalGradient(brand))
            )
        }
        Box(contentAlignment = Alignment.Center) {
            SongArt(song = song, size = 42, rounded = 10)
            if (playing) Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) { MiniBars(Modifier.size(18.dp)) }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            RawText(
                song.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (playing) FontWeight.Bold else FontWeight.Medium,
                color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                VerifiedMark(song.id)
                Text(
                    if (favorite) "♥  ${song.artist}" else song.artist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        IconButton(onClick = onMenu, modifier = Modifier.size(36.dp)) {
            Icon(AsIcons.More, contentDescription = "More", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun EmptyState(title: String, subtitle: String) = FancyEmpty(AsIcons.LibraryMusic, title, subtitle)

@Composable
fun SectionHeader(text: String) {
    Row(
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(width = 4.dp, height = 14.dp).clip(RoundedCornerShape(50))
                .background(Brush.verticalGradient(LocalBrand.current))
        )
        Text(
            text,
            modifier = Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold
        )
    }
}


/** Three bars that mark the current song: they dance while it plays and stand still while it is paused. */
@Composable
fun MiniBars(modifier: Modifier = Modifier, color: Color = Color.White) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as? com.ahmedsoliman.asmusic.AsMusicApp
    val playing = app?.player?.isPlaying?.collectAsState()?.value ?: true
    if (!playing) {
        // an endless animation redraws the page 60 times a second for nothing
        androidx.compose.foundation.Canvas(modifier) { listOf(0.45f, 0.8f, 0.6f).forEachIndexed { i, h -> miniBar(i, h, color) } }
        return
    }
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "mb")
    val hs = (0 until 3).map { i ->
        t.animateFloat(
            0.25f, 1f,
            androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(380 + i * 140),
                androidx.compose.animation.core.RepeatMode.Reverse
            ), label = "b$i"
        )
    }
    androidx.compose.foundation.Canvas(modifier) {
        hs.forEachIndexed { i, h -> miniBar(i, h.value, color) }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.miniBar(i: Int, h: Float, color: Color) {
    val w = size.width / 5
    val bh = size.height * h
    drawRoundRect(
        color, topLeft = androidx.compose.ui.geometry.Offset(w * (i * 2), size.height - bh),
        size = androidx.compose.ui.geometry.Size(w, bh),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 2, w / 2)
    )
}

/**
 * Full-bleed blurred cover behind a screen. The cover is shrunk to a few pixels and
 * stretched back up, which blurs it on every Android version, then it breathes slowly.
 */
@Composable
fun CoverBackdrop(song: Song?, modifier: Modifier = Modifier, dim: Float = 0.55f) {
    val version = com.ahmedsoliman.asmusic.core.Artwork.version
    var tiny by androidx.compose.runtime.remember(song?.id) { androidx.compose.runtime.mutableStateOf<android.graphics.Bitmap?>(null) }
    androidx.compose.runtime.LaunchedEffect(song?.id, version) {
        val s = song ?: return@LaunchedEffect
        tiny = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val b = com.ahmedsoliman.asmusic.core.Artwork.cached(s.id) ?: com.ahmedsoliman.asmusic.core.Artwork.load(s.id)
                b?.let { android.graphics.Bitmap.createScaledBitmap(it, 18, 18, true) }
            }.getOrNull()
        }
    }
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "bd")
    val scale by t.animateFloat(
        1.15f, 1.45f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(14000, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            androidx.compose.animation.core.RepeatMode.Reverse
        ), label = "s"
    )
    val rot by t.animateFloat(
        -6f, 6f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(20000), androidx.compose.animation.core.RepeatMode.Reverse
        ), label = "r"
    )
    val bg = MaterialTheme.colorScheme.background
    Box(modifier.clip(RoundedCornerShape(0.dp))) {
        androidx.compose.animation.Crossfade(targetState = tiny, modifier = Modifier.matchParentSize(), label = "bdx", animationSpec = androidx.compose.animation.core.tween(900)) { bmp ->
            if (bmp != null) androidx.compose.foundation.Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; rotationZ = rot }
            ) else Box(Modifier.fillMaxSize().background(brandBrush(0.5f)))
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = dim * 0.6f),
                    0.55f to Color.Black.copy(alpha = dim),
                    1f to bg
                )
            )
        )
    }
}
