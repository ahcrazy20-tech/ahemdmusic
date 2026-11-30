package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import java.io.File

/**
 * Artwork for Android Auto folders and songs without a cover. A browsable item with no
 * picture shows a warning triangle in the car's grid, so every folder gets a generated
 * tile: a gradient with its name (or first letter) on it, saved as PNG next to covers.
 */
object CarTiles {

    private val PALETTE = listOf(
        intArrayOf(0xFF7C4DFF.toInt(), 0xFFFF6D8A.toInt()),
        intArrayOf(0xFF2979FF.toInt(), 0xFF00E5FF.toInt()),
        intArrayOf(0xFFFF6D00.toInt(), 0xFFFFD600.toInt()),
        intArrayOf(0xFF00C853.toInt(), 0xFF00B8D4.toInt()),
        intArrayOf(0xFFD500F9.toInt(), 0xFF651FFF.toInt()),
        intArrayOf(0xFFFF1744.toInt(), 0xFFFF9100.toInt()),
        intArrayOf(0xFF1DE9B6.toInt(), 0xFF2962FF.toInt())
    )

    /** PNG file for a folder tile; generated once. */
    fun tile(ctx: Context, key: String, label: String): File? = runCatching {
        val dir = File(ctx.filesDir, "art/tiles").also { it.mkdirs() }
        val safe = key.replace(Regex("[^A-Za-z0-9_]"), "_").take(60) + "_" + (label.hashCode() and 0xffff)
        val f = File(dir, "$safe.png")
        if (f.exists() && f.length() > 0) return f
        val size = 320
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val colors = PALETTE[(key.hashCode() and 0x7fffffff) % PALETTE.size]
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), colors[0], colors[1], Shader.TileMode.CLAMP)
        })
        // a soft music-note circle
        c.drawCircle(size * 0.78f, size * 0.24f, size * 0.12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 255, 255) })
        val text = label.trim().ifBlank { "♪" }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        if (text.length <= 2) {
            paint.textSize = size * 0.5f
            paint.textAlign = Paint.Align.CENTER
            c.drawText(text, size / 2f, size * 0.66f, paint)
        } else {
            // up to two lines, bottom-left
            paint.textSize = size * 0.15f
            val words = text.split(' ')
            val lines = ArrayList<String>()
            var cur = ""
            for (w in words) {
                val t = if (cur.isEmpty()) w else "$cur $w"
                if (paint.measureText(t) > size * 0.84f && cur.isNotEmpty()) { lines.add(cur); cur = w } else cur = t
            }
            if (cur.isNotEmpty()) lines.add(cur)
            val shown = lines.take(2)
            var y = size * 0.9f - (shown.size - 1) * paint.textSize * 1.1f
            shown.forEach { line ->
                var l = line
                while (l.length > 1 && paint.measureText(l) > size * 0.84f) l = l.dropLast(1)
                c.drawText(l, size * 0.08f, y, paint); y += paint.textSize * 1.1f
            }
        }
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        f
    }.getOrNull()
}
