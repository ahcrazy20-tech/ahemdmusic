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

    override fun onCreate() {
        super.onCreate()
        com.ahmedsoliman.asmusic.core.CrashLog.install(this)
        com.ahmedsoliman.asmusic.core.CrashLog.startWatchdog()
        prefs = Prefs(this)
        BackendHealth.init(this)
        com.ahmedsoliman.asmusic.core.Artwork.init(this)
        com.ahmedsoliman.asmusic.core.Lyrics.init(this)
        com.ahmedsoliman.asmusic.core.PlayHistory.init(this)
        com.ahmedsoliman.asmusic.core.AudioFingerprint.init(this)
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
        thread(isDaemon = true) { Registry.refreshIfStale(this) }
    }
}
