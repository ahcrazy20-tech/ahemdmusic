package com.ahmedsoliman.asmusic.core

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Cuts a song into the parts a listener would name: the introduction, each stretch of singing,
 * the music between them, the applause. Made for the long songs of the concert days, but a
 * three-minute song has its introduction too. Works on what [TagEar] heard. Pure; tested.
 */
object SongMap {
    enum class Kind { INTRO, SUNG, MUSIC, CLAP, TALK, END }
    /** [number] counts the parts of the same kind from 1. */
    data class Part(val kind: Kind, val from: Int, val to: Int, val number: Int = 1) { val seconds get() = to - from }

    /** Seconds; empty when there is nothing to choose from (nobody sings, or nobody stops). */
    fun parts(h: TagEar.Heard): List<Part> {
        val n = h.sing.size
        if (n < 40) return emptyList()
        // rap and half-spoken verses are partly heard as talking
        val sung = singing(FloatArray(n) { min(1f, h.sing[it] + h.talk[it] * 0.25f) })
        // a clap on the beat isn't applause: that goes on for a while and nobody sings over it
        val clap = keep(BooleanArray(n) { h.clap[it] > 0.25f && h.clap[it] > h.sing[it] * 2 }, 3, 4)
        val talk = keep(BooleanArray(n) { h.talk[it] > 0.55f && h.sing[it] < 0.05f }, 4, 8)
        // the longer the song, the longer the pauses that are only a breath of the singer
        val breath = if (n > 720) 14 else if (n > 360) 10 else 7
        val voice = keep(BooleanArray(n) { sung[it] && !clap[it] && !talk[it] }, breath, if (n > 720) 8 else 5)
        if (voice.none { it }) return emptyList()
        val kinds = Array(n) { if (voice[it]) Kind.SUNG else if (clap[it]) Kind.CLAP else if (talk[it]) Kind.TALK else Kind.MUSIC }
        val rows = ArrayList<Part>()
        var a = 0
        for (i in 1..n) if (i == n || kinds[i] != kinds[a]) { rows += Part(kinds[a], a, i); a = i }
        // crumbs between two bigger parts belong to the one before
        var i = 1
        while (i < rows.size) {
            val p = rows[i]
            if (p.kind != Kind.SUNG && p.seconds < 5) { rows[i - 1] = rows[i - 1].copy(to = p.to); rows.removeAt(i) }
            else if (rows[i - 1].kind == p.kind) { rows[i - 1] = rows[i - 1].copy(to = p.to); rows.removeAt(i) }
            else i++
        }
        val begin = rows.indexOfFirst { it.kind == Kind.SUNG }; val last = rows.indexOfLast { it.kind == Kind.SUNG }
        val count = HashMap<Kind, Int>(); val out = ArrayList<Part>()
        rows.forEachIndexed { k, p ->
            val kind = if (p.kind == Kind.MUSIC && k < begin) Kind.INTRO else if (p.kind == Kind.MUSIC && k > last) Kind.END else p.kind
            val c = (count[kind] ?: 0) + 1; count[kind] = c
            out += p.copy(kind = kind, number = c)
        }
        return if (out.size < 2) emptyList() else out
    }

    /** Where the singer comes in, in seconds, when there is an introduction worth skipping. A second early, so no word is lost. */
    fun voiceAt(parts: List<Part>): Int? = parts.firstOrNull { it.kind == Kind.SUNG }?.from?.takeIf { it >= 8 }?.minus(1)

    fun at(parts: List<Part>, sec: Int): Int = parts.indexOfLast { sec >= it.from }.coerceAtLeast(0)

    /** The start of the next stretch of singing (or the one before), as someone pressing "next part" expects it. */
    fun jump(parts: List<Part>, sec: Int, ahead: Boolean): Int? {
        val s = parts.filter { it.kind == Kind.SUNG }
        // pressing "back" in the first seconds of a part means the part before it
        return if (ahead) s.firstOrNull { it.from > sec + 1 }?.from else (s.lastOrNull { it.from < sec - 4 } ?: s.firstOrNull())?.from
    }

    /** Every recording has its own idea of loud: the line between singing and not singing is drawn where this song falls apart best. */
    private fun singing(p: FloatArray): BooleanArray {
        val x = FloatArray(p.size) { ln(p[it].coerceIn(1e-4f, 1f)) }
        val s = x.sorted(); var sum = 0.0; val total = x.sumOf { it.toDouble() }
        var cut = ln(0.02f); var best = 0.0
        for (i in 0 until s.size - 1) {
            sum += s[i]
            val a = i + 1; val b = s.size - a
            val d = (total - sum) / b - sum / a
            val v = d * d * a * b
            if (v > best) { best = v; cut = (s[i] + s[i + 1]) / 2 }
        }
        cut = cut.coerceIn(ln(0.006f), ln(0.05f))
        // two states with a price for changing between them, so one odd second changes nothing
        val price = 3f
        var on = 0f; var off = 0f; val fromOn = BooleanArray(x.size); val fromOff = BooleanArray(x.size)
        for (i in x.indices) {
            val e = (x[i] - cut).coerceIn(-1.5f, 1.5f)
            val stay = on; val quiet = off
            fromOn[i] = stay >= quiet - price; fromOff[i] = stay - price > quiet       // where each state came from: true = singing
            on = max(stay, quiet - price) + e; off = max(quiet, stay - price) - e
        }
        val out = BooleanArray(x.size); var now = on > off
        for (i in x.indices.reversed()) { out[i] = now; now = if (now) fromOn[i] else fromOff[i] }
        return out
    }

    /** Closes holes shorter than [hole], then drops stretches shorter than [least]. */
    private fun keep(b: BooleanArray, hole: Int, least: Int): BooleanArray {
        fun flip(value: Boolean, most: Int, edges: Boolean) {
            var a = 0
            while (a < b.size) {
                var e = a; while (e < b.size && b[e] == b[a]) e++
                if (b[a] == value && e - a < most && (edges || (a > 0 && e < b.size))) b.fill(!value, a, min(e, b.size))
                a = e
            }
        }
        flip(false, hole, false); flip(true, least, true)
        return b
    }
}
