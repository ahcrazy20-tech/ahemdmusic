package com.ahmedsoliman.asmusic.core

internal object UiRules {
    private val aliases = mapOf(
        "Equalizer presets" to "ايكولايزر اكولايزر معادل الصوت",
        "Crossfade and gapless" to "تداخل الاغاني انتقال كروس فيد",
        "Sleep timer" to "مؤقت النوم تايمر",
        "Bluetooth headphones preset" to "بلوتوث سماعات",
        "Car mode and Bluetooth" to "سياره عربيه بلوتوث",
        "Android Auto" to "اندرويد اوتو",
        "Backup and restore" to "نسخه احتياطيه نسخ احتياطي استرجاع",
        "Updates and version" to "تحديث تحديثات اصدار",
        "Recently deleted" to "سله المحذوفات",
        "Interface size, text size, density" to "تكبير الخط حجم النص",
        "Download quality" to "جوده التنزيل التحميل"
    )
    fun matches(query: String, name: String, vararg labels: String): Boolean {
        val all = AskRules.fold(name + " " + labels.joinToString(" ") + " " + aliases[name].orEmpty())
        return AskRules.fold(query).split(' ').all { all.contains(it) }
    }
    fun preview(position: Long, duration: Long, drag: Float?): Long {
        if (duration <= 0) return position.coerceAtLeast(0)
        return (drag?.toLong() ?: position).coerceIn(0L, duration)
    }
}
