package com.nuvio.app.features.rpdb

import com.nuvio.app.features.home.PosterShape
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RpdbImdbIdsTest {
    private val redRiver = RpdbTmdbTitle(314054, "series")

    @Test
    fun aTmdbTitleIsAskedForWithItsImdbNumber() = runTest {
        var lookups = 0
        val ids = RpdbImdbIds(backgroundScope, testTimeSource) { title ->
            lookups++
            if (title == redRiver) "tt41278592" else null
        }
        assertEquals(redRiver, RpdbPosterResolver.tmdbTitle("tmdb:314054", "tv"))
        assertNull(ids.known(redRiver))

        val id = ids.find(redRiver)
        ids.find(redRiver)

        assertEquals("tt41278592", ids.known(redRiver)?.imdbId)
        assertEquals(1, lookups)
        assertEquals(
            "https://api.ratingposterdb.com/t0-free-rpdb/imdb/poster-default/tt41278592.jpg",
            RpdbPosterResolver.resolve(id!!, "tv", PosterShape.Poster, "source.jpg", RpdbSettings(enabled = true)).primaryUrl,
        )
    }

    @Test
    fun aHangingRequestHoldsNoCardBackForMoreThanThreeSeconds() = runTest {
        val ids = RpdbImdbIds(backgroundScope, testTimeSource) {
            // Like a blocked HTTP call, which ignores cancellation.
            withContext(NonCancellable) { delay(60_000) }
            "tt41278592"
        }
        // More cards than requests at once: the ones that wait for their turn give up in time too.
        val found = (1..20).map { async { ids.find(RpdbTmdbTitle(it, "series")) } }.awaitAll()

        assertTrue(found.all { it == null })
        assertEquals(3_000, currentTime)

        // Coming back does not wait again, and an answer that arrives late is still used.
        assertNull(ids.find(RpdbTmdbTitle(1, "series")))
        assertEquals(3_000, currentTime)
        advanceTimeBy(60_000)
        assertEquals("tt41278592", ids.find(RpdbTmdbTitle(1, "series")))
        assertNull(ids.find(RpdbTmdbTitle(20, "series")))
    }

    @Test
    fun aFailedSecondRequestDoesNotReplaceAKnownNumber() = runTest {
        var lookups = 0
        val ids = RpdbImdbIds(backgroundScope, testTimeSource) {
            lookups++
            if (lookups == 1) {
                delay(10)
                "tt41278592"
            } else {
                delay(20)
                error("offline")
            }
        }
        val found = (1..2).map { async { ids.find(redRiver) } }.awaitAll()

        assertEquals(2, lookups)
        assertEquals(listOf<String?>("tt41278592", "tt41278592"), found)
        assertEquals("tt41278592", ids.known(redRiver)?.imdbId)
    }

    @Test
    fun aTitleWithoutANumberIsAskedForAgainOnlyAfterAWhile() = runTest {
        var lookups = 0
        val ids = RpdbImdbIds(backgroundScope, testTimeSource) {
            lookups++
            if (lookups == 1) error("offline") else "tt41278592"
        }
        assertNull(ids.find(redRiver))
        assertNull(ids.find(redRiver))
        assertEquals(1, lookups)

        advanceTimeBy(5 * 60_000 + 1)
        assertEquals("tt41278592", ids.find(redRiver))
    }

    @Test
    fun onlyTmdbMoviesAndSeriesNeedALookup() {
        assertNull(RpdbPosterResolver.tmdbTitle("tt0133093", "movie"))
        assertNull(RpdbPosterResolver.tmdbTitle("kitsu:1", "series"))
        assertNull(RpdbPosterResolver.tmdbTitle("tmdb:1", "channel"))
    }
}
