package com.ahmedsoliman.asmusic.widget

/**
 * Turns a burst of "something changed" pings into widget pushes: at most one push per
 * [minGapMs], and — the part that matters — **always one more push after the last ping**.
 *
 * The scheduled push clears its slot ([firing]) *before* it reads the player state, so a
 * change that lands while a push is running schedules another one instead of being lost.
 * The old throttle could drop a change in that window and leave the previous song showing.
 *
 * Pure Kotlin (time is passed in) so it is unit-tested on the JVM.
 */
class RefreshGate(private val minGapMs: Long = 900) {
    private var lastPush = Long.MIN_VALUE / 2
    private var pending = false

    /**
     * A change happened at [now]. Returns how long to wait before pushing, or null when a
     * push is already scheduled (it has not read the state yet, so it will see this change).
     */
    @Synchronized
    fun request(now: Long): Long? {
        if (pending) return null
        pending = true
        return (lastPush + minGapMs - now).coerceAtLeast(0L)
    }

    /** The scheduled push is about to read the state and draw. */
    @Synchronized
    fun firing(now: Long) {
        pending = false
        lastPush = now
    }
}
