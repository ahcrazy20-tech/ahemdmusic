package com.ahmedsoliman.asmusic.core

/**
 * The "smart" layer: auto playlists that need no setup, and an AI DJ that builds a
 * set out of the songs you already own. Everything degrades gracefully — if no AI
 * key is configured the DJ falls back to heuristics, so it always returns a queue.
 */
object Smart {

    data class SmartList(val key: String, val name: String, val subtitle: String, val songs: List<Song>)

    private const val DAY = 24 * 60 * 60 * 1000L

    fun all(library: Library): List<SmartList> {
        val songs = library.songs.value
        val counts = library.playCounts.value
        val favs = library.favorites.value
        val now = System.currentTimeMillis()

        val recent = songs.sortedByDescending { it.addedAt }.take(40)
        val most = songs.filter { (counts[it.id] ?: 0) > 0 }
            .sortedByDescending { counts[it.id] ?: 0 }.take(40)
        val loved = songs.filter { favs.contains(it.id) }
        val never = songs.filter { (counts[it.id] ?: 0) == 0 }.shuffled().take(40)
        val rediscover = songs.filter { (counts[it.id] ?: 0) in 1..2 && now - it.addedAt > 14 * DAY }
            .shuffled().take(40)
        val big = songs.sortedByDescending { it.sizeBytes }.take(25)

        return listOfNotNull(
            recent.takeIf { it.isNotEmpty() }
                ?.let { SmartList("recent", "Just added", "${it.size} newest downloads", it) },
            most.takeIf { it.isNotEmpty() }
                ?.let { SmartList("most", "On repeat", "Your most played", it) },
            loved.takeIf { it.isNotEmpty() }
                ?.let { SmartList("loved", "Loved", "${it.size} favourites", it) },
            never.takeIf { it.isNotEmpty() }
                ?.let { SmartList("never", "Never played", "Downloaded but untouched", it) },
            rediscover.takeIf { it.isNotEmpty() }
                ?.let { SmartList("redis", "Rediscover", "Heard once, long ago", it) },
            big.takeIf { it.size > 4 }
                ?.let { SmartList("long", "Long plays", "Your longest files", it) }
        ) + moodLists(library)
    }

    internal val ENERGY = listOf(
        "remix", "rap", "trap", "hip hop", "hiphop", "dance", "edm", "party", "rock", "workout", "gym",
        "mahragan", "festival", "club", "مهرجان", "ريمكس", "راب", "تراب", "حفلة", "شعبي"
    )
    internal val CALM = listOf(
        "acoustic", "piano", "morning", "calm", "chill", "fairuz", "lofi", "lo-fi", "instrumental",
        "فيروز", "صباح", "هادي", "هادئ", "عزف", "موسيقى"
    )
    internal val NIGHT = listOf(
        "sad", "slow", "night", "love", "ballad", "lonely", "حزين", "ليل", "سهر", "حب", "وحشتني", "فراق"
    )

    /** Morning, late night and driving come from WHEN you play songs; gym from energy words. */
    private fun moodLists(library: Library): List<SmartList> {
        val songs = library.songs.value
        if (songs.isEmpty()) return emptyList()
        val byId = songs.associateBy { it.id }
        val counts = library.playCounts.value
        val hourPlays = HashMap<String, IntArray>()
        PlayHistory.all().forEach { e ->
            if (byId[e.songId] == null) return@forEach
            val h = java.util.Calendar.getInstance().apply { timeInMillis = e.at }.get(java.util.Calendar.HOUR_OF_DAY)
            hourPlays.getOrPut(e.songId) { IntArray(24) }[h]++
        }
        fun byHours(hours: Set<Int>): List<Song> = hourPlays.entries
            .map { (id, arr) -> id to hours.sumOf { arr[it] } }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .mapNotNull { byId[it.first] }
            .take(40)
        fun byWords(words: List<String>): List<Song> = songs.filter { s ->
            val hay = "${s.title} ${s.artist} ${s.genre ?: ""}".lowercase()
            words.any { hay.contains(it) }
        }.sortedByDescending { counts[it.id] ?: 0 }.take(40)
        fun mix(primary: List<Song>, backup: List<Song>) =
            (primary + backup).distinctBy { it.id }.take(40)

        val morning = mix(byHours((6..11).toSet()), byWords(CALM))
        val night = mix(byHours(setOf(22, 23, 0, 1, 2, 3)), byWords(NIGHT))
        val driving = mix(byHours(setOf(7, 8, 9, 16, 17, 18, 19)), songs.sortedByDescending { counts[it.id] ?: 0 }.take(25))
        val gym = mix(byWords(ENERGY), emptyList())
        val bySound = soundLists(library)
        if (bySound.isNotEmpty()) return bySound + listOfNotNull(
            morning.takeIf { it.size >= 5 }?.let { SmartList("morning", "Morning", "Easy start to the day", it) },
            driving.takeIf { it.size >= 5 }?.let { SmartList("drive", "Driving", "Your road songs", it) }
        )
        return listOfNotNull(
            morning.takeIf { it.size >= 5 }?.let { SmartList("morning", "Morning", "Easy start to the day", it) },
            gym.takeIf { it.size >= 5 }?.let { SmartList("gym", "Gym", "High energy", it) },
            driving.takeIf { it.size >= 5 }?.let { SmartList("drive", "Driving", "Your road songs", it) },
            night.takeIf { it.size >= 5 }?.let { SmartList("night", "Late night", "Slow and deep", it) }
        )
    }

