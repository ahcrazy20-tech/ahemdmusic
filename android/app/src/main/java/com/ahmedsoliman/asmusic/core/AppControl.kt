package com.ahmedsoliman.asmusic.core

import android.content.Context
import android.media.AudioManager
import com.ahmedsoliman.asmusic.AsMusicApp
import com.ahmedsoliman.asmusic.core.Acts.Act
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * The hands of "Ask Tarab": carries out the [Acts] that change the app itself (player,
 * playlists, sound, settings, pages). Finding and downloading music stays in [AskTarab].
 * Every change hands back how to undo it. Main thread; slow parts move themselves off it.
 */
object AppControl {

    /** [text] is what to tell the person, [undo] takes the change back (null = nothing to take back). */
    class Step(val text: String, val local: List<Song> = emptyList(), val undo: (() -> Unit)? = null)

    /** null = not one of the actions handled here. */
    suspend fun run(app: AsMusicApp, a: Act): Step? {
        val p = app.player
        val lib = app.library
        val now = p.current.value
        if (a.list.isNotBlank() && a.name != "playlist_delete") findList(lib, a.list)?.let { AskMemory.lastList = it.id }
        return when (a.name) {
            "pause" -> { p.pause(); Step("Paused") }
            "resume" -> if (now == null) Step("Nothing playing") else { p.resume(); Step("Playing") }
            "next" -> { p.next(); Step("Next") }
            "previous" -> { p.previous(); Step("Previous") }
            "restart" -> { p.seekTo(0); p.resume(); Step("From the start") }
            "seek" -> {
                val ms = ((a.n ?: 0.0) * 1000).toLong()
                val to = if (a.value == "by") p.position.value + ms else ms
                p.seekTo(to.coerceIn(0, (p.duration.value - 1000).coerceAtLeast(0)))
                Step("Moved to ${formatTime(p.position.value)}")
            }
            "shuffle" -> { val was = p.shuffle.value; p.setShuffle(a.on); switch("Shuffle", a.on) { p.setShuffle(was) } }
            "repeat" -> {
                val was = p.repeat.value
                val to = when (a.value.lowercase()) { "off" -> RepeatMode.OFF; "all" -> RepeatMode.ALL; else -> RepeatMode.ONE }
                p.setRepeat(to)
                Step(
                    when (to) { RepeatMode.OFF -> "Repeat is off"; RepeatMode.ALL -> "Repeating the whole list"; RepeatMode.ONE -> "Repeating this song" },
                    undo = { p.setRepeat(was) }
                )
            }
            "speed" -> {
                val was = p.speed.value
                p.setSpeed(when (a.value) { "up" -> was + 0.25f; "down" -> was - 0.25f; else -> (a.n ?: 1.0).toFloat() })
                Step("Speed: ${p.speed.value}", undo = { p.setSpeed(was) })
            }
            "volume" -> volume(app, a)
            "karaoke" -> { val was = Karaoke.on.value; Karaoke.set(a.on); switch("Karaoke", a.on) { Karaoke.set(was) } }
            // both need the whole song on the phone
            "studio", "status_video" -> {
                val s = target(app, a)?.takeIf { !it.id.startsWith("stream:") }
                if (s == null) { if (a.song.isBlank() && now == null) Step("Which song?") else Step("Download the song first, then I can do that") }
                else { AppNav.go.value = (if (a.name == "studio") "sing:" else "video:") + s.id; Step(if (a.name == "studio") "The studio is yours" else "Pick the part you like") }
            }
            "mash" -> {
                val s = target(app, a)?.takeIf { !it.id.startsWith("stream:") }
                AppNav.go.value = "mash:${s?.id.orEmpty()}"
                Step("Now pick the music for that voice")
            }
            "clip" -> {
                val s = target(app, a) ?: p.current.value?.takeIf { a.song.isBlank() && a.refs.isEmpty() }
                if (s == null) { if (a.song.isBlank()) Step("Which song?") else notOwned(app, a) }
                else if (p.casting) Step("The clip can't be sent to the other device")
                else { com.ahmedsoliman.asmusic.ClipActivity.open(app, s); Step("Here is the clip") }
            }
            // these too need the whole song on the phone; without one it is picked on the page
            "mixer", "clean_recording", "chords" -> {
                val s = target(app, a)
                if (s == null && a.song.isNotBlank()) notOwned(app, a)
                else if (s == null && now != null) Step("Download the song first, then I can do that")
                else {
                    val page = when (a.name) { "mixer" -> "mixer"; "clean_recording" -> "clean"; else -> "chords" }
                    AppNav.go.value = if (s == null) page else "$page:${s.id}"
                    Step(if (s == null) "Pick the song" else when (page) { "mixer" -> "Here is the band, one by one"; "clean" -> "Here you can clean it"; else -> "Here are the chords" })
                }
            }
            "story" -> {
                val who = a.artist.ifBlank { a.song }.ifBlank { p.current.value?.artist.orEmpty() }
                val songs = if (who.isBlank()) emptyList() else withContext(Dispatchers.IO) { Story.songs(who) }
                if (who.isBlank()) Step("Which singer?")
                else if (songs.isEmpty()) Step("There is no song by this singer on the phone")
                else {
                    // under the name the library uses
                    val name = songs.groupingBy { it.artist }.eachCount().maxByOrNull { it.value }!!.key
                    Story.make(name); AppNav.go.value = "story:$name"
                    Step("Making the episode. It will be in your library in a few minutes", undo = { Bench.cancel(Bench.Kind.STORY, name) })
                }
            }
            "skip_intro", "next_part" -> {
                val s = p.current.value; val parts = s?.takeIf { !it.id.startsWith("stream:") }?.let { withContext(Dispatchers.IO) { SongParts.of(it.id) } }
                val at = p.position.value; val sec = (at / 1000).toInt()
                val to = parts?.let { if (a.name == "skip_intro") SongMap.voiceAt(it) else SongMap.jump(it, sec, a.value != "back") }
                when {
                    s == null -> Step("Nothing playing")
                    parts == null && !s.id.startsWith("stream:") -> { SongParts.find(s); Step("I'm listening to the song to find its parts. Ask me again in a moment") }
                    parts == null -> Step("Download the song first, then I can do that")
                    to == null || (a.name == "skip_intro" && to <= sec) -> Step(if (a.name == "skip_intro") "There is no introduction to skip here" else "There is no other verse")
                    else -> { p.seekTo(to * 1000L); Step("Done", undo = { p.seekTo(at) }) }
                }
            }
            "key" -> {
                val was = p.key.value
                p.setKey(when (a.value) { "up" -> was + 1; "down" -> was - 1; else -> (a.n ?: 0.0).toInt() })
                Step("Key: ${p.key.value}", undo = { p.setKey(was) })
            }
            "steps" -> if (StepPace.set(a.on)) switch("The song follows my steps", a.on) { StepPace.set(!a.on) } else Step("This phone has no motion sensor")
            "party" -> {
                val count = (a.n?.toInt() ?: 12).coerceIn(2, 25)
                val songs = withContext(Dispatchers.IO) {
                    val named = a.refs.mapNotNull { AskMemory.song(lib, it) }
                    if (named.size >= 2) named
                    else if (a.artist.isNotBlank()) AgentTools.bySinger(lib.songs.value, a.artist).filter { !Party.mine(it.id) }.sortedByDescending { lib.playCounts.value[it.id] ?: 0 }.take(count)
                    else Party.pick(count)
                }
                if (songs.size < 2) Step("I need at least two songs on this phone for a party")
                else if (!Party.make(songs, 60)) Step("I'm still busy with the last mix")
                else { AppNav.go.value = "party"; Step("Mixing ${songs.size} songs into one party. It will be in your library in a few minutes", undo = { Party.cancel() }) }
            }
            "play_favourites" -> {
                val f = lib.songs.value.filter { lib.isFavorite(it) }
                if (f.isEmpty()) Step("No favourites yet") else { p.play(f.shuffled(), 0); Step("Playing your favourites") }
            }
            "play_sound" -> playSound(app, a.value)
            "count_songs" -> {
                val all = lib.songs.value
                if (a.artist.isBlank()) Step("You have ${all.size} songs on this phone")
                else Step("You have ${AgentTools.bySinger(all, a.artist).size} songs by ${ArabArtists.shown(a.artist)}")
            }
            "play_playlist" -> withList(lib, a.list) { pl ->
                val songs = lib.songsOf(pl)
                if (songs.isEmpty()) Step("\"${pl.name}\" is empty") else { p.play(songs, 0); Step("Playing the playlist \"${pl.name}\"") }
            }
            "queue_next", "queue_add" -> queue(app, a)
            "queue_save" -> saveQueue(app, a.list)
            "repeat_part" -> when (a.value) {
                "off" -> { p.partOff(); Step("Playing on normally") }
                "end" -> if (p.partEnd()) Step("Repeating this part. Say stop the part when you've had enough") else Step(if (p.part.value == null) "Say where the part starts first" else "That part is too short")
                else -> if (p.partStart()) Step("The part starts here. Tell me where it ends") else Step("Nothing playing")
            }
            "better_copies" -> {
                if (Better.job.value != null) return Step("I'm already on it")
                val weak = withContext(Dispatchers.IO) { Better.weak(lib) }
                if (weak.isEmpty()) Step("All your songs have good sound") else { Better.start(app, weak); Step("Looking for better copies of ${weak.size} songs") }
            }
            "like" -> like(app, a)

            "playlist_create" -> {
                val name = a.list.ifBlank { a.value }
                if (name.isBlank()) return Step("What should the playlist be called?")
                // the same name twice only leads to confusion
                sameName(lib, name).firstOrNull()?.let { AskMemory.lastList = it.id; return Step("You already have a playlist called \"${it.name}\"") }
                val pl = lib.createPlaylist(name)
                AskMemory.lastList = pl.id
                Step("Made the playlist \"${pl.name}\"", undo = { lib.deletePlaylist(pl) })
            }
            "playlist_add" -> {
                if (a.refs.isNotEmpty()) return addAll(app, a)
                val s = target(app, a) ?: return notOwned(app, a)
                // a list that doesn't exist yet is made, which is what was meant
                val old = if (a.list.isBlank()) last(lib) else findList(lib, a.list)
                if (old != null && s.id in old.songIds) return Step("\"${s.title}\" is already in \"${old.name}\"")
                if (old == null && a.list.isBlank()) return Step("What should the playlist be called?")
                val pl = old ?: lib.createPlaylist(a.list)
                AskMemory.lastList = pl.id
                lib.addToPlaylist(s, pl)
                Step("Added \"${s.title}\" to \"${pl.name}\"", undo = { if (old == null) lib.deletePlaylist(pl) else lib.removeFromPlaylist(s.id, pl) })
            }
            "playlist_remove" -> withList(lib, a.list) { pl ->
                if (a.refs.size > 1) {
                    val gone = a.refs.mapNotNull { AskMemory.song(lib, it)?.id }.toSet()
                    lib.setPlaylistSongs(pl, pl.songIds - gone)
                    return Step("Removed ${pl.songIds.count { it in gone }} songs from \"${pl.name}\"", undo = { lib.setPlaylistSongs(pl, pl.songIds) })
                }
                val s = target(app, a)
                if (s == null || s.id !in pl.songIds) Step("That song isn't in \"${pl.name}\"")
                else { lib.removeFromPlaylist(s.id, pl); Step("Removed \"${s.title}\" from \"${pl.name}\"", undo = { lib.setPlaylistSongs(pl, pl.songIds) }) }
            }
            "playlist_rename" -> withList(lib, a.list) { pl ->
                if (a.value.isBlank()) Step("What should the playlist be called?")
                else { lib.renamePlaylist(pl, a.value); Step("Renamed to \"${a.value}\"", undo = { lib.renamePlaylist(pl, pl.name) }) }
            }
            "playlist_delete" -> withList(lib, a.list) { pl ->
                if (sameName(lib, pl.name).size > 1) return merge(lib, pl.name)
                lib.deletePlaylist(pl)
                Step("Deleted the playlist \"${pl.name}\"", undo = { lib.setPlaylistSongs(lib.createPlaylist(pl.name), pl.songIds) })
            }
            "playlist_merge" -> merge(lib, a.list)
            "remember" -> if (AskMemory.remember(a.value)) Step("I'll remember that", undo = { AskMemory.forget(a.value) }) else Step("I already know that")
            "forget" -> AskMemory.forget(a.value)?.let { gone -> Step("Forgotten", undo = { AskMemory.remember(gone) }) } ?: Step("I had nothing like that in mind")
            "play_minutes" -> {
                val m = (a.n ?: 30.0).roundToInt().coerceIn(5, 600)
                val set = withContext(Dispatchers.IO) { TripMix.build(lib, m) }
                if (set.isEmpty()) Step("Your library is empty") else { p.play(set, 0); Step("Playing ${set.size} songs for about $m min") }
            }
            "duplicates_remove" -> {
                val n = withContext(Dispatchers.IO) { Dedupe.removeDuplicates(lib) }
                Step(if (n == 0) "There are no extra copies" else "Moved $n extra copies to Recently deleted")
            }
            "backup" -> if (SongBackup.backupAsync(app, lib, app.prefs, app.ai)) Step("Saving a copy now") else { AppNav.go.value = "settings:library"; Step("Pick a folder for the copy here first") }
            "delete_song" -> delete(app, target(app, a) ?: return notOwned(app, a))

            "downloads_pause" -> { app.downloads.pauseAll(); Step("Downloads paused", undo = { app.downloads.resumeAll() }) }
            "downloads_resume" -> { app.downloads.resumeAll(); Step("Downloads are going again", undo = { app.downloads.pauseAll() }) }
            "downloads_clear" -> { app.downloads.clearCompleted(); Step("Finished downloads cleared from the list") }

            "follow" -> {
                val name = a.artist.ifBlank { a.value }.ifBlank { now?.artist.orEmpty() }
                if (name.isBlank()) return Step("Which singer?")
                val was = app.follow.isFollowing(name)
                if (was != a.on) app.follow.toggle(name)
                Step(if (a.on) "Following $name" else "Not following $name any more", undo = { if (app.follow.isFollowing(name) != was) app.follow.toggle(name) })
            }
            "artist_page" -> {
                val name = a.artist.ifBlank { now?.artist.orEmpty() }
                if (name.isBlank()) Step("Which singer?") else { AppNav.go.value = "artist:$name"; Step("Opening $name") }
            }
            "open" -> if (a.value in Acts.pages) { AppNav.go.value = a.value; Step("Here you go") } else Step("I don't know that page")

            "sleep" -> {
                val m = (a.n ?: 30.0).roundToInt().coerceIn(1, 600)
                p.startSleepTimer(m); Step("The music will stop in $m min", undo = { p.cancelSleepTimer() })
            }
            "sleep_end" -> if (now == null) Step("Nothing playing") else { p.sleepAtEndOfTrack(); Step("The music will stop when this song ends", undo = { p.cancelSleepTimer() }) }
            "sleep_off" -> { p.cancelSleepTimer(); Step("Sleep timer is off") }

            "eq" -> {
                val to = EqPreset.entries.firstOrNull { it.name.equals(a.value, true) } ?: return Step("I don't know that sound preset")
                val was = app.prefs.eq.value
                fun put(e: EqPreset) { app.prefs.setEq(e); p.applyAudioSettings() }
                put(to)
                Step("${tr("Sound preset")}: ${tr(to.label)}", undo = { put(was) })
            }
            "setting" -> setting(app, a)
            "theme" -> {
                val was = app.prefs.themeMode.value
                val to = a.value.uppercase().takeIf { it in setOf("DARK", "LIGHT", "AMOLED", "SYSTEM") } ?: return Step("I don't know that look")
                app.prefs.setThemeMode(to); Step("Changed the look", undo = { app.prefs.setThemeMode(was) })
            }
            "language" -> {
                val was = app.prefs.lang.value
                app.prefs.setLang(if (a.value == "en") "en" else "ar"); Step("Changed the language", undo = { app.prefs.setLang(was) })
            }
            "text_size" -> size(app.prefs.textScale.value, TEXT_SIZES, a.value, "Text size changed") { app.prefs.setTextScale(it) }
            "interface_size" -> size(app.prefs.uiScale.value, UI_SIZES, a.value, "Interface size changed") { app.prefs.setUiScale(it) }

            "radio" -> {
                val hits = withContext(Dispatchers.IO) {
                    if (a.value.isBlank()) Content.radio("", country = "EG") else Content.radio(a.value).ifEmpty { Content.radio("", tag = a.value) }
                }
                if (hits.isEmpty()) Step("Found no station for that") else { p.setRadioMode(false); p.playOnline(hits, 0); Step("Playing ${hits.first().title}") }
            }
            "quran" -> quran(app, a)
            else -> null
        }
    }

