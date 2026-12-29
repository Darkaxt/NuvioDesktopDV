package com.nuvio.app.features.comments

import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import com.nuvio.app.features.trakt.TraktCommentsRepository
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/** Every review page of every season is reached once, and Trakt's refusals and failures count like the others'. */
class AnimeReviewsPagingTest {

    private val traktHeaders = TraktCommentsRepository.authorizedHeaders
    private val traktRequest = TraktCommentsRepository.request
    private val traktMessage = TraktCommentsRepository.failureMessage
    private val traktClock = TraktCommentsRepository.nowMs

    @AfterTest
    fun restoreTrakt() {
        TraktCommentsRepository.authorizedHeaders = traktHeaders
        TraktCommentsRepository.request = traktRequest
        TraktCommentsRepository.failureMessage = traktMessage
        TraktCommentsRepository.nowMs = traktClock
        TraktCommentsRepository.clearCache()
    }

    private fun meta(id: String, type: String = "anime", imdbId: String? = null) =
        MetaDetails(id = id, type = type, name = "Test Title", imdbId = imdbId)

    private fun review(id: Long, source: CommentSource = CommentSource.ANILIST) =
        TraktCommentReview(id = id, authorDisplayName = "U$id", comment = "text $id", source = source)

    private fun malHtml(id: Long, hasNext: Boolean = false) = """
        ${if (hasNext) "<a href=\"?p=2\" data-ga-click-type=\"review-more-reviews\">More Reviews</a>" else ""}
        <div class="review-element js-review-element" data-reactions='{"num":10}'>
          <div class="username"><a href="/profile/U$id">U$id</a></div>
          <div class="text">Review $id.</div>
          <div class="open"><a href="https://myanimelist.net/reviews.php?id=$id">Open</a></div>
        </div>
    """.trimIndent()

    private fun response(status: Int, body: String = "", headers: Map<String, String> = emptyMap()) =
        RawHttpResponse(status = status, statusText = "", url = "", body = body, headers = headers)

    /** A title with [seasons] seasons that only MyAnimeList may know. Records the pages asked in each batch. */
    private fun malOnlyRepository(
        seasons: Int,
        batches: MutableList<MutableList<MalPage>>,
        answer: suspend (MalPage) -> String?,
    ) = CommentsRepositoryImpl(
        isTraktConnected = { false },
        activeProfileId = { 1 },
        resolveAnimeIds = { _, _ -> ResolvedAnimeIds((1..seasons).map { AnimeEntry(myanimelist = it, tmdbSeason = it) }) },
        fetchAniList = { _, _ -> SourceReviewsPage(emptyList()) },
        fetchMyAnimeList = { pending, labels, timeout ->
            val batch = mutableListOf<MalPage>().also { batches += it }
            MyAnimeListReviewsSource.fetchReviews(pending, labels, timeout) {
                batch += it
                answer(it)
            }
        },
    )

    @Test
    fun reviewsOfTheFourthSeasonAloneAreFound() = runTest {
        val batches = mutableListOf<MutableList<MalPage>>()
        val repo = malOnlyRepository(4, batches) { if (it.malId == 4) malHtml(44) else null }

        val page = repo.getCommentsPage(meta("tt2560140"))
        assertEquals(listOf(44L), page.items.map { it.id })
        assertEquals("Season 4", page.items.single().seasonLabel)
        assertEquals(page.currentPage, page.pageCount)
        assertEquals(listOf(listOf(1, 2, 3), listOf(4)), batches.map { batch -> batch.map { it.malId } })
    }

    @Test
    fun everyReviewPageIsAskedOnceAndPagingEndsAfterTheLast() = runTest {
        val batches = mutableListOf<MutableList<MalPage>>()
        // Season 1 has four pages of reviews, season 2 one.
        val repo = malOnlyRepository(2, batches) { at ->
            malHtml(id = at.malId * 100L + at.page, hasNext = at.malId == 1 && at.page < 4)
        }
        val title = meta("tt2560140")
        val first = repo.getCommentsPage(title, page = 1)
        assertEquals(setOf(101L, 102L, 103L), first.items.map { it.id }.toSet())
        assertTrue(first.currentPage < first.pageCount)
        val second = repo.getCommentsPage(title, page = 2)
        assertEquals(setOf(104L, 201L), second.items.map { it.id }.toSet())
        assertEquals("Season 2", second.items.first { it.id == 201L }.seasonLabel)
        assertEquals(second.currentPage, second.pageCount)
        assertEquals(5, batches.flatten().distinct().size)
        assertEquals(5, batches.flatten().size)
    }

    @Test
    fun afterATimeoutPagingGoesOnFromTheSameSeason() = runTest {
        val batches = mutableListOf<MutableList<MalPage>>()
        var isSlow = true
        val repo = malOnlyRepository(3, batches) { at ->
            if (at.malId == 2 && isSlow) {
                isSlow = false
                delay(60_000)
            }
            if (at.malId == 3) malHtml(33) else null
        }
        assertEquals(listOf(33L), repo.getCommentsPage(meta("tt2560140")).items.map { it.id })
        assertEquals(listOf(listOf(1, 2), listOf(2, 3)), batches.map { batch -> batch.map { it.malId } })
    }

