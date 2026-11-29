package com.ahmedsoliman.asmusic.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.MainActivity
import com.ahmedsoliman.asmusic.R
import com.ahmedsoliman.asmusic.core.DlState

/**
 * Home-screen widget: what's playing, transport controls, and — the part that
 * matters while the app is in the background — a live line for the download queue
 * (count, aggregate MB/s and a progress bar). It is refreshed by the player on
 * every state change and by the download foreground service once a second.
 */
class AsWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, build(ctx)) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        val app = ctx.applicationContext as? AsMusicApp ?: return
        when (intent.action) {
            ACTION_TOGGLE -> app.player.toggle()
            ACTION_NEXT -> app.player.next()
            ACTION_PREV -> app.player.previous()
            ACTION_SHUFFLE -> {
                val songs = app.library.songs.value
                if (songs.isNotEmpty()) {
                    val shuffled = songs.shuffled()
                    app.player.play(shuffled, 0)
                }
            }
        }
        if (intent.action != null && intent.action != AppWidgetManager.ACTION_APPWIDGET_UPDATE) refresh(ctx)
    }

    companion object {
        const val ACTION_TOGGLE = "com.ahmedsoliman.asmusic.WIDGET_TOGGLE"
        const val ACTION_NEXT = "com.ahmedsoliman.asmusic.WIDGET_NEXT"
        const val ACTION_PREV = "com.ahmedsoliman.asmusic.WIDGET_PREV"
        const val ACTION_SHUFFLE = "com.ahmedsoliman.asmusic.WIDGET_SHUFFLE"

        private val widgetIo = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "widget-io").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }

        @Volatile
        private var lastPush = 0L

        /**
         * Building RemoteViews touches the artwork cache and crosses a binder, so it is
         * pushed from a worker thread and throttled to ~1/s. Doing this on the UI thread
         * once per second (download ticker) was part of the stutter.
         */
        fun refreshAsync(ctx: Context) {
            val now = System.currentTimeMillis()
            if (now - lastPush < 900) return
            lastPush = now
            val app = ctx.applicationContext
            widgetIo.execute { runCatching { refresh(app) } }
        }

        /** Push a fresh snapshot to every placed widget. Safe to call often. */
        fun refresh(ctx: Context) = runCatching {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, AsWidget::class.java))
            if (ids.isEmpty()) return@runCatching
            val views = build(ctx)
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private fun build(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_player)
            val app = ctx.applicationContext as? AsMusicApp

            val song = app?.player?.current?.value
            val playing = app?.player?.isPlaying?.value == true
            v.setTextViewText(R.id.w_title, song?.title ?: "AS Music")
            v.setTextViewText(R.id.w_artist, song?.artist ?: "Tap shuffle to start")
            val art = song?.let { com.ahmedsoliman.asmusic.core.Artwork.cached(it.id) }
            if (art != null) v.setImageViewBitmap(R.id.w_art, art)
            else v.setImageViewResource(R.id.w_art, android.R.color.transparent)

            v.setImageViewResource(
                R.id.w_play,
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            )

            // Download line — this is what makes background work visible.
            val tasks = app?.downloads?.tasks?.value.orEmpty()
            val active = tasks.filter {
                it.state == DlState.DOWNLOADING || it.state == DlState.RESOLVING || it.state == DlState.QUEUED
            }
            if (active.isEmpty()) {
                v.setViewVisibility(R.id.w_dl_text, android.view.View.GONE)
                v.setViewVisibility(R.id.w_dl_bar, android.view.View.GONE)
            } else {
                val speed = app?.downloads?.totalSpeedBps() ?: 0L
                val totalB = active.sumOf { it.bytesTotal }
                val doneB = active.sumOf { it.bytesDone }
                val pct = if (totalB > 0) ((doneB * 100) / totalB).toInt() else 0
                val downloading = active.count { it.state == DlState.DOWNLOADING }
                val label = buildString {
                    append("↓ ${active.size} in queue")
                    if (downloading > 0 && speed > 0) append(" · ${"%.1f".format(speed / 1_048_576.0)} MB/s")
                    val first = active.firstOrNull { it.state == DlState.DOWNLOADING } ?: active.first()
                    append(" · ${first.title.take(24)}")
                }
                v.setTextViewText(R.id.w_dl_text, label)
                v.setProgressBar(R.id.w_dl_bar, 100, pct, totalB <= 0)
                v.setViewVisibility(R.id.w_dl_text, android.view.View.VISIBLE)
                v.setViewVisibility(R.id.w_dl_bar, android.view.View.VISIBLE)
            }

            v.setOnClickPendingIntent(R.id.w_play, broadcast(ctx, ACTION_TOGGLE, 1))
            v.setOnClickPendingIntent(R.id.w_next, broadcast(ctx, ACTION_NEXT, 2))
            v.setOnClickPendingIntent(R.id.w_prev, broadcast(ctx, ACTION_PREV, 3))
            v.setOnClickPendingIntent(R.id.w_shuffle, broadcast(ctx, ACTION_SHUFFLE, 4))
            v.setOnClickPendingIntent(
                R.id.w_title,
                PendingIntent.getActivity(
                    ctx, 10, Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            return v
        }

        private fun broadcast(ctx: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(
                ctx, code,
                Intent(ctx, AsWidget::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
    }
}
