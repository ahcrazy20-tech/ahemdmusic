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
import com.ahmedsoliman.asmusic.core.CrashLog
import com.ahmedsoliman.asmusic.core.DlState

/**
 * Home-screen widget: what's playing, transport controls, and — the part that
 * matters while the app is in the background — a live line for the download queue
 * (count, aggregate MB/s and a progress bar). It is refreshed by the player on
 * every state change and by the download foreground service once a second.
 */
open class AsWidget : AppWidgetProvider() {

    protected open val compact = false

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, build(ctx, compact)) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        val app = ctx.applicationContext as? AsMusicApp ?: return
        when (intent.action) {
            // Nothing loaded (e.g. the phone killed the app): start the library
            // shuffled instead of doing nothing.
            ACTION_TOGGLE -> if (app.player.current.value == null) shuffleAll(app) else app.player.toggle()
            ACTION_FAV -> app.player.current.value?.let { song ->
                if (!song.id.startsWith("stream:")) app.library.toggleFavorite(song)
            }
            ACTION_NEXT -> app.player.next()
            ACTION_PREV -> app.player.previous()
            ACTION_SHUFFLE -> if (app.player.current.value == null) shuffleAll(app) else app.player.toggleShuffle()
            ACTION_REPEAT -> app.player.cycleRepeat()
        }
        if (intent.action != null && intent.action != AppWidgetManager.ACTION_APPWIDGET_UPDATE) refreshAsync(ctx)
    }

    private fun shuffleAll(app: AsMusicApp) {
        val songs = app.library.songs.value
        if (songs.isNotEmpty()) app.player.play(songs.shuffled(), 0)
    }

    companion object {
        const val ACTION_FAV = "com.ahmedsoliman.asmusic.WIDGET_FAV"
        const val ACTION_TOGGLE = "com.ahmedsoliman.asmusic.WIDGET_TOGGLE"
        const val ACTION_NEXT = "com.ahmedsoliman.asmusic.WIDGET_NEXT"
        const val ACTION_PREV = "com.ahmedsoliman.asmusic.WIDGET_PREV"
        const val ACTION_REPEAT = "com.ahmedsoliman.asmusic.WIDGET_REPEAT"
        const val ACTION_SHUFFLE = "com.ahmedsoliman.asmusic.WIDGET_SHUFFLE"

        private val widgetIo = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "widget-io").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
        }

        private val gate = RefreshGate(900)

        /** Set while the process is going down, so the last picture says "stopped". */
        @Volatile
        private var dying = false

        /** Called from the crash handler: synchronous, last update before the process dies. */
        fun markStopped(ctx: Context) {
            dying = true
            runCatching { refresh(ctx.applicationContext) }
        }

        /**
         * Building RemoteViews touches the artwork cache and crosses a binder, so it is
         * pushed from a worker thread, at most about once a second, and always once more
         * after the last change so the newest song is what stays on screen.
         */
        fun refreshAsync(ctx: Context) {
            val app = ctx.applicationContext
            val wait = gate.request(System.currentTimeMillis()) ?: return
            runCatching {
                widgetIo.schedule(Runnable {
                    gate.firing(System.currentTimeMillis())
                    refresh(app).onFailure { CrashLog.note("widget refresh failed: $it") }
                }, wait, java.util.concurrent.TimeUnit.MILLISECONDS)
            }.onFailure { gate.firing(System.currentTimeMillis()) }
        }

        /** Push a fresh snapshot to every placed widget. Safe to call often. */
        fun refresh(ctx: Context) = runCatching {
            val mgr = AppWidgetManager.getInstance(ctx)
            val big = mgr.getAppWidgetIds(ComponentName(ctx, AsWidget::class.java))
            if (big.isNotEmpty()) build(ctx, false).let { v -> big.forEach { mgr.updateAppWidget(it, v) } }
            val small = mgr.getAppWidgetIds(ComponentName(ctx, AsWidgetCompact::class.java))
            if (small.isNotEmpty()) build(ctx, true).let { v -> small.forEach { mgr.updateAppWidget(it, v) } }
            QuickWidget.refreshAll(ctx)
        }

        private fun build(ctx: Context, compact: Boolean): RemoteViews {
            val v = RemoteViews(ctx.packageName, if (compact) R.layout.widget_compact else R.layout.widget_player)
            val app = ctx.applicationContext as? AsMusicApp

            val song = app?.player?.current?.value
            val playing = !dying && app?.player?.isPlaying?.value == true
            v.setTextViewText(R.id.w_title, song?.title ?: com.ahmedsoliman.asmusic.core.tr("Tarab"))
            v.setTextViewText(R.id.w_artist, song?.artist ?: com.ahmedsoliman.asmusic.core.tr("Tap shuffle to start"))
            // Off the main thread the cover may be read from disk: the memory cache only
            // holds recent covers, and a miss used to leave the placeholder up for good.
            val offMain = android.os.Looper.myLooper() != android.os.Looper.getMainLooper()
            val art = song?.let {
                com.ahmedsoliman.asmusic.core.Artwork.cached(it.id)
                    ?: (if (offMain) runCatching { com.ahmedsoliman.asmusic.core.Artwork.load(it.id) }.getOrNull() else null)
                    ?: run { com.ahmedsoliman.asmusic.core.Artwork.ensure(it); null }
            }
            if (art != null) {
                // Scaled down: a full-size cover can exceed the RemoteViews size limit.
                // Cached per song: the download ticker refreshes every second and used to
                // allocate a fresh bitmap each time.
                val small = scaledArt(song?.id ?: "", art)
                v.setImageViewBitmap(R.id.w_art, small)
                v.setViewPadding(R.id.w_art, 0, 0, 0, 0)
            } else {
                v.setImageViewResource(R.id.w_art, R.drawable.ic_w_note)
                val pad = ((if (compact) 12 else 24) * ctx.resources.displayMetrics.density).toInt()
                v.setViewPadding(R.id.w_art, pad, pad, pad, pad)
            }

            v.setImageViewResource(R.id.w_play, if (playing) R.drawable.ic_w_pause else R.drawable.ic_w_play)
            val fav = song != null && !song.id.startsWith("stream:") &&
                runCatching { app?.library?.isFavorite(song) == true }.getOrDefault(false)
            if (!compact) {
                val shuf = app?.player?.shuffle?.value == true
                val rep = app?.player?.repeat?.value ?: com.ahmedsoliman.asmusic.core.RepeatMode.OFF
                v.setImageViewResource(R.id.w_shuffle, if (shuf) R.drawable.ic_w_shuffle_on else R.drawable.ic_w_shuffle_off)
                v.setInt(R.id.w_shuffle, "setBackgroundResource", if (shuf) R.drawable.widget_toggle_on_bg else R.drawable.widget_toggle_off_bg)
                v.setImageViewResource(R.id.w_repeat, when (rep) {
                    com.ahmedsoliman.asmusic.core.RepeatMode.OFF -> R.drawable.ic_w_repeat_off
                    com.ahmedsoliman.asmusic.core.RepeatMode.ALL -> R.drawable.ic_w_repeat_all
                    com.ahmedsoliman.asmusic.core.RepeatMode.ONE -> R.drawable.ic_w_repeat_one
                })
                v.setInt(R.id.w_repeat, "setBackgroundResource",
                    if (rep == com.ahmedsoliman.asmusic.core.RepeatMode.OFF) R.drawable.widget_toggle_off_bg else R.drawable.widget_toggle_on_bg)
            }
            if (!compact) v.setImageViewResource(R.id.w_fav, if (fav) R.drawable.ic_w_heart else R.drawable.ic_w_heart_off)
            val streaming = app?.player?.streaming?.value == true
            if (song != null && streaming) v.setTextViewText(R.id.w_artist, "${song.artist} · streaming")

            // Download line — this is what makes background work visible.
            val tasks = if (compact || dying) emptyList() else app?.downloads?.tasks?.value.orEmpty()
            val active = tasks.filter {
                it.state == DlState.DOWNLOADING || it.state == DlState.RESOLVING || it.state == DlState.QUEUED
            }
            if (compact) {
                // the one-row widget has no download line
            } else if (active.isEmpty()) {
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
            if (!compact) {
                v.setOnClickPendingIntent(R.id.w_prev, broadcast(ctx, ACTION_PREV, 3))
                v.setOnClickPendingIntent(R.id.w_shuffle, broadcast(ctx, ACTION_SHUFFLE, 4))
                v.setOnClickPendingIntent(R.id.w_repeat, broadcast(ctx, ACTION_REPEAT, 6))
                v.setOnClickPendingIntent(R.id.w_fav, broadcast(ctx, ACTION_FAV, 5))
            }
            val open = PendingIntent.getActivity(
                ctx, 10, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            v.setOnClickPendingIntent(R.id.w_title, open)
            v.setOnClickPendingIntent(R.id.w_art, open)
            return v
        }

        @Volatile private var artKey: String? = null
        @Volatile private var artSmall: android.graphics.Bitmap? = null

        private fun scaledArt(id: String, art: android.graphics.Bitmap): android.graphics.Bitmap {
            artSmall?.let { if (artKey == id) return it }
            val small = runCatching {
                android.graphics.Bitmap.createScaledBitmap(art, 256, (256 * art.height / maxOf(1, art.width)).coerceIn(1, 512), true)
            }.getOrDefault(art)
            artKey = id; artSmall = small
            return small
        }

        private fun broadcast(ctx: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(
                ctx, code,
                Intent(ctx, AsWidget::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
    }
}

/** The one-row (3×1) version: cover, title, play/pause and next. Same actions and data. */
class AsWidgetCompact : AsWidget() {
    override val compact = true
}
