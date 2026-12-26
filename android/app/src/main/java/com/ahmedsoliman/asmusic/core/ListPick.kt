package com.ahmedsoliman.asmusic.core

/** Choosing songs for a list and reading who was asked for; the pure half of [AgentTools], tested in ListPickTest. */
object ListPick {
    /** One from each in turn, so no singer fills the list. */
    fun <T> turns(each: List<List<T>>, want: Int, id: (T) -> Any): List<T> {
        val out = LinkedHashMap<Any, T>()
        for (i in 0 until (each.maxOfOrNull { it.size } ?: 0)) for (l in each) {
            if (out.size >= want) return out.values.toList()
            l.getOrNull(i)?.let { out.putIfAbsent(id(it), it) }
        }
        return out.values.toList()
    }

    /** "عمرو دياب، تامر حسني و محمد حماقي" → three names. */
    fun singers(said: String): List<String> =
        said.split(Regex("\\s*[,،;&+|]\\s*|\\s+(?:و|and|with|مع)\\s+|\\s+و(?=(?:تامر|عمرو|محمد|احمد|أحمد|شيرين|انغام|أنغام|رامي|حماقي)(?:\\s|$))"))
            .map { it.trim() }.filter { it.length >= 2 }.distinctBy { NameGuess.person(it) }.take(8)

    /** "لعمرو دياب وتامر حسني", "songs by Wegz" → the names alone, for a playlist asked for in a few words. */
    fun asked(request: String): List<String> =
        singers(ASK_WORDS.replace(request.trim(), "")).map { Acts.singer(it) }

    private val ASK_WORDS = Regex("^(?:(?:ل|من |ب)?(?:ال)?(?:اغاني|اغانى|أغاني)|(?:the )?(?:best )?songs?)\\s+(?:(?:by|of|from|بتاعت|بتاع)\\s+)?")

    fun names(text: String, singer: String): Boolean =
        (" " + DupMatch.normalize(text) + " ").contains(" " + DupMatch.normalize(singer) + " ")

    /** Lists of the same name: the fullest is kept and gets the songs of the others. */
    fun merge(lists: List<Playlist>): Pair<Playlist, List<Playlist>>? {
        if (lists.size < 2) return null
        val keep = lists.maxBy { it.songIds.size }
        return keep.copy(songIds = (keep.songIds + lists.filter { it.id != keep.id }.flatMap { it.songIds }).distinct()) to lists.filter { it.id != keep.id }
    }
}
