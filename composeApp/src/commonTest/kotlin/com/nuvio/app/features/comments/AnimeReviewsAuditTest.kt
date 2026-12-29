package com.nuvio.app.features.comments

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The sequences the pre-release audit found: each one lost, mixed up or withheld reviews. */
class AnimeReviewsAuditTest {

    private fun meta(id: String, type: String = "anime", imdbId: String? = null) =
        MetaDetails(id = id, type = type, name = "Test Title", imdbId = imdbId)

    private fun review(id: Long, source: CommentSource) =
        TraktCommentReview(id = id, authorDisplayName = "U$id", comment = "text $id", source = source)

    @Test
    fun aniListIsAskedForAnimeOnly() {
        assertTrue("type: ANIME" in AniListReviewsSource.buildQuery(useAniListIds = false))
        assertTrue("type: ANIME" in AniListReviewsSource.buildQuery(useAniListIds = true))
    }

    @Test
    fun directAniListNumberIsAskedWhileTheLookupHangs() = runTest {
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            resolveAnimeIds = {
                delay(60_000)
                ResolvedAnimeIds(emptyList())
            },
            fetchAniList = { ids, _ ->
                assertEquals(listOf(5), ids.anilistIds)
                SourceReviewsPage(listOf(review(1, CommentSource.ANILIST)))
            },
            fetchMyAnimeList = { _, _, _ -> MalFetchResult(emptyList()) },
        )
        assertEquals(listOf(1L), repo.getCommentsPage(meta("anilist:5")).items.map { it.id })
    }

    @Test
    fun directMyAnimeListNumberIsAskedWhenTheLookupTimesOut() = runTest {
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            resolveAnimeIds = {
                delay(60_000)
                ResolvedAnimeIds(emptyList())
            },
            fetchAniList = { _, _ -> SourceReviewsPage(emptyList()) },
            fetchMyAnimeList = { _, _, _ -> MalFetchResult(listOf(review(2, CommentSource.MYANIMELIST))) },
        )
        assertEquals(listOf(2L), repo.getCommentsPage(meta("mal:1")).items.map { it.id })
    }

    @Test
    fun resultWithAFailedLookupIsKeptForOneMinuteOnly() = runTest {
        AnimeIdResolver.clearCache()
        var now = 1_000L
        var asked = 0
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            resolveAnimeIds = { AnimeIdResolver.resolve(it) { throw IllegalStateException("503") } },
            fetchAniList = { _, _ ->
                asked++
                SourceReviewsPage(List(5) { review(it.toLong(), CommentSource.ANILIST) })
            },
            nowMs = { now },
        )
        repo.getCommentsPage(meta("anilist:5"))
        now += 61_000L
        repo.getCommentsPage(meta("anilist:5"))
        assertEquals(2, asked)
    }

    @Test
    fun laterPageIsNotReusedAfterAnEarlierOneWasFetchedAgain() = runTest {
        var now = 0L
        var aniListFails = false
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { 1 },
            fetchTrakt = { _, page, _ ->
                TraktCommentsPage(List(5) { review(100L * page + it, CommentSource.TRAKT) }, page, 2, 10)
            },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(anilist = 10))) },
            fetchAniList = { _, page ->
                if (aniListFails) throw IllegalStateException("AniList 500")
                SourceReviewsPage(listOf(review(page.toLong(), CommentSource.ANILIST)), hasNextPage = page < 2)
            },
            nowMs = { now },
        )
        val title = meta("tt2560140")
        repo.getCommentsPage(title, page = 1)
        now = 2 * 60_000L
        repo.getCommentsPage(title, page = 2)

        now = 11 * 60_000L
        aniListFails = true
        repo.getCommentsPage(title, page = 1)
        aniListFails = false
        val second = repo.getCommentsPage(title, page = 2)
        assertEquals(listOf(1L), second.items.filter { it.source == CommentSource.ANILIST }.map { it.id })
    }

    @Test
    fun entryWithAnotherImdbNumberIsDroppedOnTheTmdbPathAndFromTheSessionCache() = runTest {
        AnimeIdResolver.clearCache()
        val other = """[{"anilist":7,"myanimelist":7,"imdb":"tt9999999","themoviedb":1429,"media":"TV","themoviedb-season":1}]"""
        val answers: suspend (String) -> String? = { url -> if ("themoviedb" in url) other else "[]" }

        // Without an IMDb number of its own the title has nothing the entry could contradict.
        assertEquals(listOf(7), AnimeIdResolver.resolve(meta("tmdb:1429", "series"), answers).anilistIds)
        // The same TMDB answer, now from the session cache, contradicts this title.
        assertTrue(AnimeIdResolver.resolve(meta("tmdb:1429", "series", imdbId = "tt2560140"), answers).isEmpty)

        AnimeIdResolver.clearCache()
        assertTrue(AnimeIdResolver.resolve(meta("tmdb:1429", "series", imdbId = "tt2560140"), answers).isEmpty)
        AnimeIdResolver.clearCache()
    }

    @Test
    fun answerForAnotherNumberNeverReplacesADirectOne() = runTest {
        AnimeIdResolver.clearCache()
        val resolved = AnimeIdResolver.resolve(meta("mal:1")) { """{"anilist":30001,"myanimelist":2,"media":"TV"}""" }
        assertEquals(listOf(1), resolved.malIds)
        assertEquals(emptyList(), resolved.anilistIds)

        // For a Kitsu number nothing is left when the answer is about another one.
        assertTrue(AnimeIdResolver.resolve(meta("kitsu:26")) { """{"anilist":44,"kitsu":27,"media":"TV"}""" }.isEmpty)
        AnimeIdResolver.clearCache()
    }

    @Test
    fun kitsuTitleKeepsItsReviewsWhenItsImdbAndTmdbNumbersDiffer() = runTest {
        AnimeIdResolver.clearCache()
        val traktAsked = mutableListOf<String?>()
        val aniListAsked = mutableListOf<Int>()
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { 1 },
            fetchTrakt = { title, page, _ ->
                traktAsked += title.imdbId
                TraktCommentsPage(listOf(review(1, CommentSource.TRAKT)), page, 1, 1)
            },
            resolveAnimeIds = { title ->
                AnimeIdResolver.resolve(title) {
                    """{"anilist":44,"myanimelist":45,"kitsu":26,"imdb":"tt9999999","themoviedb":7,"media":"OVA","themoviedb-season":0}"""
                }
            },
            fetchAniList = { ids, _ ->
                aniListAsked += ids.anilistIds
                SourceReviewsPage(List(5) { review(it.toLong(), CommentSource.ANILIST) })
            },
        )
        val page = repo.getCommentsPage(meta("kitsu:26", imdbId = "tt2560140"))
        assertEquals(listOf(44), aniListAsked)
        assertEquals(6, page.items.size)
        assertEquals(listOf<String?>("tt2560140"), traktAsked)
        AnimeIdResolver.clearCache()
    }
}
