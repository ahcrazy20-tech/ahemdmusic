package com.ahmedsoliman.asmusic.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.R
import com.ahmedsoliman.asmusic.core.CrashLog

/**
 * Quick Settings tile (pull down the notification shade → edit → drag "Tarab" in):
 * shows the song and plays / pauses with one tap. With nothing loaded it shuffles the
 * library, exactly like the home-screen widget's play button, by sending the widget's
 * own toggle broadcast.
 */
class PlayTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        runCatching {
            sendBroadcast(Intent(this, AsWidget::class.java).setAction(AsWidget.ACTION_TOGGLE))
        }.onFailure { CrashLog.note("tile tap failed: ${it.message}") }
        // the player answers within a moment; draw the new state then
        android.os.Handler(mainLooper).postDelayed({ runCatching { render() } }, 600)
    }

    private fun render() = runCatching {
        val tile = qsTile ?: return@runCatching
        val app = applicationContext as? AsMusicApp
        val song = runCatching { app?.player?.current?.value }.getOrNull()
        val playing = runCatching { app?.player?.isPlaying?.value }.getOrNull() == true
        tile.state = if (playing) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, if (playing) R.drawable.ic_w_pause else R.drawable.ic_w_play)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.label = song?.title ?: getString(R.string.app_name)
            tile.subtitle = song?.artist ?: com.ahmedsoliman.asmusic.core.tr("Tap to shuffle")
        } else {
            tile.label = song?.title ?: getString(R.string.app_name)
        }
        tile.updateTile()
    }

    companion object {
        /** Asks the system to redraw the tile; harmless when it is not added. */
        fun refresh(ctx: Context) {
            runCatching { requestListeningState(ctx, ComponentName(ctx, PlayTile::class.java)) }
        }
    }
}
