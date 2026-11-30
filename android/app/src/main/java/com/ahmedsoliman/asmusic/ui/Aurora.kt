package com.ahmedsoliman.asmusic.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Slow drifting colour glows behind the app (off by default; costs a little battery). */
@Composable
fun AuroraBackground() {
    val brand = LocalBrand.current
    val t = rememberInfiniteTransition(label = "aurora")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val b by t.animateFloat(1f, 0f, infiniteRepeatable(tween(19000, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    Canvas(Modifier.fillMaxSize()) {
        val r = size.maxDimension * 0.55f
        drawCircle(
            Brush.radialGradient(listOf(brand[0].copy(alpha = 0.22f), Color.Transparent), Offset(size.width * (0.15f + 0.7f * a), size.height * (0.2f + 0.3f * b)), r),
            r, Offset(size.width * (0.15f + 0.7f * a), size.height * (0.2f + 0.3f * b))
        )
        drawCircle(
            Brush.radialGradient(listOf(brand[1].copy(alpha = 0.18f), Color.Transparent), Offset(size.width * (0.85f - 0.7f * b), size.height * (0.8f - 0.3f * a)), r),
            r, Offset(size.width * (0.85f - 0.7f * b), size.height * (0.8f - 0.3f * a))
        )
    }
}
