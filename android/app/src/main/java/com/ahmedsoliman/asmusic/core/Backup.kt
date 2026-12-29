package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Backup & restore of everything that isn't the audio itself: song metadata
 * (titles, artists, genres you fixed by hand), playlists, favourites, play counts
 * and settings. One JSON file, written through the system file picker so it can
 * land in Drive, Samsung Cloud or internal storage.
 *
 * Audio files are deliberately not included — a backup stays a few kilobytes, and
 * anything missing after a restore can simply be downloaded again.
 */
object Backup {

    private const val VERSION = 1

    fun export(ctx: Context, library: Library, prefs: Prefs, ai: AiCore): String {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("app", "AS Music")

        root.put("meta", runCatching { library.metaSnapshot() }.getOrDefault(JSONObject()))
        root.put("playlists", JSONArray(library.playlists.value.map { p ->
            JSONObject()
                .put("id", p.id)
                .put("name", p.name)
                .put("songIds", JSONArray(p.songIds))
                .put("fileNames", JSONArray(p.songIds.mapNotNull { id ->
                    library.song(id)?.let { File(it.path).name }
                }))
        }))
        root.put("favorites", JSONArray(library.favorites.value.toList()))
        root.put("playCounts", JSONObject(library.playCounts.value.mapKeys { it.key } as Map<*, *>))

        val settings = JSONObject()
            .put("accent", prefs.accent.value)
            .put("themeMode", prefs.themeMode.value)
            .put("dynamicColor", prefs.dynamicColor.value)
            .put("eq", prefs.eq.value.name)
            .put("loudness", prefs.loudness.value)
            .put("spatial", prefs.spatial.value)
            .put("chunks", prefs.chunks.value)
            .put("quality", prefs.quality.value)
            .put("crossfade", prefs.crossfade.value)
            .put("smart_mix", prefs.smartMix.value)
            .put("skip_intro", prefs.skipIntro.value)
            .put("gapless", prefs.gapless.value)
            .put("replayGain", prefs.replayGain.value)
            .put("customServer", prefs.customServer.value)
            .put("aiProvider", ai.provider.value.id)
        root.put("settings", settings)
        return root.toString(2)
    }

