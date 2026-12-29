package com.ahmedsoliman.asmusic.core

/**
 * The decisions the player makes, with no Android in them, so they can be tested on
 * the plain JVM (see PlaybackRulesTest). PlayerController only wires them to ExoPlayer.
 */
object PlaybackRules {
    fun timedGain(base: Float, secondsLeft: Int?): Float =
        base.coerceIn(0f, 1f) * (secondsLeft?.let { sleepVolume(it) } ?: 1f)

    fun <T> carPage(items: List<T>, page: Int, size: Int): List<T> {
        if (page < 0 || size <= 0) return emptyList()
        val start = page.toLong() * size
        if (start >= items.size) return emptyList()
        return items.subList(start.toInt(), minOf(start + size, items.size.toLong()).toInt())
    }

    enum class CallAction { WAIT, RESUME, STAY_PAUSED }

    fun callAction(elapsedMs: Long, clearSamples: Int, allowed: Boolean, otherAudio: Boolean): CallAction = when {
        !allowed || elapsedMs >= 7_200_000L -> CallAction.STAY_PAUSED
        clearSamples < 3 -> CallAction.WAIT
        otherAudio -> CallAction.STAY_PAUSED
        else -> CallAction.RESUME
    }


    // ------------------------------------------------------------- volume

    /** Crossfade volume factor at [posMs] of a track [durMs] long (0..1). */
    fun fadeFactor(posMs: Long, durMs: Long, fadeMs: Long): Float = when {
        fadeMs <= 0 || durMs <= 0 -> 1f
        posMs < fadeMs -> (posMs.toFloat() / fadeMs).coerceIn(0f, 1f)                  // fade in
        durMs - posMs < fadeMs -> ((durMs - posMs).toFloat() / fadeMs).coerceIn(0f, 1f) // fade out
        else -> 1f
    }

    /** Sleep timer: full volume until the last 20 s, then a linear fade to silence. */
    fun sleepVolume(secondsLeft: Int): Float = when {
        secondsLeft >= SLEEP_FADE_S -> 1f
        secondsLeft <= 0 -> 0f
        else -> secondsLeft / SLEEP_FADE_S.toFloat()
    }
    const val SLEEP_FADE_S = 20

    /**
     * How many seconds the sleep timer may sleep in one go: until the next minute
     * boundary (so the chip still counts down), and second by second only in the fade.
     */
    fun sleepChunkS(secondsLeft: Int): Int {
        if (secondsLeft <= SLEEP_FADE_S) return 1
        return minOf(secondsLeft - SLEEP_FADE_S, ((secondsLeft - 1) % 60) + 1)
    }

    /** Minutes shown on the sleep timer chip: rounds up, so "0" only when it is over. */
    fun sleepMinutesShown(secondsLeft: Int): Int = if (secondsLeft <= 0) 0 else (secondsLeft + 59) / 60

    // ------------------------------------------------- repeating one part

    /**
     * The part between two marks, put in order; the end keeps clear of the end of the song,
     * where the player would already move on. null = too short to be a part.
     */
    fun part(from: Long, to: Long, durMs: Long): Pair<Long, Long>? {
        val a = minOf(from, to).coerceAtLeast(0L)
        val b = maxOf(from, to).let { if (durMs > 0) minOf(it, durMs - 500) else it }
        return if (b - a < 1000) null else a to b
    }

    /** How long to sleep before looking again: precise near the end, lazy far from it (they may jump). */
    fun partWaitMs(posMs: Long, endMs: Long, speed: Float): Long =
        ((endMs - posMs) / speed.coerceAtLeast(0.1f)).toLong().coerceIn(15L, 500L)

    // ------------------------------------------------------------- queue

    sealed class Step {
        /** Play the stream queue entry at [index]. */
        data class Play(val index: Int) : Step()
        /** Radio is still fetching more songs: wait, then try [index] once more. */
        data class WaitForRadio(val index: Int) : Step()
        /** Nothing to play: the queue is over. */
        object Stop : Step()
    }

    /**
     * Where the online queue goes next from [index] when the user (or the end of a
     * song) moves [step] songs. Repeat lives here because the player only ever holds
     * the one streamed item.
     */
    fun streamStep(index: Int, step: Int, size: Int, repeat: RepeatMode, radio: Boolean): Step {
        if (size <= 0) return Step.Stop
        if (step > 0 && repeat == RepeatMode.ONE && index in 0 until size) return Step.Play(index)
        if (step > 0 && repeat == RepeatMode.ALL && index + 1 >= size) return Step.Play(0)
        val next = index + step
        if (next in 0 until size) return Step.Play(next)
        return if (radio && step > 0) Step.WaitForRadio(next) else Step.Stop
    }

