package com.ahmedsoliman.asmusic.core

import java.io.Closeable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * "Ask every server at once, play whoever answers first."
 *
 * Every lane runs on its own thread. The first lane that returns a non-null answer wins
 * and every other lane is stopped **for real**: its thread is interrupted and every
 * network connection it opened is closed. That last part matters: Java's
 * HttpURLConnection ignores interrupts, so the old `future.cancel(true)` left losing
 * requests (and cnvmp3's one-at-a-time gate) busy for up to 150 s after the race,
 * which made the *next* tap hang on "Connecting…".
 *
 * Pure Kotlin (no Android), so it is unit-tested on the JVM.
 */
object Race {

    class Lane<T>(val name: String, val timeoutMs: Long, val run: () -> T?)

    data class Win<T>(val lane: String, val value: T, val tookMs: Long)

    /** Per-thread token: [Net] registers every connection it opens here. */
    class Token {
        private val open = ArrayList<Closeable>()
        private val dead = AtomicBoolean(false)
        val cancelled: Boolean get() = dead.get()

        fun register(c: Closeable) {
            val closeNow = synchronized(open) {
                if (dead.get()) true else { open.add(c); false }
            }
            if (closeNow) runCatching { c.close() }
        }

        fun unregister(c: Closeable) { synchronized(open) { open.remove(c) } }

        fun cancel() {
            if (!dead.compareAndSet(false, true)) return
            val all = synchronized(open) { ArrayList(open).also { open.clear() } }
            all.forEach { runCatching { it.close() } }
        }
    }

    private val current = ThreadLocal<Token?>()

    /** The token of the lane running on this thread, or null outside a race. */
    fun token(): Token? = current.get()

    private val pool: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "race").apply { isDaemon = true }
    }

    private class Done<T>(val idx: Int, val value: T?)

    /**
     * Runs all [lanes] at once. Returns the first non-null answer, or null when every
     * lane failed, timed out, the [budgetMs] ran out, or [isCancelled] turned true.
     * [onTick] is called about once a second with (elapsed ms, lanes still running).
     */
    fun <T> first(
        lanes: List<Lane<T>>,
        budgetMs: Long,
        isCancelled: () -> Boolean = { false },
        onTick: (elapsedMs: Long, running: Int) -> Unit = { _, _ -> },
        onLaneDone: (lane: String, ok: Boolean, tookMs: Long) -> Unit = { _, _, _ -> }
    ): Win<T>? {
        if (lanes.isEmpty()) return null
        val start = System.currentTimeMillis()
        val results = LinkedBlockingQueue<Done<T>>()
        val tokens = lanes.map { Token() }
        val futures = lanes.mapIndexed { i, lane ->
            pool.submit {
                val tok = tokens[i]
                current.set(tok)
                val v = try { if (tok.cancelled) null else lane.run() } catch (_: Throwable) { null }
                finally { current.set(null) }
                results.add(Done(i, if (tok.cancelled) null else v))
            }
        }
        val deadlineAt = LongArray(lanes.size) { start + lanes[it].timeoutMs }
        val finished = BooleanArray(lanes.size)
        var running = lanes.size
        var lastTick = start
        var win: Win<T>? = null
        try {
            while (running > 0 && win == null) {
                val now = System.currentTimeMillis()
                if (now - start >= budgetMs || isCancelled()) break
                // a lane that blew its own timeout is stopped so it can't hog anything
                for (i in lanes.indices) {
                    if (!finished[i] && now >= deadlineAt[i] && !tokens[i].cancelled) {
                        tokens[i].cancel()
                        futures[i].cancel(true)
                    }
                }
                if (now - lastTick >= 1000) { lastTick = now; onTick(now - start, running) }
                val d = results.poll(200, TimeUnit.MILLISECONDS) ?: continue
                finished[d.idx] = true
                running--
                val took = System.currentTimeMillis() - start
                val name = lanes[d.idx].name
                onLaneDone(name, d.value != null, took)
                if (d.value != null) win = Win(name, d.value, took)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            tokens.forEach { it.cancel() }
            futures.forEach { it.cancel(true) }
        }
        return win
    }

    /**
     * One at a time, but without waiting for a slow one: try number i+1 starts when try i
     * failed, or after [gapMs] without an answer while try i keeps running. Returns what came
     * back as (index, answer), the last one being the winner when it is [good].
     */
    fun <T> stagger(
        count: Int,
        gapMs: Long,
        budgetMs: Long,
        good: (T) -> Boolean,
        run: (Int) -> T
    ): Staggered<T> {
        val start = System.nanoTime()
        fun elapsed() = (System.nanoTime() - start) / 1_000_000
        val results = LinkedBlockingQueue<Done<T>>()
        val tokens = ArrayList<Token>()
        val got = ArrayList<Pair<Int, T>>()
        var running = 0
        var nextAt = 0L
        try {
            while (elapsed() < budgetMs) {
                if (tokens.size < count && (running == 0 || elapsed() >= nextAt)) {
                    val i = tokens.size
                    val tok = Token().also { tokens.add(it) }
                    pool.execute {
                        current.set(tok)
                        val v = try { run(i) } catch (_: Throwable) { null } finally { current.set(null) }
                        results.add(Done(i, v))
                    }
                    running++
                    nextAt = elapsed() + gapMs
                }
                if (running == 0) break
                val until = if (tokens.size < count) minOf(nextAt, budgetMs) else budgetMs
                val d = results.poll((until - elapsed()).coerceAtLeast(1), TimeUnit.MILLISECONDS) ?: continue
                running--
                nextAt = elapsed()          // it failed, so the next one need not wait
                val v = d.value ?: continue
                got.add(d.idx to v)
                if (good(v)) break
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            tokens.forEach { it.cancel() }
        }
        return Staggered(got, tokens.size)
    }

    /** [started] tries were made, [got] is what answered, in order of arrival. */
    class Staggered<T>(val got: List<Pair<Int, T>>, val started: Int)
}
