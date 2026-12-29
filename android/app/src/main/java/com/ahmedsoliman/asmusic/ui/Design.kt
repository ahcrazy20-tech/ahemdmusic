package com.ahmedsoliman.asmusic.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sin

/*
 * Tarab design kit: glass surfaces, brand gradients, press feedback, shimmer
 * skeletons, empty states and the live visualizer. Every screen builds on these
 * so spacing, corners and motion feel the same everywhere.
 */

object Tk {
    val gutter = 16.dp
    val radius = 22.dp
    val radiusSmall = 14.dp
}

/** Frosted surface: translucent fill and a light hairline edge. */
fun Modifier.glass(shape: Shape = RoundedCornerShape(Tk.radius), strength: Float = 1f): Modifier = composed {
    val dark = LocalDark.current
    val fill = if (dark) Color.White.copy(alpha = 0.07f * strength) else Color.White.copy(alpha = 0.72f)
    val edge = if (dark) Brush.linearGradient(listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.03f)))
    else Brush.linearGradient(listOf(Color.White, Color(0x22000000)))
    this.clip(shape).background(fill).border(1.dp, edge, shape)
}

/** Brand gradient brush (accent to secondary). */
@Composable
fun brandBrush(alpha: Float = 1f): Brush {
    val b = LocalBrand.current
    return Brush.linearGradient(b.map { it.copy(alpha = alpha) })
}

/** Scales down a little while pressed, springs back: every tap feels physical. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.bounceClick(enabled: Boolean = true, onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.94f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press"
    )
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .combinedClickable(interactionSource = source, indication = androidx.compose.material3.ripple(), enabled = enabled, onLongClick = onLongClick, onClick = onClick)
}

/** Moving highlight for loading placeholders. */
fun Modifier.shimmer(shape: Shape = RoundedCornerShape(12.dp)): Modifier = composed {
    val t = rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(-1f, 2f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "x")
    val base = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val hi = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    this.clip(shape).drawBehind {
        val w = size.width
        drawRect(
            Brush.linearGradient(
                listOf(base, hi, base),
                start = Offset(w * x - w, 0f),
                end = Offset(w * x, size.height)
            )
        )
    }
}

/** Skeleton for one list row while songs load. */
@Composable
fun SkeletonRow() {
    Row(Modifier.fillMaxWidth().padding(horizontal = Tk.gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).shimmer(RoundedCornerShape(12.dp)))
        Column(Modifier.padding(start = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth(0.7f).height(14.dp).shimmer())
            Box(Modifier.fillMaxWidth(0.4f).height(11.dp).shimmer())
        }
    }
}

/** Skeleton for a big artwork card in a carousel. */
@Composable
fun SkeletonCard(size: Dp = 150.dp) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(size).shimmer(RoundedCornerShape(Tk.radius)))
        Box(Modifier.width(size * 0.8f).height(12.dp).shimmer())
        Box(Modifier.width(size * 0.5f).height(10.dp).shimmer())
    }
}

/** Big headline with the brand gradient running through the letters. */
@Composable
fun BrandTitle(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.headlineLarge) {
    Text(text, modifier = modifier, style = style.copy(brush = brandBrush()), fontWeight = FontWeight.Black)
}

/** Round icon badge with the brand gradient and a soft glow. */
@Composable
fun GlowIcon(icon: ImageVector, size: Dp = 72.dp) {
    val b = LocalBrand.current
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size * 1.6f)) {
        Box(
            Modifier.size(size * 1.6f).drawBehind {
                drawCircle(Brush.radialGradient(listOf(b.first().copy(alpha = 0.35f), Color.Transparent)))
            }
        )
        Box(
            Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(b)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.45f))
        }
    }
}

/** Polished empty state: glowing icon, short title, one calm line. */
@Composable
fun FancyEmpty(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        GlowIcon(icon)
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (subtitle.isNotBlank()) Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/** Pill button filled with the brand gradient. */
@Composable
fun GradientButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .bounceClick(onClick = onClick)
            .clip(RoundedCornerShape(50))
            .background(brandBrush())
            .padding(horizontal = 22.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Live visualizer. Uses the real audio (Android's Visualizer on the player's
 * session) when the microphone permission is granted, since Android requires it
 * for this API; otherwise it animates smoothly in time with play/pause.
 */
@Composable
fun AudioBars(
    sessionId: Int,
    playing: Boolean,
    modifier: Modifier = Modifier,
    bars: Int = 32,
    colors: List<Color> = LocalBrand.current
) {
    val ctx = LocalContext.current
    val modernBars = TarabStyle.current.value
    val levels = remember(bars) { FloatArray(bars) }
    var frame by remember { mutableStateOf(0) }
    val allowed = remember {
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    var real by remember { mutableStateOf(false) }
    DisposableEffect(sessionId, allowed, playing, bars) {
        var v: android.media.audiofx.Visualizer? = null
        if (allowed && playing && sessionId > 0) runCatching {
            v = android.media.audiofx.Visualizer(sessionId).apply {
                captureSize = android.media.audiofx.Visualizer.getCaptureSizeRange()[0].coerceAtLeast(128)
                setDataCaptureListener(object : android.media.audiofx.Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(vis: android.media.audiofx.Visualizer?, w: ByteArray?, rate: Int) {}
                    override fun onFftDataCapture(vis: android.media.audiofx.Visualizer?, fft: ByteArray?, rate: Int) {
                        val f = fft ?: return
                        val n = f.size / 2
                        for (i in 0 until bars) {
                            // log-ish spread so the bass doesn't take every bar
                            val k = (1 + (i * i * (n - 2)) / (bars * bars)).coerceIn(1, n - 1)
                            val re = f[2 * k].toFloat(); val im = f[2 * k + 1].toFloat()
                            val mag = (kotlin.math.ln(1f + kotlin.math.sqrt(re * re + im * im)) / 4.5f).coerceIn(0f, 1f)
                            levels[i] = levels[i] * 0.55f + mag * 0.45f
                        }
                        frame++
                    }
                }, android.media.audiofx.Visualizer.getMaxCaptureRate() / 2, false, true)
                enabled = true
            }
            real = true
        }.onFailure { real = false }
        onDispose { runCatching { v?.enabled = false; v?.release() }; real = false }
    }
    // paused: the bars rest, and so does the processor
    val phase = if (!playing || real) 0.6f else {
        val t = rememberInfiniteTransition(label = "bars")
        t.animateFloat(0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "p").value
    }
    val energy by animateFloatAsState(if (playing) 1f else 0.12f, tween(600, easing = FastOutSlowInEasing), label = "e")
    Canvas(modifier) {
        if (frame < 0) return@Canvas
        val gap = size.width / bars
        val w = gap * (if (modernBars) 0.48f else 0.55f)
        val brush = Brush.verticalGradient(colors.reversed())
        for (i in 0 until bars) {
            val sim = 0.25f + 0.75f * abs(sin(phase * (1 + i % 3) + i * 0.6f)) * (0.5f + 0.5f * abs(sin(phase * 0.5f + i)))
            val lv = if (real) levels[i].coerceAtLeast(0.06f) else sim * energy
            val heightFactor = when {
                !modernBars -> lv
                !playing -> 0.09f + 0.32f * abs(sin(i * 0.51f)) * abs(sin(i * 0.14f))
                else -> kotlin.math.sqrt(lv.coerceIn(0f, 1f))
            }
            val h = (size.height * heightFactor).coerceAtLeast(w)
            drawRoundRect(
                brush = brush,
                topLeft = Offset(i * gap + (gap - w) / 2, (size.height - h) / 2),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 2, w / 2)
            )
        }
    }
}
