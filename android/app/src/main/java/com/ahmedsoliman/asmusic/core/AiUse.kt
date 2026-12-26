package com.ahmedsoliman.asmusic.core

/** The day's count of AI requests, kept as one line of text. Pure, tested in AiUseTest. */
object AiUse {

    /** The day in California, where Google's free allowance starts over at midnight. */
    fun today(at: Long = System.currentTimeMillis()): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("America/Los_Angeles") }.format(java.util.Date(at))

    fun write(day: String, used: Map<String, Int>): String = day + used.entries.joinToString("") { "|${it.key}=${it.value}" }

    /** Yesterday's numbers don't count today. */
    fun read(text: String, day: String): Map<String, Int> {
        val parts = text.split('|')
        if (parts.first() != day) return emptyMap()
        return parts.drop(1).mapNotNull { p -> p.substringAfterLast('=').toIntOrNull()?.let { p.substringBeforeLast('=') to it } }.toMap()
    }
}
