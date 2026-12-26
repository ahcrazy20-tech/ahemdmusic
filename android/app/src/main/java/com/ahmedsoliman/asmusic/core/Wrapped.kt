package com.ahmedsoliman.asmusic.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Calendar

/**
 * "Tarab Wrapped": your listening summary for a period, and a 1080×1920 story card
 * to share. Built only from the on-device play history.
 */
object Wrapped {

    enum class Period(val label: String, val days: Int) {
        MONTH("Last 30 days", 30), YEAR("This year", -1), ALL("All time", 0)
    }

    data class Summary(
        val period: Period,
        val plays: Int,
        val minutes: Int,
        val artists: Int,
        val topArtists: List<Pair<String, Int>>,
        val topSongs: List<Triple<String, String, Int>>,   // title, artist, plays
        val topSongId: String?,
        val peakHour: Int,
        val personality: String
    )

    fun build(library: Library, period: Period): Summary {
        val now = System.currentTimeMillis()
        val from = when (period) {
            Period.MONTH -> now - 30L * 86_400_000
            Period.YEAR -> Calendar.getInstance().apply {
                set(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            }.timeInMillis
            Period.ALL -> 0L
        }
        val byId = library.songs.value.associateBy { it.id }
        val list = PlayHistory.all().filter { it.at >= from }
        val artist = HashMap<String, Int>()
        val song = HashMap<String, Int>()
        val hours = IntArray(24)
        list.forEach { e ->
            val a = (byId[e.songId]?.artist ?: e.artist).trim()
            if (a.isNotBlank() && !TagFixer.suspicious(a)) artist[a] = (artist[a] ?: 0) + 1
            song[e.songId] = (song[e.songId] ?: 0) + 1
            hours[Calendar.getInstance().apply { timeInMillis = e.at }.get(Calendar.HOUR_OF_DAY)]++
        }
        val topSongs = song.entries.sortedByDescending { it.value }.take(5).map { (id, n) ->
            val s = byId[id]
            val e = list.lastOrNull { it.songId == id }
            Triple(s?.title ?: e?.title.orEmpty(), s?.artist ?: e?.artist.orEmpty(), n)
        }
        val peak = hours.indices.maxByOrNull { hours[it] } ?: 20
        val personality = when {
            list.isEmpty() -> "Just getting started"
            peak in 22..23 || peak in 0..4 -> "Night owl"
            peak in 5..10 -> "Early riser"
            artist.size >= 40 -> "Explorer"
            (artist.values.maxOrNull() ?: 0) > list.size / 3 -> "True fan"
            else -> "All-day listener"
        }
        return Summary(
            period, list.size, PlayHistory.minutes(list), artist.size,
            artist.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value },
            topSongs, song.entries.maxByOrNull { it.value }?.key, peak, personality
        )
    }

    /** The shareable story card. */
    fun card(s: Summary): Bitmap {
        val w = 1080; val h = 1920
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint().apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(Color.parseColor("#1B0B3A"), Color.parseColor("#5B2BB5"), Color.parseColor("#FF5E7E")),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)
        fun p(size: Float, bold: Boolean = false, alpha: Int = 255) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; this.alpha = alpha; textSize = size
            typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        fun fit(text: String, paint: Paint, max: Float): String {
            if (paint.measureText(text) <= max) return text
            var t = text
            while (t.length > 1 && paint.measureText("$t…") > max) t = t.dropLast(1)
            return "$t…"
        }
        var y = 150f
        c.drawText(tr("TARAB WRAPPED"), 80f, y, p(44f, true, 220)); y += 70
        c.drawText(tr(s.period.label), 80f, y, p(40f, false, 190)); y += 60

        // cover of the most played song
        val cover = s.topSongId?.let { id -> runCatching { BitmapFactory.decodeFile(Artwork.file(id).absolutePath) }.getOrNull() }
        val box = RectF(80f, y, 80f + 920f, y + 520f)
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 255, 255) }
        c.drawRoundRect(box, 48f, 48f, boxPaint)
        if (cover != null) {
            val side = 440f
            val dst = RectF(box.left + 40, box.top + 40, box.left + 40 + side, box.top + 40 + side)
            val save = c.save()
            val path = android.graphics.Path().apply { addRoundRect(dst, 32f, 32f, android.graphics.Path.Direction.CW) }
            c.clipPath(path)
            c.drawBitmap(cover, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            c.restoreToCount(save)
        }
        val tx = if (cover != null) box.left + 520 else box.left + 50
        val tw = box.right - tx - 40
        c.drawText(tr("Top song"), tx, box.top + 110, p(36f, false, 200))
        s.topSongs.firstOrNull()?.let { (t, a, n) ->
            c.drawText(fit(t, p(54f, true), tw), tx, box.top + 190, p(54f, true))
            c.drawText(fit(a, p(40f), tw), tx, box.top + 250, p(40f, false, 220))
            c.drawText(tr("$n plays"), tx, box.top + 320, p(36f, false, 200))
        }
        y = box.bottom + 110

        c.drawText(tr("Top artists"), 80f, y, p(40f, true, 210)); y += 20
        s.topArtists.forEachIndexed { i, (a, n) ->
            y += 78
            c.drawText("${i + 1}", 80f, y, p(56f, true, 160))
            c.drawText(fit(a, p(54f, true), 700f), 160f, y, p(54f, true))
            val np = p(34f, false, 190); val label = "$n"
            c.drawText(label, 1000f - np.measureText(label), y, np)
        }
        y += 120
        val stats = listOf("${s.minutes}" to "minutes", "${s.plays}" to "plays", "${s.artists}" to "artists")
        stats.forEachIndexed { i, (v, l) ->
            val x = 80f + i * 320f
            c.drawText(v, x, y, p(72f, true))
            c.drawText(tr(l), x, y + 52, p(34f, false, 200))
        }
        y += 170
        c.drawText(tr("Listening style"), 80f, y, p(36f, false, 200)); y += 72
        c.drawText(tr(s.personality), 80f, y, p(64f, true))
        c.drawText("Made with Tarab · by A.SOLIMAN", 80f, h - 90f, p(32f, false, 170))
        return bmp
    }
}