    /** What to ask before a deletion, or null when there is nothing to delete. */
    fun question(app: AsMusicApp, a: Act): String? = when (a.name) {
        // an empty list or one of two with the same name: nothing is lost, and undo brings it back
        "playlist_delete" -> findList(app.library, a.list)?.takeIf { it.songIds.isNotEmpty() && sameName(app.library, it.name).size < 2 }
            ?.let { "Delete the playlist \"${it.name}\"?" }
        "duplicates_remove" -> Dedupe.groups(app.library).sumOf { it.size - 1 }.takeIf { it > 0 }?.let { "Move $it extra copies of your songs to Recently deleted?" }
        "delete_song" -> target(app, a)?.let { "Delete \"${it.title}\" from your phone?" }
        else -> null
    }

    // ------------------------------------------------------------------- parts

    private suspend fun playSound(app: AsMusicApp, kind: String): Step {
        val lib = app.library
        val now = app.player.current.value
        if (kind == "like") {
            if (now == null) return Step("Nothing playing")
            val like = withContext(Dispatchers.IO) { SongSense.learnOne(now); Smart.soundsLike(now, lib) }
            if (like.isEmpty()) return Step(SongSense.wait(app))
            app.player.playAfterThis(now, like)
            return Step("Next: ${like.size} of your songs that sound like \"${now.title}\"", like.take(5))
        }
        val byId = lib.songs.value.associateBy { it.id }
        val heard = withContext(Dispatchers.Default) {
            val sounds = SongSense.all().filterKeys { it in byId }
            val moods = SoundSense.moods(sounds)
            val ids = when (kind) {
                "run" -> sounds.filterValues { SoundSense.runs(it) }.keys
                "lively" -> moods.filterValues { it == SoundSense.Mood.LIVELY }.keys
                else -> moods.filterValues { it == SoundSense.Mood.CALM }.keys
            }
            SoundSense.flow(ids.shuffled().take(50), sounds).mapNotNull { byId[it] }
        }
        // not listened to yet: the DJ goes by names and habits meanwhile
        val pick = heard.ifEmpty {
            if (kind == "run" || SongSense.all().size >= byId.size / 2) emptyList()
            else withContext(Dispatchers.IO) { Smart.dj(if (kind == "lively") "party, dance, high energy" else "calm, relaxed, slow", lib, app.ai) }
        }
        if (pick.isEmpty()) return Step(SongSense.wait(app))
        app.player.play(pick, 0)
        return Step(when (kind) { "run" -> "Playing songs at a running pace"; "lively" -> "Playing your lively songs"; else -> "Playing your calm songs" }, pick.take(5))
    }

