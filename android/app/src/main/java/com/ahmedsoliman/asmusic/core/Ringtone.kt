package com.ahmedsoliman.asmusic.core

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Ringtone maker: cuts a part of a song without re-encoding (frame slicing for MP3,
 * remuxing for M4A/AAC and Opus/WebM), saves it to the phone's Ringtones / Alarms /
 * Notifications and can set it as the default.
 */
object Ringtone {

    enum class Kind(val label: String) { RINGTONE("Ringtone"), ALARM("Alarm"), NOTIFICATION("Notification") }

    fun durationMs(path: String): Long = runCatching {
        val r = MediaMetadataRetriever()
        try { r.setDataSource(path); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L }
        finally { runCatching { r.release() } }
    }.getOrDefault(0L)

    /** Blocking. Returns the cut file, or null with a reason. */
    fun cut(ctx: Context, song: Song, startMs: Long, endMs: Long): Pair<File?, String> {
        val src = File(song.path)
        if (!src.exists()) return null to "File not found"
        val ext = src.extension.lowercase()
        val out = File(ShareKit.shareDir(ctx), "tone_${System.currentTimeMillis()}")
        return try {
            when (ext) {
                "mp3", "mpga" -> {
                    val f = File(out.path + ".mp3"); sliceMp3(src, f, startMs, endMs, durationMs(src.path)); f to ""
                }
                else -> remux(src, out, startMs, endMs)
            }
        } catch (t: Throwable) {
            null to "Couldn't cut this file (${t.javaClass.simpleName})"
        }
    }

    private fun sliceMp3(src: File, dst: File, startMs: Long, endMs: Long, totalMs: Long) {
        RandomAccessFile(src, "r").use { raf ->
            val len = raf.length()
            // skip an ID3v2 tag
            val head = ByteArray(10); raf.readFully(head)
            val tag = if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte())
                10L + ((head[6].toInt() and 0x7F) shl 21 or (head[7].toInt() and 0x7F shl 14) or
                    (head[8].toInt() and 0x7F shl 7) or (head[9].toInt() and 0x7F)) else 0L
            val audio = len - tag
            val total = totalMs.coerceAtLeast(1)
            fun sync(pos: Long): Long {
                var p = pos.coerceIn(tag, len - 4)
                val buf = ByteArray(4)
                while (p < len - 4) {
                    raf.seek(p); raf.readFully(buf)
                    val b0 = buf[0].toInt() and 0xFF; val b1 = buf[1].toInt() and 0xFF
                    if (b0 == 0xFF && (b1 and 0xE0) == 0xE0 && (b1 and 0x18) != 0x08 && (b1 and 0x06) != 0) return p
                    p++
                }
                return len
            }
            val a = sync(tag + audio * startMs / total)
            val b = sync(tag + audio * endMs / total)
            require(b > a) { "empty" }
            raf.seek(a)
            dst.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var left = b - a
                while (left > 0) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n <= 0) break
                    o.write(buf, 0, n); left -= n
                }
            }
        }
    }

    private fun remux(src: File, out: File, startMs: Long, endMs: Long): Pair<File?, String> {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(src.path)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null to "No audio track"
            val fmt = ex.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
            val (container, ext) = when {
                mime == "audio/mp4a-latm" -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4 to "m4a"
                mime == "audio/opus" || mime == "audio/vorbis" -> MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM to "webm"
                else -> return null to "This format can't be cut yet ($mime)"
            }
            val dst = File(out.path + "." + ext)
            ex.selectTrack(track)
            ex.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val mux = MediaMuxer(dst.path, container)
            val t = mux.addTrack(fmt)
            mux.start()
            val buf = ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            var first = -1L
            while (true) {
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                val ts = ex.sampleTime
                if (ts > endMs * 1000) break
                if (first < 0) first = ts
                info.set(0, size, ts - first, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mux.writeSampleData(t, buf, info)
                ex.advance()
            }
            mux.stop(); mux.release()
            return dst to ""
        } finally {
            ex.release()
        }
    }

    /** Copies the cut into the phone's Ringtones/Alarms/Notifications. Android 10+. */
    fun save(ctx: Context, f: File, title: String, kind: Kind): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        val dir = when (kind) {
            Kind.RINGTONE -> Environment.DIRECTORY_RINGTONES
            Kind.ALARM -> Environment.DIRECTORY_ALARMS
            Kind.NOTIFICATION -> Environment.DIRECTORY_NOTIFICATIONS
        }
        val mime = when (f.extension) { "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"; else -> "audio/webm" }
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "${title.take(50)}.${f.extension}")
            put(MediaStore.MediaColumns.TITLE, title)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            put(MediaStore.Audio.Media.IS_RINGTONE, kind == Kind.RINGTONE)
            put(MediaStore.Audio.Media.IS_ALARM, kind == Kind.ALARM)
            put(MediaStore.Audio.Media.IS_NOTIFICATION, kind == Kind.NOTIFICATION)
            put(MediaStore.Audio.Media.IS_MUSIC, false)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v) ?: return null
        ctx.contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
        return uri
    }

    fun canSetDefault(ctx: Context) = Settings.System.canWrite(ctx)

    fun setDefault(ctx: Context, uri: Uri, kind: Kind): Boolean = runCatching {
        val type = when (kind) {
            Kind.RINGTONE -> RingtoneManager.TYPE_RINGTONE
            Kind.ALARM -> RingtoneManager.TYPE_ALARM
            Kind.NOTIFICATION -> RingtoneManager.TYPE_NOTIFICATION
        }
        RingtoneManager.setActualDefaultRingtoneUri(ctx, type, uri)
        true
    }.getOrDefault(false)
}
