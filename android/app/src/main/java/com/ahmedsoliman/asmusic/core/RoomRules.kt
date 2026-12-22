package com.ahmedsoliman.asmusic.core

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * "Listen together" without a Tarab server: what the phones in a room tell each other and
 * how a guest stays in step. Pure, tested in RoomRulesTest. The talking is in [Room].
 *
 * Messages pass through a public relay, so they are encrypted with a key that is only in
 * the invite link. The relay sees random bytes under a random name.
 */
object RoomRules {

    // --------------------------------------------------------------- secrets

    private const val LETTERS = "abcdefghijkmnpqrstuvwxyz23456789"

    fun newCode(): String {
        val r = SecureRandom()
        return (1..20).map { LETTERS[r.nextInt(LETTERS.length)] }.joinToString("")
    }

    fun validCode(code: String): Boolean = code.length == 20 && code.all { it in LETTERS }

    /** The room's public name on the relay. It does not give the key away. */
    fun topic(code: String): String = "tarab-" + hex(sha("topic:$code")).take(24)

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
    private fun key(code: String) = SecretKeySpec(sha("key:$code").copyOf(16), "AES")

    fun seal(code: String, text: String): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(code), GCMParameterSpec(128, iv))
        return hex(iv + c.doFinal(text.toByteArray()))
    }

    /** Null for anything that was not written with this room's key. */
    fun open(code: String, sealed: String): String? = runCatching {
        val b = unhex(sealed)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(code), GCMParameterSpec(128, b, 0, 12))
        String(c.doFinal(b, 12, b.size - 12))
    }.getOrNull()

    private fun hex(b: ByteArray): String = buildString(b.size * 2) {
        b.forEach { append("0123456789abcdef"[(it.toInt() shr 4) and 15]); append("0123456789abcdef"[it.toInt() and 15]) }
    }

    private fun unhex(s: String): ByteArray =
        ByteArray(s.length / 2) { ((s[it * 2].digitToInt(16) shl 4) or s[it * 2 + 1].digitToInt(16)).toByte() }

    // -------------------------------------------------------------- messages

    data class Track(val title: String, val artist: String, val vid: String = "", val url: String = "", val art: String = "")

    sealed interface Msg
    /** What the host plays. [atMs] is the moment (relay time) at which it was at [posMs]. */
    data class State(
        val track: Track, val posMs: Long, val durMs: Long, val playing: Boolean, val atMs: Long, val next: Track? = null
    ) : Msg
    data class Hello(val name: String) : Msg
    data class Ask(val name: String, val track: Track) : Msg
    data object Bye : Msg

    // one field per line: "name=value"
    fun write(m: Msg): String = when (m) {
        is State -> lines(
            "k" to "state", "pos" to m.posMs, "dur" to m.durMs, "on" to if (m.playing) 1 else 0, "at" to m.atMs
        ) + track("", m.track) + (m.next?.let { track("n", it) } ?: "")
        is Hello -> lines("k" to "hello", "who" to m.name.take(30))
        is Ask -> lines("k" to "ask", "who" to m.name.take(30)) + track("", m.track)
        Bye -> lines("k" to "bye")
    }

    fun read(text: String): Msg? {
        val f = text.split('\n').mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }.toMap()
        fun track(p: String): Track? {
            val title = f[p + "title"]?.ifBlank { null } ?: return null
            return Track(
                title, f[p + "artist"].orEmpty(),
                f[p + "vid"].orEmpty().filter { it.isLetterOrDigit() || it in "-_:" },
                f[p + "url"].orEmpty().takeIf { it.startsWith("https://") || it.startsWith("http://") }.orEmpty(),
                f[p + "art"].orEmpty().takeIf { it.startsWith("https://") }.orEmpty()
            )
        }
        return when (f["k"]) {
            "state" -> State(
                track("") ?: return null,
                f["pos"]?.toLongOrNull() ?: return null, f["dur"]?.toLongOrNull() ?: 0L,
                f["on"] == "1", f["at"]?.toLongOrNull() ?: return null, track("n")
            )
            "hello" -> Hello(f["who"].orEmpty())
            "ask" -> Ask(f["who"].orEmpty(), track("") ?: return null)
            "bye" -> Bye
            else -> null
        }
    }

    private fun lines(vararg f: Pair<String, Any>) = f.joinToString("") { "${it.first}=${clean(it.second.toString())}\n" }
    private fun track(p: String, t: Track) = lines(
        p + "title" to t.title.take(120), p + "artist" to t.artist.take(80), p + "vid" to t.vid.take(60),
        p + "url" to t.url.takeIf { it.length <= 500 }.orEmpty(), p + "art" to t.art.takeIf { it.length <= 300 }.orEmpty()
    )
    private fun clean(s: String) = s.replace('\n', ' ').replace('\r', ' ')

    // ----------------------------------------------------------------- clock

    /**
     * How far this phone's clock is from the relay's, from replies that carry the relay's
     * time in whole seconds. Each reply narrows a range; a phone whose clock is right keeps
     * a correction of exactly zero, which is better than any guess.
     */
    class Clock {
        private var lo = Long.MIN_VALUE / 4
        private var hi = Long.MAX_VALUE / 4

        /** A reply stamped [relaySec] to something sent at [sentMs] and received at [gotMs]. */
        fun reply(relaySec: Long, sentMs: Long, gotMs: Long) = narrow(relaySec * 1000 - gotMs, relaySec * 1000 + 1000 - sentMs)

        private fun narrow(a: Long, b: Long) {
            val l = maxOf(lo, a); val h = minOf(hi, b)
            if (l <= h) { lo = l; hi = h } else { lo = a; hi = b }      // the clock was changed: start over
        }

        /** Add this to the phone's time to get the relay's. */
        val offsetMs: Long get() = when {
            lo < Long.MIN_VALUE / 8 -> 0L
            0L in lo..hi -> 0L
            else -> (lo + hi) / 2
        }
    }

    // ----------------------------------------------------------------- guest

    /** Where the host is at [nowMs] (relay time). */
    fun expected(s: State, nowMs: Long): Long = if (s.playing) s.posMs + (nowMs - s.atMs).coerceAtLeast(0L) else s.posMs

    enum class Do { NOTHING, START, SEEK, PAUSE, RESUME }

    const val DRIFT_MS = 1200L

    /**
     * What a guest should do now. [mine] = already on the host's song.
     * [heldByMe] = the guest paused it themselves: music must not burst out of a pocket
     * because the host changed the song, so nothing happens until they press play.
     */
    fun step(s: State, nowMs: Long, mine: Boolean, myPosMs: Long, playing: Boolean, heldByMe: Boolean, driftMs: Long = DRIFT_MS): Do {
        if (heldByMe) return Do.NOTHING
        val at = expected(s, nowMs)
        val over = s.durMs > 0 && at > s.durMs - 1500       // the host's next song is about to come
        if (!mine) return if (over || !s.playing) Do.NOTHING else Do.START
        if (!s.playing) return if (playing) Do.PAUSE else Do.NOTHING
        if (over) return Do.NOTHING
        if (!playing) return Do.RESUME
        return if (kotlin.math.abs(at - myPosMs) > driftMs) Do.SEEK else Do.NOTHING
    }

    /** Host: is what guests believe ([told]) no longer true? */
    fun stale(told: State?, now: State): Boolean = told == null || told.track != now.track ||
        told.playing != now.playing || (now.durMs > 0 && told.durMs <= 0) ||
        kotlin.math.abs(expected(told, now.atMs) - now.posMs) > DRIFT_MS
}
