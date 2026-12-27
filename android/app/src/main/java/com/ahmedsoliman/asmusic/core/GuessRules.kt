package com.ahmedsoliman.asmusic.core

import kotlin.random.Random

/** The rules of "Guess the song": which songs are asked, what else could it be, and the points. Pure; tested. */
object GuessRules {

    enum class Sound { SONG, MUSIC, VOICE }
    data class Round(val answer: Song, val choices: List<Song>, val sound: Sound, /** Part of the song where the clip starts. */ val at: Float)

    const val CHOICES = 4
    /** Seconds on the clock for one question. */
    const val SECONDS = 15

    private fun key(s: Song) = DupMatch.normalize(s.title)

    /** Songs that can be asked: a real name, and each name once. */
    fun pool(songs: List<Song>): List<Song> = songs.filter { key(it).length >= 2 }.distinctBy { key(it) }

    /** Empty when there are fewer than [CHOICES] different songs. [separated] = songs the studio has taken apart. */
    fun game(songs: List<Song>, rounds: Int, separated: Set<String>, rnd: Random): List<Round> {
        val pool = pool(songs)
        if (pool.size < CHOICES) return emptyList()
        val order = ArrayList<Song>()
        while (order.size < rounds) order += pool.shuffled(rnd).filter { it != order.lastOrNull() }
        return order.take(rounds).map { a ->
            // one wrong answer by the same singer makes it a real question
            val same = pool.filter { it != a && it.artist == a.artist }.shuffled(rnd).take(1)
            val others = pool.filter { it != a && it !in same }.shuffled(rnd).take(CHOICES - 1 - same.size)
            val sound = if (a.id in separated) (if (rnd.nextBoolean()) Sound.MUSIC else Sound.VOICE) else Sound.SONG
            Round(a, (same + others + a).shuffled(rnd), sound, 0.25f + rnd.nextFloat() * 0.35f)
        }
    }

    /** Fast answers are worth more; three right in a row and beyond bring a little extra. */
    fun points(right: Boolean, seconds: Float, streak: Int): Int =
        if (!right) 0 else (100 - (seconds.coerceIn(0f, SECONDS.toFloat()) / SECONDS * 70)).toInt() + if (streak >= 3) 20 else 0
}
