package com.nuvio.app.features.comments

import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Faults the TV's audit found in the number lookup, which all three apps share. */
class AnimeIdTvAuditTest {
    private val realRequest = AnimeIdResolver.request
    private val realClock = AnimeIdResolver.nowMs
    private val asked = mutableListOf<String>()
    private var now = 0L
    private var answer: (String) -> RawHttpResponse = { response(200, "[]") }

    @BeforeTest
    fun watchTheLookup() = runTest {
        AnimeIdResolver.clearCache()
        AnimeIdResolver.nowMs = { now }
        AnimeIdResolver.request = { url -> asked += url; answer(url) }
    }

    @AfterTest
    fun restore() = runTest {
        AnimeIdResolver.request = realRequest
        AnimeIdResolver.nowMs = realClock
        AnimeIdResolver.clearCache()
    }

    private fun meta(id: String, type: String = "anime", imdbId: String? = null) =
        MetaDetails(id = id, type = type, name = "Test Title", imdbId = imdbId)

    private fun response(status: Int, body: String = "", headers: Map<String, String> = emptyMap()) =
        RawHttpResponse(status = status, statusText = "", url = "", body = body, headers = headers)

    private fun review(id: Long, source: CommentSource) =
        TraktCommentReview(id = id, authorDisplayName = "U$id", comment = "text $id", source = source)

    private fun repository(askedTrakt: MutableList<MetaDetails>) = CommentsRepositoryImpl(
        isTraktConnected = { true },
        activeProfileId = { 1 },
        fetchTrakt = { meta, page, _ ->
            askedTrakt += meta
            TraktCommentsPage(listOf(review(1, CommentSource.TRAKT)), page, 1, 1)
        },
        fetchAniList = { _, _ -> SourceReviewsPage(listOf(review(2, CommentSource.ANILIST))) },
        fetchMyAnimeList = { _, _, _ -> MalFetchResult(emptyList()) },
        nowMs = { now },
    )

    @Test
    fun numberWithoutAServiceIsNotSentToTmdbOrTrakt() = runTest {
        val trakt = mutableListOf<MetaDetails>()
        assertTrue(repository(trakt).getCommentsPage(meta("1429")).items.isEmpty())
        assertTrue(asked.isEmpty(), "asked: $asked")
        assertTrue(trakt.isEmpty())
    }

    @Test
    fun numberWithoutAServiceLeavesTheImdbNumberUsable() = runTest {
        val trakt = mutableListOf<MetaDetails>()
        repository(trakt).getCommentsPage(meta("1429", imdbId = "tt2560140"))
        assertEquals(listOf("https://arm.haglund.dev/api/v2/imdb?id=tt2560140"), asked)
        assertEquals(listOf("tt2560140"), trakt.map { it.imdbId })
    }

    @Test
    fun tmdbNumberAndTitlesThatAreNoAnimeStayAsTheyWere() = runTest {
        val trakt = mutableListOf<MetaDetails>()
        repository(trakt).getCommentsPage(meta("tmdb:1429"))
        assertEquals(listOf("https://arm.haglund.dev/api/v2/themoviedb?id=1429"), asked)
        repository(trakt).getCommentsPage(meta("603", type = "movie"))
        assertEquals(listOf("tmdb:1429", "603"), trakt.map { it.id })
        assertEquals(1, asked.size)
    }

    @Test
    fun refusedLookupIsNotRepeatedForTheTimeItNames() = runTest {
        answer = { response(200, """{"anilist":16498,"kitsu":7442}""") }
        AnimeIdResolver.resolve(meta("kitsu:7442"))
        asked.clear()

        answer = { response(429, headers = mapOf("retry-after" to "120")) }
        val refusal = assertFailsWith<RateLimitedException> { AnimeIdResolver.resolve(meta("tmdb:1429", imdbId = "tt2560140")) }
        assertEquals(120L, refusal.retryAfterSeconds)
        assertEquals(1, asked.size, "asked: $asked")

        now = 119_000L
        assertFailsWith<RateLimitedException> { AnimeIdResolver.resolve(meta("tt0388629")) }
        assertEquals(1, asked.size)
        // What is known already goes on.
        assertEquals(listOf(16498), AnimeIdResolver.resolve(meta("kitsu:7442")).anilistIds)
        assertEquals(listOf(5), AnimeIdResolver.resolve(meta("mal:5")).malIds)
        assertEquals(1, asked.size)

        now = 120_000L
        answer = { response(200, "[]") }
        assertTrue(AnimeIdResolver.resolve(meta("tt0388629")).isEmpty)
        assertEquals(2, asked.size)
    }

    @Test
    fun refusalWithoutATimeHoldsForOneMinute() = runTest {
        answer = { response(429) }
        assertFailsWith<RateLimitedException> { AnimeIdResolver.resolve(meta("tt0388629")) }
        now = 59_999L
        assertFailsWith<RateLimitedException> { AnimeIdResolver.resolve(meta("tt0388630")) }
        assertEquals(1, asked.size)
        now = 60_000L
        assertFailsWith<RateLimitedException> { AnimeIdResolver.resolve(meta("tt0388630")) }
        assertEquals(2, asked.size)
    }

    @Test
    fun refusedLookupDoesNotStopTheReviewServices() = runTest {
        answer = { response(429, headers = mapOf("retry-after" to "120")) }
        assertIs<RateLimitedException>(AnimeIdResolver.resolve(meta("anilist:16498")).lookupError)
        val trakt = mutableListOf<MetaDetails>()
        val page = repository(trakt).getCommentsPage(meta("anilist:21", imdbId = "tt0388629"))
        assertEquals(listOf(1L, 2L), page.items.map { it.id })
        assertEquals(1, asked.size)
    }
}