    /** What is in the queue now, as a playlist. Only songs that are on the phone can be in one. */
    fun saveQueue(app: AsMusicApp, name: String): Step {
        val lib = app.library
        val songs = if (app.player.streaming.value) emptyList() else app.player.queue.value.filter { lib.song(it.id) != null }.distinctBy { it.id }
        if (songs.isEmpty()) return Step("The queue has no songs from your phone")
        val base = name.ifBlank { tr("My queue") + " " + java.text.SimpleDateFormat("d/M", java.util.Locale.US).format(java.util.Date()) }
        var free = base
        var i = 2
        while (sameName(lib, free).isNotEmpty()) free = "$base ${i++}"
        val pl = lib.createPlaylist(free)
        lib.setPlaylistSongs(pl, songs.map { it.id })
        AskMemory.lastList = pl.id
        return Step("\"${pl.name}\" created with ${songs.size} songs", undo = { lib.deletePlaylist(pl) })
    }

    private fun switch(label: String, on: Boolean, undo: () -> Unit) = Step("${tr(label)}: ${tr(if (on) "On" else "Off")}", undo = undo)

    /** The library song an action is about: the one named, or the one playing. */
    private fun target(app: AsMusicApp, a: Act): Song? {
        a.refs.firstOrNull()?.let { return AskMemory.song(app.library, it) }
        if (a.song.isNotBlank()) return VoiceAssistant.owned(app, "${a.artist} ${a.song}")
        val now = app.player.current.value ?: return null
        return app.library.song(now.id) ?: app.downloads.ownedCopy(now.title, now.artist)
    }

