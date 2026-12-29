package com.nuvio.app.core.poster

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A rating service is recognised by the host of an address, however it is written, and by nothing else in it. */
class RatingAddressTvAuditTest {
    @Test
    fun hostCountsInAnyCase() {
        for (address in listOf(
            "https://API.RatingPosterDB.com/Key/imdb/poster-default/tt0137523.jpg",
            "HTTPS://BTTTR.CC/poster/imdb/poster-default/{imdb_id}.jpg",
            "https://aioratings.com:443/{shape}/{imdb_id}.jpg",
            "https://user:word@api.top-posters.com?id={imdb_id}",
            "https://{shape}.top-posters.com/{imdb_id|tmdb_id}.jpg",
        )) {
            assertTrue(CustomPosterUrlResolver.isRatingPosterUrl(address), address)
        }
    }

    @Test
    fun serviceNameElsewhereInTheAddressDoesNotCount() {
        for (address in listOf(
            "https://images.example/ratingposterdb.com/tt0137523.jpg",
            "https://images.example/tt0137523.jpg?from=btttr.cc",
            "https://images.example/tt0137523.jpg#aioratings.com",
            "https://notratingposterdb.com/tt0137523.jpg",
            "https://ratingposterdb.com.images.example/tt0137523.jpg",
            "https://btttr.cc@images.example/tt0137523.jpg",
        )) {
            assertFalse(CustomPosterUrlResolver.isRatingPosterUrl(address), address)
        }
    }

    @Test
    fun patternWithACapitalisedHostStillTriesTheOtherNumber() {
        assertEquals(
            "https://API.RatingPosterDB.com/MyKey/tmdb/poster-default/series-1396.jpg",
            CustomPosterUrlResolver.resolve(
                "https://API.RatingPosterDB.com/MyKey/imdb/poster-default/{imdb_id}.jpg",
                CustomPosterUrlResolver.ContentIds(id = "tmdb:1396", tmdbId = "1396"),
                "series",
                "poster",
            ),
        )
    }
}
