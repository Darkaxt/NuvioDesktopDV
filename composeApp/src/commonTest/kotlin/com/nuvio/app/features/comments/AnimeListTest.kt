package com.nuvio.app.features.comments

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimeListTest {
    private val list = animeListOf(AnimeListFixture.ALL)

    private fun anilist(id: MediaExternalId) = list.find(id).map { it.anilist }

    private fun selected(id: MediaExternalId, isMovie: Boolean, known: KnownIds = KnownIds()) =
        AnimeIdResolver.selectEntries(list.find(id), isMovie, id, known)

    @Test
    fun everyNumberFindsItsEntriesWithAllTheirFields() {
        assertEquals(
            AnimeEntry(
                anilist = 182255,
                myanimelist = 59978,
                kitsu = 49240,
                kind = AnimeKind.TV,
                tvdbSeason = 2,
                tmdbSeason = 1,
                tmdbSeries = listOf(209867),
                imdb = listOf("tt22248376"),
            ),
            list.find(MediaExternalId.Kitsu(49240)).single(),
        )
        assertEquals(listOf<Int?>(182255), anilist(MediaExternalId.MyAnimeList(59978)))
        assertEquals(listOf<Int?>(182255), anilist(MediaExternalId.AniList(182255)))
        assertEquals(listOf<Int?>(154587, 182255, 209939), anilist(MediaExternalId.Imdb("tt22248376")))
        // Without an IMDb and a TMDB number.
        assertEquals(listOf<Int?>(403), anilist(MediaExternalId.Kitsu(370)))
        // Leading zeros of an IMDb number come back.
        assertEquals(listOf("tt0213338"), list.find(MediaExternalId.AniList(1)).single().imdb)
        // One service's number is never found as another's.
        assertTrue(list.find(MediaExternalId.AniList(59978)).isEmpty())
        assertTrue(list.find(MediaExternalId.Tmdb(22248376)).isEmpty())
    }

    @Test
    fun unknownAndImpossibleNumbersFindNothing() {
        for (id in listOf(
            MediaExternalId.Imdb("tt0133093"),
            MediaExternalId.Imdb("tt"),
            MediaExternalId.Imdb("ttabcdefg"),
            MediaExternalId.Imdb("tt99999999999999"),
            MediaExternalId.Tmdb(603),
            MediaExternalId.Kitsu(0),
            MediaExternalId.AniList(-5),
        )) assertTrue(list.find(id).isEmpty(), "$id")
    }

    @Test
    fun seasonsOfOneSeriesAreFoundInOrderWithoutItsFilmAndSpecial() {
        val expected = listOf<Int?>(16498, 20958, 99147, 104578, 110277, 131681, 18397)
        assertEquals(expected, selected(MediaExternalId.Tmdb(1429), isMovie = false).map { it.anilist })
        assertEquals(expected, selected(MediaExternalId.Imdb("tt2560140"), isMovie = false).map { it.anilist })
        // TMDB's film 1429 is another title, also when the entry is called a film.
        assertTrue(selected(MediaExternalId.Tmdb(1429), isMovie = true).isEmpty())
        // By its own IMDb number the film among the specials is found.
        assertEquals(listOf<Int?>(100465), selected(MediaExternalId.Imdb("tt7941892"), isMovie = true).map { it.anilist })
    }

    @Test
    fun oneTmdbNumberOfASeriesAndAFilmIsToldApart() {
        assertEquals(listOf<Int?>(18153), selected(MediaExternalId.Tmdb(61695), isMovie = false).map { it.anilist })
        assertEquals(listOf<Int?>(9940), selected(MediaExternalId.Tmdb(61695), isMovie = true).map { it.anilist })
    }

    @Test
    fun oneOfSeveralNumbersIsEnoughAndOnlyNoneContradicts() {
        for (tmdb in listOf(1172228, 1172229)) {
            assertEquals(listOf<Int?>(146609), selected(MediaExternalId.Tmdb(tmdb), isMovie = true).map { it.anilist })
        }
        val second = MediaExternalId.Imdb("tt28813376")
        assertEquals(1, selected(second, isMovie = true, KnownIds(imdb = "tt28813376", tmdb = 1172228)).size)
        assertEquals(0, selected(second, isMovie = true, KnownIds(imdb = "tt28813376", tmdb = 603)).size)
        assertEquals(0, selected(MediaExternalId.Tmdb(1172228), isMovie = true, KnownIds(imdb = "tt0133093", tmdb = 1172228)).size)
        // A series' number at TMDB says nothing about a film.
        assertEquals(1, selected(MediaExternalId.Imdb("tt7941892"), isMovie = true, KnownIds(imdb = "tt7941892", tmdb = 603)).size)
    }

    @Test
    fun seasonNumbersAreTvdbsThenTmdbs() {
        val frieren = ResolvedAnimeIds(selected(MediaExternalId.Imdb("tt22248376"), isMovie = false))
        assertEquals(
            mapOf(52991 to "Season 1", 59978 to "Season 2", 63816 to "Season 3"),
            frieren.fallbackSeasonLabelsByMalId(),
        )
        val others = ResolvedAnimeIds(
            listOf(
                AnimeEntry(myanimelist = 1, tvdbSeason = 0, tmdbSeason = 4),
                AnimeEntry(myanimelist = 2), // No season is named: its place in the row counts.
                AnimeEntry(myanimelist = 3, tvdbSeason = 0, tmdbSeason = 0), // A special is no season.
            ),
        )
        assertEquals(mapOf(1 to "Season 4", 2 to "Season 2"), others.fallbackSeasonLabelsByMalId())
    }

    @Test
    fun fieldsInAnotherFormAndBrokenEntriesDoNoHarm() {
        val list = animeListOf(
            """
            [ {"type":"TV","anilist_id":"5","mal_id":[6],"kitsu_id":null,"imdb_id":"tt0000005","themoviedb_id":{"tv":[7,8]},"new":{"a":["}"]}},
              {"anilist_id":{"x":1},"mal_id":"nothing","imdb_id":["tt0000009"]},
              {"anilist_id" 10,"mal_id":10},
              null, 12,
              {"type":"MOVIE","mal_id":13,"imdb_id":["","tt0000013"],"themoviedb_id":{"movie":14},"season":3},
              {"mal_id":15,"themoviedb_id":16},
              {"title":"a \"{[ b","anilist_id":17,"mal_id":18,"season":{"tvdb":-1,"tmdb":"2"}},
              {"anilist_id":4294967297,"mal_id":19,"kitsu_id":20} ]
            """,
        )
        assertEquals(4, list.size)
        assertEquals(
            AnimeEntry(5, 6, kind = AnimeKind.TV, tmdbSeries = listOf(7, 8), imdb = listOf("tt0000005")),
            list.find(MediaExternalId.Tmdb(8)).single(),
        )
        assertEquals(
            AnimeEntry(myanimelist = 13, kind = AnimeKind.MOVIE, tmdbFilms = listOf(14), imdb = listOf("tt0000013")),
            list.find(MediaExternalId.MyAnimeList(13)).single(),
        )
        assertEquals(AnimeEntry(17, 18, tmdbSeason = 2), list.find(MediaExternalId.AniList(17)).single())
        assertNull(list.find(MediaExternalId.Kitsu(20)).single().anilist)
        assertTrue(list.find(MediaExternalId.Tmdb(16)).isEmpty())
    }

    @Test
    fun whatIsNoCompleteListIsRefused() {
        val all = AnimeListFixture.ALL
        for (bad in listOf("", "<html>{}</html>", """{"error":1}""", all.dropLast(1), all.dropLast(40), all.take(500))) {
            assertFailsWith<IllegalStateException>(bad.take(20)) { animeListOf(bad) }
        }
        val parser = AnimeListParser().apply { all.encodeToByteArray().let { feed(it, it.size) } }
        assertFailsWith<IllegalStateException> { parser.finish(minEntries = 1000, minLinked = 0) }
        assertFailsWith<IllegalStateException> { parser.finish(minEntries = 1, minLinked = 1000) }
    }

    @Test
    fun copyComesBackAsItWasAndADamagedOneIsNone() {
        val bytes = list.toByteArray()
        val again = assertNotNull(AnimeList.fromByteArray(bytes.copyOf()))
        assertEquals(list.size, again.size)
        assertContentEquals(bytes, again.toByteArray())
        assertEquals(list.find(MediaExternalId.Tmdb(1429)), again.find(MediaExternalId.Tmdb(1429)))

        for (length in listOf(0, 3, 8, bytes.size / 2, bytes.size - 1)) assertNull(AnimeList.fromByteArray(bytes.copyOf(length)))
        assertNull(AnimeList.fromByteArray(ByteArray(bytes.size)))
        for (at in bytes.indices) {
            assertNull(AnimeList.fromByteArray(bytes.copyOf().also { it[at] = (it[at] + 1).toByte() }), "byte $at")
        }
    }
}
