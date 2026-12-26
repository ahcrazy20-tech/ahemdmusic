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
import com.ahmedsoliman.asmusic.core.Lyrics
import com.ahmedsoliman.asmusic.core.Song

/**
 * Lyrics on the home screen: the line being sung, big, with the one before and the
 * one after. The player calls [tick] from its position ticker; the widget is only
 * redrawn when the line changes, and nothing runs when no lyrics widget is placed.
 */
class LyricsWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        lastIdx = Int.MIN_VALUE
        placedCheckedAt = 0L
        val app = ctx.applicationContext as? AsMusicApp
        val v = build(ctx, app?.player?.current?.value, app?.player?.position?.value ?: 0L, app?.player?.isPlaying?.value == true)
        ids.forEach { mgr.updateAppWidget(it, v) }
    }

    companion object {
        @Volatile private var songId: String? = null
        @Volatile private var lines: List<Lyrics.Line>? = null
        @Volatile private var lastIdx = Int.MIN_VALUE
        @Volatile private var lastPlaying = false
        @Volatile private var placed = false
        @Volatile private var placedCheckedAt = 0L
        @Volatile private var loading: String? = null

        private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "lyrics-widget").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }

        private fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, LyricsWidget::class.java))

        /** Cheap; call often. Main thread. */
        fun tick(ctx: Context, song: Song?, positionMs: Long, durationMs: Long, playing: Boolean) {
            val now = System.currentTimeMillis()
            if (now - placedCheckedAt > 15_000) {
                placedCheckedAt = now
                placed = runCatching { ids(ctx).isNotEmpty() }.getOrDefault(false)
            }
            if (!placed) return
            if (song?.id != songId) {
                songId = song?.id
                lines = null
                lastIdx = Int.MIN_VALUE
                if (song != null && loading != song.id) {
                    loading = song.id
                    val app = ctx.applicationContext
                    io.execute {
                        val got = runCatching { Lyrics.cached(song.id) ?: Lyrics.fetch(song, durationMs, deep = false) }.getOrNull()
                        if (songId == song.id) { lines = got ?: emptyList(); lastIdx = Int.MIN_VALUE }
                        loading = null
                        push(app, song, positionMs, playing)
                    }
                }
            }
            val l = lines
            val idx = l?.indexOfLast { it.atMs in 0..positionMs } ?: -1
            if (idx == lastIdx && playing == lastPlaying) return
            lastIdx = idx
            lastPlaying = playing
            val app = ctx.applicationContext
            io.execute { push(app, song, positionMs, playing) }
        }

        private fun push(ctx: Context, song: Song?, positionMs: Long, playing: Boolean) = runCatching {
            val mgr = AppWidgetManager.getInstance(ctx)
            val v = build(ctx, song, positionMs, playing)
            ids(ctx).forEach { mgr.updateAppWidget(it, v) }
        }

        private fun build(ctx: Context, song: Song?, positionMs: Long, playing: Boolean): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_lyrics)
            v.setTextViewText(R.id.wl_song, song?.let { "${it.title} · ${it.artist}" } ?: com.ahmedsoliman.asmusic.core.tr("Tarab lyrics"))
            v.setImageViewResource(R.id.wl_play, if (playing) R.drawable.ic_w_pause else R.drawable.ic_w_play)
            val l = if (song?.id == songId) lines else null
            val synced = l?.any { it.atMs >= 0 } == true
            val idx = l?.indexOfLast { it.atMs in 0..positionMs } ?: -1
            when {
                song == null -> {
                    v.setTextViewText(R.id.wl_prev, ""); v.setTextViewText(R.id.wl_next, "")
                    v.setTextViewText(R.id.wl_line, com.ahmedsoliman.asmusic.core.tr("Play a song to see its lyrics here"))
                }
                l == null -> {
                    v.setTextViewText(R.id.wl_prev, ""); v.setTextViewText(R.id.wl_next, "")
                    v.setTextViewText(R.id.wl_line, "Loading lyrics…")
                }
                l.isEmpty() -> {
                    v.setTextViewText(R.id.wl_prev, ""); v.setTextViewText(R.id.wl_next, "")
                    v.setTextViewText(R.id.wl_line, "♪  No lyrics for this song")
                }
                !synced -> {
                    v.setTextViewText(R.id.wl_prev, "")
                    v.setTextViewText(R.id.wl_line, l.take(3).joinToString("\n") { it.text })
                    v.setTextViewText(R.id.wl_next, "")
                }
                else -> {
                    v.setTextViewText(R.id.wl_prev, l.getOrNull(idx - 1)?.text.orEmpty())
                    v.setTextViewText(R.id.wl_line, l.getOrNull(idx)?.text?.ifBlank { "♪" } ?: "♪")
                    v.setTextViewText(R.id.wl_next, l.getOrNull(idx + 1)?.text.orEmpty())
                }
            }
            v.setOnClickPendingIntent(
                R.id.wl_play,
                PendingIntent.getBroadcast(
                    ctx, 21, Intent(ctx, AsWidget::class.java).setAction(AsWidget.ACTION_TOGGLE),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            v.setOnClickPendingIntent(
                R.id.wl_root,
                PendingIntent.getActivity(
                    ctx, 22, Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            return v
        }
    }
}
