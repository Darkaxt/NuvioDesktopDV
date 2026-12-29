package com.nuvio.app.features.mdblist

import com.nuvio.app.features.details.MetaDetails
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the title page and the hero get from the store that the posters use. */
@OptIn(ExperimentalCoroutinesApi::class)
class MdbListTitlePageScoresTest {
    private var now = 1_800_000_000_000L
    private val mdbList = MdbListTestServer { now }
    private val title = MdbListTitleRef("imdb", "movie", "tt1234567")
    private val providers = MdbListMetadataService.PROVIDER_PRIORITY_ORDER

    @Test
    fun allSitesTheirScalesAndCertificationsComeFromOneQuestionAndSurviveARestart() = runTest {
        mdbList.body = { MEDIA }
        val device = device()
        val scores = requireNotNull(device.store.answer(title, opened = true))
        fun check(ratings: List<com.nuvio.app.features.details.MetaExternalRating>) {
            assertEquals(providers, ratings.map { it.source })
            assertEquals(listOf(8.1, 78.0, 92.0, 75.0, 81.0, 4.2, 89.0, 8.53), ratings.map { it.value })
            assertEquals(listOf("tomatoes", "audience"), ratings.filter { it.isCertified }.map { it.source })
        }
        check(scores.ratings(providers))
        assertEquals(85, scores.scores["mal"])
        assertEquals(listOf("mal", "tmdb"), scores.ratings(listOf("mal", "tmdb")).map { it.source })
        val restarted = device.restarted()
        check(requireNotNull(restarted.store.answer(title, opened = false)).ratings(providers))
        assertEquals(1, mdbList.questions.size)
    }

    @Test
    fun theServerGivesTheSameRatingsAsMdbListItself() = runTest {
        val server = MdbListTestScoresServer()
        server.entry = {
            """{"title":"$it","state":"ok","age":0,"certification":"R","ratings":[
                {"source":"popcorn","value":89,"score":89,"certified":true},{"source":"imdb","value":8.1,"score":81},
                {"source":"tmdb","value":78},{"source":"trakt","value":81},
                {"source":"tomatoes","value":92,"score":92,"certified":true},{"source":"metacritic","value":75},
                {"source":"letterboxd","value":4.2,"score":84},{"source":"myanimelist","value":8.53},
                {"source":"rogerebert","value":null,"score":null}]}"""
        }
        mdbList.body = { MEDIA }
        val fromServer = MdbListTestDevice(backgroundScope, mdbList, { now },
            ownServer = MdbListServer.of("https://scores.example", "k"), ownServerHttp = server)
        assertEquals(
            device().store.answer(title, opened = true),
            fromServer.store.answer(title, opened = true),
        )
        assertEquals(1, server.questions.size)
        assertEquals(1, mdbList.questions.size)
    }

    @Test
    fun anOpenedTitleIsAskedAnewAfterAnHourAndNotOnTheWayBack() = runTest {
        val device = device()
        device.store.answer(title, opened = false)
        now += MdbListScoresStore.OPENED_AGAIN_MS - 1
        device.store.answer(title, opened = true)
        assertEquals(1, mdbList.questions.size)
        now += 1
        mdbList.score = { 91 }
        assertEquals(91, device.store.answer(title, opened = true)?.scores?.get("trakt"))
        device.store.answer(title, opened = true)
        assertEquals(2, mdbList.questions.size)
    }

    @Test
    fun aPageAndAHeroThatAskTogetherShareQuestions() = runTest {
        val device = device()
        val titles = (1..405).map { MdbListTitleRef("imdb", "movie", "tt$it") }
        val answers = titles.map { async { device.store.answer(it, opened = false) } }.awaitAll()
        assertTrue(answers.all { it != null })
        assertEquals(listOf(200, 200, 5), mdbList.questions.map { it.ids.size })

        val opened = (1..3).map { async { device.store.answer(title, opened = true) } }
        assertTrue(opened.awaitAll().all { it != null })
        assertEquals(4, mdbList.questions.size)
    }

    @Test
    fun aPageDoesNotWaitLongAndTheAnswerStillArrives() = runTest {
        val gate = CompletableDeferred<Unit>()
        mdbList.beforeAnswer = { gate.await() }
        val device = device()
        val start = currentTime
        assertNull(device.store.answer(title, opened = true))
        assertEquals(MdbListScoresStore.ANSWER_WAIT_MS, currentTime - start)
        // A caller that goes away does not end the question either.
        gate.complete(Unit)
        runCurrent()
        assertEquals(80, device.store.scores.value[title]?.scores?.get("trakt"))
    }

    @Test
    fun aFailureLeavesNothingBehindAndTheNextVisitAsksAgain() = runTest {
        val device = device()
        mdbList.status = 500
        assertNull(device.store.answer(title, opened = true))
        mdbList.status = 200
        mdbList.body = { "invalid json" }
        assertNull(device.store.answer(title, opened = true))
        mdbList.body = null
        assertEquals(80, device.store.answer(title, opened = true)?.scores?.get("trakt"))
        assertEquals(3, mdbList.questions.size)
    }

    @Test
    fun aPageIsAskedAboutUnderTheNumberOfItsPoster() {
        fun ref(id: String, type: String, imdbId: String? = null, fallback: String = id) =
            MdbListMetadataService.titleRef(MetaDetails(id = id, type = type, name = "Name", imdbId = imdbId), fallback)
        assertEquals(MdbListTitleRef("imdb", "show", "tt12"), ref("tt12", "series"))
        assertEquals(MdbListTitleRef("tmdb", "movie", "7"), ref("tmdb:7", "movie", imdbId = "tt12"))
        assertEquals(MdbListTitleRef("imdb", "show", "tt12"), ref("kitsu:9", "anime", imdbId = "tt12"))
        assertEquals(MdbListTitleRef("imdb", "movie", "tt12"), ref("other:9", "movie", fallback = "tt12"))
        assertNull(ref("kitsu:9", "anime"))
    }

    private fun TestScope.device() = MdbListTestDevice(backgroundScope, mdbList, { now })

    private companion object {
        val MEDIA = """[{
            "ids":{"imdb":"tt1234567","mal":null},"certification":"R",
            "ratings":[
                {"source":"popcorn","value":89},
                {"source":"imdb","value":8.1,"score":81},
                {"source":"tmdb","value":78},
                {"source":"trakt","value":81},
                {"source":"tomatoes","value":92},
                {"source":"metacritic","value":75},
                {"source":"letterboxd","value":8.4,"score":84},
                {"source":"myanimelist","value":8.53}
            ],
            "keywords":["certified-fresh",{"name":"mdblist.certified-hot"}]
        }]"""
    }
}