    private fun notOwned(app: AsMusicApp, a: Act) =
        Step(if (a.song.isBlank() && a.refs.isEmpty() && app.player.current.value == null) "Nothing playing" else "That song is not in your library yet. Download it first")

    private fun last(lib: Library): Playlist? = AskMemory.lastList?.let { lib.playlist(it) }

    fun sameName(lib: Library, name: String): List<Playlist> = DupMatch.normalize(name).let { n -> lib.playlists.value.filter { DupMatch.normalize(it.name) == n } }

    /** Joins playlists of one name; without a name, every name that is there twice. */
    private fun merge(lib: Library, said: String): Step {
        val groups = if (said.isNotBlank()) listOf(findList(lib, said)?.let { sameName(lib, it.name) }.orEmpty())
        else lib.playlists.value.groupBy { DupMatch.normalize(it.name) }.values.toList()
        val done = groups.mapNotNull { ListPick.merge(it) }
        if (done.isEmpty()) return Step("There are no two playlists with the same name")
        val before = done.map { (keep, _) -> lib.playlist(keep.id)!! }
        done.forEach { (keep, gone) -> lib.setPlaylistSongs(keep, keep.songIds); gone.forEach { lib.deletePlaylist(it) } }
        AskMemory.lastList = done.first().first.id
        return Step("There is only one \"${done.first().first.name}\" now, with ${done.first().first.songIds.size} songs", undo = {
            before.forEach { lib.setPlaylistSongs(it, it.songIds) }
            done.forEach { (_, gone) -> gone.forEach { lib.setPlaylistSongs(lib.createPlaylist(it.name), it.songIds) } }
        })
    }