    /** Lists made from how the songs sound ([SongSense]), once enough of them were listened to. */
    private fun soundLists(library: Library): List<SmartList> {
        val byId = library.songs.value.associateBy { it.id }
        val sounds = SongSense.all().filterKeys { it in byId }
        if (sounds.size < 12 || sounds.size < byId.size / 3) return emptyList()
        val moods = SoundSense.moods(sounds)
        fun of(ids: Collection<String>) = ids.shuffled().take(40).let { SoundSense.flow(it, sounds) }.mapNotNull { byId[it] }
        val calm = of(moods.filterValues { it == SoundSense.Mood.CALM }.keys)
        val lively = of(moods.filterValues { it == SoundSense.Mood.LIVELY }.keys)
        val run = of(sounds.filterValues { SoundSense.runs(it) }.keys)
        return listOfNotNull(
            calm.takeIf { it.size >= 5 }?.let { SmartList("calm", "Calm songs", "Quiet by their sound", it) },
            lively.takeIf { it.size >= 5 }?.let { SmartList("lively", "Lively songs", "Strong beat, high energy", it) },
            run.takeIf { it.size >= 5 }?.let { SmartList("run", "Running", "Your steps land on the beat", it) }
        )
    }

    /** Your own songs that sound most like [song], in an order that flows. Empty when it wasn't listened to yet. */
    fun soundsLike(song: Song, library: Library, take: Int = 30): List<Song> {
        val byId = library.songs.value.associateBy { it.id }
        val sounds = SongSense.all().filterKeys { it in byId }
        val of = sounds[song.id] ?: return emptyList()
        return SoundSense.like(of, sounds - song.id, take).mapNotNull { byId[it] }
    }

    private val WANT_CALM = Regex("calm|chill|sleep|relax|mellow|soft|slow|quiet|focus|study|هاد|رايق|نوم|استرخ|مذاكر|تركيز")
    private val WANT_LIVELY = Regex("party|dance|hype|energy|energetic|gym|workout|upbeat|run|حماس|فرفش|رقص|جيم|حفل|تمرين|جري|طاق")

    /** Songs by one artist, used by the library's artist chips. */
    fun byArtist(library: Library, artist: String): List<Song> =
        library.songs.value.filter { it.artist.equals(artist, true) }

