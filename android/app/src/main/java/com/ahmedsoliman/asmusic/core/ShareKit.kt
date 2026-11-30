package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import java.io.File

/** Hands files and text to Android's share sheet (WhatsApp, Drive, Instagram…). */
object ShareKit {

    fun shareDir(ctx: Context) = File(ctx.cacheDir, "share").also { it.mkdirs() }

    fun uriFor(ctx: Context, f: File) = FileProvider.getUriForFile(ctx, ctx.packageName + ".art", f)

    // Every share is best effort: a missing share target or a full disk must never
    // close the app (these run straight from button taps).
    fun shareFile(ctx: Context, f: File, mime: String, text: String? = null, title: String = "Share") = runCatching {
        val uri = uriFor(ctx, f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            if (text != null) putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun shareBitmap(ctx: Context, bmp: Bitmap, name: String, text: String? = null) = runCatching {
        val f = File(shareDir(ctx), name)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        shareFile(ctx, f, "image/png", text)
    }

    fun shareText(ctx: Context, text: String, title: String = "Share") = runCatching {
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        ctx.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
