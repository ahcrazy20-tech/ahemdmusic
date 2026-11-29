package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.sp
import com.ahmedsoliman.asmusic.core.Song

/**
 * Real cover art for a song, falling back to the gradient tile while (or if) no
 * artwork can be found. Loading is kicked off lazily the first time a song scrolls
 * into view, then cached on disk and in memory by [com.ahmedsoliman.asmusic.core.Artwork].
 */
@Composable
fun SongArt(song: Song, size: Int = 48, rounded: Int = size / 6) {
    val version = com.ahmedsoliman.asmusic.core.Artwork.version
    // Start from the in-memory cache (free), then decode from disk on IO if needed.
    var bitmap by androidx.compose.runtime.remember(song.id) {
        androidx.compose.runtime.mutableStateOf(
            com.ahmedsoliman.asmusic.core.Artwork.cached(song.id)
        )
    }
    androidx.compose.runtime.LaunchedEffect(song.id, version) {
        val fromCache = com.ahmedsoliman.asmusic.core.Artwork.cached(song.id)
        if (fromCache != null) { bitmap = fromCache; return@LaunchedEffect }
        bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.ahmedsoliman.asmusic.core.Artwork.load(song.id)
        }
        com.ahmedsoliman.asmusic.core.Artwork.ensure(song)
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

/** Artwork stand-in: a gradient tile with the first letter, keyed off the title. */
@Composable
fun ArtTile(seed: String, size: Int = 48, label: String? = null) {
    val palette = listOf(
        Color(0xFF4DA3FF), Color(0xFF8B5CF6), Color(0xFFFF7A45),
        Color(0xFF2FD3A5), Color(0xFFFF4D6D), Color(0xFFFFC53D)
    )
    val i = (seed.hashCode().let { if (it < 0) -it else it }) % palette.size
    val c = palette[i]
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size / 6).dp))
            .background(Brush.linearGradient(listOf(c.copy(alpha = 0.85f), c.copy(alpha = 0.35f)))),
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

@Composable
fun SongRow(
    song: Song,
    playing: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onMenu: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SongArt(song = song, size = 48)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                song.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (playing) FontWeight.Bold else FontWeight.Medium,
                color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                if (favorite) "♥  ${song.artist}" else song.artist,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onMenu) {
            Icon(AsIcons.More, contentDescription = "More", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun EmptyState(title: String, subtitle: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun SectionHeader(text: String) {
    Text(
        text.uppercase(),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.Bold
    )
}
