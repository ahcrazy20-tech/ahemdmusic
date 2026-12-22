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
import com.ahmedsoliman.asmusic.core.LiveStats

/**
 * Three small home-screen widgets that share one layout: your favourites, your
 * playlists (up to three, one tap each) and today's listening stats. They refresh
 * when the player changes and whenever you tap one. (They used to also wake the whole
 * app every 30 minutes, which started Tarab in the background even after it was closed.)
 */
abstract class QuickWidget : AppWidgetProvider() {

    abstract fun build(ctx: Context, app: AsMusicApp?): RemoteViews

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        Thread {
            try {
                runCatching {
                    val v = build(ctx, ctx.applicationContext as? AsMusicApp)
                    ids.forEach { mgr.updateAppWidget(it, v) }
                }
            } finally {
                runCatching { pending.finish() }
            }
        }.apply { isDaemon = true }.start()
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_PLAY) {
            val app = ctx.applicationContext as? AsMusicApp
            val kind = intent.getStringExtra("kind")
            if (app != null) android.os.Handler(android.os.Looper.getMainLooper()).post {
                when (kind) {
                    "favs" -> app.library.favorites.value.mapNotNull { app.library.song(it) }
                        .takeIf { it.isNotEmpty() }?.let { app.player.play(it.shuffled(), 0) }
                    "all" -> app.library.songs.value.takeIf { it.isNotEmpty() }?.let { app.player.play(it.shuffled(), 0) }
                    "list" -> app.library.playlists.value.getOrNull(intent.getIntExtra("i", 0))
                        ?.let { p -> app.library.songsOf(p).takeIf { it.isNotEmpty() }?.let { app.player.play(it, 0) } }
                }
            }
            return
        }
        super.onReceive(ctx, intent)
    }

    companion object {
        const val ACTION_PLAY = "com.ahmedsoliman.asmusic.QUICK_PLAY"
        @Volatile private var lastStats = 0L

        fun play(ctx: Context, cls: Class<*>, code: Int, kind: String, index: Int = 0): PendingIntent =
            PendingIntent.getBroadcast(
                ctx, code,
                Intent(ctx, cls).setAction(ACTION_PLAY).putExtra("kind", kind).putExtra("i", index),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        fun open(ctx: Context, tab: Int): PendingIntent =
            PendingIntent.getActivity(
                ctx, 40 + tab, Intent(ctx, MainActivity::class.java).putExtra("tab", tab),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        fun base(ctx: Context): RemoteViews = RemoteViews(ctx.packageName, R.layout.widget_quick)

        /** Called from the main widget's refresh; stats are recomputed at most once a minute. */
        fun refreshAll(ctx: Context) = runCatching {
            val mgr = AppWidgetManager.getInstance(ctx)
            val app = ctx.applicationContext as? AsMusicApp
            for (cls in listOf(FavoritesWidget::class.java, PlaylistsWidget::class.java, StatsWidget::class.java)) {
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, cls))
                if (ids.isEmpty()) continue
                if (cls == StatsWidget::class.java) {
                    val now = System.currentTimeMillis()
                    if (now - lastStats < 60_000) continue
                    lastStats = now
                }
                val w = cls.getDeclaredConstructor().newInstance() as QuickWidget
                val v = w.build(ctx, app)
                ids.forEach { mgr.updateAppWidget(it, v) }
            }
        }
    }
}

