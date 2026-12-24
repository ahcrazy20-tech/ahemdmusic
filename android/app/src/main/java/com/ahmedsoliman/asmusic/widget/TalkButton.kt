package com.ahmedsoliman.asmusic.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.ahmedsoliman.asmusic.R
import com.ahmedsoliman.asmusic.TalkActivity
import com.ahmedsoliman.asmusic.core.CrashLog

private fun talkIntent(ctx: Context) = PendingIntent.getActivity(
    ctx, 71, TalkActivity.intent(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
)

/** One round microphone on the home screen: a tap and Tarab is listening. */
class TalkWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { id ->
            runCatching {
                mgr.updateAppWidget(id, RemoteViews(ctx.packageName, R.layout.widget_talk).apply { setOnClickPendingIntent(R.id.wt_mic, talkIntent(ctx)) })
            }
        }
    }

    companion object {
        /** True when the button can be offered: this launcher takes it and it isn't there yet. */
        fun canAdd(ctx: Context): Boolean = Build.VERSION.SDK_INT >= 26 && runCatching {
            val m = AppWidgetManager.getInstance(ctx)
            m.isRequestPinAppWidgetSupported && m.getAppWidgetIds(ComponentName(ctx, TalkWidget::class.java)).isEmpty()
        }.getOrDefault(false)

        /** The phone shows its own "add to home screen" question. */
        fun add(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 26) runCatching {
                AppWidgetManager.getInstance(ctx).requestPinAppWidget(ComponentName(ctx, TalkWidget::class.java), null, null)
            }
        }
    }
}

/** The same button among the Quick Settings. */
class TalkTile : TileService() {
    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { open() } else open()
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(talkIntent(this)) else startActivityAndCollapse(TalkActivity.intent(this))
        }.onFailure { CrashLog.note("talk tile failed: ${it.message}") }
    }
}
