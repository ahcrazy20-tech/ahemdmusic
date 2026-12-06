package com.ahmedsoliman.asmusic.core

/**
 * Text helpers for the crash report, with no Android in them (see ReportTextTest).
 */
object ReportText {

    private val urlQuery = Regex("""(https?://[^\s?#"']+)\?[^\s"']*""")
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val token = Regex("""(?<![A-Za-z0-9])[A-Za-z0-9_\-]{40,}(?![A-Za-z0-9])""")

    /**
     * Strips what should not leave the phone in a shared report: signed stream links
     * (their query holds the phone's IP and a signature), API keys and e-mail
     * addresses. Hosts and paths stay, because they say which server failed.
     */
    fun redact(text: String): String = text
        .replace(urlQuery) { "${it.groupValues[1]}?…" }
        .replace(email, "[email]")
        .replace(token, "[key]")

    /**
     * Keeps the newest [max] characters of a log, starting on a whole line so the
     * first entry isn't cut in half.
     */
    fun trimTail(text: String, max: Int): String {
        if (text.length <= max) return text
        val tail = text.takeLast(max)
        val nl = tail.indexOf('\n')
        return if (nl in 0 until tail.length - 1) tail.substring(nl + 1) else tail
    }

    /** android.app.ApplicationExitInfo.REASON_* as words a person understands. */
    fun exitReasonLabel(reason: Int): String = when (reason) {
        1 -> "closed itself"
        2 -> "killed by a signal"
        3 -> "killed: phone low on memory"
        4 -> "CRASH"
        5 -> "CRASH (native)"
        6 -> "FROZE (ANR: not responding)"
        7 -> "failed to start"
        8 -> "stopped: a permission changed"
        9 -> "killed: used too much battery/CPU"
        10 -> "stopped by you (force stop / swipe)"
        11 -> "stopped by you"
        12 -> "stopped: a dependency died"
        13 -> "stopped by the system"
        14 -> "frozen by the system"
        15 -> "stopped: app state changed"
        16 -> "stopped: app was updated"
        else -> "stopped (unknown reason)"
    }

    /**
     * Whether an exit is worth a developer's attention. A swipe, an update or our own
     * clean exit is not; a crash, a freeze, a battery-saver or memory kill is.
     */
    fun exitIsProblem(reason: Int): Boolean = reason in setOf(2, 3, 4, 5, 6, 7, 9, 13)

    /** Counts the problems in a log: crashes, freezes (ANR or UI stall), system kills. */
    data class Tally(val crashes: Int, val freezes: Int, val kills: Int, val caught: Int)

    fun tally(log: String): Tally = Tally(
        // a Java crash is logged twice (handler, then the exit record on the next
        // launch); only native crashes are missed by the handler
        crashes = Regex("CRASH on thread").findAll(log).count() +
            Regex("""exit: CRASH \(native\)""").findAll(log).count(),
        freezes = Regex("""UI STALL|exit: FROZE""").findAll(log).count(),
        kills = Regex("""exit: killed""").findAll(log).count(),
        caught = Regex("""CAUGHT in """).findAll(log).count()
    )
}
