package com.ahmedsoliman.asmusic.ui

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/**
 * A dialog that really covers the screen. From Android 15 on a normal one starts below the
 * status bar but is still as tall as the whole screen, so its last lines (the box you type
 * in, for one) fell off the bottom edge. Here the window takes the whole screen, and the
 * content keeps clear of the bars with statusBarsPadding / navigationBarsPadding.
 */
@Composable
fun FullDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val edge = Build.VERSION.SDK_INT >= 35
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
        Box(Modifier.imePadding(), propagateMinConstraints = true) { content() }
    }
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
