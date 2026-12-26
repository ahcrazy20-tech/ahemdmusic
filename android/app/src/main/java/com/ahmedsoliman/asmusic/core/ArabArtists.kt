package com.ahmedsoliman.asmusic.core

/**
 * A small built-in map of Arab singers: English and Arabic spellings, region and style.
 *
 * Catalogue "related artists" lists are thin for Arabic music (and empty for names
 * written in Arabic script), so this map does three jobs for discovery:
 *  - joins the Arabic and English spellings of one singer ("Hamaki" = "محمد حماقي"),
 *  - labels a suggestion with a region / style for the filters (Egyptian, Gulf, …),
 *  - gives a fallback neighbourhood: singers of the same region and style.
 *
 * Pure Kotlin, unit-tested.
 */
object ArabArtists {

    enum class Region(val label: String) { EG("Egyptian"), GULF("Gulf"), LEV("Levantine"), MAG("Maghreb"), IRQ("Iraqi") }

    data class Entry(val en: String, val ar: String, val alts: List<String>, val region: Region, val tags: Set<String>) {
        val id: String get() = key(en)
        val names: List<String> get() = listOf(en, ar) + alts
    }

    // English | Arabic | other spellings (comma separated) | region | styles
    private const val DATA = """
Amr Diab|عمرو دياب|Amr Diab Official,الهضبة,El Hadaba|EG|pop
Tamer Hosny|تامر حسني|Tamer Hosni|EG|pop
Mohamed Hamaki|محمد حماقي|Hamaki,حماقي,Mohammed Hamaki|EG|pop
Tamer Ashour|تامر عاشور|Tamer Ashor|EG|pop
Sherine|شيرين|Sherine Abdel Wahab,شيرين عبد الوهاب,Shereen|EG|pop
Angham|أنغام|Anghaam|EG|pop
Mohamed Mounir|محمد منير|Mounir,الكينج|EG|pop
Hany Shaker|هاني شاكر||EG|pop,tarab
Ehab Tawfik|إيهاب توفيق|Ihab Tawfik|EG|pop
Mostafa Amar|مصطفى قمر|Moustafa Amar|EG|pop
Hisham Abbas|هشام عباس||EG|pop
Mohamed Fouad|محمد فؤاد||EG|pop
Ahmed Saad|أحمد سعد||EG|pop
Bahaa Sultan|بهاء سلطان||EG|pop
Ramy Sabry|رامي صبري|Ramy Sabri|EG|pop
Ramy Gamal|رامي جمال||EG|pop
Mohamed Mohie|محمد محيي||EG|pop
Hamza Namira|حمزة نمرة||EG|pop,indie
Hamada Helal|حمادة هلال||EG|pop
Mohamed Nour|محمد نور||EG|pop
Haytham Shaker|هيثم شاكر||EG|pop
Amr Mostafa|عمرو مصطفى||EG|pop
Hossam Habib|حسام حبيب||EG|pop
Mahmoud El Esseily|محمود العسيلي|Mahmoud El Esseily|EG|pop
Ruby|روبي||EG|pop
Bosy|بوسي||EG|pop,shaabi
Medhat Saleh|مدحت صالح||EG|pop,tarab
Ali El Haggar|علي الحجار||EG|pop,tarab
Mohamed Ramadan|محمد رمضان||EG|mahraganat,pop
Cairokee|كايروكي||EG|indie
Wust El Balad|وسط البلد||EG|indie
Massar Egbari|مسار إجباري||EG|indie
Sharmoofers|شارموفرز||EG|indie
Hakim|حكيم||EG|shaabi
Ahmed Sheba|أحمد شيبة||EG|shaabi
Saad El Soghayar|سعد الصغير||EG|shaabi
Abdel Basset Hamouda|عبد الباسط حمودة||EG|shaabi
Ahmed Adaweyah|أحمد عدوية|Ahmed Adawiya|EG|shaabi,classic
Hassan Shakosh|حسن شاكوش||EG|mahraganat
Omar Kamal|عمر كمال||EG|mahraganat,shaabi
Essam Sasa|عصام صاصا||EG|mahraganat
Muslim|مسلم|Moslem|EG|mahraganat,pop
Oka & Ortega|أوكا وأورتيجا|Oka Wi Ortega|EG|mahraganat
Eslam Kabonga|إسلام كابونجا||EG|mahraganat
Hamo Bika|حمو بيكا||EG|mahraganat
Wegz|ويجز||EG|rap
Marwan Pablo|مروان بابلو||EG|rap
Abyusif|أبيوسف|Abyusif|EG|rap
Marwan Moussa|مروان موسى||EG|rap
Ahmed Mekky|أحمد مكي||EG|rap
Umm Kulthum|أم كلثوم|Oum Kalthoum,Om Kalsoum,Umm Kalthum|EG|classic,tarab
Abdel Halim Hafez|عبد الحليم حافظ|Abdelhalim Hafez,Abd El Halim Hafez|EG|classic,tarab
Mohamed Abdel Wahab|محمد عبد الوهاب|Mohammed Abdel Wahab|EG|classic,tarab
Farid al-Atrash|فريد الأطرش|Farid El Atrache,Farid Al Atrash|EG|classic,tarab
Warda|وردة|Warda Al Jazairia,وردة الجزائرية|EG|classic,tarab
Shadia|شادية||EG|classic
Najat Al Saghira|نجاة الصغيرة|Najat|EG|classic,tarab
Mohamed Rushdi|محمد رشدي||EG|classic
Sayed Darwish|سيد درويش||EG|classic
Leila Mourad|ليلى مراد||EG|classic
Fayza Ahmed|فايزة أحمد||EG|classic,tarab
Fairuz|فيروز|Fairouz,Feyrouz|LEV|classic
Sabah|صباح||LEV|classic
Wadih El Safi|وديع الصافي||LEV|classic,tarab
Sabah Fakhri|صباح فخري||LEV|classic,tarab
Melhem Barakat|ملحم بركات||LEV|classic,pop
Ziad Rahbani|زياد الرحباني||LEV|classic,indie
Nancy Ajram|نانسي عجرم||LEV|pop
Elissa|إليسا|Elisa|LEV|pop
Haifa Wehbe|هيفاء وهبي|Haifa Wehbi|LEV|pop
Wael Kfoury|وائل كفوري||LEV|pop
Ragheb Alama|راغب علامة||LEV|pop
Najwa Karam|نجوى كرم||LEV|pop
Assi El Hallani|عاصي الحلاني|Assi Al Hillani|LEV|pop
Wael Jassar|وائل جسار||LEV|pop,tarab
Fadel Shaker|فضل شاكر||LEV|pop,tarab
Myriam Fares|ميريام فارس||LEV|pop
Marwan Khoury|مروان خوري||LEV|pop
Nassif Zeytoun|ناصيف زيتون||LEV|pop
George Wassouf|جورج وسوف||LEV|pop,tarab
Majida El Roumi|ماجدة الرومي||LEV|pop,classic
Melhem Zein|ملحم زين||LEV|pop
Carole Samaha|كارول سماحة||LEV|pop
Ramy Ayach|رامي عياش||LEV|pop
Joseph Attieh|جوزيف عطية||LEV|pop
Assala|أصالة|Assala Nasri,أصالة نصري|LEV|pop,tarab
Diana Haddad|ديانا حداد||LEV|pop
Mohammed Assaf|محمد عساف||LEV|pop
Adham Nabulsi|أدهم نابلسي||LEV|pop
Al Shami|الشامي|Alshami|LEV|pop,rap
Mashrou' Leila|مشروع ليلى|Mashrou Leila|LEV|indie
Adonis|أدونيس||LEV|indie
Kadim Al Sahir|كاظم الساهر|Kazem El Saher,Kadim Al Saher|IRQ|pop,tarab
Majid Al Mohandis|ماجد المهندس|Majed Al Mohandes|IRQ|pop
Rahma Riad|رحمة رياض||IRQ|pop
Saif Nabeel|سيف نبيل||IRQ|pop
Hussam Al Rassam|حسام الرسام||IRQ|pop
Haitham Yousif|هيثم يوسف||IRQ|pop
Nour Al Zein|نور الزين||IRQ|pop
Ilham Al Madfai|إلهام المدفعي||IRQ|classic
Mohammed Abdu|محمد عبده|Mohamed Abdo|GULF|classic,pop
Talal Maddah|طلال مداح||GULF|classic
Abdul Majeed Abdullah|عبدالمجيد عبدالله|Abdelmajeed Abdullah|GULF|pop
Rashed Al Majed|راشد الماجد||GULF|pop
Hussain Al Jassmi|حسين الجسمي|Hussain Al Jasmi|GULF|pop
Balqees|بلقيس|Balqees Fathi|GULF|pop
Ahlam|أحلام||GULF|pop
Nawal Al Kuwaitia|نوال الكويتية|Nawal|GULF|pop
Aseel Hameem|أصيل هميم||GULF|pop
Abdallah Al Rowaished|عبدالله الرويشد||GULF|pop
Rabeh Saqer|رابح صقر||GULF|pop
Waleed Al Shami|وليد الشامي||GULF|pop
Nabeel Shuail|نبيل شعيل||GULF|pop
Fouad Abdulwahed|فؤاد عبدالواحد||GULF|pop
Shamma Hamdan|شمة حمدان||GULF|pop
Saad Lamjarred|سعد لمجرد|Saad Lmjarred|MAG|pop
Hatim Ammor|حاتم عمور||MAG|pop
Douzi|الدوزي||MAG|pop,rai
Samira Said|سميرة سعيد||MAG|pop
Latifa|لطيفة||MAG|pop
Saber Rebai|صابر الرباعي||MAG|pop,tarab
Asma Lmnawar|أسماء لمنور||MAG|pop
Dounia Batma|دنيا بطمة||MAG|pop
Ihab Amir|إيهاب أمير||MAG|pop
Manal|منال||MAG|pop
Cheb Khaled|الشاب خالد|Cheb Khaled|MAG|rai
Cheb Mami|الشاب مامي||MAG|rai
Cheb Hasni|الشاب حسني||MAG|rai,classic
Soolking|سولكينغ||MAG|rap
Balti|بلطي||MAG|rap
ElGrandeToto|الغراندي طوطو|El Grande Toto|MAG|rap
"""

