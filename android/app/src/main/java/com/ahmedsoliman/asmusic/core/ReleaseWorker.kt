package com.ahmedsoliman.asmusic.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.MainActivity
import com.ahmedsoliman.asmusic.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Twice a day (on any network, battery not low): look for new songs from followed
 * artists and notify, and refresh the "For you" suggestions when they are stale.
 * Downloads are never started from here; Android restricts background services, so
 * "auto-download" runs when the app is opened instead.
 */
class ReleaseWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as? AsMusicApp ?: return@withContext Result.success()
        runCatching {
            val fresh = app.follow.checkReleases(app.library)
            if (fresh.isNotEmpty() && app.follow.notify) notifyNew(applicationContext, fresh)
        }
        runCatching { ForYou.refresh(app.library, app.ai, app.follow) }
        Result.success()
    }

    companion object {
        private const val WORK = "asmusic-releases"
        private const val CHANNEL = "new_releases"

        fun schedule(ctx: Context) = runCatching {
            val req = PeriodicWorkRequestBuilder<ReleaseWorker>(12, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .setInitialDelay(2, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun notifyNew(ctx: Context, items: List<Follow.FeedItem>) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val mgr = ctx.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && mgr.getNotificationChannel(CHANNEL) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(CHANNEL, "New releases", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "New songs from artists you follow"
                    }
                )
            }
            val open = PendingIntent.getActivity(
                ctx, 41,
                Intent(ctx, MainActivity::class.java)
                    .putExtra("tab", 1)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val artists = items.map { it.artist }.distinct()
            val title = if (items.size == 1) "New from ${items[0].artist}"
            else "${items.size} new songs from ${artists.take(2).joinToString(" & ")}" +
                if (artists.size > 2) " and more" else ""
            val lines = items.take(6).map { "${it.artist} · ${it.result.title}" }
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_w_note)
                .setContentTitle(tr(title))
                .setContentText(lines.first())
                .setStyle(NotificationCompat.InboxStyle().also { s -> lines.forEach { s.addLine(it) } })
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            runCatching { mgr.notify(4101, n) }
        }
    }
}
