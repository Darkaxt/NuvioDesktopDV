package com.nuvio.app.features.comments

import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.tracking.TrackingExternalIds
import com.nuvio.app.features.trakt.CommentSource
import com.nuvio.app.features.trakt.TraktCommentReview
import com.nuvio.app.features.trakt.TraktCommentsRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A media server's title opens by an id of the server; its real numbers come beside it (#180). */
class ServerTitleReviewsTest {
    private val armRequest = AnimeIdResolver.request
    private val traktRequest = TraktCommentsRepository.request
    private val traktHeaders = TraktCommentsRepository.authorizedHeaders

    private val armUrls = mutableListOf<String>()
    private val traktUrls = mutableListOf<String>()
    private val aniListAsked = mutableListOf<ResolvedAnimeIds>()
    private val malAsked = mutableListOf<Int>()
    private var arm: (String) -> RawHttpResponse = { response("[]") }

    @BeforeTest
    fun watchTheServices() = runTest {
        AnimeIdResolver.clearCache()
        TraktCommentsRepository.clearCache()
        AnimeIdResolver.request = { url -> armUrls += url.substringAfter("/v2/"); arm(url) }
        TraktCommentsRepository.authorizedHeaders = { emptyMap() }
        TraktCommentsRepository.request = { url, _ ->
            traktUrls += url.substringAfter("trakt.tv/").substringBefore('?')
            val kind = if ("type=movie" in url) "movie" else "show"
            response(if ("/search/" in url) """[{"type":"$kind","$kind":{"ids":{"trakt":77}}}]""" else "[]")
        }
    }

    @AfterTest
    fun restore() = runTest {
        AnimeIdResolver.request = armRequest
        TraktCommentsRepository.request = traktRequest
        TraktCommentsRepository.authorizedHeaders = traktHeaders
        AnimeIdResolver.clearCache()
        TraktCommentsRepository.clearCache()
    }

    private fun response(body: String, status: Int = 200) =
        RawHttpResponse(status = status, statusText = "", url = "", body = body, headers = emptyMap())

    private fun serverId(item: String = "9f3c", connection: String = "home") = ServerItemRef(connection, item).encode()

    private fun title(
        numbers: TrackingExternalIds?,
        id: String = serverId(),
        type: String = "series",
        genres: List<String> = emptyList(),
        imdbId: String? = null,
    ) = MetaDetails(id = id, type = type, name = "Title", imdbId = imdbId, genres = genres, externalIds = numbers)

    private fun review(id: Long, source: CommentSource) =
        TraktCommentReview(id = id, authorDisplayName = "U$id", comment = "text $id", source = source)

    private fun repository(trakt: Boolean = false) = CommentsRepositoryImpl(
        isTraktConnected = { trakt },
        activeProfileId = { 1 },
        fetchAniList = { ids, _ -> aniListAsked += ids; SourceReviewsPage(listOf(review(1, CommentSource.ANILIST))) },
        fetchMyAnimeList = { pending, _, _ ->
            malAsked += pending.map { it.malId }
            MalFetchResult(listOf(review(2, CommentSource.MYANIMELIST)))
        },
    )

    @Test
    fun aniListNumberAloneIsEnoughAlsoWhileTheLookupFails() = runTest {
        arm = { response("", status = 503) }
        val title = title(TrackingExternalIds(anilist = 16498))
        assertTrue(AnimeIdResolver.isAnimeCandidate(title))
        assertEquals(listOf(1L), repository().getCommentsPage(title).items.map { it.id })
        assertEquals(listOf(16498), aniListAsked.single().anilistIds)
        assertEquals(listOf("ids?source=anilist&id=16498"), armUrls)
    }

    @Test
    fun myAnimeListNumberAloneIsEnoughAlsoWhileTheLookupFails() = runTest {
        arm = { response("", status = 503) }
        val title = title(TrackingExternalIds(mal = 25777))
        assertTrue(AnimeIdResolver.isAnimeCandidate(title))
        assertEquals(listOf(1L, 2L), repository().getCommentsPage(title).items.map { it.id })
        assertEquals(listOf(25777), aniListAsked.single().malIds)
        assertEquals(listOf(25777), malAsked)
    }

    @Test
    fun kitsuNumberAloneIsLookedUp() = runTest {
        arm = { response("""{"anilist":16498,"myanimelist":16498,"kitsu":7442,"imdb":"tt2560140","media":"TV"}""") }
        val title = title(TrackingExternalIds(kitsu = 7442))
        assertTrue(AnimeIdResolver.isAnimeCandidate(title))
        repository(trakt = true).getCommentsPage(title)
        assertEquals(listOf("ids?source=kitsu&id=7442"), armUrls)
        assertEquals(listOf(16498), aniListAsked.single().anilistIds)
        assertEquals(listOf("shows/tt2560140/comments/likes"), traktUrls)
    }

    @Test
    fun tmdbNumberAloneReachesTheLookupAndTrakt() = runTest {
        arm = { response("""[{"anilist":16498,"themoviedb":1429,"media":"TV","themoviedb-season":1}]""") }
        repository(trakt = true).getCommentsPage(title(TrackingExternalIds(tmdb = 1429), genres = listOf("Animation")))
        assertEquals(listOf("themoviedb?id=1429"), armUrls)
        assertEquals(listOf(16498), aniListAsked.single().anilistIds)
        assertEquals(listOf("search/tmdb/1429", "shows/77/comments/likes"), traktUrls)
    }

