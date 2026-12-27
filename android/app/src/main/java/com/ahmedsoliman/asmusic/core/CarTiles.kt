package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import java.io.File

/**
 * Pictures for the car screen, drawn once and kept in the cache folder ([CarArt] hands
 * them out): square covers, four covers in one for a playlist, a clear sign on a coloured
 * ground for a station, a letter for a singer without a photo.
 */
object CarTiles {

    const val SIZE = 512

    private val PALETTE = listOf(
        intArrayOf(0xFF6A3DE8.toInt(), 0xFF2B1A6B.toInt()),
        intArrayOf(0xFF1E88E5.toInt(), 0xFF0B2E63.toInt()),
        intArrayOf(0xFFF4722B.toInt(), 0xFF7A1F2B.toInt()),
        intArrayOf(0xFF12A488.toInt(), 0xFF0A3D44.toInt()),
        intArrayOf(0xFFC2378F.toInt(), 0xFF4A1259.toInt()),
        intArrayOf(0xFFD9A021.toInt(), 0xFF6B3A0E.toInt()),
        intArrayOf(0xFF3A7D44.toInt(), 0xFF12331F.toInt())
    )

    fun dir(ctx: Context): File = File(ctx.cacheDir, "car").also { it.mkdirs() }

    /** A long library would leave thousands of pictures behind: keep the ones used last. */
    fun tidy(ctx: Context, keep: Int = 500) {
        runCatching { File(ctx.filesDir, "art/tiles").deleteRecursively() }      // the old tiles
        dir(ctx).listFiles()?.filter { !it.name.startsWith("singer_") }?.sortedByDescending { it.lastModified() }?.drop(keep)?.forEach { it.delete() }
    }

    private inline fun draw(out: File, block: (Canvas) -> Unit): File {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        block(Canvas(bmp))
        save(bmp, out)
        return out
    }

    /** Written beside and moved into place, so a reader never sees half a picture. */
    fun save(bmp: Bitmap, out: File) {
        val part = File(out.parentFile, "${out.name}.${System.nanoTime()}.part")
        part.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        if (!part.renameTo(out)) part.delete()
    }

    private fun ground(c: Canvas, seed: Int) {
        val colors = PALETTE[(seed and 0x7fffffff) % PALETTE.size]
        val s = SIZE.toFloat()
        c.drawRect(0f, 0f, s, s, Paint().apply { shader = LinearGradient(0f, 0f, s, s, colors[0], colors[1], Shader.TileMode.CLAMP) })
    }

    private fun decode(f: File, side: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var n = 1
        while (minOf(o.outWidth, o.outHeight) / (n * 2) >= side) n *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = n })
    }

    /** The middle square of a picture, filling [to]: video covers are wide, some posters are tall. */
    private fun fill(c: Canvas, b: Bitmap, to: Rect) {
        val side = minOf(b.width, b.height)
        val x = (b.width - side) / 2
        val y = (b.height - side) / 2
        c.drawBitmap(b, Rect(x, y, x + side, y + side), to, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    }

    fun square(from: File, out: File): File? {
        val b = decode(from, SIZE) ?: return null
        return draw(out) { fill(it, b, Rect(0, 0, SIZE, SIZE)) }
    }

    /** Four covers in one picture; with fewer, the first one fills it. */
    fun mosaic(covers: List<File>, out: File): File? {
        val four = covers.size >= 4
        val pics = covers.take(if (four) 4 else 1).mapNotNull { decode(it, if (four) SIZE / 2 else SIZE) }
        if (pics.isEmpty()) return null
        return draw(out) { c ->
            if (pics.size < 4) fill(c, pics[0], Rect(0, 0, SIZE, SIZE))
            else pics.forEachIndexed { i, b ->
                val h = SIZE / 2
                val x = (i % 2) * h
                val y = (i / 2) * h
                fill(c, b, Rect(x, y, x + h, y + h))
            }
        }
    }

    fun icon(ctx: Context, res: Int, seed: Int, out: File): File? {
        val d = androidx.core.content.ContextCompat.getDrawable(ctx, res)?.mutate() ?: return null
        return draw(out) { c ->
            ground(c, seed)
            val pad = (SIZE * 0.27f).toInt()
            d.setTint(Color.WHITE)
            d.setBounds(pad, pad, SIZE - pad, SIZE - pad)
            d.draw(c)
        }
    }

    /** The first letter (or a whole number), the way contact lists show people without a photo. */
    fun letter(name: String, out: File, seed: Int = name.hashCode()): File = draw(out) { c ->
        ground(c, seed)
        val t = name.trim().let { n -> if (n.all { it.isDigit() } && n.isNotEmpty()) n else n.firstOrNull()?.uppercase() ?: "♪" }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = SIZE * 0.5f
        }
        c.drawText(t, SIZE / 2f, SIZE / 2f - (p.ascent() + p.descent()) / 2f, p)
    }
}