    /**
     * The stream queue entry that plays when the current song ends by itself, for the
     * player's "Next" line. Null = nothing known yet, or the same song again.
     */
    fun streamUpNext(index: Int, size: Int, repeat: RepeatMode, radio: Boolean): Int? =
        (streamStep(index, 1, size, repeat, radio) as? Step.Play)?.index?.takeIf { it != index }

    /** Where a jump of [byMs] lands. A jump past the end stops just before it, so it never skips the song. */
    fun jumpTo(posMs: Long, durMs: Long, byMs: Long): Long {
        val to = (posMs + byMs).coerceAtLeast(0)
        return if (durMs > 0) to.coerceAtMost((durMs - 1000).coerceAtLeast(0)) else to
    }
    const val JUMP_MS = 10_000L

    /** Radio should fetch more songs once fewer than two are left after [next]. */
    fun shouldExtendRadio(next: Int, step: Int, size: Int): Boolean = step > 0 && next >= size - 2

    /**
     * A broken or deleted local file is skipped instead of stopping the queue, but only
     * [MAX_LOCAL_SKIPS] in a row, so a folder of bad files can't loop forever.
     * [errorsInARow] already counts the error being handled.
     */
    fun skipBrokenLocal(errorsInARow: Int, hasNext: Boolean): Boolean = hasNext && errorsInARow <= MAX_LOCAL_SKIPS
    const val MAX_LOCAL_SKIPS = 5

    /**
     * A song counts as played once it was really heard: half a minute, or half of a short
     * one. Opening the app, skipping through a list or a tap by mistake is not a play.
     */
    fun countsAsPlay(heardMs: Long, durMs: Long): Boolean =
        heardMs >= PLAY_MS || (durMs > 0 && heardMs >= durMs / 2 && heardMs >= 3000)
    const val PLAY_MS = 30_000L

    /** An online song no server could find: move on by itself, but not through a whole dead list. */
    fun skipDeadStream(failsInARow: Int, byItself: Boolean, connected: Boolean): Boolean =
        byItself && connected && failsInARow <= MAX_STREAM_SKIPS
    const val MAX_STREAM_SKIPS = 3

    /** "Previous" restarts the song unless it has only just begun. */
    fun previousGoesBack(posMs: Long): Boolean = posMs < 4000

    // ------------------------------------------------------------- battery

    /**
     * How long the progress ticker may sleep before its next look at the player.
     *
     * It used to wake every 250 ms forever, even when paused and with the screen off:
     * 345,600 wake-ups a day for nothing. Now:
     *  - paused → null: park until playback starts again;
     *  - inside a crossfade or sleep fade → 250 ms (volume must move smoothly);
     *  - a screen is visible → 250 ms (smooth seek bar and lyrics);
     *  - screen on, app hidden → 1 s (widgets, lyrics widget);
     *  - screen off → as long as possible, up to [MAX_IDLE_TICK_MS], but never past the
     *    start of the next fade.
     */
    fun tickDelayMs(
        playing: Boolean,
        appVisible: Boolean,
        screenOn: Boolean,
        posMs: Long,
        durMs: Long,
        fadeMs: Long,
        sleepFading: Boolean = false
    ): Long? {
        if (!playing) return null
        if (sleepFading) return FAST_TICK_MS
        val fading = fadeMs > 0 && durMs > 0 && (posMs < fadeMs || durMs - posMs <= fadeMs)
        if (fading || (appVisible && screenOn)) return FAST_TICK_MS
        if (screenOn) return SCREEN_ON_TICK_MS
        if (fadeMs > 0 && durMs > 0) {
            val untilFade = durMs - fadeMs - posMs
            return untilFade.coerceIn(FAST_TICK_MS, MAX_IDLE_TICK_MS)
        }
        return MAX_IDLE_TICK_MS
    }
    const val FAST_TICK_MS = 250L
    const val SCREEN_ON_TICK_MS = 1000L
    const val MAX_IDLE_TICK_MS = 5000L

    /** The session is saved every [SAVE_EVERY_MS] of play, whatever the tick rate. */
    fun shouldSaveSession(nowMs: Long, lastSavedMs: Long): Boolean = nowMs - lastSavedMs >= SAVE_EVERY_MS
    const val SAVE_EVERY_MS = 10_000L

    /**
     * "Stop at the end of this song": how long to sleep before looking again. Wakes
     * once, just before the end, instead of every 500 ms for the whole song.
     * Returns 0 when it is time to stop.
     */
    fun endOfTrackWaitMs(posMs: Long, durMs: Long): Long {
        if (durMs <= 0) return 1000
        val left = durMs - posMs
        if (left <= END_OF_TRACK_MARGIN_MS) return 0
        return (left - END_OF_TRACK_MARGIN_MS).coerceIn(200, 30_000)
    }
    const val END_OF_TRACK_MARGIN_MS = 1200L

    /** Download notification ticker: every second while bytes move, slow while waiting. */
    fun downloadTickMs(working: Boolean): Long = if (working) 1000L else 5000L
}
