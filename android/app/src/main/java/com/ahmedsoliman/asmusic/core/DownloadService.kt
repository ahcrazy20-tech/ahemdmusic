package com.ahmedsoliman.asmusic.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Foreground service for the download queue.
 *
 * This is a real speed fix on Samsung phones, not decoration: One UI aggressively
 * suspends background network for "sleeping" apps, so a queue started and then
 * backgrounded crawls or stalls. A foreground service with a progress notification
 * keeps the sockets at full rate with the screen off — and on One UI 8.5 (S26) the
 * ongoing progress notification surfaces in the Now Bar, so the queue stays glanceable
 * from the lock screen.
 */
class DownloadService : Service() {

    private var ticker: Job? = null
    private val scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main + CrashLog.handler("download service"))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        CrashLog.note("download service created")
        createChannel()
        startForegroundCompat(buildNotification("Starting…", 0, 0, true))
        val app = application as AsMusicApp
        ticker = scope.launch {
            var idleSince = 0L
            var lastShown = ""
            while (true) {
                val tasks = app.downloads.tasks.value
                val active = tasks.filter {
                    it.state == DlState.DOWNLOADING || it.state == DlState.RESOLVING || it.state == DlState.QUEUED
                }
                if (active.isEmpty()) {
                    com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(this@DownloadService)
                    stopSelf(); break
                }
                // Only "waiting" tasks left (night window, Wi-Fi only, retry countdown)?
                // Then nothing is moving: don't hold a foreground service and keep the
                // app alive for hours. A task that starts again brings the service back.
                val working = active.any { it.state == DlState.DOWNLOADING || it.state == DlState.RESOLVING }
                if (working) idleSince = 0L
                else if (idleSince == 0L) idleSince = System.currentTimeMillis()
                else if (System.currentTimeMillis() - idleSince > 3 * 60_000L) {
                    CrashLog.note("download service: only waiting tasks for 3 min — stopping")
                    com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(this@DownloadService)
                    stopSelf(); break
                }
                val done = tasks.count { it.state == DlState.DONE }
                val totalBytes = active.sumOf { it.bytesTotal }
                val doneBytes = active.sumOf { it.bytesDone }
                val pct = if (totalBytes > 0) ((doneBytes * 100) / totalBytes).toInt() else 0
                val speed = app.downloads.totalSpeedBps()
                val speedTxt = if (speed > 0) " · ${"%.1f".format(speed / 1_048_576.0)} MB/s" else ""
                val text = "${active.size} downloading$speedTxt" + if (done > 0) " · $done saved" else ""
                val chip = when {
                    speed > 0 && totalBytes > 0 -> "$pct%"
                    active.size > 1 -> "${active.size}"
                    else -> "↓"
                }
                // Redraw only when something visible changed: an unchanged notification
                // and widget (cover art included) used to be re-sent every second.
                val shown = "$text|$pct|$chip|${active.size}"
                if (shown != lastShown) {
                    lastShown = shown
                    notify(buildNotification(text, pct, active.size, totalBytes <= 0, chip))
                    com.ahmedsoliman.asmusic.widget.AsWidget.refreshAsync(this@DownloadService)
                }
                // waiting tasks (Wi-Fi only, night window, retry countdown) move slowly
                delay(PlaybackRules.downloadTickMs(working))
            }
        }
    }

    // NOT_STICKY: after a system kill the queue is gone from memory anyway, so a sticky
    // restart only brought back an empty "Starting…" notification and an idle process.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    /**
     * Android 15+ allows a data-sync foreground service about 6 hours a day. When the
     * time is up the system calls this, and if the service is still in the foreground a
     * few seconds later it **crashes the app**. A long "Download all" queue (or the
     * night window) could hit that.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        CrashLog.note("download service hit Android's daily time limit — stopping")
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        CrashLog.note("download service destroyed (queue idle or system kill)")
        ticker?.cancel()
        super.onDestroy()
    }

    /**
     * Android 16 **Live Update** — this is what puts the download in the Galaxy S26's
     * **Now Bar**: a promoted ongoing notification using `ProgressStyle`, with a short
     * critical text that becomes the status-bar chip and the always-on-display pill.
     * Samsung routes qualifying Live Updates straight into the Now Bar; on anything
     * older the same builder degrades to a normal progress notification.
     */
    private fun buildNotification(
        text: String,
        percent: Int,
        count: Int,
        indeterminate: Boolean,
        chip: String? = null
    ): android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(tr(if (count > 1) "Tarab · $count downloads" else "Tarab download"))
            .setContentText(tr(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)

        if (Build.VERSION.SDK_INT >= 36) {
            // Promoted Live Update: Now Bar on One UI 8.5, status chip everywhere else.
            b.setStyle(
                NotificationCompat.ProgressStyle()
                    .setProgress(if (indeterminate) 0 else percent)
                    .setProgressIndeterminate(indeterminate)
                    .setProgressTrackerIcon(
                        androidx.core.graphics.drawable.IconCompat.createWithResource(
                            this, android.R.drawable.stat_sys_download_done
                        )
                    )
            )
            b.setRequestPromotedOngoing(true)
            if (!chip.isNullOrBlank()) b.setShortCriticalText(chip)
        } else {
            b.setProgress(100, percent, indeterminate)
        }
        return b.build()
    }

    private fun notify(n: android.app.Notification) {
        runCatching { NotificationManagerCompat.from(this).notify(NOTIF_ID, n) }
    }

    private fun startForegroundCompat(n: android.app.Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, n)
            }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val mgr = getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(CHANNEL) != null) return
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Download progress"
                setShowBadge(false)
            }
        )
    }

    companion object {
        private const val CHANNEL = "asmusic_downloads"
        private const val NOTIF_ID = 4711
    }
}
