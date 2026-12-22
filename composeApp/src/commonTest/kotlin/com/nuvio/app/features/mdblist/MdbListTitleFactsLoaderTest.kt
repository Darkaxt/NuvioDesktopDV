package com.nuvio.app.features.mdblist

import com.nuvio.app.features.catalog.CatalogTitleFacts
import com.nuvio.app.features.home.MetaPreview
import io.ktor.utils.io.errors.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MdbListTitleFactsLoaderTest {
    private val harness = MdbListTestHarness()
    private val requests = mutableListOf<String>()
    private var respond: suspend () -> String = { SHOWS }
    private val client = MdbListRatingsClient(
        harness.api,
        harness.store,
        getText = { error("not used") },
        postJson = { url, _ -> requests += url.substringBefore('?'); respond() },
    )

    @Test
    fun scoresArePercentagesAndUnknownTitlesAreNotAskedAgain() = runTest {
        val loader = loader()
        val items = listOf(show("tt10850932"), show("tt999"))
        loader.request(items)
        assertTrue(loader.state.value.isLoading)
        runCurrent()
        loader.request(items)
        runCurrent()

        val state = loader.state.value
        assertEquals(
            CatalogTitleFacts(mapOf("imdb" to 87, "trakt" to 88, "letterboxd" to 86), "TV-MA"),
            state.facts["series:tt10850932"],
        )
        assertEquals(CatalogTitleFacts(), state.facts["series:tt999"])
        assertFalse(state.isLoading || state.failed)
        assertEquals(listOf("https://api.mdblist.com/imdb/show/"), requests)
    }

    @Test
    fun tmdbTitlesAreAskedByTheirOwnId() = runTest {
        val loader = loader()
        loader.request(listOf(show("tmdb:94796"), show("kitsu:1")))
        runCurrent()

        assertEquals(listOf("https://api.mdblist.com/tmdb/show/"), requests)
        assertEquals(87, loader.state.value.facts["series:tmdb:94796"]?.scores?.get("imdb"))
        assertNull(loader.state.value.facts["series:kitsu:1"])
    }

    @Test
    fun aFailureIsReportedAndNothingIsAskedUntilRetry() = runTest {
        val loader = loader()
        respond = { throw IOException("quota") }
        loader.request(listOf(show("tt10850932")))
        runCurrent()
        assertTrue(loader.state.value.failed)
        loader.request(listOf(show("tt10850932")))
        runCurrent()
        assertEquals(1, requests.size)

        respond = { SHOWS }
        loader.retry()
        loader.request(listOf(show("tt10850932")))
        runCurrent()
        assertFalse(loader.state.value.failed)
        assertEquals(1, loader.state.value.facts.size)
    }

    @Test
    fun clearingDropsAnAnswerThatIsStillOnItsWay() = runTest {
        val gate = CompletableDeferred<Unit>()
        val loader = loader()
        respond = { gate.await(); SHOWS }
        loader.request(listOf(show("tt10850932")))
        runCurrent()
        loader.clear()
        gate.complete(Unit)
        runCurrent()
        assertEquals(MdbListTitleFactsState(), loader.state.value)
    }

    private fun TestScope.loader() =
        MdbListTitleFactsLoader(client, backgroundScope) { MdbListRatingsCredential.ApiKey("test-key") }

    private fun show(id: String) = MetaPreview(id = id, type = "series", name = id)

    private companion object {
        const val SHOWS = """[{"ids":{"imdb":"tt10850932","trakt":152703,"tmdb":94796,"mal":null},"certification":"TV-MA",
            "ratings":[{"source":"imdb","value":8.7,"score":87},{"source":"metacritic","value":null,"score":null},
            {"source":"trakt","value":88,"score":88},{"source":"letterboxd","value":8.6,"score":86}]}]"""
    }
}
