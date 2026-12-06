package com.ahmedsoliman.asmusic.core

/**
 * Turns "who is similar to whom" answers from several sources into one ranked list of
 * artists to try.
 *
 * Inputs are the listener's own artists ([Seed], weighted by how much they are played)
 * and similarity [Edge]s: "Deezer says B is like A, at position 3". Hop-2 edges start at
 * a hop-1 suggestion instead of a seed ("like B, which is like A"), so the list reaches
 * well past the first circle of obvious names.
 *
 * Score of a candidate = Σ seed weight × source weight × position decay × hop weight,
 * boosted when several sources or several of your artists point at it. Arabic/English
 * spellings of one singer are merged through [ArabArtists] and the [aliases] lookup,
 * and anything matching [exclude] (your library, followed, "not interested") is dropped.
 *
 * Pure Kotlin, unit-tested.
 */
object ArtistRanker {

    data class Seed(val name: String, val weight: Double)

    data class Edge(
        val from: String,
        val to: String,
        val picture: String? = null,
        val source: String,
        val pos: Int = 0,
        val hop: Int = 1
    )

    data class Candidate(
        val key: String,
        val name: String,
        /** The same singer in the other script, when known. */
        val alt: String?,
        val picture: String?,
        val score: Double,
        /** Your artists that lead here, strongest first. */
        val because: List<String>,
        /** For a hop-2 find: the suggestion it came through. */
        val via: String?,
        val sources: Set<String>,
        val region: ArabArtists.Region?,
        val tags: Set<String>,
        val arabic: Boolean
    )

    val SOURCE_WEIGHT = mapOf(
        "Deezer" to 1.0, "Last.fm" to 1.1, "AI" to 0.8, "Duet" to 0.9, "Map" to 0.45, "Followed" to 0.9
    )
    private const val HOP2 = 0.45

    /** Every key a name can be known by: spelling, dictionary entry, catalogue aliases. */
    fun keysOf(name: String, aliases: (String) -> Collection<String> = { emptyList() }): Set<String> {
        val out = HashSet<String>()
        ArabArtists.key(name).takeIf { it.isNotEmpty() }?.let { out.add(it) }
        val al = runCatching { aliases(name) }.getOrDefault(emptyList())
        al.forEach { a -> ArabArtists.key(a).takeIf { it.isNotEmpty() }?.let { out.add(it) } }
        (ArabArtists.find(name) ?: al.firstNotNullOfOrNull { ArabArtists.find(it) })?.let { e ->
            e.names.forEach { n -> ArabArtists.key(n).takeIf { it.isNotEmpty() }?.let { out.add(it) } }
        }
        return out
    }

    /** One key per person: the dictionary id when known, else the spelling. */
    fun canon(name: String, aliases: (String) -> Collection<String> = { emptyList() }): String {
        ArabArtists.find(name)?.let { return it.id }
        runCatching { aliases(name) }.getOrDefault(emptyList()).forEach { a -> ArabArtists.find(a)?.let { return it.id } }
        return ArabArtists.key(name)
    }

    private class Acc(val key: String, var name: String) {
        var picture: String? = null
        var score = 0.0
        val roots = LinkedHashMap<String, Double>()
        val sources = HashSet<String>()
        var via: String? = null
        var viaScore = 0.0
    }

