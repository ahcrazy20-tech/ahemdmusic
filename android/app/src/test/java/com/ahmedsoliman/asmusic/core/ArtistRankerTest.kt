package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistRankerTest {

    private fun seeds(vararg n: Pair<String, Double>) = n.map { ArtistRanker.Seed(it.first, it.second) }
    private fun e(from: String, to: String, src: String = "Deezer", pos: Int = 0, hop: Int = 1, pic: String? = null) =
        ArtistRanker.Edge(from, to, pic, src, pos, hop)

    // ---------------------------------------------------------- dictionary

    @Test fun arabicAndEnglishSpellingsAreOneSinger() {
        val a = ArabArtists.find("محمد حماقي")
        assertNotNull(a)
        assertEquals(a, ArabArtists.find("Mohamed Hamaki"))
        assertEquals(a, ArabArtists.find("Hamaki"))
        assertEquals(a, ArabArtists.find("Mohamed Hamaki - Topic"))
        assertEquals(ArabArtists.find("Tamer Ashour"), ArabArtists.find("تامر عاشور"))
        assertEquals(ArabArtists.Region.EG, ArabArtists.find("عمرو دياب")!!.region)
    }

    @Test fun unknownNamesAreNotGuessed() {
        assertNull(ArabArtists.find("Taylor Swift"))
        assertNull(ArabArtists.find("DJ Khaled"))
        assertNull(ArabArtists.find(""))
    }

    @Test fun neighboursShareRegionAndStyleFirst() {
        val ashour = ArabArtists.find("Tamer Ashour")!!
        val n = ArabArtists.neighbours(ashour)
        assertTrue(n.size >= 20)
        assertFalse(n.contains(ashour))
        assertEquals(ArabArtists.Region.EG, n.first().region)
        assertTrue(n.any { it.en == "Mohamed Hamaki" })
        // a rapper is not "like" a pop singer
        assertFalse(n.any { it.en == "Wegz" })
    }

    @Test fun dictionaryParsesEveryLine() {
        assertTrue(ArabArtists.all.size > 120)
        assertTrue(ArabArtists.all.all { it.en.isNotBlank() && it.ar.isNotBlank() && it.tags.isNotEmpty() })
    }

    // -------------------------------------------------------------- ranking

    @Test fun agreementAcrossSeedsAndSourcesRanksHigher() {
        val r = ArtistRanker.rank(
            seeds("Tamer Ashour" to 10.0, "Amr Diab" to 8.0),
            listOf(
                e("Tamer Ashour", "Ahmed Saad", pos = 0),
                e("Amr Diab", "Ahmed Saad", pos = 2),
                e("Tamer Ashour", "Ahmed Saad", src = "Last.fm", pos = 1),
                e("Tamer Ashour", "Ramy Sabry", pos = 1)
            ),
            exclude = emptySet()
        )
        assertEquals(listOf("Ahmed Saad", "Ramy Sabry"), r.map { it.name })
        assertEquals(setOf("Deezer", "Last.fm"), r[0].sources)
        assertEquals(listOf("Tamer Ashour", "Amr Diab"), r[0].because)
        assertEquals("Because you play Tamer Ashour & Amr Diab", ArtistRanker.reason(r[0]))
    }

    @Test fun arabicAndEnglishSuggestionsMerge() {
        val r = ArtistRanker.rank(
            seeds("Amr Diab" to 1.0),
            listOf(e("Amr Diab", "Mohamed Hamaki", pic = "http://p"), e("Amr Diab", "محمد حماقي", src = "AI")),
            exclude = emptySet()
        )
        assertEquals(1, r.size)
        assertEquals("http://p", r[0].picture)
        assertEquals("محمد حماقي", r[0].alt)
        assertEquals(ArabArtists.Region.EG, r[0].region)
    }

    @Test fun libraryArtistsInEitherScriptAreExcluded() {
        val exclude = ArtistRanker.keysOf("حماقي")
        val r = ArtistRanker.rank(
            seeds("Amr Diab" to 1.0),
            listOf(e("Amr Diab", "Mohamed Hamaki"), e("Amr Diab", "Sherine"), e("Amr Diab", "Amr Diab")),
            exclude = exclude
        )
        assertEquals(listOf("Sherine"), r.map { it.name })
    }

    @Test fun aliasesFromTheCatalogueAlsoExclude() {
        val aliases: (String) -> Collection<String> = { if (it == "Someone Unknown") listOf("سمسم المجهول") else emptyList() }
        val exclude = ArtistRanker.keysOf("سمسم المجهول")
        val r = ArtistRanker.rank(seeds("Amr Diab" to 1.0), listOf(e("Amr Diab", "Someone Unknown")), exclude, aliases)
        assertTrue(r.isEmpty())
    }

    @Test fun hopTwoReachesFurtherButWeighsLess() {
        val r = ArtistRanker.rank(
            seeds("Tamer Ashour" to 1.0),
            listOf(
                e("Tamer Ashour", "Ahmed Saad"),
                e("Ahmed Saad", "Bahaa Sultan", hop = 2),
                e("Bahaa Sultan", "Hamada Helal", hop = 3),
                e("Nobody We Know", "Ignored", hop = 2)
            ),
            exclude = emptySet()
        )
        assertEquals(listOf("Ahmed Saad", "Bahaa Sultan", "Hamada Helal"), r.map { it.name })
        assertEquals("Ahmed Saad", r[1].via)
        assertEquals(listOf("Tamer Ashour"), r[1].because)
        assertEquals("Like Ahmed Saad · fans of Tamer Ashour", ArtistRanker.reason(r[1]))
        assertTrue(r[0].score > r[1].score && r[1].score > r[2].score)
    }

    @Test fun positionInASourceListMatters() {
        val r = ArtistRanker.rank(
            seeds("Amr Diab" to 1.0),
            listOf(e("Amr Diab", "Late Pick", pos = 20), e("Amr Diab", "Early Pick", pos = 0)),
            exclude = emptySet()
        )
        assertEquals("Early Pick", r[0].name)
    }

    @Test fun filtersUseRegionStyleAndScript() {
        val r = ArtistRanker.rank(
            seeds("Amr Diab" to 1.0, "Coldplay" to 1.0),
            listOf(
                e("Amr Diab", "Nancy Ajram"), e("Amr Diab", "Hassan Shakosh"), e("Amr Diab", "Umm Kulthum"),
                e("Amr Diab", "Some New Egyptian Name"), e("Coldplay", "Keane")
            ),
            exclude = emptySet()
        )
        fun f(id: String) = r.filter(ArtistRanker.FILTERS.first { it.id == id }.test).map { it.name }.toSet()
        assertEquals(setOf("Nancy Ajram"), f("lev"))
        assertEquals(setOf("Hassan Shakosh"), f("mahraganat"))
        assertEquals(setOf("Umm Kulthum"), f("classic"))
        assertEquals(setOf("Keane"), f("intl"))
        // unknown name reached from an Arabic singer counts as Arabic
        assertTrue("Some New Egyptian Name" in f("ar"))
        assertEquals(r.size, f("all").size)
    }

    @Test fun seedsNeverSuggestThemselves() {
        val r = ArtistRanker.rank(
            seeds("عمرو دياب" to 1.0, "Tamer Hosny" to 1.0),
            listOf(e("Tamer Hosny", "Amr Diab"), e("عمرو دياب", "Tamer Hosni")),
            exclude = emptySet()
        )
        assertTrue(r.isEmpty())
    }
}
