package com.ahmedsoliman.asmusic

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.ahmedsoliman.asmusic.core.AppNav
import com.ahmedsoliman.asmusic.core.Talk
import com.ahmedsoliman.asmusic.ui.AsMusicTheme
import com.ahmedsoliman.asmusic.ui.LanguageScope
import com.ahmedsoliman.asmusic.ui.TalkCard
import com.ahmedsoliman.asmusic.ui.ThemeMode

/**
 * Talking to Tarab without opening it: a small card over whatever is on the screen, already
 * listening. Opened by the home-screen button, the Quick Settings tile and the app icon's menu.
 */
class TalkActivity : ComponentActivity() {

    companion object {
        fun intent(ctx: Context): Intent = Intent(ctx, TalkActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as AsMusicApp
        // so "كمّل" knows the last song even when Tarab was closed
        if (!app.safeMode) app.player.restoreSession()
        setContent {
            val accent by app.prefs.accent.collectAsState()
            val mode by app.prefs.themeMode.collectAsState()
            val dynamic by app.prefs.dynamicColor.collectAsState()
            val lang by app.prefs.lang.collectAsState()
            val going by AppNav.go.collectAsState()
            LaunchedEffect(going) { if (going != null) openApp() }
            LanguageScope(lang) {
                AsMusicTheme(accent, ThemeMode.from(mode), dynamic, null) {
                    TalkCard(app, onTalk = { begin() }, onOpenApp = { openApp() }, onClose = { Talk.stop(); finish() })
                }
            }
        }
        if (savedInstanceState == null) begin()
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); begin() }

    private fun begin() {
        when {
            // no speech service: the chat in the app can still be typed in
            !Talk.available(this) -> openApp()
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                Talk.start(application as AsMusicApp)
            else -> permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    override fun onStop() {
        super.onStop()
        // opening a page: let it finish the sentence; otherwise the microphone closes with the card
        if (isFinishing) Talk.finish() else if (!isChangingConfigurations) { Talk.stop(); finish() }
    }
}