class FavoritesWidget : QuickWidget() {
    override fun build(ctx: Context, app: AsMusicApp?): RemoteViews {
        val v = base(ctx)
        val favs = app?.library?.favorites?.value?.mapNotNull { app.library.song(it) }.orEmpty()
        v.setTextViewText(R.id.wq_title, "♥ Favourites")
        v.setTextViewText(R.id.wq_sub, if (favs.isEmpty()) com.ahmedsoliman.asmusic.core.tr("Tap the heart on songs you love") else com.ahmedsoliman.asmusic.core.tr("${favs.size} songs"))
        v.setTextViewText(R.id.wq_big, favs.randomOrNull()?.title ?: "—")
        v.setTextViewText(R.id.wq_b1, com.ahmedsoliman.asmusic.core.tr("Play all"))
        v.setTextViewText(R.id.wq_b2, com.ahmedsoliman.asmusic.core.tr("Shuffle all"))
        v.setTextViewText(R.id.wq_b3, com.ahmedsoliman.asmusic.core.tr("Open"))
        v.setOnClickPendingIntent(R.id.wq_b1, play(ctx, FavoritesWidget::class.java, 50, "favs"))
        v.setOnClickPendingIntent(R.id.wq_b2, play(ctx, FavoritesWidget::class.java, 51, "all"))
        v.setOnClickPendingIntent(R.id.wq_b3, open(ctx, 0))
        v.setOnClickPendingIntent(R.id.wq_root, open(ctx, 0))
        return v
    }
}

class PlaylistsWidget : QuickWidget() {
    override fun build(ctx: Context, app: AsMusicApp?): RemoteViews {
        val v = base(ctx)
        val lists = app?.library?.playlists?.value.orEmpty()
        v.setTextViewText(R.id.wq_title, com.ahmedsoliman.asmusic.core.tr("Playlists"))
        v.setTextViewText(R.id.wq_sub, if (lists.isEmpty()) com.ahmedsoliman.asmusic.core.tr("No playlists yet") else com.ahmedsoliman.asmusic.core.tr("${lists.size} playlists"))
        v.setTextViewText(R.id.wq_big, lists.firstOrNull()?.name ?: "Make one in Tarab")
        val ids = listOf(R.id.wq_b1, R.id.wq_b2, R.id.wq_b3)
        ids.forEachIndexed { i, id ->
            val p = lists.getOrNull(i)
            if (p != null) {
                v.setTextViewText(id, p.name)
                v.setOnClickPendingIntent(id, play(ctx, PlaylistsWidget::class.java, 60 + i, "list", i))
                v.setViewVisibility(id, android.view.View.VISIBLE)
            } else {
                v.setViewVisibility(id, if (i == 0) android.view.View.VISIBLE else android.view.View.INVISIBLE)
                if (i == 0) { v.setTextViewText(id, com.ahmedsoliman.asmusic.core.tr("Open")); v.setOnClickPendingIntent(id, open(ctx, 2)) }
            }
        }
        v.setOnClickPendingIntent(R.id.wq_root, open(ctx, 2))
        return v
    }
}

class StatsWidget : QuickWidget() {
    override fun build(ctx: Context, app: AsMusicApp?): RemoteViews {
        val v = base(ctx)
        v.setTextViewText(R.id.wq_title, com.ahmedsoliman.asmusic.core.tr("Listening"))
        val snap = app?.library?.let { runCatching { LiveStats.build(it) }.getOrNull() }
        fun hm(m: Int) = if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
        if (snap == null) {
            v.setTextViewText(R.id.wq_sub, "")
            v.setTextViewText(R.id.wq_big, "—")
        } else {
            v.setTextViewText(R.id.wq_sub, com.ahmedsoliman.asmusic.core.tr("Today · ${snap.playsToday} plays"))
            v.setTextViewText(R.id.wq_big, hm(snap.todayMin))
            v.setTextViewText(R.id.wq_b1, com.ahmedsoliman.asmusic.core.tr("Week ${hm(snap.weekMin)}"))
            v.setTextViewText(R.id.wq_b2, snap.moods.firstOrNull()?.first ?: "—")
        }
        v.setTextViewText(R.id.wq_b3, com.ahmedsoliman.asmusic.core.tr("Open"))
        v.setOnClickPendingIntent(R.id.wq_b3, open(ctx, 5))
        v.setOnClickPendingIntent(R.id.wq_root, open(ctx, 5))
        return v
    }
}
