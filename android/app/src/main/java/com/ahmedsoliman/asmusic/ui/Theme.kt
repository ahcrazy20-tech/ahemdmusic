package com.ahmedsoliman.asmusic.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A theme here is a full palette, not just an accent: two gradient stops for the
 * background wash, an accent and a secondary for highlights. The first six keep the
 * names/colours of `AppAccent.list` in MusicManager.swift so existing settings still
 * map to something familiar.
 */
data class AsTheme(
    val name: String,
    val primary: Color,
    val secondary: Color,
    val gradTop: Color,
    val gradBottom: Color,
    val surface: Color
)

val AsThemes = listOf(
    AsTheme("Ocean", Color(0xFF4DA3FF), Color(0xFF7FE7FF), Color(0xFF071427), Color(0xFF0B0B12), Color(0xFF121C2B)),
    AsTheme("Violet", Color(0xFF8B5CF6), Color(0xFFD9A7FF), Color(0xFF150E2B), Color(0xFF0B0B12), Color(0xFF1C1430)),
    AsTheme("Sunset", Color(0xFFFF7A45), Color(0xFFFFC46B), Color(0xFF2A1108), Color(0xFF0E0A0A), Color(0xFF2A1811)),
    AsTheme("Mint", Color(0xFF2FD3A5), Color(0xFF9BF3D8), Color(0xFF05201A), Color(0xFF0A0F0E), Color(0xFF0E2620)),
    AsTheme("Ruby", Color(0xFFFF4D6D), Color(0xFFFF9BB0), Color(0xFF2A0812), Color(0xFF110509), Color(0xFF2B1019)),
    AsTheme("Gold", Color(0xFFFFC53D), Color(0xFFFFE9A8), Color(0xFF2A2005), Color(0xFF12100A), Color(0xFF2A2310)),
    AsTheme("Jeddah Sea", Color(0xFF16C7D6), Color(0xFF6FF2E0), Color(0xFF04202A), Color(0xFF07121A), Color(0xFF0B2933)),
    AsTheme("Rose Gold", Color(0xFFF7A7A0), Color(0xFFFFD9C9), Color(0xFF2B1418), Color(0xFF130A0C), Color(0xFF2E1A1D)),
    AsTheme("Nebula", Color(0xFF9B8CFF), Color(0xFFFF8BD1), Color(0xFF130C2E), Color(0xFF0A0715), Color(0xFF1B1440)),
    AsTheme("Matrix", Color(0xFF3DFF88), Color(0xFFB6FFD0), Color(0xFF031206), Color(0xFF050A06), Color(0xFF0A2013)),
    AsTheme("Mono Ink", Color(0xFFE8E8F0), Color(0xFFA8A8B8), Color(0xFF161618), Color(0xFF0B0B0C), Color(0xFF1C1C20)),
    AsTheme("Desert Sand", Color(0xFFE0A96D), Color(0xFFF6D9B0), Color(0xFF2A2014), Color(0xFF14100B), Color(0xFF2B2318))
)

/** Kept so older call sites (Settings accent row) still compile. */
val AccentColors = AsThemes.map { it.name to it.primary }

enum class ThemeMode(val label: String) {
    SYSTEM("Follow system"), DARK("Dark"), LIGHT("Light"), AMOLED("AMOLED black");

    companion object {
        fun from(s: String?) = entries.firstOrNull { it.name == s } ?: DARK
    }
}

/** The background wash for the current theme, read by AppRoot. */
val LocalAppGradient = staticCompositionLocalOf { Brush.verticalGradient(listOf(Color.Black, Color.Black)) }