    val all: List<Entry> by lazy {
        DATA.lines().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { line ->
            val p = line.split('|')
            if (p.size < 5) return@mapNotNull null
            val region = runCatching { Region.valueOf(p[3].trim()) }.getOrNull() ?: return@mapNotNull null
            Entry(
                en = p[0].trim(), ar = p[1].trim(),
                alts = p[2].split(',').map { it.trim() }.filter { it.isNotEmpty() },
                region = region,
                tags = p[4].split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            )
        }
    }

    /** Spaceless normalised form used as a name key everywhere in discovery. */
    fun key(name: String): String = DupMatch.normalize(
        name.replace(Regex("(?i)\\s*-\\s*topic$"), "").replace(Regex("(?i)\\bofficial\\b"), "")
    ).replace(" ", "")

    private val byKey: Map<String, Entry> by lazy {
        val m = HashMap<String, Entry>()
        all.forEach { e -> e.names.forEach { n -> key(n).takeIf { it.length >= 2 }?.let { m.putIfAbsent(it, e) } } }
        m
    }

    /** How a singer's name is shown: in Arabic for the ones we know when the app speaks Arabic. */
    fun shown(name: String): String =
        if (!Tr.arabic) name else byKey[key(name)]?.ar ?: name

    /** The entry for any spelling of the name, or null. */
    fun find(name: String): Entry? {
        val k = key(name)
        if (k.isEmpty()) return null
        byKey[k]?.let { return it }
        // "Amr Diab - Topic", "Mohamed Hamaki Official" style leftovers: take a known name inside
        if (k.length < 6) return null
        return byKey.entries.firstOrNull { (nk, _) -> nk.length >= 6 && (k.startsWith(nk) || k.endsWith(nk)) }?.value
    }

    /**
     * Singers who sound close to [e]: same region and a shared style first, then the same
     * style in a neighbouring region. Ordered (closest first), excluding [e] itself.
     */
    fun neighbours(e: Entry): List<Entry> {
        val sameRegion = all.filter { it !== e && it.region == e.region && it.tags.intersect(e.tags).isNotEmpty() }
        val near = when (e.region) {
            Region.EG -> setOf(Region.LEV)
            Region.LEV -> setOf(Region.EG, Region.IRQ)
            Region.GULF -> setOf(Region.IRQ)
            Region.IRQ -> setOf(Region.GULF, Region.LEV)
            Region.MAG -> emptySet()
        }
        val styleNear = all.filter { it !== e && it.region in near && it.tags.intersect(e.tags).isNotEmpty() }
        return sameRegion + styleNear
    }

    fun hasArabic(s: String) = s.any { it in '؀'..'ۿ' }
}
