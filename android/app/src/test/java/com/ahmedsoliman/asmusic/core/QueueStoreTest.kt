package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueStoreTest {

    private fun task(id: String, state: DlState, message: String = "") =
        DownloadTask(id = id, vid = "vid$id", title = "أغنية $id", artist = "Amr Diab", thumbnail = null, state = state, message = message, progress = 0.5f, bytesDone = 9, attempt = 2)

    @Test fun onlyTheUnfinishedComeBack() {
        val back = QueueStore.read(QueueStore.write(listOf(
            task("1", DlState.QUEUED), task("2", DlState.DOWNLOADING), task("3", DlState.DONE), task("4", DlState.CANCELLED, "Cancelled"),
            task("5", DlState.CANCELLED, "Paused — tap ↻ to resume"), task("6", DlState.FAILED, "Gave up")
        )))
        assertEquals(listOf("1", "2", "5", "6"), back.map { it.id })
        assertEquals(listOf(DlState.QUEUED, DlState.QUEUED, DlState.CANCELLED, DlState.FAILED), back.map { it.state })
        assertTrue(back.all { it.progress == 0f && it.bytesDone == 0L })
        assertEquals("أغنية 2", back[1].title)
        assertEquals(0, back[1].attempt)
        assertTrue(back[2].message.startsWith("Paused"))
    }

    @Test fun everyDetailSurvives() {
        val t = DownloadTask("a", "", "T", "A", "http://c", directUrl = "http://u", referer = "http://r", playlistId = "p", durationSec = 200, force = true)
        assertEquals(t, QueueStore.read(QueueStore.write(listOf(t))).single())
        val plain = QueueStore.read(QueueStore.write(listOf(task("1", DlState.QUEUED)))).single()
        assertNull(plain.directUrl); assertNull(plain.playlistId); assertNull(plain.thumbnail)
    }

    @Test fun damageIsNotACrash() {
        assertTrue(QueueStore.read("").isEmpty())
        assertTrue(QueueStore.read("[{\"id\":\"x\"").isEmpty())
        assertTrue(QueueStore.read("[{\"id\":\"x\",\"title\":\"t\",\"state\":\"NEW\",\"vid\":\"v\"}, 3, {\"id\":\"y\",\"title\":\"t\",\"state\":\"QUEUED\"}]").isEmpty())
    }
}