    /** Several songs into a playlist; the ones not on the phone are downloaded into it by [AskTarab]. */
    private fun addAll(app: AsMusicApp, a: Act): Step? {
        val lib = app.library
        val here = a.refs.mapNotNull { AskMemory.song(lib, it) }
        val away = a.refs.mapNotNull { AskMemory.online(it) }
        if (here.isEmpty() && away.isEmpty()) return notOwned(app, a)
        val old = if (a.list.isBlank()) last(lib) else findList(lib, a.list)
        if (old == null && a.list.isBlank()) return Step("What should the playlist be called?")
        val pl = old ?: lib.createPlaylist(a.list)
        AskMemory.lastList = pl.id
        val fresh = here.filter { it.id !in pl.songIds }
        lib.setPlaylistSongs(pl, pl.songIds + fresh.map { it.id })
        AskTarab.fetch(app, away, pl.id)
        return Step(
            tr("Added ${fresh.size} songs to \"${pl.name}\"") + if (away.isEmpty()) "" else "\n" + tr("Downloading ${away.size} more into it"),
            undo = { if (old == null) lib.deletePlaylist(pl) else lib.setPlaylistSongs(pl, pl.songIds) }
        )
    }

    fun findList(lib: Library, said: String): Playlist? {
        AskMemory.list(lib, said)?.let { return it }
        val q = DupMatch.normalize(said)
        if (q.isEmpty()) return null
        val all = lib.playlists.value.map { it to DupMatch.normalize(it.name) }
        return (all.firstOrNull { it.second == q }
            ?: all.firstOrNull { (_, n) -> n.length >= 3 && (q.contains(n) || n.contains(q) && q.length >= 3) }
            ?: all.firstOrNull { (_, n) -> n.length >= 5 && DupMatch.levenshtein(n, q) <= 1 })?.first
    }

