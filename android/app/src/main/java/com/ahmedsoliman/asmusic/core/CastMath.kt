package com.ahmedsoliman.asmusic.core

/**
 * Pure helpers for casting (no Android calls), so they run in the JVM unit tests:
 * HTTP Range parsing for the little LAN server, MIME types the Cast receiver
 * understands, and which slice of a long queue goes to the TV.
 */
object CastMath {

    /** A byte range resolved against a file of [total] bytes; [end] is inclusive. */
    data class Span(val start: Long, val end: Long) {
        val length: Long get() = end - start + 1
    }

    /**
     * Parses `Range: bytes=a-b`, `bytes=a-` and `bytes=-n` (last n bytes).
     * Returns null for no header or anything we can't satisfy (the caller then sends
     * the whole file with 200). Only the first range of a multi-range is honoured.
     */
    fun parseRange(header: String?, total: Long): Span? {
        if (header == null || total <= 0) return null
        val h = header.trim()
        if (!h.startsWith("bytes=", ignoreCase = true)) return null
        val first = h.substring(6).split(',').firstOrNull()?.trim() ?: return null
        val dash = first.indexOf('-')
        if (dash < 0) return null
        val a = first.substring(0, dash).trim()
        val b = first.substring(dash + 1).trim()
        return try {
            when {
                a.isEmpty() && b.isEmpty() -> null
                a.isEmpty() -> {
                    val n = b.toLong()
                    if (n <= 0) null else Span((total - n).coerceAtLeast(0), total - 1)
                }
                else -> {
                    val s = a.toLong()
                    if (s >= total || s < 0) return null
                    val e = if (b.isEmpty()) total - 1 else b.toLong().coerceAtMost(total - 1)
                    if (e < s) null else Span(s, e)
                }
            }
        } catch (_: NumberFormatException) {
            null
        }
    }

    /** MIME type for a local file, by extension. Chromecast plays all of these. */
    fun mimeForPath(path: String): String =
        mimeForExt(path.substringAfterLast('.', "").lowercase())

    fun mimeForExt(ext: String): String = when (ext.lowercase().trimStart('.')) {
        "mp3" -> "audio/mpeg"
        "m4a", "mp4", "aac", "m4b" -> "audio/mp4"
        "webm", "weba" -> "audio/webm"
        "opus", "ogg", "oga" -> "audio/ogg"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "audio/mpeg"
    }

    /**
     * Servers answer with all sorts of content types (`video/webm`,
     * `application/octet-stream`…). The receiver only needs to know it is audio and
     * which container; anything unknown falls back to [fallback].
     */
    fun normalizeAudioMime(contentType: String?, fallback: String = "audio/mpeg"): String {
        val t = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when {
            t.isEmpty() -> fallback
            "webm" in t -> "audio/webm"
            "mp4" in t || "m4a" in t || "aac" in t -> "audio/mp4"
            "mpeg" in t || "mp3" in t -> "audio/mpeg"
            "ogg" in t || "opus" in t -> "audio/ogg"
            "flac" in t -> "audio/flac"
            "wav" in t -> "audio/wav"
            t.startsWith("audio/") -> t
            else -> fallback
        }
    }

    /**
     * Picks at most [max] queue entries to hand to the TV, keeping the current one
     * and as much of what follows as fits (a few earlier ones too, so "previous"
     * works there). Returns the index range into the full queue.
     */
    fun window(size: Int, current: Int, max: Int = 100, before: Int = 5): IntRange {
        if (size <= 0) return IntRange.EMPTY
        val cur = current.coerceIn(0, size - 1)
        if (size <= max) return 0 until size
        var start = (cur - before).coerceAtLeast(0)
        val end = (start + max - 1).coerceAtMost(size - 1)
        start = (end - max + 1).coerceAtLeast(0)
        return start..end
    }

    /** `Content-Range` value for a partial answer. */
    fun contentRange(span: Span, total: Long): String = "bytes ${span.start}-${span.end}/$total"
}
