package com.ahmedsoliman.asmusic.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * The download queue on disk, so closing the app (or the phone closing it) doesn't lose the
 * songs still waiting. Only what is unfinished is kept. Pure, tested in QueueStoreTest.
 */
object QueueStore {

    private const val MOST = 500

    /** How a download looks after a restart; null = nothing left to do for it. */
    fun waiting(t: DownloadTask): DownloadTask? = when (DownloadPolicy.slotOf(t.state, t.message)) {
        // half a file is worth nothing after a restart: it starts again from its first byte
        DownloadPolicy.Slot.ACTIVE -> t.copy(state = DlState.QUEUED, message = "Queued", progress = 0f, bytesDone = 0, bytesTotal = 0, speedBps = 0, attempt = 0)
        DownloadPolicy.Slot.RETRYABLE -> t.copy(progress = 0f, bytesDone = 0, bytesTotal = 0, speedBps = 0)
        DownloadPolicy.Slot.FINISHED, DownloadPolicy.Slot.GONE -> null
    }

    fun write(tasks: List<DownloadTask>): String {
        val a = JSONArray()
        tasks.mapNotNull { waiting(it) }.take(MOST).forEach { t ->
            a.put(
                JSONObject().put("id", t.id).put("vid", t.vid).put("title", t.title).put("artist", t.artist).put("cover", t.thumbnail)
                    .put("url", t.directUrl).put("referer", t.referer).put("state", t.state.name).put("message", t.message)
                    .put("list", t.playlistId).put("sec", t.durationSec).put("force", t.force)
            )
        }
        return a.toString()
    }

    /** Damaged entries are left out; a damaged file is an empty queue. */
    fun read(text: String): List<DownloadTask> {
        val a = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                fun s(k: String) = o.optString(k, "").ifEmpty { null }
                DownloadTask(
                    id = o.getString("id"), vid = o.optString("vid"), title = o.getString("title"), artist = o.optString("artist"), thumbnail = s("cover"),
                    directUrl = s("url"), referer = s("referer"), state = DlState.valueOf(o.getString("state")), message = o.optString("message"),
                    playlistId = s("list"), durationSec = o.optInt("sec"), force = o.optBoolean("force")
                ).takeIf { it.vid.isNotEmpty() || it.directUrl != null }?.let { waiting(it) }
            }.getOrNull()
        }.distinctBy { it.id }.take(MOST)
    }
}