    /**
     * AI DJ — asks the model to order YOUR library for a mood, then maps the reply
     * back onto real songs. Anything the model invents is ignored, so the queue can
     * only ever contain files you actually have.
     */
    fun dj(mood: String, library: Library, ai: AiCore, onNote: (String) -> Unit = {}): List<Song> {
        val songs = library.songs.value
        if (songs.isEmpty()) return emptyList()
        val counts = library.playCounts.value

        if (ai.isConfigured()) {
            onNote("Asking the DJ…")
            // the favourites of a big library, and some of everything else
            val pool = if (songs.size <= 150) songs else songs.sortedByDescending { counts[it.id] ?: 0 }.let { it.take(80) + it.drop(80).shuffled().take(70) }
            // how each song really sounds, so the model doesn't have to guess from the name
            val catalog = pool.mapIndexed { i, s -> "$i. ${s.artist} — ${s.title}" + SongSense.tag(s.id) }
                .joinToString("\n")
            val reply = ai.chat(
                system = "You are a music DJ. From the numbered library you are given, choose 15-25 tracks " +
                    "that fit the user's mood and order them into a set with a good flow. " +
                    "Some have [energy 0-10, bpm] measured from the audio: trust it over the title. " +
                    "Reply with ONLY the numbers, comma separated. No text.",
                user = "Mood: $mood\n" +
                    TasteStore.digest().takeIf { it.isNotBlank() }?.let { "Listener reactions (skips, replays, likes, time of day): $it\n" }.orEmpty() +
                    "\nLibrary:\n$catalog",
                temperature = 0.8,
                maxTokens = 300
            )
            val picked = reply?.let { r ->
                Regex("\\d+").findAll(r).mapNotNull { it.value.toIntOrNull() }
                    .filter { it in pool.indices }.distinct().map { pool[it] }.toList()
            } ?: emptyList()
            if (picked.size >= 5) {
                onNote("DJ set ready · ${picked.size} tracks")
                return picked
            }
            onNote("DJ offline, using your habits instead")
        }

        // Heuristic fallback — still better than a plain shuffle.
        val m = mood.lowercase()
        val taste = runCatching { TasteStore.profile() }.getOrDefault(TasteModel.EMPTY)
        val part = TasteStore.partNow()
        val scored = songs.filterNot { taste.burned(TasteModel.songKey(it.title, it.artist)) }.map { s ->
            var score = (counts[s.id] ?: 0) * 1.5
            if (library.favorites.value.contains(s.id)) score += 4
            val hay = "${s.title} ${s.artist} ${s.genre ?: ""}".lowercase()
            listOf("chill", "calm", "sad", "party", "dance", "work", "focus", "drive", "sleep", "hype", "love")
                .forEach { k -> if (m.contains(k) && hay.contains(k)) score += 6 }
            if (m.split(" ").any { it.length > 3 && hay.contains(it) }) score += 5
            score += Math.random() * 3
            SongSense.of(s.id)?.let { snd ->
                if (WANT_CALM.containsMatchIn(m)) score += 14 * (0.6 - snd.energy)
                else if (WANT_LIVELY.containsMatchIn(m)) score += 14 * (snd.energy - 0.4)
            }
            // what you finish and replay, and what you usually play at this hour
            score += 3 * TasteModel.score(taste, TasteModel.songKey(s.title, s.artist), TasteModel.artistKey(s.artist), part)
            s to score
        }
        return scored.sortedByDescending { it.second }.take(20).map { it.first }
    }
}

/**
 * AI playlist builder — the "make me a playlist" feature.
 *
 * Two halves: it fills the playlist from songs you already own, and (optionally) asks
 * the model for tracks you're missing, hunts them through the normal search race and
 * queues them for download tagged with the playlist id, so they file themselves in
 * when they land.
 */
object AiPlaylist {

    data class Result(val name: String, val fromLibrary: Int, val queued: Int, val note: String)

    fun build(
        request: String,
        library: Library,
        ai: AiCore,
        downloads: DownloadCenter?,
        fillGaps: Boolean,
        wanted: String = "",
        onStage: (String) -> Unit
    ): Result {
        onStage("Choosing from your library…")
        val picks = Smart.dj(request, library, ai)

        onStage("Naming it…")
        val name = wanted.trim().take(40).ifBlank { null } ?: (if (ai.isConfigured()) ai.chat(
            system = "Reply with ONLY a playlist name, 2-4 words, no quotes, no emoji, no explanation.",
            user = "Playlist for: $request",
            temperature = 0.9,
            maxTokens = 24
        ) else null)
            ?.lines()?.firstOrNull { it.isNotBlank() }
            ?.trim()?.trim('"', '*', '.')?.take(40)
            ?.ifBlank { null }
            ?: request.trim().take(32).ifBlank { "AI Playlist" }

        if (picks.isEmpty() && !fillGaps) {
            return Result(name, 0, 0, "Nothing in your library fits that — try \"hunt songs I don't have\"")
        }
        // never a second list with the same name: an empty one is filled, a full one gets a number beside it
        val taken = AppControl.sameName(library, name)
        val playlist = taken.firstOrNull { it.songIds.isEmpty() } ?: library.createPlaylist(if (taken.isEmpty()) name else "$name ${taken.size + 1}")
        picks.forEach { library.addToPlaylist(it, playlist) }

        var queued = 0
        if (fillGaps && downloads != null) {
            onStage("Looking for tracks you don't own…")
            val have = library.songs.value.map { "${it.artist} ${it.title}".lowercase() }
            val wanted = ai.suggestSongs(request, library.songs.value)
                .filterNot { (t, a) -> have.any { it.contains(t.lowercase()) } }
                .take(6)
            wanted.forEachIndexed { i, (title, artist) ->
                onStage("Hunting ${i + 1}/${wanted.size}: $title")
                val hit = SearchEngine.search("$artist $title", budgetSec = 8).firstOrNull()
                if (hit != null) {
                    downloads.enqueue(hit, playlistId = playlist.id)
                    queued++
                }
            }
        }

        val note = buildString {
            append("\"${playlist.name}\" created with ${picks.size} songs")
            if (queued > 0) append(" · $queued more downloading into it")
        }
        return Result(playlist.name, picks.size, queued, note)
    }
}
