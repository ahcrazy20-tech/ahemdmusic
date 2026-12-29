package com.ahmedsoliman.asmusic.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SafeMoveTest {
    @get:Rule val root = TemporaryFolder()

    @Test fun failedCopyKeepsOriginalAndCleansPartial() {
        val src = root.newFile("a.mp3").apply { writeText("original") }
        val folder = root.newFolder("trash")
        val dest = File(folder, src.name)
        assertFalse(SafeMove.copyThenRemove(src, dest) { _, tmp ->
            tmp.writeText("a")
            throw IOException("full")
        })
        assertFalse(SafeMove.copyThenRemove(src, dest) { _, tmp -> tmp.writeText("a") })
        assertEquals("original", src.readText())
        assertTrue(folder.listFiles()!!.isEmpty())
        assertTrue(SafeMove.copyThenRemove(src, dest))
        assertFalse(src.exists())
        assertEquals("original", dest.readText())
    }

    @Test fun collisionPreservesBothSongs() {
        val src = root.newFile("a.mp3").apply { writeText("new") }
        val folder = root.newFolder("trash")
        val old = File(folder, src.name).apply { writeText("old") }
        assertTrue(SafeMove.into(src, folder))
        assertEquals("old", old.readText())
        assertEquals("new", File(folder, "a (1).mp3").readText())
    }
}
