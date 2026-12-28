package com.ahmedsoliman.asmusic.core

/** Which of the videos found is the song's own clip, and which of its files a phone should show. Pure; tested. */
object ClipPick {
    /** [title] as uploaded, nothing cleaned: "Official Music Video" is just what we look for. */
    data class Found(val vid: String, val title: String, val channel: String, val seconds: Int)

    private val CLIP = Regex("(?i)official (?:music )?video|music video|video ?clip|official clip|\\bM/?V\\b|فيديو ?كليب|(?:^|[ |(\\[-])(?:ال)?كليب|الفيديو الرسمي")
    /** A picture that stands still, or only the words. */
    private val STILL = Regex("(?i)lyrics?|audio|visuali[sz]er|\\btopic\\b|كلمات|أوديو|اوديو|بالكلمات|لوحة|حصرياً مع الكلمات")
    private val STAGE = Regex("(?i)\\blive\\b|concert|حفل|لايف|مهرجان|برنامج|لقاء|بروفة")

    /** Those that are this song, its real clip first. */
    fun ranked(title: String, artist: String, seconds: Int, found: List<Found>): List<Found> {
        // a song that was itself recorded at a concert may show the concert
        val stage = STAGE.containsMatchIn(title)
        return found.mapIndexed { i, f ->
            val (t, a) = TitleCleaner.clean(f.title, f.channel)
            // a clip may have a story before the music starts, so its length says less than usual
            val length = if (seconds > 0 && f.seconds in seconds - 45..seconds + 150) seconds else f.seconds
            var s = TrackMatch.score(title, artist, seconds, SearchResult(f.vid, t, a, null, length), i)
            val song = s
            if (CLIP.containsMatchIn(f.title)) s += 0.25
            if (STILL.containsMatchIn(f.title) || STILL.containsMatchIn(f.channel)) s -= 0.45
            if (!stage && STAGE.containsMatchIn(f.title)) s -= 0.3
            Triple(f, s, song)
        }.filter { it.third >= TrackMatch.MAYBE }.sortedByDescending { it.second }.map { it.first }
    }

    /** Its title says that it is a clip, so there is no need to look further. */
    fun sure(f: Found?) = f != null && CLIP.containsMatchIn(f.title) && !STILL.containsMatchIn(f.title)

    data class File(val url: String, val height: Int, val mp4: Boolean, val sound: Boolean)

    /** The sharpest one a phone shows without stuttering or eating the data plan; [most] = lines of the picture. */
    fun best(files: List<File>, most: Int): File? =
        files.filter { it.url.startsWith("https://") && it.height in 1..most }.maxWithOrNull(compareBy<File> { it.mp4 }.thenBy { it.height })
            ?: files.filter { it.url.startsWith("https://") }.minByOrNull { it.height }

    /** Whether song and clip run side by side, so changing from one to the other can keep the place. */
    fun inStep(songMs: Long, clipMs: Long) = songMs > 0 && clipMs > 0 && kotlin.math.abs(songMs - clipMs) < 3500
}
