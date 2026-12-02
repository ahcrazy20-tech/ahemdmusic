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
     * Safe mode: two crashes within 10 minutes (or two crashes in the first 20 s of two
     * launches in a row) and the next launch skips the optional work: restoring the
     * last session, background checks, the new-release worker, network/Bluetooth
     * watchers, animations. It stays on until the person taps "Exit safe mode", so a
     * bad saved state or a broken extra cannot trap the app in a crash loop. The update
     * check still runs, because the fix usually arrives as an update.
     */
    var safeMode = false
        private set

    private val bootPrefs by lazy { getSharedPreferences("asmusic_boot", MODE_PRIVATE) }

    fun leaveSafeMode() {
        bootPrefs.edit().putInt("strikes", 0).putString("crash_times", "").putBoolean("safe_mode", false).apply()
        if (!safeMode) return
        safeMode = false
        com.ahmedsoliman.asmusic.core.CrashLog.note("safe mode switched off by the user")
        // start what safe mode held back, without needing a restart
        startExtras()
        thread(isDaemon = true) { runCatching { onAppOpen() } }
    }

    private fun armSafeMode() {
        val sp = bootPrefs
        val now = System.currentTimeMillis()
        val recent = (sp.getString("crash_times", "") ?: "").split(',')
            .mapNotNull { it.toLongOrNull() }.filter { now - it in 0..SAFE_WINDOW_MS }
        safeMode = sp.getBoolean("safe_mode", false) || recent.size >= 2 || sp.getInt("strikes", 0) >= 2
        if (safeMode) sp.edit().putBoolean("safe_mode", true).putString("crash_times", "").putInt("strikes", 0).apply()
        val started = android.os.SystemClock.uptimeMillis()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val times = ((sp.getString("crash_times", "") ?: "").split(',').mapNotNull { it.toLongOrNull() } +
                    System.currentTimeMillis()).takeLast(5)
                val ed = sp.edit().putString("crash_times", times.joinToString(","))
                if (android.os.SystemClock.uptimeMillis() - started < 20_000) ed.putInt("strikes", sp.getInt("strikes", 0) + 1)
                ed.commit()
            }
            previous?.uncaughtException(t, e)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            // Survived the start-up window: this launch counts as healthy.
            sp.edit().putInt("strikes", 0).apply()
        }, 20_000)
        if (safeMode) com.ahmedsoliman.asmusic.core.CrashLog.note("SAFE MODE: started without extras after repeated crashes")
    }

    /** Optional background work; held back in safe mode. */
    private fun startExtras() {
        runCatching { com.ahmedsoliman.asmusic.core.ReleaseWorker.schedule(this) }
        thread(isDaemon = true) { runCatching { Registry.refreshIfStale(this) } }
        watchNetwork()
        watchBluetooth()
    }

    override fun onCreate() {
        super.onCreate()
        val t0 = android.os.SystemClock.elapsedRealtime()
        val marks = ArrayList<String>()
        var last = t0
        fun mark(name: String) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - last >= 5) marks.add("$name ${now - last}")
            last = now
        }
        com.ahmedsoliman.asmusic.core.CrashLog.install(this)
        com.ahmedsoliman.asmusic.core.CrashLog.onCrash = {
            com.ahmedsoliman.asmusic.widget.AsWidget.markStopped(this)
        }
        armSafeMode()
        com.ahmedsoliman.asmusic.core.CrashLog.startWatchdog()
        trackForeground()
        mark("log")
        prefs = Prefs(this)
        BackendHealth.init(this)
        com.ahmedsoliman.asmusic.core.Servers.init(this)
        com.ahmedsoliman.asmusic.core.Artwork.init(this)
        com.ahmedsoliman.asmusic.core.Lyrics.init(this)
        mark("prefs")
        com.ahmedsoliman.asmusic.core.PlayHistory.init(this)
        mark("history")
        com.ahmedsoliman.asmusic.core.AudioFingerprint.init(this)
        com.ahmedsoliman.asmusic.core.Albums.init(this)
        com.ahmedsoliman.asmusic.core.Verify.init(this)
        com.ahmedsoliman.asmusic.core.Intel.init(this)
        com.ahmedsoliman.asmusic.core.WeeklyPicks.init(this)
        com.ahmedsoliman.asmusic.core.AudioEdit.init(this)
        com.ahmedsoliman.asmusic.core.TripMix.init(this)
        mark("caches")
        com.ahmedsoliman.asmusic.core.ForYou.init(this)
        com.ahmedsoliman.asmusic.core.ArtistDiscovery.init(this)
        mark("foryou")
        com.ahmedsoliman.asmusic.core.DjVoice.init(this)
        com.ahmedsoliman.asmusic.core.Dismissed.init(this)
        library = Library(this)
        mark("library(${library.songs.value.size})")
        player = PlayerController(this, library, prefs)
        mark("player")
        downloads = DownloadCenter(this, library, prefs)
        follow = com.ahmedsoliman.asmusic.core.Follow(this)
        ai = AiCore(this)
        player.aiForRadio = ai
        com.ahmedsoliman.asmusic.core.Albums.override = { id -> library.tag(id, "album") }
        // the artist dictionary (Arabic/English spellings) feeds the duplicate check
        com.ahmedsoliman.asmusic.core.DupMatch.aliases = { name ->
            com.ahmedsoliman.asmusic.core.Intel.cachedInfo(name)?.let { it.aliases + it.name } ?: emptyList()
        }
        Resolver.customServer = prefs.customServer.value
        Resolver.quality = prefs.quality.value
        Resolver.cobaltUrl = prefs.cobaltUrl.value
        Resolver.cobaltKey = prefs.cobaltKey.value
        if (!safeMode) startExtras()
        mark("rest")
        // Real numbers from the phone instead of guesses: shows up in Settings → App log.
        com.ahmedsoliman.asmusic.core.CrashLog.note(
            "startup ${android.os.SystemClock.elapsedRealtime() - t0} ms (" + marks.joinToString(", ") + ")"
        )
        // A new process means nothing is playing yet: if the previous one was killed or
        // crashed, the widgets still show its last "playing" picture. Correct them.
        android.os.Handler(mainLooper).postDelayed({
            com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(this)
        }, 1500)
    }

    private var visibleActivities = 0

    private fun trackForeground() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: android.app.Activity) {
                visibleActivities++
                com.ahmedsoliman.asmusic.core.CrashLog.setForeground(true)
            }
            override fun onActivityStopped(a: android.app.Activity) {
                visibleActivities = (visibleActivities - 1).coerceAtLeast(0)
                if (visibleActivities == 0) com.ahmedsoliman.asmusic.core.CrashLog.setForeground(false)
            }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
    }

    companion object {
        private const val SAFE_WINDOW_MS = 10L * 60 * 1000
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
        if (safeMode) {
            // the fix for a crash usually arrives as an update, so that check still runs
            runCatching { com.ahmedsoliman.asmusic.core.Updater.checkIfDue(this) }
            return
        }
        runCatching { downloads.warmDuplicateIndex() }
        runCatching {
            if (follow.artists().isNotEmpty() && System.currentTimeMillis() - follow.lastCheck() > 6L * 3600 * 1000) {
                val fresh = follow.checkReleases(library)
                if (fresh.isNotEmpty() && follow.autoDownload) android.os.Handler(mainLooper).post { downloads.downloadNew(fresh.map { it.result }, 10, "the new releases") }
            }
        }
        runCatching { com.ahmedsoliman.asmusic.core.Backup.autoBackup(this, library, prefs, ai) }
        runCatching { android.os.Handler(mainLooper).post { downloads.resumeFailed() } }
        runCatching { com.ahmedsoliman.asmusic.core.Updater.checkIfDue(this) }
        runCatching { com.ahmedsoliman.asmusic.core.Sync.syncIfDue(this, library) }
        runCatching { com.ahmedsoliman.asmusic.core.TripMix.warm(library) }
        runCatching { com.ahmedsoliman.asmusic.core.ForYou.refresh(library, ai, follow) }
        runCatching { com.ahmedsoliman.asmusic.core.ArtistDiscovery.refresh(library, ai, follow) }
    }
}
