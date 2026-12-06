@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Song

/*
 * Tarab bottom sheets: one look for every "more" menu. A sheet slides up from the
 * bottom with a brand handle, a header that shows what you are acting on, a row
 * of big quick-action tiles and then icon rows. Replaces the plain text dialogs.
 */

/** The shared sheet frame: rounded top, brand handle, scrolls when it is tall. */
@Composable
fun TarabSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val dark = LocalDark.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = Color.Black.copy(alpha = if (dark) 0.6f else 0.35f),
        tonalElevation = 0.dp,
        dragHandle = {
            Box(
                Modifier.padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 40.dp, height = 5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(brandBrush(0.85f))
            )
        }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = 14.dp),
            content = content
        )
    }
}

/** Cover, title and artist of the song the sheet is about. */
@Composable
fun SheetSongHeader(song: Song, subtitle: String = song.artist) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(14.dp))
        ) { SongArt(song = song, size = 58, rounded = 14) }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                song.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Plain title header for sheets that are not about one song. */
@Composable
fun SheetTitle(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        if (!subtitle.isNullOrBlank()) Text(
            subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Row of big tiles for the actions people use most. */
@Composable
fun SheetQuickRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

@Composable
fun RowScope.SheetTile(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val bg by animateColorAsState(
        if (on) primary.copy(alpha = 0.22f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
        tween(250), label = "tile"
    )
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .bounceClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() }
            .padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, null, tint = if (on) primary else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
        Text(
            label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, color = if (on) primary else MaterialTheme.colorScheme.onSurface
        )
    }
}

/** One action row: tinted icon badge, label, optional second line. */
@Composable
fun SheetItem(
    icon: ImageVector,
    label: String,
    sub: String? = null,
    danger: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) { Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp)) }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (!sub.isNullOrBlank()) Text(
                sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        trailing?.invoke()
    }
}

/** Thin divider used between groups inside a sheet. */
@Composable
fun SheetDivider() {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).height(1.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
    )
}

/**
 * Pick a playlist for a song. Shows each list's cover (its first song) and size,
 * ticks the lists that already hold the song, and can make a new list on the spot.
 */
@Composable
fun PlaylistPickerSheet(app: AsMusicApp, song: Song, onDismiss: () -> Unit) {
    val playlists by app.library.playlists.collectAsState()
    var naming by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var name by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    TarabSheet(onDismiss) {
        SheetSongHeader(song, "Add to playlist")
        SheetDivider()
        if (naming) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text("New playlist") }, modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.width(8.dp))
                GradientButton("Create") {
                    val n = name.trim()
                    if (n.isNotEmpty()) {
                        val p = app.library.createPlaylist(n)
                        app.library.addToPlaylist(song, p)
                        onDismiss()
                    }
                }
            }
        } else {
            SheetItem(AsIcons.Add, "New playlist", "Make a list and add this song") { naming = true }
        }
        playlists.forEach { p ->
            val has = song.id in p.songIds
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !has) { app.library.addToPlaylist(song, p); onDismiss() }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlaylistCover(app, p, size = 42)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(p.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (p.songIds.size == 1) "1 song" else "${p.songIds.size} songs",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (has) Box(
                    Modifier.size(26.dp).clip(CircleShape).background(brandBrush()),
                    contentAlignment = Alignment.Center
                ) { Icon(AsIcons.Check, "Already in this playlist", tint = Color.White, modifier = Modifier.size(16.dp)) }
            }
        }
    }
}

/**
 * Playlist artwork: a 2×2 mosaic of its first covers once it has four songs, the
 * first cover alone before that, or the letter tile for an empty list.
 */
@Composable
fun PlaylistCover(app: AsMusicApp, p: com.ahmedsoliman.asmusic.core.Playlist, size: Int = 50) {
    val covers = androidx.compose.runtime.remember(p.songIds) {
        p.songIds.asSequence().mapNotNull { app.library.song(it) }.take(4).toList()
    }
    val r = (size / 4.5f).dp
    when {
        covers.size >= 4 -> Column(Modifier.size(size.dp).clip(RoundedCornerShape(r))) {
            val half = size / 2
            Row { SongArt(covers[0], size = half, rounded = 0); SongArt(covers[1], size = half, rounded = 0) }
            Row { SongArt(covers[2], size = half, rounded = 0); SongArt(covers[3], size = half, rounded = 0) }
        }
        covers.isNotEmpty() -> Box(Modifier.clip(RoundedCornerShape(r))) { SongArt(covers[0], size = size, rounded = 0) }
        else -> ArtTile(seed = p.name, size = size)
    }
}
