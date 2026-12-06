package com.ahmedsoliman.asmusic.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DupMatchTest {

    @After fun resetAliases() { DupMatch.aliases = { emptyList() } }

    private fun item(title: String, artist: String, vid: String? = null, dur: Int = 0, id: String = title) =
        DupMatch.Item(id, title, artist, vid, dur)

    private fun same(a: DupMatch.Item, b: DupMatch.Item) =
        assertNotNull("expected a match:\n  $a\n  $b", DupMatch.compare(a, b))

    private fun different(a: DupMatch.Item, b: DupMatch.Item) =
        assertNull("expected NO match:\n  $a\n  $b", DupMatch.compare(a, b))

    // ------------------------------------------------------------- normalize

    @Test fun normalizeFoldsArabicVariantsAndDiacritics() {
        assertEquals(DupMatch.normalize("آمال ماهر"), DupMatch.normalize("امال ماهر"))
        assertEquals(DupMatch.normalize("أنا"), DupMatch.normalize("انا"))
        assertEquals(DupMatch.normalize("حبيبتى"), DupMatch.normalize("حبيبتي"))
        assertEquals(DupMatch.normalize("سهرة"), DupMatch.normalize("سهره"))
        assertEquals("حبيبي", DupMatch.normalize("حَبِيبِي"))
        assertEquals("ana", DupMatch.normalize("ÁNA"))
        assertEquals("cafe del mar", DupMatch.normalize("  Café   del-Mar!! "))
        assertEquals("2024", DupMatch.normalize("٢٠٢٤"))
        assertEquals("ياحبيبي", DupMatch.normalize("يـاحـبـيـبـي"))
    }

    // ------------------------------------------------------- tier 1: source id

    @Test fun sameVideoIdAlwaysMatches() {
        val hit = DupMatch.compare(item("Totally different", "X", vid = "abc123"), item("Other", "Y", vid = "abc123"))
        assertEquals(DupMatch.Why.SOURCE_ID, hit?.why)
    }

    @Test fun sourceIdBeatsDurationVeto() {
        same(item("A", "B", vid = "v1", dur = 100), item("A", "B", vid = "v1", dur = 300))
    }

    // -------------------------------------------------- tier 2: cleaned names

    @Test fun junkWordsAndBracketsAreIgnored() {
        same(item("Habibi (Official Music Video) [4K]", "Amr Diab"), item("Habibi", "Amr Diab"))
        same(item("Habibi | Lyrics", "Amr Diab"), item("habibi", "amr diab"))
        same(item("تملي معاك - فيديو كليب", "عمرو دياب"), item("تملي معاك", "عمرو دياب"))
        same(item("تملى معاك (بالكلمات) HD", "عمرو دياب"), item("تملي معاك", "عمرو دياب"))
        same(item("Tamally Maak 🎶🔥", "Amr Diab"), item("Tamally Maak", "Amr Diab"))
    }

    @Test fun featuringIsIgnored() {
        same(item("Bel Bont El Areed feat. Ahmed Saad", "Wegz"), item("Bel Bont El Areed", "Wegz"))
        same(item("Bel Bont El Areed (ft. Ahmed Saad)", "Wegz"), item("Bel Bont El Areed", "Wegz"))
    }

    @Test fun artistDashTitleInsideTheTitle() {
        // a YouTube search result whose "artist" is the uploading channel
        same(item("Tamer Ashour - Habbek Rezk (Official Video)", "Rotana Music"), item("Habbek Rezk", "Tamer Ashour"))
        same(item("Amr Diab - Tamally Maak | عمرو دياب - تملي معاك", "Amr Diab"), item("Tamally Maak", "Amr Diab"))
    }

    @Test fun singerNamedInTitleWhenArtistFieldIsAnUploader() {
        same(item("Amr Diab - Tamally Maak (Official Video)", "Hamada Uploads"), item("Tamally Maak", "Amr Diab"))
    }

    @Test fun artistTopicAndVevoAreCleaned() {
        same(item("Ya Ana Ya La", "Elissa - Topic"), item("Ya Ana Ya La", "Elissa"))
        same(item("Ya Ana Ya La", "ElissaVEVO"), item("Ya Ana Ya La", "Elissa"))
    }

    @Test fun caseSpacingAndPunctuation() {
        same(item("ya   ANA,  ya la!", "elissa"), item("Ya Ana Ya La", "Elissa"))
    }

    @Test fun genericArtistStillMatchesOnTitle() {
        same(item("Ana Albi Dalili", "AS Music"), item("Ana Albi Dalili", "Leila Mourad"))
        same(item("Ana Albi Dalili", ""), item("Ana Albi Dalili", "Leila Mourad"))
    }

    @Test fun differentArtistsSameShortTitleAreDifferentSongs() {
        different(item("Habibi", "Amr Diab"), item("Habibi", "Ragheb Alama"))
        different(item("Ya Leil", "Sherine"), item("Ya Leil", "Saber Rebai"))
    }

    @Test fun oneWordTitleWithNoArtistIsTooThin() {
        different(item("Leh", ""), item("Leh", "AS Music"))
    }

    // ----------------------------------------------------- versions / length

    @Test fun remixLiveCoverAreNotTheOriginal() {
        different(item("Habibi (Remix)", "Amr Diab"), item("Habibi", "Amr Diab"))
        different(item("Habibi - Live", "Amr Diab"), item("Habibi", "Amr Diab"))
        different(item("Habibi (Cover)", "Amr Diab"), item("Habibi", "Amr Diab"))
        different(item("حبيبي ريمكس", "عمرو دياب"), item("حبيبي", "عمرو دياب"))
        different(item("Habibi slowed + reverb", "Amr Diab"), item("Habibi", "Amr Diab"))
        same(item("Habibi (Remix)", "Amr Diab"), item("Habibi [REMIX] Official", "Amr Diab"))
    }

    @Test fun clearlyDifferentLengthsVetoNameMatches() {
        different(item("Enta Omri", "Om Kalthoum", dur = 3600), item("Enta Omri", "Om Kalthoum", dur = 240))
        same(item("Enta Omri", "Om Kalthoum", dur = 3600), item("Enta Omri", "Om Kalthoum", dur = 3590))
        same(item("Enta Omri", "Om Kalthoum", dur = 0), item("Enta Omri", "Om Kalthoum", dur = 240))
    }

    // ----------------------------------------------------- tier 3: fuzzy

    @Test fun smallSpellingDifferencesMatch() {
        same(item("Tamally Maak", "Amr Diab"), item("Tamaly Maak", "Amr Diab"))
        same(item("Habibi Ya Nour El Ein", "Amr Diab"), item("Habibi Ya Nour El Ain", "Amr Diab"))
        same(item("Nour El Ein", "Amr Diab"), item("Nour El Ein", "Amr Dyab"))
    }

    @Test fun differentNumbersAreDifferentSongs() {
        different(item("Song number 1", "Tamer Ashour"), item("Song number 2", "Tamer Ashour"))
        different(item("Ya Leila Part 1", "Amr Diab"), item("Ya Leila Part 2", "Amr Diab"))
        same(item("Ya Leila Part 2 (Official Video)", "Amr Diab"), item("Ya Leila Part 2", "Amr Diab"))
    }

    @Test fun differentSongsBySameArtistDoNotMatch() {
        different(item("Tamally Maak", "Amr Diab"), item("Nour El Ein", "Amr Diab"))
        different(item("Ya Habibi", "Amr Diab"), item("Ya Habibi Ya Albi Ya Rouhi Ya Omri", "Amr Diab"))
        different(item("El Leila", "Amr Diab"), item("El Leila Di", "Amr Diab").copy(durationSec = 0))
    }

    // --------------------------------------------- artists in two scripts

    @Test fun aliasDictionaryLinksArabicAndEnglishArtists() {
        DupMatch.aliases = { name ->
            if (DupMatch.normalize(name) in setOf("amr diab", "عمرو دياب")) listOf("Amr Diab", "عمرو دياب") else emptyList()
        }
        same(item("Tamally Maak", "عمرو دياب", id = "x1"), item("Tamally Maak", "Amr Diab", id = "x2"))
    }

    @Test fun crossScriptTitleWithMatchingArtist() {
        same(item("Habbek Rezk", "Tamer Ashour"), item("حبك رزق", "تامر عاشور"))
        same(item("Habibty", "Ahmed Saad"), item("حبيبتي", "أحمد سعد"))
    }

    @Test fun crossScriptNeedsTheArtist() {
        different(item("Habbek Rezk", "Tamer Ashour"), item("حبك رزق", "محمد منير"))
    }

    // ---------------------------------------------------------- index

    @Test fun indexFindsTheRightSongInALibrary() {
        val lib = DupMatch.Index(listOf(
            item("Tamally Maak", "Amr Diab", id = "1"),
            item("Nour El Ein", "Amr Diab", id = "2"),
            item("حبك رزق", "تامر عاشور", id = "3"),
            item("Ana Albi Dalili", "Leila Mourad", id = "4", vid = "yt4")
        ))
        assertEquals("1", lib.find(item("Amr Diab - Tamally Maak (Official Video)", "Amr Diab", id = ""))?.item?.id)
        assertEquals("3", lib.find(item("Habbek Rezk", "Tamer Ashour", id = ""))?.item?.id)
        assertEquals("4", lib.find(item("whatever", "whoever", vid = "yt4", id = ""))?.item?.id)
        assertNull(lib.find(item("Lessa Fakir", "Amr Diab", id = "")))
        assertNull(lib.find(item("Tamally Maak (Remix)", "Amr Diab", id = "")))
    }

    @Test fun indexIsFastEnoughForABigLibrary() {
        val songs = (0 until 3000).map { item("Song number $it title", "Artist ${it % 50}", id = "s$it") }
        val idx = DupMatch.Index(songs)
        val t0 = System.nanoTime()
        repeat(50) { idx.find(item("Song number ${it * 7} title (Official Video)", "Artist ${(it * 7) % 50}", id = "")) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        org.junit.Assert.assertTrue("50 lookups took $ms ms", ms < 4000)
    }

    @Test fun skeletonIsSharedAcrossScripts() {
        assertEquals(DupMatch.skeleton(DupMatch.normalize("تامر عاشور")), DupMatch.skeleton(DupMatch.normalize("Tamer Ashour")))
        assertEquals(DupMatch.skeleton(DupMatch.normalize("حبك رزق")), DupMatch.skeleton(DupMatch.normalize("Habbek Rezk")))
        assertEquals(DupMatch.skeleton(DupMatch.normalize("الحب")), DupMatch.skeleton(DupMatch.normalize("El Hob")))
    }
}
