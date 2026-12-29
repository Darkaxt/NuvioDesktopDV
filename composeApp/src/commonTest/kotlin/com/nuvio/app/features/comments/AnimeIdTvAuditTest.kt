package com.nuvio.app.features.comments

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Faults the TV's audit found in the number lookup, which all three apps share. */
class AnimeIdTvAuditTest {
    private val realList = AnimeIdResolver.list
    private val platform = FakeAnimeListPlatform()
    private val aniListAsked = mutableListOf<List<Int>>()

    @BeforeTest
    fun useTheList() {
        AnimeIdResolver.list = platform.store()
    }

    @AfterTest
    fun restore() {
        AnimeIdResolver.list = realList
    }

    private fun meta(id: String, type: String = "anime", imdbId: String? = null) =
        MetaDetails(id = id, type = type, name = "Test Title", imdbId = imdbId)

    private fun review(id: Long, source: CommentSource) =
        TraktCommentReview(id = id, authorDisplayName = "U$id", comment = "text $id", source = source)

    private fun repository(askedTrakt: MutableList<MetaDetails>) = CommentsRepositoryImpl(
        isTraktConnected = { true },
        activeProfileId = { 1 },
        fetchTrakt = { meta, page, _ ->
            askedTrakt += meta
            TraktCommentsPage(listOf(review(1, CommentSource.TRAKT)), page, 1, 1)
        },
        fetchAniList = { ids, _ ->
            aniListAsked += ids.anilistIds
            SourceReviewsPage(listOf(review(2, CommentSource.ANILIST)))
        },
        fetchMyAnimeList = { _, _, _ -> MalFetchResult(emptyList()) },
    )

    @Test
    fun numberWithoutAServiceIsNotSentToTmdbOrTrakt() = runTest {
        val trakt = mutableListOf<MetaDetails>()
        assertTrue(repository(trakt).getCommentsPage(meta("1429")).items.isEmpty())
        assertTrue(aniListAsked.isEmpty() && trakt.isEmpty())
        assertTrue(platform.asked.isEmpty(), "The list was loaded for nothing")
    }

    @Test
    fun numberWithoutAServiceLeavesTheImdbNumberUsable() = runTest {
        val trakt = mutableListOf<MetaDetails>()
        // 1429 is Attack on Titan at TMDB; the title is Frieren.
        repository(trakt).getCommentsPage(meta("1429", imdbId = "tt22248376"))
        assertEquals(listOf(listOf(154587, 182255, 209939)), aniListAsked)
        assertEquals(listOf<String?>("tt22248376"), trakt.map { it.imdbId })
    }

    @Test
    fun tmdbNumberAndTitlesThatAreNoAnimeStayAsTheyWere() = runTest {
        val trakt = mutableListOf<MetaDetails>()
        repository(trakt).getCommentsPage(meta("tmdb:209867"))
        assertEquals(listOf(listOf(154587, 182255, 209939)), aniListAsked)
        repository(trakt).getCommentsPage(meta("603", type = "movie"))
        assertEquals(listOf("tmdb:209867", "603"), trakt.map { it.id })
        assertEquals(1, aniListAsked.size)
    }

    @Test
    fun missingListDoesNotStopTheReviewServices() = runTest {
        platform.status = 503
        assertNotNull(AnimeIdResolver.resolve(meta("anilist:16498")).lookupError)
        val trakt = mutableListOf<MetaDetails>()
        val page = repository(trakt).getCommentsPage(meta("anilist:21", imdbId = "tt0388629"))
        assertEquals(listOf(1L, 2L), page.items.map { it.id })
        assertEquals(1, platform.asked.size)
    }
}
