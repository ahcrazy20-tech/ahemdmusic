package com.ahmedsoliman.asmusic.core

/** Chooses the singer among the encyclopedia pages a name leads to: "شيرين" is also a film, a village and two actresses. Pure, tested in BioPickTest. */
object BioPick {

    data class Page(val title: String, val about: String, val text: String, val unclear: Boolean = false)

    private val MUSIC = Regex("(?i)singer|musician|rapper|\\bband\\b|composer|vocalist|songwriter|recording artist|music producer|مغن|مطرب|موسيقار|ملحن|رابر|فرقة|منشد|عازف")
    // a page about their work, not about them
    private val WORK = Regex("(?i)discography|\\balbum|\\bsong\\b|\\bfilm\\b|قائمة|ألبوم|أغنية|فيلم|فلم|مسلسل|مجلة")

    /** [names] = every spelling of the singer; [pages] in the order they were found. */
    fun pick(names: List<String>, pages: List<Page>): Page? {
        val keys = names.map { DupMatch.normalize(it) }.filter { it.length >= 3 }
        return pages.filter { p ->
            val t = DupMatch.normalize(p.title.substringBefore('('))
            !p.unclear && p.text.isNotBlank() && !WORK.containsMatchIn(p.title) && !WORK.containsMatchIn(p.about) &&
                MUSIC.containsMatchIn(p.about + " " + p.text.take(200)) &&
                keys.any { k -> t == k || k.split(' ').all { it in t.split(' ') } || t.split(' ').all { it in k.split(' ') } }
        }.let { ok -> ok.firstOrNull { p -> DupMatch.normalize(p.title) in keys } ?: ok.firstOrNull() }
    }

    /** Whole sentences, up to about [most] letters. */
    fun shorten(text: String, most: Int = 700): String {
        val t = text.replace(Regex("\\s+"), " ").replace("( ", "(").trim()
        if (t.length <= most) return t
        val cut = t.take(most)
        val end = maxOf(cut.lastIndexOf(". "), cut.lastIndexOf("؟ "), cut.lastIndexOf("! "))
        return if (end > most / 3) cut.take(end + 1) else cut.substringBeforeLast(' ') + "…"
    }
}
