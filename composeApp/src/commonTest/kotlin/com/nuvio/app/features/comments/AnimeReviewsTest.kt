package com.nuvio.app.features.comments

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsPage
import com.nuvio.app.features.trakt.TraktCommentsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimeReviewsTest {

    private fun meta(
        id: String,
        type: String = "series",
        genres: List<String> = emptyList(),
        imdbId: String? = null,
    ) = MetaDetails(
        id = id,
        type = type,
        name = "Test Title",
        imdbId = imdbId,
        genres = genres,
    )

    @Test
    fun externalIdKindsAreToldApartAndNeverConfusedWithTmdb() {
        assertEquals(MediaExternalId.Kitsu(7442), AnimeIdResolver.parseExternalId(meta("kitsu:7442")))
        assertEquals(MediaExternalId.MyAnimeList(16498), AnimeIdResolver.parseExternalId(meta("mal:16498")))
        assertEquals(MediaExternalId.AniList(16498), AnimeIdResolver.parseExternalId(meta("anilist:16498")))
        assertEquals(MediaExternalId.Imdb("tt2560140"), AnimeIdResolver.parseExternalId(meta("tt2560140")))
        assertEquals(MediaExternalId.Tmdb(1429), AnimeIdResolver.parseExternalId(meta("tmdb:1429")))

        // R3 bug fix: Kitsu / MAL / AniList numbers must NEVER be treated as TMDB ids by Trakt.
        assertNull(TraktCommentsRepository.resolveTmdbCandidate(meta("kitsu:7442")))
        assertNull(TraktCommentsRepository.resolveTmdbCandidate(meta("mal:16498")))
        assertNull(TraktCommentsRepository.resolveTmdbCandidate(meta("anilist:16498")))
        assertEquals(1429, TraktCommentsRepository.resolveTmdbCandidate(meta("tmdb:1429")))
        assertEquals(1429, TraktCommentsRepository.resolveTmdbCandidate(meta("1429")))

        // Trakt also recognizes `anime` as a show type.
        assertEquals("show", TraktCommentsRepository.resolveCommentsType(meta("tt2560140", type = "anime"))?.apiValue)
    }

    @Test
    fun animeEligibilityMatchesR4() {
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("kitsu:7442", type = "series")))
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("mal:16498", type = "series")))
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("anilist:16498", type = "series")))
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("tt2560140", type = "anime")))
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("tt2560140", type = "series", genres = listOf("Action", "Animation"))))
        assertTrue(AnimeIdResolver.isAnimeCandidate(meta("tt2560140", type = "movie", genres = listOf("Anime"))))
        assertFalse(AnimeIdResolver.isAnimeCandidate(meta("tt0133093", type = "movie", genres = listOf("Action", "Sci-Fi"))))
    }

    @Test
    fun armSelectionSeparatesFilmFromSeriesAndSpecials() {
        val entries = listOf(
            ArmEntry(anilist = 100, myanimelist = 1000, media = "TV", tmdbSeason = 2),
            ArmEntry(anilist = 101, myanimelist = 1001, media = "MOVIE", tmdbSeason = null),
            ArmEntry(anilist = 102, myanimelist = 1002, media = "SPECIAL", tmdbSeason = 0),
            ArmEntry(anilist = 103, myanimelist = 1003, media = "TV", tmdbSeason = 1),
        )

        val forSeries = AnimeIdResolver.selectArmEntries(entries, isMovie = false)
        assertEquals(listOf(103, 100), forSeries.map { it.anilist })

        val forMovie = AnimeIdResolver.selectArmEntries(entries, isMovie = true)
        assertEquals(listOf(101), forMovie.map { it.anilist })

        val specialsOnly = listOf(
            ArmEntry(anilist = 200, myanimelist = 2000, media = "SPECIAL"),
            ArmEntry(anilist = 201, myanimelist = 2001, media = "MOVIE"),
        )
        val fallbackSpecials = AnimeIdResolver.selectArmEntries(specialsOnly, isMovie = false)
        assertEquals(listOf(200), fallbackSpecials.map { it.anilist })
    }

    @Test
    fun aniListCleaningStripsMarkupAndDetectsSpoilers() {
        val raw = """
            # Great Show
            ~~~Centered Title~~~
            img220(https://example.com/pic.png)
            youtube(https://youtu.be/abc)
            This is **bold** and *italic* with [a link](https://example.com) and <b>HTML</b> &amp; entities.<br/>
            ~!The hero wins at the end.!~

            Second paragraph here.
        """.trimIndent()

        val cleaned = AniListReviewsSource.cleanAniListReviewBody(raw)
        assertTrue(cleaned.containsInlineSpoilers)
        assertFalse(cleaned.text.contains("img220"))
        assertFalse(cleaned.text.contains("youtube("))
        assertFalse(cleaned.text.contains("~~~"))
        assertFalse(cleaned.text.contains("~!"))
        assertFalse(cleaned.text.contains("<b>"))
        assertTrue(cleaned.text.contains("This is bold and italic with a link and HTML & entities."))
        assertTrue(cleaned.text.contains("The hero wins at the end."))
        assertTrue(cleaned.text.contains("\n\nSecond paragraph here."))
    }

    @Test
    fun aniListResponseParsesMultiSeasonAndScores() {
        val json = """
            {
              "data": {
                "Page": {
                  "media": [
                    {
                      "id": 1,
                      "title": { "english": "Show Season 1", "romaji": "Show S1" },
                      "reviews": {
                        "pageInfo": { "currentPage": 1, "lastPage": 2, "hasNextPage": true, "total": 2 },
                        "nodes": [
                          {
                            "id": 42,
                            "body": "Amazing first season.",
                            "score": 85,
                            "rating": 120,
                            "createdAt": 1704067200,
                            "user": { "name": "Alice" }
                          }
                        ]
                      }
                    },
                    {
                      "id": 2,
                      "title": { "english": "Show Season 2" },
                      "reviews": {
                        "pageInfo": { "currentPage": 1, "lastPage": 1, "hasNextPage": false, "total": 1 },
                        "nodes": [
                          {
                            "id": 43,
                            "body": "Even better second season.",
                            "score": 95,
                            "rating": 200,
                            "createdAt": 1706745600,
                            "user": { "name": "Bob" }
                          }
                        ]
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val page = AniListReviewsSource.parseAniListReviewsResponse(json, page = 1, multiSeason = true)
        assertEquals(2, page.items.size)
        assertEquals(2, page.pageCount)
        // Sorted by likes descending
        assertEquals("Bob", page.items[0].authorDisplayName)
        assertEquals(10, page.items[0].rating)
        assertEquals("Show Season 2", page.items[0].seasonLabel)
        assertEquals(CommentSource.ANILIST, page.items[0].source)
        assertEquals("en", page.items[0].language)
        assertEquals("2024-02-01", page.items[0].createdAt)

        assertEquals("Alice", page.items[1].authorDisplayName)
        assertEquals(9, page.items[1].rating)
        assertEquals("Show Season 1", page.items[1].seasonLabel)
        assertEquals("2024-01-01", page.items[1].createdAt)
    }

    @Test
    fun myAnimeListHtmlParsingHandlesReviewsSpoilersAndChangedPages() {
        val sampleHtml = """
            <div class="review-element js-review-element" data-id="555">
              <div class="username"><a href="/profile/Reviewer1">Reviewer1</a></div>
              <div class="update_at">Jan 15, 2024</div>
              <div class="tags"><div class="tag spoiler">Spoiler</div></div>
              <div class="text">
                First paragraph.<br /><br />
                <span class="js-hidden" style="display: none;">Hidden rest of review &amp; more.</span>
                <a class="js-toggle-review-button">Read more</a>
              </div>
              <div class="rating mt20 mb20 js-hidden">Reviewer's Rating: <span class="num">8</span></div>
              <span class="js-helpful-count">34</span>
            </div>
        """.trimIndent()

        val parsed = MyAnimeListReviewsSource.parseMyAnimeListReviewsHtml(sampleHtml)
        assertEquals(1, parsed.size)
        val r = parsed[0]
        assertEquals(555L, r.id)
        assertEquals("Reviewer1", r.authorDisplayName)
        assertEquals("2024-01-15", r.createdAt)
        assertEquals(8, r.rating)
        assertEquals(34, r.likes)
        assertTrue(r.spoiler)
        assertTrue(r.hasSpoilerContent)
        assertEquals(CommentSource.MYANIMELIST, r.source)
        assertEquals("en", r.language)
        assertTrue(r.comment.contains("First paragraph."))
        assertTrue(r.comment.contains("Hidden rest of review & more."))
        assertFalse(r.comment.contains("Read more"))

        // Changed page layout returns empty list without throwing.
        assertTrue(MyAnimeListReviewsSource.parseMyAnimeListReviewsHtml("<html><body>Changed!</body></html>").isEmpty())
    }

    @Test
    fun uniqueKeysPreventCollisionsAcrossSources() {
        val trakt = TraktCommentReview(id = 100L, authorDisplayName = "A", comment = "t", source = CommentSource.TRAKT)
        val anilist = TraktCommentReview(id = 100L, authorDisplayName = "B", comment = "a", source = CommentSource.ANILIST)
        val mal = TraktCommentReview(id = 100L, authorDisplayName = "C", comment = "m", source = CommentSource.MYANIMELIST)
        assertNotEquals(trakt.uniqueKey, anilist.uniqueKey)
        assertNotEquals(anilist.uniqueKey, mal.uniqueKey)
        assertNotEquals(trakt.uniqueKey, mal.uniqueKey)
    }

    @Test
    fun failingSourceDoesNotHideGoodSourceAndMalFallsBackUnderFive() = runTest {
        val aniListItem = TraktCommentReview(
            id = 1L,
            authorDisplayName = "AniUser",
            comment = "Great anime",
            source = CommentSource.ANILIST,
            language = "en",
        )
        val malItem = TraktCommentReview(
            id = 2L,
            authorDisplayName = "MalUser",
            comment = "Good anime",
            source = CommentSource.MYANIMELIST,
            language = "en",
        )

        var malCalled = false
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            fetchTrakt = { _, _, _ -> throw IllegalStateException("Trakt down") },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(anilist = 10, myanimelist = 20))) },
            fetchAniList = { _, _ -> SourceReviewsPage(listOf(aniListItem), pageCount = 1, itemCount = 1) },
            fetchMyAnimeList = {
                malCalled = true
                listOf(malItem)
            },
        )

        val page = repo.getCommentsPage(meta("kitsu:7442", type = "anime"), page = 1)
        assertTrue(malCalled)
        assertEquals(listOf(aniListItem, malItem), page.items)
    }

    @Test
    fun errorIsThrownOnlyWhenNothingFoundAndASourceFailed() = runTest {
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(anilist = 10, myanimelist = 20))) },
            fetchAniList = { _, _ -> throw IllegalStateException("AniList 500") },
            fetchMyAnimeList = { emptyList() },
        )

        assertFailsWith<IllegalStateException> {
            repo.getCommentsPage(meta("anilist:10", type = "anime"), page = 1)
        }
    }

    @Test
    fun cancellationIsPropagatedNotSwallowedAsFailure() = runTest {
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { false },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(anilist = 10))) },
            fetchAniList = { _, _ -> throw CancellationException("User left screen") },
        )

        assertFailsWith<CancellationException> {
            repo.getCommentsPage(meta("anilist:10", type = "anime"), page = 1)
        }
    }

    @Test
    fun slowSourceTimesOutWithoutHidingFastSource() = runTest {
        val aniListItem = TraktCommentReview(
            id = 7L,
            authorDisplayName = "Fast",
            comment = "Quick review",
            source = CommentSource.ANILIST,
            language = "en",
        )
        val repo = CommentsRepositoryImpl(
            isTraktConnected = { true },
            fetchTrakt = { _, _, _ ->
                delay(5_000)
                TraktCommentsPage(emptyList(), 1, 0, 0)
            },
            resolveAnimeIds = { ResolvedAnimeIds(listOf(ArmEntry(anilist = 10))) },
            fetchAniList = { _, _ -> SourceReviewsPage(listOf(aniListItem), 1, 1) },
            sourceTimeoutMs = 100L,
        )

        val page = repo.getCommentsPage(meta("anilist:10", type = "anime"), page = 1)
        assertEquals(listOf(aniListItem), page.items)
    }
}