    @Test
    fun imdbNumberAloneReachesTheLookupAndTrakt() = runTest {
        arm = { response("""[{"anilist":16498,"imdb":"tt2560140","media":"TV"}]""") }
        repository(trakt = true).getCommentsPage(title(TrackingExternalIds(imdb = "tt2560140"), genres = listOf("Animation")))
        assertEquals(listOf("imdb?id=tt2560140"), armUrls)
        assertEquals(listOf(16498), aniListAsked.single().anilistIds)
        assertEquals(listOf("shows/tt2560140/comments/likes"), traktUrls)
    }

    @Test
    fun titlesThatAreNoAnimeReachTraktByTheirNumbers() = runTest {
        repository(trakt = true).getCommentsPage(title(TrackingExternalIds(tmdb = 603), type = "movie"))
        repository(trakt = true).getCommentsPage(title(TrackingExternalIds(imdb = "tt0133093"), type = "movie"))
        assertEquals(listOf("search/tmdb/603", "movies/77/comments/likes", "movies/tt0133093/comments/likes"), traktUrls)
        assertTrue(armUrls.isEmpty())
    }

    @Test
    fun severalNumbersOfOneTitleAreOneSeason() = runTest {
        val numbers = TrackingExternalIds(imdb = "tt2560140", tmdb = 1429, mal = 111, anilist = 222, kitsu = 333)
        assertEquals(
            listOf(MediaExternalId.AniList(222), MediaExternalId.MyAnimeList(111), MediaExternalId.Kitsu(333)),
            AnimeIdResolver.parseExternalIds(title(numbers)),
        )
        val direct = AnimeIdResolver.directIds(title(numbers))
        assertEquals(listOf(222) to listOf(111), direct.anilistIds to direct.malIds)
        assertFalse(direct.isMultiSeason)
        assertEquals(1, direct.aniListBatches().size)
        assertEquals(
            listOf(MediaExternalId.Imdb("tt2560140"), MediaExternalId.Tmdb(1429)),
            AnimeIdResolver.parseExternalIds(title(TrackingExternalIds(imdb = "tt2560140", tmdb = 1429))),
        )
    }

    @Test
    fun sameNumbersUnderTwoServerIdsShareTheLookupAndNewNumbersAreNotAnsweredFromTheOldOnes() = runTest {
        arm = { response("""[{"anilist":16498,"themoviedb":1429,"media":"TV","themoviedb-season":1}]""") }
        val repository = repository()
        val numbers = TrackingExternalIds(tmdb = 1429)
        val animation = listOf("Animation")
        for (id in listOf(serverId("a"), serverId("b", connection = "attic"))) {
            assertEquals(1L, repository.getCommentsPage(title(numbers, id, genres = animation)).items.first().id)
        }
        assertEquals(1, armUrls.size)
        assertEquals(2, aniListAsked.size)

        repository.getCommentsPage(title(TrackingExternalIds(anilist = 5), serverId("a"), genres = animation))
        assertEquals(listOf(5), aniListAsked.last().anilistIds)
    }

    @Test
    fun numbersOutsideIntAndTheServersOwnIdAreNoNumbers() = runTest {
        val tooLarge = Int.MAX_VALUE + 1L
        for (bad in listOf(tooLarge, 4_294_967_297L, 0L, -5L)) {
            val title = title(TrackingExternalIds(tmdb = bad, mal = bad, anilist = bad, kitsu = bad))
            assertFalse(AnimeIdResolver.isAnimeCandidate(title))
            assertTrue(AnimeIdResolver.parseExternalIds(title).isEmpty())
            assertEquals(null, TraktCommentsRepository.resolveTmdbCandidate(title))
        }
        for (id in listOf(serverId("tt1234567"), serverId("5", connection = "tt1234567"), serverId("1429"))) {
            val title = title(null, id, genres = listOf("Animation"))
            assertTrue(repository(trakt = true).getCommentsPage(title).items.isEmpty(), id)
        }
        assertTrue(armUrls.isEmpty() && traktUrls.isEmpty(), "$armUrls $traktUrls")
    }

    @Test
    fun numberInTheIdComesBeforeTheOthers() = runTest {
        val given = TrackingExternalIds(anilist = 6, tmdb = 7)
        assertEquals(listOf(5), AnimeIdResolver.directIds(title(given, id = "anilist:5")).anilistIds)
        assertEquals(8, AnimeIdResolver.knownIds(title(given, id = "tmdb:8")).tmdb)
        assertEquals(8, TraktCommentsRepository.resolveTmdbCandidate(title(given, id = "tmdb:8")))
        // A bare number names no service, the other one does.
        repository(trakt = true).getCommentsPage(title(TrackingExternalIds(tmdb = 7), id = "1429", genres = listOf("Animation")))
        assertEquals("search/tmdb/7", traktUrls.first())
        assertEquals(listOf("themoviedb?id=7"), armUrls)
    }

    @Test
    fun addonTitlesStayAsTheyWere() = runTest {
        val title = title(null, id = "tmdb:1429", genres = listOf("Animation"), imdbId = "tt2560140")
        assertEquals(KnownIds(imdb = "tt2560140", tmdb = 1429), AnimeIdResolver.knownIds(title))
        repository(trakt = true).getCommentsPage(title)
        assertEquals(listOf("imdb?id=tt2560140", "themoviedb?id=1429"), armUrls)
        assertEquals(listOf("shows/tt2560140/comments/likes"), traktUrls)
        assertFalse(AnimeIdResolver.isAnimeCandidate(title(null, id = "tt0133093", type = "movie", genres = listOf("Action"))))
        assertEquals(listOf(16498), AnimeIdResolver.directIds(title(null, id = "mal:16498")).malIds)
    }
}
