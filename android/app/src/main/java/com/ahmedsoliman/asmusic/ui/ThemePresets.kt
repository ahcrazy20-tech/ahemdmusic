@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.AsMusicApp

private data class Preset(
    val name: String,
    val note: String,
    val theme: Int,
    val mode: ThemeMode,
    val cover: Boolean,
    val top: Color, val bottom: Color, val a: Color, val b: Color
)

/** One-tap looks: pink and gold, night blue, AMOLED black, and colours from the cover. */
@Composable
fun ThemePresets(app: AsMusicApp) {
    val accent by app.prefs.accent.collectAsState()
    val mode by app.prefs.themeMode.collectAsState()
    val cover by app.prefs.coverColors.collectAsState()
    val night = AsThemes.indexOfFirst { it.name == "Ocean" }.coerceAtLeast(0)
    val presets = listOf(
        Preset("Pink & gold", "Tarab signature", 0, ThemeMode.DARK, false, Color(0xFF2B0B3A), Color(0xFF09060F), Color(0xFFFF5C8A), Color(0xFFFFB25C)),
        Preset("Night blue", "Cool and calm", night, ThemeMode.DARK, false, Color(0xFF071A33), Color(0xFF05080F), Color(0xFF4DA3FF), Color(0xFF7FE7FF)),
        Preset("AMOLED black", "Pure black, saves battery", 0, ThemeMode.AMOLED, false, Color.Black, Color.Black, Color(0xFFFF5C8A), Color(0xFFFFB25C)),
        Preset("Cover colours", "Follows the playing song", 0, ThemeMode.DARK, true, Color(0xFF2A1040), Color(0xFF0A0710), Color(0xFFB45CFF), Color(0xFF5CFFD0)),
        Preset("Ramadan", "Gold and night", AsThemes.indexOfFirst { it.name == "Gold" }.coerceAtLeast(0), ThemeMode.DARK, false, Color(0xFF1E2A12), Color(0xFF0A0F06), Color(0xFFFFC53D), Color(0xFF9BF3D8)),
        Preset("Eid", "Festive rose gold", AsThemes.indexOfFirst { it.name == "Rose Gold" }.coerceAtLeast(0), ThemeMode.DARK, false, Color(0xFF3A1A24), Color(0xFF130A0C), Color(0xFFF7A7A0), Color(0xFFFFD9C9)),
        Preset("Winter", "Cold and quiet", AsThemes.indexOfFirst { it.name == "Mono Ink" }.coerceAtLeast(0), ThemeMode.DARK, false, Color(0xFF161B2B), Color(0xFF0B0B0C), Color(0xFFBFD7FF), Color(0xFFE8E8F0)),
        Preset("Summer", "Warm sunset", AsThemes.indexOfFirst { it.name == "Sunset" }.coerceAtLeast(0), ThemeMode.DARK, false, Color(0xFF3A1A08), Color(0xFF0E0A0A), Color(0xFFFF7A45), Color(0xFFFFC46B)),
        Preset("Light", "Bright and clean", 0, ThemeMode.LIGHT, false, Color(0xFFFFF1F5), Color(0xFFFBF8FC), Color(0xFFE0457B), Color(0xFFE08A2E))
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        presets.forEach { p ->
            val on = mode == p.mode.name && cover == p.cover && (p.cover || accent == p.theme)
            val shape = RoundedCornerShape(22.dp)
            Column(
                Modifier.width(128.dp).clip(shape).bounceClick {
                    app.prefs.setAccent(p.theme); app.prefs.setThemeMode(p.mode.name); app.prefs.setCoverColors(p.cover)
                }
            ) {
                Box(
                    Modifier.fillMaxWidth().height(150.dp).clip(shape)
                        .background(Brush.verticalGradient(listOf(p.top, p.bottom)))
                        .border(if (on) 3.dp else 1.dp, if (on) p.a else Color.White.copy(alpha = 0.15f), shape)
                        .padding(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.fillMaxWidth(0.7f).height(10.dp).clip(CircleShape).background(Brush.horizontalGradient(listOf(p.a, p.b))))
                        Box(Modifier.fillMaxWidth(0.45f).height(7.dp).clip(CircleShape).background(Color.Gray.copy(alpha = 0.5f)))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            repeat(2) { Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(listOf(p.a, p.b)))) }
                        }
                    }
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(22.dp).clip(RoundedCornerShape(11.dp))
                            .background(Color.White.copy(alpha = if (p.mode == ThemeMode.LIGHT) 0.8f else 0.1f))
                    )
                }
                Text(p.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
                Text(p.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val hijriMonth = remember { runCatching { android.icu.util.IslamicCalendar().get(android.icu.util.Calendar.MONTH) }.getOrDefault(-1) }
    val season = when (hijriMonth) {
        8 -> "Ramadan Kareem. Try the Ramadan look above."
        9 -> "Eid Mubarak. Try the Eid look above."
        else -> null
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (season != null) Text(season, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        val anim by app.prefs.animBg.collectAsState()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Animated background", style = MaterialTheme.typography.bodyLarge)
                Text("Slow drifting colours. Uses a little more battery.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            androidx.compose.material3.Switch(checked = anim, onCheckedChange = { app.prefs.setAnimBg(it) })
        }
        Text("App icon (may take a few seconds to change on the home screen)", style = MaterialTheme.typography.bodyMedium)
        var iconNow by remember { mutableStateOf(com.ahmedsoliman.asmusic.core.AppIcons.current(ctx)) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.ahmedsoliman.asmusic.core.AppIcons.CHOICES.forEach { (label, alias) ->
                androidx.compose.material3.FilterChip(
                    selected = iconNow == alias,
                    onClick = { runCatching { com.ahmedsoliman.asmusic.core.AppIcons.set(ctx, alias); iconNow = alias } },
                    label = { Text(label) }
                )
            }
        }
    }
}
