package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineQueueTest {
    private fun r(i: Int) = SearchResult("v$i", "أغنية $i", "مطرب", "http://t/$i", 200 + i, "yt")

    @Test fun `comes back as it was`() {
        val q = listOf(r(1), r(2), SearchResult("", "سورة الكهف", "المنشاوي", directUrl = "https://x/018.mp3"))
        assertEquals(q, OnlineQueue.read(OnlineQueue.write(q, 1)))
    }

    @Test fun `a long queue keeps the part around the song playing`() {
        val q = (0 until 200).map(::r)
        for (at in listOf(0, 50, 120, 199)) {
            val back = OnlineQueue.read(OnlineQueue.write(q, at))
            assertEquals(OnlineQueue.KEEP, back.size)
            assertTrue("$at", q[at] in back)
        }
    }

    @Test fun `rubbish gives an empty queue`() {
        assertTrue(OnlineQueue.read(null).isEmpty())
        assertTrue(OnlineQueue.read("nope").isEmpty())
        assertTrue(OnlineQueue.read("[{},3]").isEmpty())
    }
}
