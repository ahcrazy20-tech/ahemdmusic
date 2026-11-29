package com.ahmedsoliman.asmusic.core

/**
 * Port of `TitleCleaner` (SmartDownloader.swift): turns a noisy YouTube title
 * into (title, artist) and strips the junk suffixes people never want to see
 * in a library.
 */
object TitleCleaner {

    private val junk = listOf(
        "official video", "official music video", "official audio", "official lyric video",
        "lyric video", "lyrics video", "with lyrics", "lyrics", "audio only", "hq audio",
        "high quality", "full song", "full track", "music video", "visualizer",
        "free download", "hd", "4k", "1080p", "720p", "mp3", "audio",
        "فيديو كليب", "كليب", "حصريا", "حصرياً", "النسخة الأصلية", "اغنية", "أغنية",
        "بالكلمات", "كلمات", "جودة عالية", "كامله", "كاملة"
    )

    private val bracket = Regex("[\\(\\[\\{][^\\)\\]\\}]*[\\)\\]\\}]")
    private val spaces = Regex("\\s{2,}")

    fun clean(raw: String, artistHint: String? = null): Pair<String, String> {
        var s = raw.replace('_', ' ').trim()

        // Drop bracketed groups that are pure junk, keep meaningful ones (feat., remix).
        s = bracket.replace(s) { m ->
            val inner = m.value.trim('(', ')', '[', ']', '{', '}').lowercase().trim()
            val keep = inner.contains("feat") || inner.contains("ft.") ||
                inner.contains("remix") || inner.contains("cover") || inner.contains("live")
            if (keep) m.value else ""
        }

        var lower = s.lowercase()
        for (j in junk) {
            var idx = lower.indexOf(j)
            while (idx >= 0) {
                s = (s.substring(0, idx) + s.substring(idx + j.length))
                lower = s.lowercase()
                idx = lower.indexOf(j)
            }
        }

        s = s.replace(Regex("[|•·–—-]\\s*$"), "")
            .replace(Regex("^\\s*[|•·–—-]"), "")
            .trim()
        s = spaces.replace(s, " ").trim(' ', '-', '|', '·', '•', '.', ',')

        // "Artist - Title" is the dominant shape on YouTube.
        val parts = s.split(Regex("\\s+[-–—]\\s+"), limit = 2)
        if (parts.size == 2 && parts[0].length in 2..40 && parts[1].isNotBlank()) {
            return Pair(tidy(parts[1]), tidy(parts[0]))
        }
        val artist = artistHint?.let { tidyArtist(it) } ?: "AS Music"
        return Pair(tidy(s.ifBlank { raw }), artist)
    }

    private fun tidy(s: String): String = spaces.replace(s.trim(), " ").trim(' ', '-', '|')

    private fun tidyArtist(s: String): String {
        var a = s.trim()
        listOf(" - Topic", "VEVO", "Official", "Music", "Records").forEach { suffix ->
            if (a.endsWith(suffix, ignoreCase = true)) a = a.dropLast(suffix.length).trim()
        }
        return a.ifBlank { "AS Music" }
    }

    /** Port of `DownloadCenter.sanitize` — a file name Android is happy with. */
    fun safeFileName(s: String): String {
        val cleaned = s.replace(Regex("[/\\\\:*?\"<>|\\u0000]"), " ")
        return spaces.replace(cleaned, " ").trim().take(120).ifBlank { "track" }
    }

    fun ensureExt(name: String, ext: String): String =
        if (name.lowercase().endsWith(".$ext")) name else "$name.$ext"
}
