package com.ahmedsoliman.asmusic

import android.app.Application
import com.ahmedsoliman.asmusic.core.AiCore
import com.ahmedsoliman.asmusic.core.BackendHealth
import com.ahmedsoliman.asmusic.core.DownloadCenter
import com.ahmedsoliman.asmusic.core.Library
import com.ahmedsoliman.asmusic.core.PlayerController
import com.ahmedsoliman.asmusic.core.Prefs
import com.ahmedsoliman.asmusic.core.Registry
import com.ahmedsoliman.asmusic.core.Resolver
import kotlin.concurrent.thread

class AsMusicApp : Application() {

    lateinit var library: Library
        private set
    lateinit var prefs: Prefs
        private set
    lateinit var player: PlayerController
        private set
    lateinit var downloads: DownloadCenter
    lateinit var follow: com.ahmedsoliman.asmusic.core.Follow
        private set
    lateinit var ai: AiCore
        private set

    /**
     * Safe mode: if the app crashed within 20 s of starting two launches in a row, the
     * next launch skips the optional startup work (restoring the last session, the
     * backend registry refresh) so a bad saved state can't trap it in a crash loop.
     */
    var safeMode = false
        private set

    fun leaveSafeMode() {
        getSharedPreferences("asmusic_boot", MODE_PRIVATE).edit().putInt("strikes", 0).apply()
        safeMode = false
    }

    private fun armSafeMode() {
        val sp = getSharedPreferences("asmusic_boot", MODE_PRIVATE)
        safeMode = sp.getInt("strikes", 0) >= 2
        val started = android.os.SystemClock.uptimeMillis()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                if (android.os.SystemClock.uptimeMillis() - started < 20_000) {
                    sp.edit().putInt("strikes", sp.getInt("strikes", 0) + 1).commit()
                }
            }
            previous?.uncaughtException(t, e)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            // Survived the start-up window: this launch counts as healthy.
            if (!safeMode) sp.edit().putInt("strikes", 0).apply()
        }, 20_000)
        if (safeMode) com.ahmedsoliman.asmusic.core.CrashLog.note("SAFE MODE: started without extras after repeated start-up crashes")
    }

    override fun onCreate() {
        super.onCreate()
        com.ahmedsoliman.asmusic.core.CrashLog.install(this)
        armSafeMode()
        com.ahmedsoliman.asmusic.core.CrashLog.startWatchdog()
        prefs = Prefs(this)
        BackendHealth.init(this)
        com.ahmedsoliman.asmusic.core.Artwork.init(this)
        com.ahmedsoliman.asmusic.core.Lyrics.init(this)
        com.ahmedsoliman.asmusic.core.PlayHistory.init(this)
        com.ahmedsoliman.asmusic.core.AudioFingerprint.init(this)
        com.ahmedsoliman.asmusic.core.Albums.init(this)
        library = Library(this)
        player = PlayerController(this, library, prefs)
        downloads = DownloadCenter(this, library, prefs)
        follow = com.ahmedsoliman.asmusic.core.Follow(this)
        ai = AiCore(this)
        player.aiForRadio = ai
        Resolver.customServer = prefs.customServer.value
        Resolver.quality = prefs.quality.value
        Resolver.cobaltUrl = prefs.cobaltUrl.value
        Resolver.cobaltKey = prefs.cobaltKey.value
        if (!safeMode) thread(isDaemon = true) { Registry.refreshIfStale(this) }
    }
}
