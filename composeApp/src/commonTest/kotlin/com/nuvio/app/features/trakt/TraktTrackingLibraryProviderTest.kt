package com.nuvio.app.features.trakt

import com.nuvio.app.features.tracking.TrackingRefreshIntent
import kotlin.test.Test
import kotlin.test.assertEquals

class TraktTrackingLibraryProviderTest {
    @Test
    fun `connection events preserve forced Trakt refreshes`() {
        assertEquals(
            TrackingRefreshIntent.INVALIDATED,
            TraktTrackingLibraryProvider.connectionRefreshIntent,
        )
    }

    @Test
    fun `default toggle changes only watchlist membership`() {
        val membership = mapOf(
            "trakt:watchlist" to false,
            "trakt:list:42" to true,
        )

        val added = toggledTraktWatchlistMembership(membership, "trakt:watchlist")
        val removed = toggledTraktWatchlistMembership(added, "trakt:watchlist")

        assertEquals(mapOf("trakt:watchlist" to true), added)
        assertEquals(mapOf("trakt:watchlist" to false), removed)
    }
}