    fun rank(
        seeds: List<Seed>,
        edges: List<Edge>,
        exclude: Set<String>,
        aliases: (String) -> Collection<String> = { emptyList() },
        limit: Int = 500
    ): List<Candidate> {
        val canonCache = HashMap<String, String>()
        fun c(n: String) = canonCache.getOrPut(n) { canon(n, aliases) }
        val keysCache = HashMap<String, Boolean>()
        fun excluded(n: String) = keysCache.getOrPut(n) { keysOf(n, aliases).any { it in exclude } || c(n) in exclude }

        val maxSeed = seeds.maxOfOrNull { it.weight }?.takeIf { it > 0 } ?: 1.0
        val seedW = HashMap<String, Double>()
        val seedName = HashMap<String, String>()
        seeds.forEach { s ->
            val k = c(s.name)
            if (k.isEmpty()) return@forEach
            seedW[k] = (seedW[k] ?: 0.0) + s.weight / maxSeed
            seedName.putIfAbsent(k, s.name)
        }
        val acc = LinkedHashMap<String, Acc>()

        fun add(e: Edge, fromW: Double, roots: List<Pair<String, Double>>, via: String?) {
            val k = c(e.to)
            if (k.isEmpty() || k in seedW || excluded(e.to)) return
            val sw = SOURCE_WEIGHT[e.source] ?: 0.6
            val s = fromW * sw / (1.0 + e.pos * 0.08)
            if (s <= 0) return
            val a = acc.getOrPut(k) { Acc(k, e.to) }
            // prefer the catalogue's spelling and a real photo
            if (a.picture == null && !e.picture.isNullOrBlank()) a.picture = e.picture
            a.score += s
            a.sources.add(e.source)
            roots.forEach { (r, share) -> a.roots[r] = (a.roots[r] ?: 0.0) + s * share }
            if (via != null && s > a.viaScore) { a.via = via; a.viaScore = s }
        }

        // hop 1: straight from your artists
        edges.filter { it.hop <= 1 }.forEach { e ->
            val fk = c(e.from)
            val w = seedW[fk] ?: return@forEach
            add(e, w, listOf((seedName[fk] ?: e.from) to 1.0), null)
        }
        // hop 2, 3…: from an earlier suggestion, weighted by how strong that suggestion is
        val maxHop = edges.maxOfOrNull { it.hop } ?: 1
        val max1 = acc.values.maxOfOrNull { it.score }?.takeIf { it > 0 } ?: 1.0
        for (h in 2..maxHop) {
            val snap = acc.values.associate { it.key to (it.score to it.roots.toMap()) }
            edges.filter { it.hop == h }.forEach { e ->
                val fk = c(e.from)
                val src = snap[fk]
                if (src != null) {
                    val total = src.second.values.sum().takeIf { it > 0 } ?: 1.0
                    add(e, HOP2 * src.first / max1, src.second.map { (r, v) -> r to v / total }, acc[fk]?.name ?: e.from)
                } else seedW[fk]?.let { w -> add(e, w, listOf((seedName[fk] ?: e.from) to 1.0), null) }
            }
        }

        return acc.values.map { a ->
            val entry = ArabArtists.find(a.name)
            val roots = a.roots.entries.sortedByDescending { it.value }.map { it.key }
            val multi = (1.0 + 0.3 * (a.sources.size - 1)) * (1.0 + 0.15 * minOf(roots.size - 1, 4))
            val nameArabic = ArabArtists.hasArabic(a.name)
            val arabic = entry != null || nameArabic ||
                roots.count { ArabArtists.find(it) != null || ArabArtists.hasArabic(it) } * 2 > roots.size
            Candidate(
                key = a.key,
                name = a.name,
                alt = entry?.let { if (nameArabic) it.en else it.ar }?.takeIf { ArabArtists.key(it) != ArabArtists.key(a.name) },
                picture = a.picture,
                score = a.score * multi,
                because = roots.take(3),
                via = a.via,
                sources = a.sources.toSet(),
                region = entry?.region,
                tags = entry?.tags.orEmpty(),
                arabic = arabic
            )
        }.sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.key }).take(limit)
    }

    // ----------------------------------------------------------------- filters

    data class Filter(val id: String, val label: String, val test: (Candidate) -> Boolean)

    val FILTERS: List<Filter> = listOf(
        Filter("all", "All") { true },
        Filter("ar", "Arabic") { it.arabic },
        Filter("eg", "Egyptian") { it.region == ArabArtists.Region.EG },
        Filter("gulf", "Gulf") { it.region == ArabArtists.Region.GULF },
        Filter("lev", "Levantine") { it.region == ArabArtists.Region.LEV },
        Filter("irq", "Iraqi") { it.region == ArabArtists.Region.IRQ },
        Filter("mag", "Maghreb") { it.region == ArabArtists.Region.MAG },
        Filter("classic", "Classics") { "classic" in it.tags },
        Filter("tarab", "Tarab") { "tarab" in it.tags },
        Filter("shaabi", "Shaabi") { "shaabi" in it.tags },
        Filter("mahraganat", "Mahraganat") { "mahraganat" in it.tags },
        Filter("rap", "Rap") { "rap" in it.tags },
        Filter("indie", "Indie") { "indie" in it.tags },
        Filter("intl", "International") { !it.arabic }
    )

    /** "Because you listen to X and Y" / "Like B (fans of X)". */
    fun reason(c: Candidate): String = when {
        c.via != null && c.because.isNotEmpty() && c.sources.size == 1 && ArabArtists.key(c.via) != ArabArtists.key(c.because.first()) ->
            "Like ${c.via} · fans of ${c.because.first()}"
        c.because.size >= 2 -> "Because you play ${c.because[0]} & ${c.because[1]}"
        c.because.isNotEmpty() -> "Because you play ${c.because[0]}"
        else -> "Matches your taste"
    }
}
