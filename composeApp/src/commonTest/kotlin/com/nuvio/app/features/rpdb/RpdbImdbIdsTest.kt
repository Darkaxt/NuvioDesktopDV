package com.nuvio.app.features.rpdb

import com.nuvio.app.features.home.PosterShape
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RpdbImdbIdsTest {
    private val redRiver = RpdbTmdbTitle(314054, "series")

    @Test
    fun aTmdbTitleIsAskedForWithItsImdbNumber() = runTest {
        var lookups = 0
        val ids = RpdbImdbIds { title ->
            lookups++
            if (title == redRiver) "tt41278592" else null
        }
        assertEquals(redRiver, RpdbPosterResolver.tmdbTitle("tmdb:314054", "tv"))
        assertNull(ids.cached(redRiver))

        val id = ids.find(redRiver)
        ids.find(redRiver)

        assertEquals("tt41278592", ids.cached(redRiver))
        assertEquals(1, lookups)
        assertEquals(
            "https://api.ratingposterdb.com/t0-free-rpdb/imdb/poster-default/tt41278592.jpg",
            RpdbPosterResolver.resolve(id!!, "tv", PosterShape.Poster, "source.jpg", RpdbSettings(enabled = true)).primaryUrl,
        )
    }

    @Test
    fun aLookupWithoutAnAnswerEndsAndIsTriedAgain() = runTest {
        var answers = false
        val ids = RpdbImdbIds { if (answers) "tt41278592" else awaitCancellation() }
        assertNull(ids.find(redRiver))
        answers = true
        assertEquals("tt41278592", ids.find(redRiver))
    }

    @Test
    fun onlyTmdbMoviesAndSeriesNeedALookup() {
        assertNull(RpdbPosterResolver.tmdbTitle("tt0133093", "movie"))
        assertNull(RpdbPosterResolver.tmdbTitle("kitsu:1", "series"))
        assertNull(RpdbPosterResolver.tmdbTitle("tmdb:1", "channel"))
    }
}
