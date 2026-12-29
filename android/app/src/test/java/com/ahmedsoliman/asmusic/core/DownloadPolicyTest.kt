package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.DownloadPolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPolicyTest {
    @Test fun clearKeepsPausedAndRestartResetsBackoff() {
        val paused = DownloadTask("id", "", "song", "", null, state = DlState.CANCELLED,
            message = "Paused", attempt = 3, bytesDone = 42, speedBps = 10)
        val done = paused.copy(id = "finished", state = DlState.DONE)
        assertEquals(listOf(paused), DownloadPolicy.clearFinished(listOf(paused, done)))
        val again = DownloadPolicy.restart(paused)
        assertEquals(0, again.attempt)
        assertEquals(0L, again.bytesDone)
        assertEquals(0L, again.speedBps)
        assertEquals(DlState.QUEUED, again.state)
    }


    private val library = DupMatch.Index(listOf(
        DupMatch.Item("song1", "Tamally Maak", "Amr Diab", "ytA"),
        DupMatch.Item("song2", "حبك رزق", "تامر عاشور")
    ))

    private fun req(title: String, artist: String, vid: String = "") = DupMatch.Item("", title, artist, vid)

    private fun task(id: String, title: String, artist: String, state: DlState, msg: String = "", vid: String = "") =
        DownloadPolicy.TaskInfo(id, vid, title, artist, state, msg)

    @Test fun newSongIsQueued() {
        assertEquals(Verdict.New, DownloadPolicy.decide(req("Lessa Fakir", "Amr Diab"), library, emptyList()))
    }

    @Test fun songInLibraryIsSkipped() {
        val v = DownloadPolicy.decide(req("Amr Diab - Tamally Maak (Official Video)", "Rotana"), library, emptyList())
        assertTrue(v is Verdict.InLibrary && v.songId == "song1")
        val byVid = DownloadPolicy.decide(req("anything", "anyone", vid = "ytA"), library, emptyList())
        assertTrue(byVid is Verdict.InLibrary)
    }

    @Test fun downloadAnywaySkipsTheLibraryCheck() {
        assertEquals(Verdict.New, DownloadPolicy.decide(req("Tamally Maak", "Amr Diab"), library, emptyList(), force = true))
    }

    @Test fun runningDownloadIsNeverDuplicatedEvenWhenForced() {
        val tasks = listOf(task("t1", "Lessa Fakir", "Amr Diab", DlState.DOWNLOADING))
        val v = DownloadPolicy.decide(req("Lessa Fakir (Lyrics)", "Amr Diab"), library, tasks, force = true)
        assertTrue(v is Verdict.Queued && v.taskId == "t1")
    }

    @Test fun failedOrPausedDownloadIsRevivedNotDuplicated() {
        val failed = listOf(task("t1", "Lessa Fakir", "Amr Diab", DlState.FAILED, "Gave up"))
        assertTrue(DownloadPolicy.decide(req("Lessa Fakir", "Amr Diab"), library, failed) is Verdict.Revive)
        val paused = listOf(task("t2", "Lessa Fakir", "Amr Diab", DlState.CANCELLED, "Paused — tap ↻ to resume"))
        assertTrue(DownloadPolicy.decide(req("Lessa Fakir", "Amr Diab"), library, paused) is Verdict.Revive)
    }

    @Test fun cancelledDownloadDoesNotBlockANewRequest() {
        val cancelled = listOf(task("t1", "Lessa Fakir", "Amr Diab", DlState.CANCELLED, "Cancelled"))
        assertEquals(Verdict.New, DownloadPolicy.decide(req("Lessa Fakir", "Amr Diab"), library, cancelled))
    }

    @Test fun justFinishedDownloadCountsAsOwned() {
        val done = listOf(task("t1", "Lessa Fakir", "Amr Diab", DlState.DONE, "Saved"))
        assertTrue(DownloadPolicy.decide(req("Lessa Fakir", "Amr Diab"), library, done) is Verdict.JustDownloaded)
    }

    @Test fun queueMatchUsesVideoId() {
        val tasks = listOf(task("t1", "Some title", "Ch", DlState.QUEUED, vid = "yt9"))
        assertTrue(DownloadPolicy.decide(req("Other words", "Other", vid = "yt9"), library, tasks) is Verdict.Queued)
    }

    @Test fun retryLadderGivesUpAfterThreeTries() {
        assertEquals(30, DownloadPolicy.retryDelaySec(0))
        assertEquals(90, DownloadPolicy.retryDelaySec(1))
        assertEquals(180, DownloadPolicy.retryDelaySec(2))
        assertNull(DownloadPolicy.retryDelaySec(3))
    }

    @Test fun slots() {
        assertEquals(DownloadPolicy.Slot.ACTIVE, DownloadPolicy.slotOf(DlState.RESOLVING, ""))
        assertEquals(DownloadPolicy.Slot.RETRYABLE, DownloadPolicy.slotOf(DlState.CANCELLED, "Paused"))
        assertEquals(DownloadPolicy.Slot.GONE, DownloadPolicy.slotOf(DlState.CANCELLED, "Cancelled"))
    }
}
