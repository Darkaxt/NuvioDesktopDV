package com.nuvio.app.features.comments

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.tracking.TrackingExternalIds
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

// An entry whose IMDb number is another title's.
private const val OTHER =
    """{"type":"TV","anilist_id":7,"mal_id":7,"imdb_id":["tt9999999"],"themoviedb_id":{"tv":1429},"season":{"tvdb":1,"tmdb":1}}"""

/** The sequences the pre-release audit found: each one lost, mixed up or withheld reviews. */
class AnimeReviewsAuditTest {

    private fun meta(id: String, type: String = "anime", imdbId: String? = null) =
        MetaDetails(id = id, type = type, name = "Test Title", imdbId = imdbId)

    private fun review(id: Long, source: CommentSource) =
        TraktCommentReview(id = id, authorDisplayName = "U$id", comment = "text $id", source = source)

    private val realList = AnimeIdResolver.list

    @AfterTest
    fun restore() {
        AnimeIdResolver.list = realList
    }

    private fun useList(vararg entries: String) {
        AnimeIdResolver.list = FakeAnimeListPlatform(entries.joinToString(",", "[", "]")).store()
    }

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
            resolveAnimeIds = { _, _ ->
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
            resolveAnimeIds = { _, _ ->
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
        var now = 1_000L
        var asked = 0
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            resolveAnimeIds = { _, _ -> throw IllegalStateException("503") },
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
    fun incompletePageIsNotKeptWhenTheClockIsSetBack() = runTest {
        var now = 100 * 60_000L
        var isListThere = false
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            resolveAnimeIds = { _, _ ->
                ResolvedAnimeIds(
                    listOf(AnimeEntry(anilist = if (isListThere) 5 else 4)),
                    lookupError = if (isListThere) null else IllegalStateException("not there yet"),
                )
            },
            fetchAniList = { ids, _ -> SourceReviewsPage(List(5) { review(ids.anilistIds.single() * 10L + it, CommentSource.ANILIST) }) },
            fetchMyAnimeList = { _, _, _ -> MalFetchResult(emptyList()) },
            nowMs = { now },
        )
        // With an AniList number of its own the title would always be asked for by that one.
        assertEquals(40L, repo.getCommentsPage(meta("mal:4")).items.first().id)
        isListThere = true
        now -= 60 * 60_000L
        assertEquals(50L, repo.getCommentsPage(meta("mal:4")).items.first().id)
    }

    @Test
    fun refusalLastsItsTimeWhateverTheClockIsSetTo() = runTest {
        for (change in listOf(-60 * 60_000L, 60 * 60_000L)) {
            var now = 100 * 60_000L
            var asked = 0
            val clock = TestTimeSource()
            val repo = CommentsRepositoryImpl(
                isTraktConnected = { false },
                activeProfileId = { 1 },
                resolveAnimeIds = { _, _ -> ResolvedAnimeIds(listOf(AnimeEntry(anilist = 10))) },
                fetchAniList = { _, _ ->
                    asked++
                    if (asked == 1) throw RateLimitedException("429", retryAfterSeconds = 30)
                    SourceReviewsPage(List(5) { review(it.toLong(), CommentSource.ANILIST) })
                },
                fetchMyAnimeList = { _, _, _ -> MalFetchResult(emptyList()) },
                nowMs = { now },
                clock = clock,
            )
            runCatching { repo.getCommentsPage(meta("anilist:10")) }
            now += change
            clock += 10.seconds
            runCatching { repo.getCommentsPage(meta("anilist:10"), forceRefresh = true) }
            assertEquals(1, asked)
            clock += 20.seconds
            assertEquals(5, repo.getCommentsPage(meta("anilist:10"), forceRefresh = true).items.size)
            assertEquals(2, asked)
        }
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
            resolveAnimeIds = { _, _ -> ResolvedAnimeIds(listOf(AnimeEntry(anilist = 10))) },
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
    fun entryWithAnotherImdbNumberIsDroppedOnTheTmdbPath() = runTest {
        useList(OTHER)
        // Without an IMDb number of its own the title has nothing the entry could contradict.
        assertEquals(listOf(7), AnimeIdResolver.resolve(meta("tmdb:1429", "series")).anilistIds)
        assertTrue(AnimeIdResolver.resolve(meta("tmdb:1429", "series", imdbId = "tt2560140")).isEmpty)
    }

    @Test
    fun entryThatContradictsOneDirectNumberNeverReplacesIt() = runTest {
        useList("""{"type":"TV","anilist_id":30001,"mal_id":2,"kitsu_id":27}""")
        val numbers = TrackingExternalIds(anilist = 30001, mal = 1)
        val resolved = AnimeIdResolver.resolve(meta("srv1:home:1").copy(externalIds = numbers))
        assertEquals(listOf(1), resolved.malIds)
        assertEquals(listOf(30001), resolved.anilistIds)
        // For a Kitsu number nothing is left when the list does not have it.
        assertTrue(AnimeIdResolver.resolve(meta("kitsu:26")).isEmpty)
    }

    @Test
    fun kitsuTitleKeepsItsReviewsWhenItsImdbAndTmdbNumbersDiffer() = runTest {
        useList(
            """{"type":"OVA","anilist_id":44,"mal_id":45,"kitsu_id":26,"imdb_id":["tt9999999"],"themoviedb_id":{"tv":7},"season":{"tmdb":0}}""",
        )
        val traktAsked = mutableListOf<String?>()
        val aniListAsked = mutableListOf<Int>()
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            activeProfileId = { 1 },
            fetchTrakt = { title, page, _ ->
                traktAsked += title.imdbId
                TraktCommentsPage(listOf(review(1, CommentSource.TRAKT)), page, 1, 1)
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
    }

    @Test
    fun reopenedTitleWithANewContradictingImdbNumberDoesNotShowTheOldReviews() = runTest {
        useList(OTHER)
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            fetchAniList = { ids, page ->
                assertEquals(listOf(7), ids.anilistIds)
                SourceReviewsPage(List(5) { review(page * 10L + it, CommentSource.ANILIST) }, hasNextPage = page == 1)
            },
        )
        val title = meta("tmdb:1429", "series").copy(genres = listOf("Animation"))
        assertEquals(5, repo.getCommentsPage(title).items.size)
        assertTrue(repo.getCommentsPage(title.copy(imdbId = "tt2560140")).items.isEmpty())
        // Nor does it page on from where the other one was.
        assertTrue(repo.getCommentsPage(title.copy(imdbId = "tt2560140"), page = 2).items.isEmpty())
    }

    @Test
    fun seasonWithOnlyAMyAnimeListNumberIsAskedAtAniListToo() = runTest {
        val asked = mutableListOf<Pair<List<Int>, List<Int>>>()
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            resolveAnimeIds = { _, _ ->
                ResolvedAnimeIds(
                    listOf(
                        AnimeEntry(myanimelist = 22, tmdbSeason = 1),
                        AnimeEntry(anilist = 10, myanimelist = 11, tmdbSeason = 2),
                        AnimeEntry(myanimelist = 11, tmdbSeason = 2), // The season before once more.
                        AnimeEntry(myanimelist = 21, tmdbSeason = 3),
                    ),
                )
            },
            fetchAniList = { ids, _ ->
                assertTrue(ids.isMultiSeason)
                asked += ids.anilistIds to ids.malIds
                SourceReviewsPage(List(5) { review(asked.size * 10L + it, CommentSource.ANILIST) })
            },
        )
        val first = repo.getCommentsPage(meta("tt2560140"))
        assertTrue(first.currentPage < first.pageCount)
        val second = repo.getCommentsPage(meta("tt2560140"), page = 2)
        assertEquals(second.currentPage, second.pageCount)
        assertEquals(listOf(listOf(10) to listOf(11), emptyList<Int>() to listOf(22, 21)), asked)
        assertEquals(10, (first.items + second.items).distinctBy { it.id }.size)
    }

    /** A title only MyAnimeList may know. Records the seasons asked in each round. */
    private fun malOnlyRepository(
        seasons: Int,
        rounds: MutableList<MutableList<Int>>,
        answer: suspend (Int) -> String?,
    ) = CommentsRepositoryImpl(
        isTraktConnected = { false },
        activeProfileId = { 1 },
        resolveAnimeIds = { _, _ -> ResolvedAnimeIds((1..seasons).map { AnimeEntry(myanimelist = it, tmdbSeason = it) }) },
        fetchAniList = { _, _ -> SourceReviewsPage(emptyList()) },
        fetchMyAnimeList = { pending, labels, timeout ->
            val round = mutableListOf<Int>().also { rounds += it }
            MyAnimeListReviewsSource.fetchReviews(pending, labels, timeout) {
                round += it.malId
                answer(it.malId)
            }
        },
    )

    private fun malReview(id: Int) = """
        <div class="review-element js-review-element">
          <div class="username"><a href="/profile/U$id">U$id</a></div>
          <div class="text">Review $id.</div>
          <div class="open"><a href="https://myanimelist.net/reviews.php?id=$id">Open</a></div>
        </div>
    """.trimIndent()

    @Test
    fun threeFailedSeasonsDoNotHideTheFourth() = runTest {
        val rounds = mutableListOf<MutableList<Int>>()
        val repo = malOnlyRepository(4, rounds) { if (it == 4) malReview(44) else throw IllegalStateException("MAL 500") }
        assertEquals(listOf(44L), repo.getCommentsPage(meta("tt2560140")).items.map { it.id })
        assertEquals(listOf(listOf(1, 2, 3), listOf(4)), rounds)
    }

    @Test
    fun fourFailedSeasonsEndWithTheErrorAfterFourRequests() = runTest {
        val rounds = mutableListOf<MutableList<Int>>()
        var isDown = true
        val repo = malOnlyRepository(4, rounds) {
            if (isDown) throw IllegalStateException("MAL 500") else if (it == 1) malReview(11) else null
        }
        val error = assertFailsWith<IllegalStateException> { repo.getCommentsPage(meta("tt2560140")) }
        assertEquals("MAL 500", error.message)
        assertEquals(listOf(listOf(1, 2, 3), listOf(4)), rounds)

        isDown = false
        assertEquals(listOf(11L), repo.getCommentsPage(meta("tt2560140"), forceRefresh = true).items.map { it.id })
    }

    @Test
    fun failedSeasonIsNotAskedAgainAfterTheOthersWereEmpty() = runTest {
        val rounds = mutableListOf<MutableList<Int>>()
        val repo = malOnlyRepository(5, rounds) { if (it == 1) throw IllegalStateException("MAL 500") else null }
        assertFailsWith<IllegalStateException> { repo.getCommentsPage(meta("tt2560140")) }
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5)), rounds)
    }

    @Test
    fun hangingSeasonDoesNotHideTheNext() = runTest {
        val rounds = mutableListOf<MutableList<Int>>()
        val repo = malOnlyRepository(2, rounds) {
            if (it == 1) delay(60_000)
            malReview(it)
        }
        assertEquals(listOf(2L), repo.getCommentsPage(meta("tt2560140")).items.map { it.id })
        assertEquals(listOf(listOf(1), listOf(2)), rounds)
    }

    @Test
    fun hangingServiceIsGivenUpAfterTheSecondHang() = runTest {
        val rounds = mutableListOf<MutableList<Int>>()
        val repo = malOnlyRepository(12, rounds) {
            delay(60_000)
            null
        }
        assertFailsWith<IllegalStateException> { repo.getCommentsPage(meta("tt2560140")) }
        assertEquals(listOf(listOf(1), listOf(2)), rounds)
        assertEquals(16_000L, testScheduler.currentTime)
    }

    @Test
    fun hangingServiceIsNotAskedAgainWhileAniListGoesOn() = runTest {
        val malAsked = mutableListOf<Int>()
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            activeProfileId = { 1 },
            // Three batches at AniList, of which only the last has a review.
            resolveAnimeIds = { _, _ -> ResolvedAnimeIds((1..60).map { AnimeEntry(anilist = it, myanimelist = it) }) },
            fetchAniList = { ids, _ ->
                SourceReviewsPage(if (60 in ids.anilistIds) listOf(review(60, CommentSource.ANILIST)) else emptyList())
            },
            fetchMyAnimeList = { pending, labels, timeout ->
                MyAnimeListReviewsSource.fetchReviews(pending, labels, timeout) {
                    malAsked += it.malId
                    delay(60_000)
                    null
                }
            },
        )
        assertEquals(listOf(60L), repo.getCommentsPage(meta("tt2560140")).items.map { it.id })
        assertEquals(listOf(1, 2), malAsked)
    }

    @Test
    fun tooManyRequestsStopAtOnceAlsoAfterAFailedSeason() = runTest {
        val rounds = mutableListOf<MutableList<Int>>()
        val repo = malOnlyRepository(6, rounds) {
            throw if (it == 1) IllegalStateException("MAL 500") else RateLimitedException("MAL 429", retryAfterSeconds = 60)
        }
        assertFailsWith<IllegalStateException> { repo.getCommentsPage(meta("tt2560140")) }
        assertEquals(listOf(listOf(1, 2)), rounds)
    }
}
