package com.ahmedsoliman.asmusic.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ahmedsoliman.asmusic.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Keeps the phone from stopping [Studio], [Party] and [Bench] while they work with the screen off, and shows how far it is. */
class StudioService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.handler("studio service"))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, tr("Tarab studio"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        runCatching {
            val n = build(null)
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
        }
        scope.launch {
            var shown = ""
            combine(Studio.jobs, Party.work, Bench.jobs) { jobs, party, bench -> bench.firstOrNull()?.let { Shown(it.text, it.title, it.progress) } ?: jobs.firstOrNull()?.let { show(it) } ?: party?.let { show(it) } }.collect { j ->
                if (j == null) { stopSelf(); return@collect }
                // once per percent: a notification a few times a second is refused by the phone
                val now = "${j.title}|${j.text}|${(j.progress * 100).toInt()}"
                if (now != shown) { shown = now; runCatching { NotificationManagerCompat.from(this@StudioService).notify(ID, build(j)) } }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Studio.jobs.value.isEmpty() && Party.work.value == null && Bench.jobs.value.isEmpty()) stopSelf()
        return START_NOT_STICKY
    }

    /** Android 15 gives this kind of work six hours a day; not stopping then would crash the app. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Bench.cancelAll(); Studio.cancelAll(); Party.cancel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private class Shown(val title: String, val text: String, /** Below 0 = nothing to count yet. */ val progress: Float)
    private fun show(j: Studio.Job) = Shown(
        if (j.step == Studio.Step.MODEL) "Getting the voice model (once only)" else "Taking the singer out of the song",
        j.song.title, if (j.step == Studio.Step.WAITING) -1f else j.progress
    )
    private fun show(w: Party.Work) = Shown(
        when (w.step) {
            Party.Step.MODEL -> "Getting the beat listener (once only)"
            Party.Step.LISTENING -> "Listening for the beat"
            Party.Step.MIXING -> if (w.mash) "Putting the singer on the other music" else "Mixing your party"
        }, w.title, w.progress
    )

    private fun build(j: Shown?) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(com.ahmedsoliman.asmusic.R.drawable.ic_w_mic)
        .setContentTitle(tr(j?.title ?: "Taking the singer out of the song"))
        .setContentText(j?.text.orEmpty())
        .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setProgress(100, ((j?.progress ?: 0f) * 100).toInt().coerceAtLeast(0), j == null || j.progress < 0)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .build()

    companion object {
        private const val CHANNEL = "asmusic_studio"
        private const val ID = 4731
        /** Refused when the app isn't on the screen; the work then goes on without the guarantee. */
        fun start(ctx: Context) { runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, StudioService::class.java)) } }
    }
}
