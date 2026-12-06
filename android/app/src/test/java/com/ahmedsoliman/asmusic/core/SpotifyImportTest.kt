package com.ahmedsoliman.asmusic.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SpotifyImportTest {

    // ------------------------------------------------------------------ links

    @Test fun parsesLinks() {
        assertEquals(SpotifyParse.Link("playlist", "37i9dQZF1DXcBWIGoYBM5M"),
            SpotifyParse.parseLink("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123"))
        assertEquals(SpotifyParse.Link("album", "4aawyAB9vmqN3uQ7FjRGTy"),
            SpotifyParse.parseLink("check this https://open.spotify.com/intl-ar/album/4aawyAB9vmqN3uQ7FjRGTy"))
        assertEquals(SpotifyParse.Link("track", "11dFghVXANMlKmJXsNCbNl"),
            SpotifyParse.parseLink("spotify:track:11dFghVXANMlKmJXsNCbNl"))
        assertNull(SpotifyParse.parseLink("Amr Diab - Tamally Maak"))
        assertEquals("https://spotify.link/AbC123xyz", SpotifyParse.shortLink("https://spotify.link/AbC123xyz"))
    }

    // ------------------------------------------------------------- embed page

    private fun page(entity: String) =
        "<html><script id=\"__NEXT_DATA__\" type=\"application/json\">" +
            "{\"props\":{\"pageProps\":{\"state\":{\"data\":{\"entity\":$entity}," +
            "\"settings\":{\"session\":{\"accessToken\":\"BQDxxxxxxxxxxxxxxxxxxxxxxxxxx\",\"isAnonymous\":true}}}}}}" +
            "</script></html>"

    @Test fun readsEmbedPlaylist() {
        val html = page("""{"type":"playlist","name":"Arabic Hits","trackList":[
            {"uri":"spotify:track:1","title":"Tamally Maak","subtitle":"Amr Diab","duration":245000},
            {"uri":"spotify:track:2","title":"Ah W Noss","subtitle":"Nancy Ajram, Wael","duration":200400},
            {"uri":"spotify:episode:3","title":"Podcast","subtitle":"X","duration":1}]}""")
        val e = SpotifyParse.parseEmbed(html, SpotifyParse.Link("playlist", "abc"))!!
        assertEquals("Arabic Hits", e.list.name)
        assertEquals(2, e.list.tracks.size)
        assertEquals(SpotifyParse.Track("Tamally Maak", "Amr Diab", "", 245, "spotify:track:1"), e.list.tracks[0])
        assertEquals("Nancy Ajram, Wael", e.list.tracks[1].artist)
        assertEquals("BQDxxxxxxxxxxxxxxxxxxxxxxxxxx", e.token)
        assertEquals(false, e.list.partial)
        assertEquals("playlist:abc", e.list.key)
    }

    @Test fun readsEmbedTrack() {
        val html = page("""{"type":"track","name":"Habibi","artists":[{"name":"Hamaki"}],"duration":180000,"uri":"spotify:track:9"}""")
        val e = SpotifyParse.parseEmbed(html, SpotifyParse.Link("track", "9"))!!
        assertEquals(listOf(SpotifyParse.Track("Habibi", "Hamaki", "", 180, "spotify:track:9")), e.list.tracks)
    }

    @Test fun marksLongPlaylistsPartial() {
        val items = (1..100).joinToString(",") { """{"uri":"spotify:track:$it","title":"Song $it","subtitle":"A","duration":1000}""" }
        val e = SpotifyParse.parseEmbed(page("""{"name":"Big","trackList":[$items]}"""), SpotifyParse.Link("playlist", "x"))!!
        assertTrue(e.list.partial)
    }

    @Test fun oldEmbedShapeStillWorks() {
        val html = "<title>Road trip | Spotify</title>…\"title\":\"Leilet Omr\",\"subtitle\":\"Elissa\"…"
        val e = SpotifyParse.parseEmbed(html, SpotifyParse.Link("playlist", "x"))!!
        assertEquals("Road trip", e.list.name)
        assertEquals(SpotifyParse.Track("Leilet Omr", "Elissa"), e.list.tracks.single())
    }

    @Test fun readsApiPage() {
        val (tracks, more) = SpotifyParse.parseApiPage(JSONObject("""{"items":[
            {"track":{"type":"track","name":"Song","duration_ms":200000,"artists":[{"name":"A"},{"name":"B"}],"album":{"name":"Al"},"uri":"spotify:track:z"}},
            {"track":null}], "next":"https://api.spotify.com/v1/x?offset=200"}"""))
        assertEquals(listOf(SpotifyParse.Track("Song", "A, B", "Al", 200, "spotify:track:z")), tracks)
        assertTrue(more)
    }

    // ---------------------------------------------------------- data export

    private val playlistJson = """{"playlists":[
        {"name":"Gym","lastModifiedDate":"2024-01-01","items":[
          {"track":{"trackName":"Lose Yourself","artistName":"Eminem","albumName":"8 Mile","trackUri":"spotify:track:a"},"episode":null,"localTrack":null},
          {"track":null,"episode":{"episodeName":"Pod"},"localTrack":null},
          {"track":null,"episode":null,"localTrack":{"uri":"spotify:local:Mohamed+Mounir:Album:Ya+Sabaya:240"}}
        ]},
        {"name":"Empty","items":[]}]}"""

    @Test fun readsExportPlaylists() {
        val r = SpotifyParse.ExportReader()
        r.add("Spotify Account Data/Playlist1.json", playlistJson)
        r.add("Spotify Account Data/YourLibrary.json", """{"tracks":[{"artist":"Fairuz","album":"x","track":"Kifak Inta","uri":"spotify:track:f"}],"albums":[]}""")
        val lists = r.result()
        assertEquals(listOf("Gym", "Liked Songs (Spotify)"), lists.map { it.name })
        assertEquals(listOf("Lose Yourself", "Ya Sabaya"), lists[0].tracks.map { it.title })
        assertEquals("Mohamed Mounir", lists[0].tracks[1].artist)
        assertEquals("Kifak Inta", lists[1].tracks.single().title)
        assertEquals(2, r.filesRead)
    }

    @Test fun mostPlayedFromHistory() {
        val r = SpotifyParse.ExportReader()
        r.add("Streaming_History_Audio_2023.json", """[
          {"master_metadata_track_name":"A","master_metadata_album_artist_name":"X","ms_played":200000},
          {"master_metadata_track_name":"A","master_metadata_album_artist_name":"X","ms_played":200000},
          {"master_metadata_track_name":"B","master_metadata_album_artist_name":"Y","ms_played":5000},
          {"master_metadata_track_name":"B","master_metadata_album_artist_name":"Y","ms_played":5000}]""")
        r.add("StreamingHistory_music_0.json", """[{"artistName":"Z","trackName":"C","msPlayed":90000},{"artistName":"Z","trackName":"C","msPlayed":90000}]""")
        val top = r.result().single()
        assertEquals("Most played on Spotify", top.name)
        assertEquals(listOf("A", "C"), top.tracks.map { it.title })
    }

    @Test fun readsZipAndSkipsOtherFiles() {
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("my_spotify_data/Spotify Account Data/Playlist1.json")); z.write(playlistJson.toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("my_spotify_data/Spotify Account Data/SearchQueries.json")); z.write("[1,2]".toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("my_spotify_data/ReadMeFirst.pdf")); z.write(byteArrayOf(1, 2)); z.closeEntry()
            }
        }.toByteArray()
        val r = SpotifyParse.ExportReader()
        SpotifyParse.readZip(ByteArrayInputStream(bytes), r)
        assertEquals(1, r.filesRead)
        assertEquals("Gym", r.result().single().name)
    }

    @Test fun textLines() {
        assertEquals(listOf(SpotifyParse.Track("Tamally Maak", "Amr Diab"), SpotifyParse.Track("Stand by Me", "")),
            SpotifyParse.linesToTracks(listOf("Amr Diab - Tamally Maak", "Stand by Me")))
    }

    // -------------------------------------------------------------- matching

    private fun r(title: String, artist: String, dur: Int = 0, vid: String = title) = SearchResult(vid, title, artist, durationSec = dur)

    @Test fun picksOfficialOverLiveAndRemix() {
        val cands = listOf(
            r("Amr Diab - Tamally Maak (Live)", "Amr Diab", 300),
            r("Tamally Maak Remix 2024", "DJ Someone", 250),
            r("Amr Diab - Tamally Maak | عمرو دياب - تملي معاك", "Amr Diab", 246),
        )
        val p = TrackMatch.best("Tamally Maak", "Amr Diab", 245, cands)
        assertEquals(TrackMatch.Confidence.SURE, p.confidence)
        assertEquals(cands[2], p.result)
    }

    @Test fun lengthBreaksTies() {
        val cands = listOf(r("Hamaki - Habibi (1 Hour)", "Hamaki", 3600), r("Habibi", "Hamaki - Topic", 181))
        assertEquals(cands[1], TrackMatch.best("Habibi", "Hamaki", 180, cands).result)
    }

    @Test fun wrongSongIsNotPicked() {
        val cands = listOf(r("Something Else Entirely", "Other Singer", 200))
        val p = TrackMatch.best("Leilet Omr", "Elissa", 210, cands)
        assertEquals(TrackMatch.Confidence.NONE, p.confidence)
        assertNull(p.result)
    }

    @Test fun liveIsFineWhenAskedFor() {
        val cands = listOf(r("Adele - Hello", "Adele", 295), r("Adele - Hello (Live at the BBC)", "Adele", 300))
        assertEquals(cands[1], TrackMatch.best("Hello (Live at the BBC)", "Adele", 300, cands).result)
    }

    @Test fun channelUploadCountsAsTheSinger() {
        val cands = listOf(r("Elissa - Aaks Elli Shayfenha اليسا - عكس اللي شايفينها", "Rotana", 0))
        val p = TrackMatch.best("Aaks Elli Shayfenha", "Elissa", 230, cands)
        assertNotNull(p.result)
        assertTrue(p.confidence != TrackMatch.Confidence.NONE)
    }
}
