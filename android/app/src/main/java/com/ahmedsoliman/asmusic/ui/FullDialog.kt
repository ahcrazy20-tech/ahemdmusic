package com.ahmedsoliman.asmusic.ui

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * A dialog that really covers the screen. From Android 15 on a normal one starts below the
 * status bar but is still as tall as the whole screen, so its last lines (the box you type
 * in, for one) fell off the bottom edge. Here the window takes the whole screen, and the
 * content keeps clear of the bars with statusBarsPadding / navigationBarsPadding.
 */
@Composable
fun FullDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val edge = Build.VERSION.SDK_INT >= 35
    // the very first dialog after opening the app sometimes missed that Arabic runs right to left
    val way = LocalLayoutDirection.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = !edge)
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.let {
                if (edge) coverScreen(it)
                // the padding below makes room for the keyboard; left to itself the phone pushed the
                // whole page up as well, and the title and the last answers went off the top.
                // (Before Android 11 only the phone can do it: there the padding stays empty.)
                if (Build.VERSION.SDK_INT >= 30) it.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
            }
        }
        val room = if (!edge && Build.VERSION.SDK_INT >= 30) Modifier.padding(bottom = keyboardHeight(window)) else Modifier.imePadding()
        Box(room, propagateMinConstraints = true) { CompositionLocalProvider(LocalLayoutDirection provides way, content = content) }
    }
}

/**
 * How much of the window the keyboard covers. Android 11 to 14: the window itself uses up the
 * news about the keyboard before the content hears of it, so it is read one step earlier.
 */
@Composable
private fun keyboardHeight(window: android.view.Window?): Dp {
    var px by remember { mutableStateOf(0) }
    DisposableEffect(window) {
        val decor = window?.decorView
        if (decor != null) {
            ViewCompat.setOnApplyWindowInsetsListener(decor) { v, i ->
                val bars = i.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                px = (i.getInsets(WindowInsetsCompat.Type.ime()).bottom - bars).coerceAtLeast(0)
                ViewCompat.onApplyWindowInsets(v, i)
            }
            ViewCompat.requestApplyInsets(decor)
        }
        onDispose { if (decor != null) ViewCompat.setOnApplyWindowInsetsListener(decor, null) }
    }
    return with(LocalDensity.current) { px.toDp() }
}

private fun coverScreen(w: android.view.Window) {
    if (Build.VERSION.SDK_INT < 35 || w.attributes.height == WindowManager.LayoutParams.MATCH_PARENT) return
    @Suppress("DEPRECATION")
    w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR)
    w.attributes = w.attributes.apply {
        fitInsetsTypes = 0
        fitInsetsSides = 0
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }
    w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
}