    @Test
    fun aSourceThatNeverGetsFurtherEndsWithItsErrorAndRetryStartsAgain() = runTest {
        val batches = mutableListOf<MutableList<MalPage>>()
        var isDown = true
        val repo = malOnlyRepository(1, batches) { if (isDown) throw IllegalStateException("MAL 500") else malHtml(11) }
        assertFailsWith<IllegalStateException> { repo.getCommentsPage(meta("tt2560140")) }
        assertEquals(1, batches.size)
        isDown = false
        assertEquals(listOf(11L), repo.getCommentsPage(meta("tt2560140"), forceRefresh = true).items.map { it.id })
    }

    @Test
    fun whetherMyAnimeListIsUsedIsDecidedOnTheFirstPage() = runTest {
        var malAsked = 0
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            resolveAnimeIds = { _, _ -> ResolvedAnimeIds(listOf(AnimeEntry(anilist = 10, myanimelist = 20))) },
            fetchAniList = { _, page ->
                SourceReviewsPage(List(if (page == 1) 5 else 1) { review(page * 10L + it) }, hasNextPage = page == 1)
            },
            fetchMyAnimeList = { _, _, _ ->
                malAsked++
                MalFetchResult(emptyList())
            },
        )
        repo.getCommentsPage(meta("tt2560140"), page = 1)
        val second = repo.getCommentsPage(meta("tt2560140"), page = 2)
        assertEquals(1, second.items.size)
        assertEquals(second.currentPage, second.pageCount)
        assertEquals(0, malAsked)
    }

    @Test
    fun cutPageKeepsItsWholeReviewsAndSaysThatSomeAreMissing() = runTest {
        val cut = malHtml(1) + malHtml(2).substringBefore("Review 2") + CUT_BODY_MARK
        val result = MyAnimeListReviewsSource.fetchReviews(listOf(MalPage(1))) { cut }
        assertEquals(listOf(1L), result.items.map { it.id })
        assertTrue(result.error != null)
    }

    @Test
    fun aniListSeasonsBeyondTheFirstBatchAreReached() = runTest {
        val asked = mutableListOf<Pair<List<Int>, Int>>()
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            resolveAnimeIds = { _, _ -> ResolvedAnimeIds((1..30).map { AnimeEntry(anilist = it) }) },
            fetchAniList = { ids, page ->
                assertTrue(ids.isMultiSeason)
                asked += ids.anilistIds to page
                SourceReviewsPage(if (30 in ids.anilistIds) listOf(review(30)) else emptyList())
            },
        )
        assertEquals(listOf(30L), repo.getCommentsPage(meta("tt2560140")).items.map { it.id })
        assertEquals(listOf((1..25).toList() to 1, (26..30).toList() to 1), asked)
    }

    @Test
    fun tooLargeAniListAnswerIsAskedForInHalves() = runTest {
        val asked = mutableListOf<String>()
        val page = AniListReviewsSource.fetchReviewsPage(listOf(1, 2, 3), emptyList(), page = 1, multiSeason = true) { payload ->
            val ids = Regex("\"ids\":\\[([^]]*)]").find(payload)!!.groupValues[1]
            asked += ids
            if (ids == "1,2,3") {
                response(200, "{\"data\":{\"Page\":$CUT_BODY_MARK")
            } else {
                val media = ids.split(",").joinToString(",") {
                    """{"id":$it,"title":{"romaji":"S$it"},"reviews":{"nodes":[{"id":$it,"body":"text","rating":$it}]}}"""
                }
                response(200, """{"data":{"Page":{"media":[$media]}}}""")
            }
        }
        assertEquals(listOf("1,2,3", "1,2", "3"), asked)
        assertEquals(listOf(3L, 2L, 1L), page.items.map { it.id })
        assertEquals("S3", page.items.first().seasonLabel)
    }

    @Test
    fun traktRefusalStopsQuestionsForEveryTitleUntilItsTimeIsOver() = runTest {
        val clock = TestTimeSource()
        val urls = mutableListOf<String>()
        TraktCommentsRepository.authorizedHeaders = { emptyMap() }
        TraktCommentsRepository.failureMessage = { "HTTP $it" }
        TraktCommentsRepository.request = { url, _ ->
            urls += url
            if (urls.size == 1) response(429, headers = mapOf("retry-after" to "120")) else response(200, "[]")
        }
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { 1 },
            resolveAnimeIds = { _, _ -> ResolvedAnimeIds(emptyList()) },
            clock = clock,
        )
        val refusal = assertFailsWith<RateLimitedException> { repo.getCommentsPage(meta("tt0133093", "movie")) }
        assertEquals(120L, refusal.retryAfterSeconds)
        clock += 100.seconds
        assertFailsWith<RateLimitedException> { repo.getCommentsPage(meta("tt0133094", "movie")) }
        assertFailsWith<RateLimitedException> { repo.getCommentsPage(meta("tt2560140", "anime")) }
        assertEquals(1, urls.size)
        clock += 20.seconds
        assertTrue(repo.getCommentsPage(meta("tt0133094", "movie")).items.isEmpty())
        assertEquals(2, urls.size)
    }

    @Test
    fun traktPagesOfOneTitleExpireTogether() = runTest {
        var now = 100 * 60_000L
        val asked = mutableListOf<Int>()
        TraktCommentsRepository.nowMs = { now }
        TraktCommentsRepository.authorizedHeaders = { emptyMap() }
        TraktCommentsRepository.request = { url, _ ->
            asked += url.substringAfter("?page=").substringBefore('&').toInt()
            response(200, "[]")
        }
        suspend fun load(vararg pages: Int): List<Int> {
            asked.clear()
            pages.forEach { TraktCommentsRepository.getCommentsPage(meta("tt0133093", "movie"), page = it) }
            return asked.toList()
        }
        assertEquals(listOf(1, 2), load(1, 2))
        now += 9 * 60_000L
        assertEquals(emptyList<Int>(), load(1, 2))
        // Page 3 does not make the first two younger.
        assertEquals(listOf(3), load(3))
        now += 60_000L + 1
        assertEquals(listOf(1, 2), load(1, 2))
        // The same when the clock is set back.
        now -= 60 * 60_000L
        assertEquals(listOf(1, 2), load(1, 2))
    }

    @Test
    fun failedTraktSearchIsAFailureAndNoMatchIsNot() = runTest {
        var search = response(500)
        TraktCommentsRepository.authorizedHeaders = { emptyMap() }
        TraktCommentsRepository.failureMessage = { "HTTP $it" }
        TraktCommentsRepository.request = { url, _ ->
            assertTrue("/search/tmdb/603" in url)
            search
        }
        val title = meta("tmdb:603", "movie")
        assertFailsWith<IllegalStateException> { TraktCommentsRepository.getCommentsPage(title) }
        search = response(429, headers = mapOf("retry-after" to "7"))
        assertEquals(7L, assertFailsWith<RateLimitedException> { TraktCommentsRepository.getCommentsPage(title) }.retryAfterSeconds)
        for (nothing in listOf(response(404), response(200), response(200, "[]"))) {
            search = nothing
            assertTrue(TraktCommentsRepository.getCommentsPage(title).items.isEmpty())
        }
    }

    @Test
    fun stalledTraktLoginDoesNotHoldBackTheOthers() = runTest {
        TraktCommentsRepository.authorizedHeaders = { awaitCancellation() }
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { 1 },
            resolveAnimeIds = { _, _ -> ResolvedAnimeIds(listOf(AnimeEntry(anilist = 10))) },
            fetchAniList = { _, _ -> SourceReviewsPage(listOf(review(1))) },
        )
        assertEquals(listOf(1L), repo.getCommentsPage(meta("tt2560140")).items.map { it.id })
        assertTrue(testScheduler.currentTime <= 8_000L)
    }

    @Test
    fun cacheDropsExpiredAndLeastRecentlyUsedTitlesButKeepsPositions() {
        var now = 0L
        val cache = CommentsPageCache { now }
        val start = SourceCursors(traktNextPage = 1)
        val end = SourceCursors(traktNextPage = 2)
        fun put(key: String) = cache.put(key, TraktCommentsPage(listOf(review(1)), 1, 2, 1), start, end, isPartial = false)

        (1..20).forEach { put("t$it") }
        cache.get("t1", 1)
        put("t21")
        assertEquals(20, cache.titleCount)
        assertTrue(cache.get("t1", 1) != null)
        assertNull(cache.get("t2", 1))
        // The title that was dropped still pages on from where it was.
        assertEquals(2 to end, cache.startOf("t2", 2))

        now = 10 * 60_000L + 1
        assertNull(cache.get("t1", 1))
        assertEquals(0, cache.titleCount)
        assertEquals(2 to end, cache.startOf("t1", 2))
    }

    @Test
    fun pageThatNoLongerFollowsTheOneBeforeIsNotKept() {
        val cache = CommentsPageCache { 0L }
        val start = SourceCursors(traktNextPage = 1)
        val old = SourceCursors(traktNextPage = 2)
        val new = SourceCursors(traktNextPage = 1, aniListNext = null)
        cache.put("t", TraktCommentsPage(listOf(review(1)), 1, 2, 1), start, new, isPartial = false)
        cache.put("t", TraktCommentsPage(listOf(review(2)), 2, 2, 1), old, old, isPartial = false)
        assertNull(cache.get("t", 2))
        assertFalse(cache.get("t", 1) == null)
    }
}