    private inline fun withList(lib: Library, name: String, then: (Playlist) -> Step): Step =
        (if (name.isBlank()) last(lib) else findList(lib, name))?.let { AskMemory.lastList = it.id; then(it) } ?: Step("You have no playlist called \"$name\"")

    private fun volume(app: AsMusicApp, a: Act): Step {
        val cast = app.player.cast
        if (cast != null && app.player.casting) {
            if (a.value == "up" || a.value == "down") cast.stepVolume(a.value == "up") else cast.setVolume(((a.n ?: 50.0) / 100).toFloat())
            return Step("Changed the volume")
        }
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val was = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val to = when (a.value) {
            // a step you can hear, not one of the phone's tiny ones
            "up" -> was + (max / 6).coerceAtLeast(1)
            "down" -> was - (max / 6).coerceAtLeast(1)
            else -> ((a.n ?: 50.0) / 100 * max).roundToInt()
        }.coerceIn(0, max)
        // refused in some Do Not Disturb modes
        val ok = runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, to, 0) }.isSuccess
        if (!ok) return Step("The phone didn't let me change the volume")
        return Step("Volume: ${to * 100 / max}%", undo = { runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, was, 0) } })
    }

    private suspend fun queue(app: AsMusicApp, a: Act): Step {
        val p = app.player
        val exact = a.refs.firstOrNull()
        val q = exact?.let { r -> AskMemory.song(app.library, r)?.let { "${it.artist} ${it.title}" } ?: AskMemory.online(r)?.let { "${it.artist} ${it.title}" } } ?: "${a.artist} ${a.song}".trim()
        if (q.isBlank()) return Step("Which song?")
        val next = a.name == "queue_next"
        val busy = p.current.value != null
        val mine = exact?.let { AskMemory.song(app.library, it) } ?: withContext(Dispatchers.IO) { VoiceAssistant.owned(app, q) }
        if (mine != null && !(busy && p.streaming.value)) {
            if (next || !busy) p.playNext(mine) else p.addToQueue(mine)
            return Step(if (next) "\"${mine.title}\" plays next" else "\"${mine.title}\" is in the queue")
        }
        val hit = withContext(Dispatchers.IO) { SearchEngine.searchFast(q) { it.size >= 6 } }.firstOrNull() ?: return Step("Found nothing for \"$q\"")
        // the two kinds of queue don't mix: adding an online song would cut off the library one playing now
        if (busy && !p.streaming.value) return Step("\"${hit.title}\" is online, and what's playing is from your library. Download it first")
        if (next || !busy) p.playNextOnline(hit) else p.appendOnline(listOf(hit))
        return Step(if (next) "\"${hit.title}\" plays next" else "\"${hit.title}\" is in the queue")
    }

    private fun like(app: AsMusicApp, a: Act): Step {
        val now = app.player.current.value
        if (a.song.isBlank() && now != null && app.player.streaming.value) {
            val was = TasteStore.isLiked(now.title, now.artist)
            if (was != a.on) TasteStore.toggleLike(now.title, now.artist)
            return liked(now.title, a.on) { if (TasteStore.isLiked(now.title, now.artist) != was) TasteStore.toggleLike(now.title, now.artist) }
        }
        val s = target(app, a) ?: return notOwned(app, a)
        val was = app.library.isFavorite(s)
        if (was != a.on) app.library.toggleFavorite(s)
        return liked(s.title, a.on) { if (app.library.isFavorite(s) != was) app.library.toggleFavorite(s) }
    }

    private fun liked(title: String, on: Boolean, undo: () -> Unit) =
        Step(if (on) "\"$title\" is in your favourites" else "\"$title\" is out of your favourites", undo = undo)

    private suspend fun delete(app: AsMusicApp, s: Song): Step {
        val lib = app.library
        val lists = lib.playlists.value.filter { s.id in it.songIds }
        val fav = lib.isFavorite(s)
        if (app.player.current.value?.id == s.id) app.player.next()
        withContext(Dispatchers.IO) { lib.deleteSong(s) }
        return Step("Deleted \"${s.title}\". It stays in Recently deleted", undo = {
            Thread {
                runCatching {
                    lib.trashed().firstOrNull { it.name == File(s.path).name }?.let { lib.restoreTrashed(it) }
                    Dismissed.remove(s.title, s.artist, s.sourceVid)
                    lists.forEach { lib.setPlaylistSongs(it, it.songIds) }
                    if (fav && !lib.isFavorite(s)) lib.toggleFavorite(s)
                }
            }.start()
        })
    }

    private suspend fun quran(app: AsMusicApp, a: Act): Step {
        val (r, n) = withContext(Dispatchers.IO) {
            val all = Content.reciters()
            val who = DupMatch.normalize(a.artist)
            val reciter = (if (who.isBlank()) null else all.firstOrNull { DupMatch.normalize(it.name).contains(who) }
                ?: LibraryFind.find(a.artist, all, { it.name }, { "" }))
                ?: all.firstOrNull { who.isBlank() && it.surahs.size == 114 }
            val said = DupMatch.normalize(a.value).removePrefix("سوره ").trim()
            val surah = if (said.isBlank()) 1 else said.toIntOrNull()?.takeIf { it in 1..114 }
                ?: (1..114).firstOrNull { bareSurah(Content.surahName(it)) == bareSurah(said) }
            reciter to surah
        }
        if (r == null) return Step(if (a.artist.isBlank()) "No connection to the Quran library" else "I couldn't find that reciter")
        if (n == null || n !in r.surahs) return Step("I couldn't find that surah")
        // from this surah to the end, like pressing it in the Quran page
        val list = r.surahs.sorted().map { Content.surahResult(r, it) }
        app.player.setRadioMode(false)
        app.player.playOnline(list, r.surahs.sorted().indexOf(n))
        return Step("${Content.surahName(n)} · ${r.name}")
    }

    private fun bareSurah(s: String) = DupMatch.normalize(s).removePrefix("سوره ").removePrefix("ال").replace(" ", "")

    private val TEXT_SIZES = listOf(0.85f, 0.92f, 1f, 1.15f, 1.3f)
    private val UI_SIZES = listOf(0.78f, 0.85f, 1f, 1.12f, 1.25f)

    private fun size(was: Float, sizes: List<Float>, way: String, done: String, put: (Float) -> Unit): Step {
        val to = (if (way == "down") sizes.lastOrNull { it < was - 0.01f } else sizes.firstOrNull { it > was + 0.01f })
            ?: return Step("That's as far as it goes")
        put(to)
        return Step(done, undo = { put(was) })
    }

    /** Everything [setting] and the player can change, as it is now, for the AI. */
    fun state(app: AsMusicApp): String {
        val s = app.prefs
        val p = app.player
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val volume = am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val on = listOf(
            "smart_mix" to s.smartMix.value, "gapless" to s.gapless.value, "same_volume" to s.replayGain.value, "night_sound" to s.nightSound.value,
            "surround" to s.spatial.value, "skip_intro" to s.skipIntro.value, "wifi_only" to s.wifiOnly.value, "night_downloads" to s.nightOnly.value, "battery_saver" to s.saver.value,
            "moving_background" to s.animBg.value, "auto_tags" to s.autoTag.value, "skip_owned" to s.skipExisting.value, "auto_keep" to s.autoKeep.value,
            "resume_after_call" to s.resumeAfterCall.value, "stop_on_swipe" to s.stopOnSwipe.value, "cover_colors" to s.coverColors.value,
            "phone_colors" to s.dynamicColor.value, "dj_voice" to DjVoice.enabled
        )
        return "${if (p.isPlaying.value) "playing" else "paused"}, volume $volume%, speed ${p.speed.value}, repeat ${p.repeat.value.name.lowercase()}, " +
            "shuffle ${if (p.shuffle.value) "on" else "off"}, sleep timer ${p.sleepLeft.value.let { if (it > 0) "$it min left" else "off" }}, " +
            "sound ${s.eq.value.name}, karaoke ${if (Karaoke.on.value) "on" else "off"}, theme ${s.themeMode.value.lowercase()}, language ${s.lang.value}, " +
            "crossfade ${s.crossfade.value}s, louder ${s.loudness.value}, ${app.library.songs.value.size} songs on the phone. " +
            "On: ${on.filter { it.second }.joinToString(", ") { it.first }}. Off: ${on.filter { !it.second }.joinToString(", ") { it.first }}"
    }

    private suspend fun setting(app: AsMusicApp, a: Act): Step {
        val s = app.prefs
        val p = app.player
        fun flip(label: String, was: Boolean, put: (Boolean) -> Unit): Step { put(a.on); return switch(label, a.on) { put(was) } }
        fun number(label: String, was: Int, most: Int, usual: Int, put: (Int) -> Unit): Step {
            val to = if (!a.on) 0 else (a.n?.roundToInt() ?: usual).coerceIn(0, most)
            put(to)
            return Step("${tr(label)}: ${if (to == 0) tr("Off") else to.toString()}", undo = { put(was) })
        }
        return when (a.value.substringBefore(' ')) {
            "crossfade" -> number("Songs overlap (seconds)", s.crossfade.value, 12, 6) { s.setCrossfade(it) }
            "louder" -> number("Extra loudness", s.loudness.value, 10, 5) { s.setLoudness(it); p.applyAudioSettings() }
            "smart_mix" -> flip("Smart mix", s.smartMix.value) { s.setSmartMix(it) }
            "gapless" -> flip("No gap between songs", s.gapless.value) { s.setGapless(it); p.applyAudioSettings() }
            "same_volume" -> flip("Same volume for all songs", s.replayGain.value) { s.setReplayGain(it) }
            "night_sound" -> if (android.os.Build.VERSION.SDK_INT < 28) Step("Needs Android 9 or newer")
                else flip("Night sound", s.nightSound.value) { s.setNightSound(it); p.applyAudioSettings() }
            "surround" -> flip("Surround sound", s.spatial.value) { s.setSpatial(it); p.applyAudioSettings() }
            "skip_intro" -> flip("Always skip the introduction", s.skipIntro.value) { s.setSkipIntro(it) }
            "wifi_only" -> flip("Download on Wi-Fi only", s.wifiOnly.value) { s.setWifiOnly(it) }
            "night_downloads" -> flip("Download at night only", s.nightOnly.value) { s.setNightOnly(it) }
            "battery_saver" -> { val bg = s.animBg.value; flip("Battery saver", s.saver.value) { s.setSaver(it); if (!it && bg) s.setAnimBg(true) } }
            "moving_background" -> flip("Moving background", s.animBg.value) { s.setAnimBg(it) }
            "auto_tags" -> flip("Fix song info by itself", s.autoTag.value) { s.setAutoTag(it) }
            "skip_owned" -> flip("Skip songs I already have", s.skipExisting.value) { s.setSkipExisting(it) }
            "auto_keep" -> flip("Keep songs I replay", s.autoKeep.value) { s.setAutoKeep(it) }
            "resume_after_call" -> flip("Resume after a call", s.resumeAfterCall.value) { s.setResumeAfterCall(it) }
            "stop_on_swipe" -> flip("Stop when swiped away", s.stopOnSwipe.value) { s.setStopOnSwipe(it) }
            "cover_colors" -> flip("Colors from the cover", s.coverColors.value) { s.setCoverColors(it) }
            "phone_colors" -> flip("Colors from the phone", s.dynamicColor.value) { s.setDynamicColor(it) }
            "dj_voice" -> flip("DJ voice", DjVoice.enabled) { DjVoice.setEnabled(app, it) }
            else -> Step("I don't know that setting")
        }
    }
}
