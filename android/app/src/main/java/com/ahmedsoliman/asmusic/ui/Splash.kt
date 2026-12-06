package com.ahmedsoliman.asmusic.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Shown once per process start; rotating the phone doesn't replay it. */
private object SplashState { var shown = false }

/** The logo springs in over the brand gradient, the wordmark fades up, then it all lifts away. */
@Composable
fun SplashOverlay() {
    var visible by remember { mutableStateOf(!SplashState.shown) }
    if (!visible) return
    val logo = remember { Animatable(0.4f) }
    val alpha = remember { Animatable(1f) }
    val word = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        SplashState.shown = true
        logo.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow))
    }
    LaunchedEffect(Unit) {
        delay(260)
        word.animateTo(1f, tween(450))
        delay(380)
        alpha.animateTo(0f, tween(380))
        visible = false
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha.value; translationY = -(1f - alpha.value) * 120f }
            .background(Brush.verticalGradient(listOf(Color(0xFF2B0B3A), Color(0xFF09060F)))),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(com.ahmedsoliman.asmusic.R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(150.dp).graphicsLayer { scaleX = logo.value; scaleY = logo.value; rotationZ = (1f - logo.value) * -40f }
            )
            Text(
                "طرب · Tarab",
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.padding(top = 4.dp).graphicsLayer { this.alpha = word.value; translationY = (1f - word.value) * 24f }
            )
        }
    }
}
