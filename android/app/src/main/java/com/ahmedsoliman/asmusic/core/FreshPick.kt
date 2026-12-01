package com.ahmedsoliman.asmusic.core

/**
 * "Give me the next N songs I don't have yet." Every discovery list (top songs, new
 * releases, suggestions, search results) is a ranked list of candidates. Instead of
 * taking the first N and then finding they are all downloaded already, this walks the
 * list in order, skips what is owned (library, queue, finished downloads) and repeats
 * inside the batch, and asks the source for the next page when the current one runs
 * out — until N new songs are found or the source has nothing more.
 *
 * Pure Kotlin, unit-tested.
 */
object FreshPick {

    data class Outcome<T>(
        val picked: List<T>,
        /** Candidates passed over because they were already owned. */
        val skippedOwned: Int,
        /** True when the source ran out before N new songs were found. */
        val exhausted: Boolean,
        /** How many candidates were looked at in total. */
        val looked: Int
    )

    /**
     * [page] returns page 0, 1, 2… of the ranked candidates (an empty page, or a page with
     * nothing not seen before, means the source is exhausted). At most [maxPages] pages
     * are requested.
     */
    fun <T> pick(
        want: Int,
        owned: (T) -> Boolean,
        key: (T) -> DupMatch.Item,
        maxPages: Int = 8,
        page: (Int) -> List<T>
    ): Outcome<T> {
        val picked = ArrayList<T>()
        if (want <= 0) return Outcome(picked, 0, false, 0)
        val batch = DupMatch.Index()
        val seen = DupMatch.Index()
        var skipped = 0
        var looked = 0
        var exhausted = false
        var p = 0
        outer@ while (picked.size < want) {
            if (p >= maxPages) { exhausted = true; break }
            val items = runCatching { page(p) }.getOrDefault(emptyList())
            p++
            var unseen = 0
            for (c in items) {
                val k = key(c).copy(id = "c${looked}")
                looked++
                // the same candidate again on a later page (sources overlap)
                if (seen.find(k.copy(id = "")) != null) continue
                seen.add(k)
                unseen++
                if (runCatching { owned(c) }.getOrDefault(false)) { skipped++; continue }
                // two uploads of one song in the same list: take the first only
                if (batch.find(k.copy(id = "")) != null) continue
                batch.add(k)
                picked.add(c)
                if (picked.size >= want) break@outer
            }
            if (items.isEmpty() || unseen == 0) { exhausted = true; break }
        }
        return Outcome(picked, skipped, exhausted, looked)
    }

    /** Same, over a list that is already fully loaded. */
    fun <T> fromList(want: Int, list: List<T>, owned: (T) -> Boolean, key: (T) -> DupMatch.Item): Outcome<T> =
        pick(want, owned, key, maxPages = 1) { if (it == 0) list else emptyList() }.let {
            // a single list has no "next page": running out of it is not a failure to report twice
            it.copy(exhausted = it.picked.size < want)
        }
}
