package com.ahmedsoliman.asmusic

import android.os.Build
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
        com.ahmedsoliman.asmusic.core.CrashLog.onCrash = {
            com.ahmedsoliman.asmusic.widget.AsWidget.markStopped(this)
        }
        armSafeMode()
        com.ahmedsoliman.asmusic.core.CrashLog.startWatchdog()
        prefs = Prefs(this)
        BackendHealth.init(this)
        com.ahmedsoliman.asmusic.core.Artwork.init(this)
        com.ahmedsoliman.asmusic.core.Lyrics.init(this)
        com.ahmedsoliman.asmusic.core.PlayHistory.init(this)
        com.ahmedsoliman.asmusic.core.AudioFingerprint.init(this)
        com.ahmedsoliman.asmusic.core.Albums.init(this)
        com.ahmedsoliman.asmusic.core.Verify.init(this)
        com.ahmedsoliman.asmusic.core.Intel.init(this)
        com.ahmedsoliman.asmusic.core.WeeklyPicks.init(this)
        com.ahmedsoliman.asmusic.core.AudioEdit.init(this)
        com.ahmedsoliman.asmusic.core.TripMix.init(this)
        com.ahmedsoliman.asmusic.core.ForYou.init(this)
        com.ahmedsoliman.asmusic.core.DjVoice.init(this)
        com.ahmedsoliman.asmusic.core.Dismissed.init(this)
        library = Library(this)
        player = PlayerController(this, library, prefs)
        downloads = DownloadCenter(this, library, prefs)
        follow = com.ahmedsoliman.asmusic.core.Follow(this)
        ai = AiCore(this)
        player.aiForRadio = ai
        com.ahmedsoliman.asmusic.core.Albums.override = { id -> library.tag(id, "album") }
        if (!safeMode) com.ahmedsoliman.asmusic.core.ReleaseWorker.schedule(this)
        Resolver.customServer = prefs.customServer.value
        Resolver.quality = prefs.quality.value
        Resolver.cobaltUrl = prefs.cobaltUrl.value
        Resolver.cobaltKey = prefs.cobaltKey.value
        if (!safeMode) thread(isDaemon = true) { Registry.refreshIfStale(this) }
        if (!safeMode) watchNetwork()
        if (!safeMode) watchBluetooth()
        // A new process means nothing is playing yet: if the previous one was killed or
        // crashed, the widgets still show its last "playing" picture. Correct them.
        android.os.Handler(mainLooper).postDelayed({
            com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(this)
        }, 1500)
    }

    /** Switches the equalizer to the chosen Bluetooth preset while headphones are connected. */
    private fun watchBluetooth() = runCatching {
        val am = getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        var before: String? = null
        fun isBt(d: Array<android.media.AudioDeviceInfo>) = d.any {
            it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || (Build.VERSION.SDK_INT >= 31 && it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        am.registerAudioDeviceCallback(object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(d: Array<android.media.AudioDeviceInfo>) {
                val n = prefs.btEq.value
                if (n.isNotBlank() && isBt(d)) {
                    if (before == null) before = prefs.eq.value.name
                    prefs.setEq(com.ahmedsoliman.asmusic.core.EqPreset.from(n)); runCatching { player.applyAudioSettings() }
                }
            }
            override fun onAudioDevicesRemoved(d: Array<android.media.AudioDeviceInfo>) {
                val b = before
                if (b != null && isBt(d)) {
                    prefs.setEq(com.ahmedsoliman.asmusic.core.EqPreset.from(b)); before = null
                    runCatching { player.applyAudioSettings() }
                }
            }
        }, android.os.Handler(mainLooper))
    }

    /** Failed downloads restart by themselves when the connection comes back. */
    private fun watchNetwork() = runCatching {
        val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        var last = 0L
        cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                val now = System.currentTimeMillis()
                if (now - last < 15000) return
                last = now
                android.os.Handler(mainLooper).postDelayed({ runCatching { downloads.resumeFailed() } }, 2000)
            }
        })
    }

    /**
     * Called once the UI is up (blocking, run on IO): check followed artists if the last
     * check is over 6 hours old (auto-downloading what's new when that is switched on),
     * then refresh "For you" if it is stale.
     */
    fun onAppOpen() {
        if (safeMode) return
        runCatching {
            if (follow.artists().isNotEmpty() && System.currentTimeMillis() - follow.lastCheck() > 6L * 3600 * 1000) {
                val fresh = follow.checkReleases(library)
                if (fresh.isNotEmpty() && follow.autoDownload) android.os.Handler(mainLooper).post { downloads.enqueueAll(fresh.take(10).map { it.result }) }
            }
        }
        runCatching { com.ahmedsoliman.asmusic.core.Backup.autoBackup(this, library, prefs, ai) }
        runCatching { android.os.Handler(mainLooper).post { downloads.resumeFailed() } }
        runCatching { com.ahmedsoliman.asmusic.core.Updater.checkIfDue(this) }
        runCatching { com.ahmedsoliman.asmusic.core.Sync.syncIfDue(this, library) }
        runCatching { com.ahmedsoliman.asmusic.core.TripMix.warm(library) }
        runCatching { com.ahmedsoliman.asmusic.core.ForYou.refresh(library, ai, follow) }
    }
}