    fun writeTo(ctx: Context, uri: Uri, content: String): Boolean = runCatching {
        ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray()) } != null
    }.getOrDefault(false)

    /** Returns a human-readable summary of what came back. */
    fun import(ctx: Context, uri: Uri, library: Library, prefs: Prefs): String {
        val text = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
        }.getOrNull() ?: return "Could not read that file"
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return "That isn't a Tarab backup"

        var restoredMeta = 0
        root.optJSONObject("meta")?.let { meta ->
            restoredMeta = library.restoreMeta(meta)
        }

        var lists = 0
        root.optJSONArray("playlists")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name", "Restored ${i + 1}")
                if (library.playlists.value.any { it.name == name }) continue
                val pl = library.createPlaylist(name)
                val names = o.optJSONArray("fileNames")
                val ids = o.optJSONArray("songIds")
                val wanted = LinkedHashSet<String>()
                if (names != null) for (j in 0 until names.length()) {
                    wanted.add(Library.stableId(names.optString(j)))
                }
                if (ids != null) for (j in 0 until ids.length()) wanted.add(ids.optString(j))
                wanted.mapNotNull { library.song(it) }.forEach { library.addToPlaylist(it, pl) }
                lists++
            }
        }

        var favs = 0
        root.optJSONArray("favorites")?.let { arr ->
            for (i in 0 until arr.length()) {
                library.song(arr.optString(i))?.let {
                    if (!library.isFavorite(it)) { library.toggleFavorite(it); favs++ }
                }
            }
        }

        root.optJSONObject("settings")?.let { st ->
            prefs.setAccent(st.optInt("accent", prefs.accent.value))
            prefs.setThemeMode(st.optString("themeMode", prefs.themeMode.value))
            prefs.setDynamicColor(st.optBoolean("dynamicColor", prefs.dynamicColor.value))
            prefs.setEq(EqPreset.from(st.optString("eq", prefs.eq.value.name)))
            prefs.setLoudness(st.optInt("loudness", prefs.loudness.value))
            prefs.setSpatial(st.optBoolean("spatial", prefs.spatial.value))
            prefs.setChunks(st.optInt("chunks", prefs.chunks.value))
            prefs.setQuality(st.optInt("quality", prefs.quality.value))
            prefs.setCrossfade(st.optInt("crossfade", prefs.crossfade.value))
            prefs.setSmartMix(st.optBoolean("smart_mix", prefs.smartMix.value))
            prefs.setSkipIntro(st.optBoolean("skip_intro", prefs.skipIntro.value))
            prefs.setGapless(st.optBoolean("gapless", prefs.gapless.value))
            prefs.setReplayGain(st.optBoolean("replayGain", prefs.replayGain.value))
            prefs.setCustomServer(st.optString("customServer", prefs.customServer.value))
        }

        library.rescan()
        return "Restored $restoredMeta tags, $lists playlists, $favs favourites and your settings"
    }

    fun suggestedName(): String =
        "tarab-backup-" +
            java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                .format(java.util.Date()) + ".json"

    /**
     * Back up to Google Drive through Android's share sheet (Drive's "Save to Drive").
     * No Google sign-in or API key is needed; the Drive app does the upload.
     */
    fun shareToDrive(ctx: Context, library: Library, prefs: Prefs, ai: AiCore) {
        val f = File(ShareKit.shareDir(ctx), suggestedName())
        f.writeText(export(ctx, library, prefs, ai))
        val uri = ShareKit.uriFor(ctx, f)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_SUBJECT, "Tarab backup")
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val drive = android.content.Intent(send).setPackage("com.google.android.apps.docs")
        val ok = runCatching { ctx.startActivity(drive) }.isSuccess
        if (!ok) ctx.startActivity(android.content.Intent.createChooser(send, "Save backup").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---- automatic daily backup into a folder the person picks (Drive's folder works too)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("asmusic_backup", Context.MODE_PRIVATE)

    fun folder(ctx: Context): String? = sp(ctx).getString("tree", null)
    fun lastAuto(ctx: Context): Long = sp(ctx).getLong("last", 0)

    fun setFolder(ctx: Context, uri: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        sp(ctx).edit().putString("tree", uri.toString()).putLong("last", 0).apply()
    }

    /** Writes tarab-auto-<date>.json into the chosen folder once a day and keeps the last 7. */
    fun autoBackup(ctx: Context, library: Library, prefs: Prefs, ai: AiCore, force: Boolean = false): String {
        val tree = folder(ctx) ?: return "Choose a backup folder first"
        val now = System.currentTimeMillis()
        if (!force && now - lastAuto(ctx) < 24L * 3600 * 1000) return ""
        val dir = androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, Uri.parse(tree)) ?: return "Backup folder not available"
        val name = "tarab-auto-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date()) + ".json"
        val f = dir.createFile("application/octet-stream", name) ?: return "Could not create the backup file"
        if (!writeTo(ctx, f.uri, export(ctx, library, prefs, ai))) {
            runCatching { f.delete() }
            return "Could not write the backup"
        }
        dir.listFiles().filter { it.name?.startsWith("tarab-auto-") == true }
            .sortedByDescending { it.lastModified() }.drop(7).forEach { runCatching { it.delete() } }
        sp(ctx).edit().putLong("last", now).apply()
        return "Backup saved: $name"
    }

    /** One tap: restores the newest automatic backup in the chosen folder. */
    fun restoreLatest(ctx: Context, library: Library, prefs: Prefs): String {
        val tree = folder(ctx) ?: return "Choose a backup folder first"
        val dir = androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, Uri.parse(tree)) ?: return "Backup folder not available"
        val latest = dir.listFiles().filter { it.name?.startsWith("tarab-auto-") == true }
            .maxByOrNull { it.lastModified() } ?: return "No automatic backup found in that folder"
        return import(ctx, latest.uri, library, prefs)
    }
}