@Composable
fun AsMusicTheme(
    themeIndex: Int,
    mode: ThemeMode = ThemeMode.DARK,
    dynamicColor: Boolean = false,
    accentOverride: Color? = null,
    content: @Composable () -> Unit
) {
    val base = AsThemes[themeIndex.coerceIn(0, AsThemes.lastIndex)]
    // "Colours from the cover": swap in the artwork's colour, keeping the theme's
    // dark gradient so text contrast stays the same.
    val t = if (accentOverride == null) base else base.copy(
        primary = accentOverride,
        secondary = accentOverride.lighten(0.35f),
        gradTop = accentOverride.darken(0.82f),
        surface = base.surface.blend(accentOverride, 0.08f)
    )
    val systemDark = isSystemInDarkTheme()
    val dark = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        else -> true
    }
    val amoled = mode == ThemeMode.AMOLED
    val ctx = LocalContext.current

    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= 31 && dark ->
            dynamicDarkColorScheme(ctx).let {
                if (amoled) it.copy(background = Color.Black, surface = Color(0xFF0A0A0A)) else it
            }

        dynamicColor && Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)

        dark -> darkColorScheme(
            primary = t.primary,
            onPrimary = Color.Black,
            secondary = t.secondary,
            onSecondary = Color.Black,
            background = if (amoled) Color.Black else t.gradBottom,
            onBackground = Color(0xFFF2F2F7),
            surface = if (amoled) Color(0xFF080808) else t.surface,
            onSurface = Color(0xFFF2F2F7),
            surfaceVariant = if (amoled) Color(0xFF121212) else t.surface.lighten(0.06f),
            onSurfaceVariant = Color(0xFFB9B9C6),
            primaryContainer = t.primary.copy(alpha = 0.22f),
            onPrimaryContainer = Color(0xFFF2F2F7),
            outline = Color(0xFF3A3A46)
        )

        else -> lightColorScheme(
            primary = t.primary.darken(0.12f),
            secondary = t.secondary.darken(0.15f),
            background = Color(0xFFFBF9FC),
            surface = Color.White,
            surfaceVariant = Color(0xFFF0EEF5),
            onSurfaceVariant = Color(0xFF55525E)
        )
    }

    val gradient = when {
        amoled -> Brush.verticalGradient(listOf(Color.Black, Color.Black))
        dark -> Brush.verticalGradient(listOf(t.gradTop, t.gradBottom, Color.Black))
        // Opaque on purpose: an alpha gradient here was painted over the dark window
        // background, which made light mode look dark with black text on it.
        else -> Brush.verticalGradient(
            listOf(Color.White.blend(t.primary, 0.12f), Color(0xFFFBF9FC), Color.White)
        )
    }

    CompositionLocalProvider(LocalAppGradient provides gradient) {
        MaterialTheme(colorScheme = scheme, typography = AsTypography, shapes = AsShapes) {
            // The screens sit on the gradient Box, not on a Surface, so without this
            // every Text that doesn't set a colour fell back to black — that is what
            // made song titles in Discover and the mini player nearly invisible.
            CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides scheme.onBackground,
                content = content
            )
        }
    }
}

private val baseType = androidx.compose.material3.Typography()

/** Bolder, tighter headings; body text unchanged so Arabic stays easy to read. */
val AsTypography = androidx.compose.material3.Typography(
    displaySmall = baseType.displaySmall.copy(fontWeight = FontWeight.Black),
    headlineLarge = baseType.headlineLarge.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp),
    headlineMedium = baseType.headlineMedium.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp),
    headlineSmall = baseType.headlineSmall.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.25).sp),
    titleLarge = baseType.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = baseType.titleMedium.copy(fontWeight = FontWeight.Bold),
    titleSmall = baseType.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = baseType.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = baseType.labelMedium.copy(fontWeight = FontWeight.SemiBold)
)

/** Softer, rounder corners everywhere (buttons, cards, dialogs, sheets). */
val AsShapes = androidx.compose.material3.Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

/**
 * A readable accent from a cover's average colour: keeps the hue, lifts the
 * saturation and brightness so a dark or greyish cover still gives a vivid accent.
 */
fun coverAccent(avg: Int): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(avg, hsv)
    hsv[1] = hsv[1].coerceIn(0.45f, 0.85f)
    hsv[2] = hsv[2].coerceIn(0.80f, 1f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

private fun Color.blend(other: Color, f: Float) = Color(
    red + (other.red - red) * f,
    green + (other.green - green) * f,
    blue + (other.blue - blue) * f,
    1f
)

private fun Color.lighten(f: Float) = Color(
    red + (1f - red) * f, green + (1f - green) * f, blue + (1f - blue) * f, alpha
)

private fun Color.darken(f: Float) = Color(red * (1 - f), green * (1 - f), blue * (1 - f), alpha)
