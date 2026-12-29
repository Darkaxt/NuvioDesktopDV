package com.nuvio.app.features.mdblist

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tracking.TrackingExternalIds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MdbListTitleRefTest {
    @Test
    fun titlesAreNamedByImdbElseByTmdbWithFilmOrSeries() {
        assertEquals(MdbListTitleRef("imdb", "movie", "tt12"), ref("tt12", "movie"))
        assertEquals(MdbListTitleRef("imdb", "show", "tt12"), ref("imdb:tt12", "series"))
        assertEquals(MdbListTitleRef("tmdb", "movie", "5"), ref("tmdb:5", "movie"))
        assertEquals(MdbListTitleRef("tmdb", "show", "5"), ref("tmdb:5", "tv"))
        // The number that opens the title goes first, as its page knows no other one.
        assertEquals(MdbListTitleRef("tmdb", "movie", "5"), ref("tmdb:5", "movie", TrackingExternalIds(imdb = "tt12", tmdb = 5)))
        assertNull(ref("tmdb:5", "anime"))
        assertNull(ref("kitsu:5", "series"))
    }

    @Test
    fun titlesOfMediaServersUseTheNumbersTheyBring() {
        assertNull(ref("srv1:c1:tt12", "movie"))
        assertEquals(MdbListTitleRef("imdb", "movie", "tt9"), ref("srv1:c1:tt12", "movie", TrackingExternalIds(imdb = "tt9")))
        assertEquals(MdbListTitleRef("tmdb", "show", "3"), ref("kitsu:1", "series", TrackingExternalIds(tmdb = 3, kitsu = 1)))
        assertNull(ref("srv1:c1:7", "collection", TrackingExternalIds(imdb = "tt9")))
    }

    private fun ref(id: String, type: String, ids: TrackingExternalIds? = null) =
        MetaPreview(id = id, type = type, name = id, externalIds = ids).mdbListRef()
}
