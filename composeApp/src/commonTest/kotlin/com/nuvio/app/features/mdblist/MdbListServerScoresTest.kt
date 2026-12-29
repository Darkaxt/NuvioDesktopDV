package com.nuvio.app.features.mdblist

import com.nuvio.app.features.catalog.CatalogAgeFilter
import com.nuvio.app.features.catalog.CatalogFilter
import com.nuvio.app.features.catalog.CatalogSortedFacts
import com.nuvio.app.features.catalog.applyCatalogFilter
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.mdblist.MdbListTestScoresServer.Companion.ok
import com.nuvio.app.features.mdblist.MdbListTestScoresServer.Companion.without
import io.ktor.utils.io.errors.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The three tables of "The scores server" in docs/POSTER_SCORES_SPEC.md, with counted questions at both fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class MdbListServerScoresTest {
    private var now = 1_800_000_000_000L
    private val server = MdbListTestScoresServer()
    private val mdbList = MdbListTestServer { now }
    private val pair = requireNotNull(MdbListServer.of("https://scores.example", "server-key"))

    private val title = imdbTitles(1..1).single()
    private val asked get() = server.questions.size to mdbList.questions.size

    // The answer, one test for each row and what follows from it.

    @Test
    fun okAndNoneAreKeptWithTheTimeMdbListGaveThem() = runTest {
        val device = device()
        server.entry = { if (it.endsWith("tt1")) ok(it, 64, age = 3_600) else """{"title":"$it","state":"none","age":7200}""" }
        val row = imdbTitles(1..2)
        view(device, row)
        assertEquals(
            listOf(
                MdbListTitleScores(mapOf("trakt" to 64), "PG", now - 3_600_000),
                MdbListTitleScores(givenAtEpochMs = now - 7_200_000),
            ),
            row.map { device.store.scores.value[it] },
        )
        assertEquals(1 to 0, asked)
        // Both are fresh until they are a day old, also after a restart.
        now += MdbListTitleScores.FRESH_MS - 7_200_001
        val restarted = device.restarted()
        view(restarted, row)
        assertEquals(1 to 0, asked)
        now += 1
        view(restarted, row)
        assertEquals(listOf("imdb:movie:tt2"), server.questions.last().titles.take(1))
        assertEquals(2 to 0, asked)
    }

    @Test
    fun pendingShowsOlderScoresAndIsAskedAgainOnlyAtTheServer() = runTest {
        val device = device()
        server.entry = { ok(it, 40, age = 30 * 3_600, state = "pending") }
        val shown = show(device, title)
        assertEquals(40, device.score())
        assertEquals(1 to 0, asked)
        // Views of the same title do not ask between the repeats.
        view(device, listOf(title))
        assertEquals(1 to 0, asked)
        for ((wait, count) in listOf(3_000L to 2, 10_000L to 3, 30_000L to 4)) {
            advanceTimeBy(wait - 1_000)
            assertEquals(count - 1 to 0, asked, "just before $wait")
            advanceTimeBy(1_001)
            runCurrent()
            assertEquals(count to 0, asked, "after $wait")
        }
        advanceTimeBy(600_000)
        assertEquals(4 to 0, asked)
        // The next view asks again, and the answer that comes then ends it.
        server.entry = { ok(it, 81) }
        shown.cancel()
        show(device, title)
        assertEquals(5 to 0, asked)
        assertEquals(81, device.score())
        advanceTimeBy(600_000)
        assertEquals(5 to 0, asked)
    }

    @Test
    fun onlyTitlesStillOnTheScreenAreAskedAgain() = runTest {
        val device = device()
        server.entry = { without(it, "pending") }
        val row = imdbTitles(1..4)
        val first = backgroundScope.launch { device.store.show(row.take(1), row) }
        backgroundScope.launch { device.store.show(row.subList(1, 2), row) }
        settle()
        assertEquals(4, server.questions.single().titles.size)
        first.cancel()
        advanceTimeBy(3_100)
        runCurrent()
        assertEquals(listOf("imdb:movie:tt2"), server.questions.last().titles)
        assertEquals(2 to 0, asked)
        assertTrue(device.store.scores.value.isEmpty())
        // A title that came along without being seen is asked for as soon as it is.
        view(device, row.takeLast(1))
        assertEquals(3 to 0, asked)
    }

    @Test
    fun aSlowPendingAnswerCausesNoDirectQuestion() = runTest {
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { gate.await() }
        server.entry = { without(it, "pending") }
        val device = device()
        show(device, title)
        advanceTimeBy(4_000)
        gate.complete(Unit)
        runCurrent()
        advanceTimeBy(600_000)
        assertEquals(4 to 0, asked)
    }

    @Test
    fun unavailableShowsOlderScoresAndHoldsBackPostersButNoOpenedTitle() = runTest {
        val device = device()
        server.retryAfter = 7_200
        server.entry = { ok(it, 40, age = 30 * 3_600, state = "unavailable") }
        view(device, listOf(title))
        assertEquals(40, device.score())
        view(device, imdbTitles(1..9))
        now += 7_199_000
        view(device, imdbTitles(1..9))
        assertEquals(1 to 0, asked)
        server.entry = { ok(it, 77) }
        assertEquals(77, device.store.answer(imdbTitles(5..5).single(), opened = true)?.scores?.get("trakt"))
        assertEquals(2 to 0, asked)
        now += 1_000
        view(device, listOf(title))
        assertEquals(77, device.score())
        assertEquals(3 to 0, asked)
    }

    @Test
    fun whatIsNotUnderstoodIsNeverKeptAsNoScoresOrNoAgeRating() = runTest {
        val broken = listOf<(String) -> String>(
            { without(it, "pending") },
            { without(it, "unavailable") },
            { without(it, "none") },
            { without(it, "ok") },
            { """{"title":"$it","state":"asleep","age":1}""" },
            { """{"title":"$it","state":"ok","age":1,"ratings":[]}""" },
            { """{"title":"$it","state":"ok","age":1,"certification":null}""" },
            { """{"title":"$it","state":"ok","age":-5,"ratings":[],"certification":null}""" },
            { """{"title":"$it","state":"ok","age":1,"ratings":[{"value":3}],"certification":null}""" },
            { """{"title":"$it","age":1}""" },
            { """{"title":"imdb:movie:tt99","state":"none","age":1}""" },
            { "7" },
        )
        for ((index, entry) in broken.withIndex()) {
            val device = device()
            server.entry = entry
            view(device, listOf(title))
            assertTrue(device.store.scores.value.isEmpty(), "entry $index")
            assertTrue(device.storage.files[MdbListScoresStorage.TITLES].isNullOrEmpty(), "entry $index")
        }
        assertEquals(0, mdbList.questions.size)
        // The same for a whole answer; then MDBList itself is asked.
        for (answer in listOf("", "<html>", "[]", "{}", """{"titles":7}""")) {
            val device = device()
            server.answer = { answer }
            mdbList.questions.clear()
            view(device, listOf(title))
            assertEquals(80, device.score(), answer)
            assertEquals(1, mdbList.questions.size)
        }
    }

    // "What happens / Next".

    @Test
    fun atTheLimitTheServerIsAskedForWhatItHasEveryTenMinutesAndMdbListNever() = runTest {
        val device = device()
        val stored = imdbTitles(2..2).single()
        server.upstream = "limit"
        server.retryAfter = 1_800
        server.entry = { if (it.endsWith("tt2")) ok(it, 64) else without(it, "unavailable") }
        view(device, listOf(title))
        device.store.answer(title, opened = true)
        device.store.request(listOf(title))
        settle()
        assertTrue(device.store.state.value.failed)
        now += 599_000
        view(device, listOf(title, stored))
        assertEquals(1 to 0, asked)
        now += 1_000
        view(device, listOf(title, stored))
        assertEquals(2 to 0, asked)
        assertEquals(64, device.store.scores.value[stored]?.scores?.get("trakt"))
        // The limit still holds: the opened title without an answer does not go to MDBList now either.
        assertNull(device.store.answer(title, opened = true)?.scores?.get("trakt"))
        assertEquals(2 to 0, asked)
        // A shorter time than ten minutes counts as named.
        now += 600_000
        server.retryAfter = 120
        view(device, listOf(title))
        assertEquals(3 to 0, asked)
        now += 119_000
        view(device, listOf(title))
        assertEquals(3 to 0, asked)
        now += 1_000
        server.upstream = "ok"
        server.entry = { ok(it, 70) }
        view(device, listOf(title))
        assertEquals(4 to 0, asked)
        assertEquals(70, device.score())
    }

    @Test
    fun withoutAnUpstreamOnlyOpenedTitlesGoToMdbList() = runTest {
        for (upstream in listOf("key_refused", "unreachable")) {
            server.questions.clear()
            mdbList.questions.clear()
            val device = device()
            server.upstream = upstream
            server.retryAfter = 600
            server.entry = { without(it, "unavailable") }
            view(device, listOf(title))
            assertEquals(1 to 0, asked, upstream)
            assertEquals(80, device.store.answer(title, opened = true)?.scores?.get("trakt"), upstream)
            assertEquals(1 to 1, asked, upstream)
            now += 600_000
            view(device, imdbTitles(3..3))
            assertEquals(2 to 1, asked, upstream)
        }
    }

    @Test
    fun withoutAConnectionMdbListIsAskedAndTheServerAfterFiveMinutes() = runTest {
        val failures = listOf<() -> Unit>(
            { server.beforeAnswer = { throw IOException("refused") } },
            { server.status = 404 }, { server.status = 500 }, { server.status = 503 }, { server.status = 422 },
            { server.status = 302 },
        )
        for ((index, fail) in failures.withIndex()) {
            server.questions.clear()
            mdbList.questions.clear()
            server.status = 200
            server.beforeAnswer = {}
            val device = device()
            fail()
            view(device, listOf(title))
            assertEquals(80, device.score(), "failure $index")
            assertEquals(1 to 1, asked, "failure $index")
            now += MdbListServerSource.NO_CONNECTION_MS - 1
            view(device, imdbTitles(2..2))
            assertEquals(1 to 2, asked, "failure $index")
            now += 1
            server.status = 200
            server.beforeAnswer = {}
            view(device, imdbTitles(3..3))
            assertEquals(2 to 2, asked, "failure $index")
        }
    }

    @Test
    fun afterAChangeOfTheAddressTheServerIsAskedAtOnce() = runTest {
        server.status = 503
        val device = device()
        view(device, listOf(title))
        device.ownServer = MdbListServer.of("https://new.example", "server-key")
        server.status = 200
        view(device, listOf(title))
        assertEquals("https://new.example/films/scores", server.questions.last().url)
        assertEquals(2 to 1, asked)
        assertEquals(60, device.score())
    }

    @Test
    fun withoutAnAnswerInFiveSecondsTheServerIsAskedOnceMoreAndThenMdbList() = runTest {
        server.beforeAnswer = { awaitCancellation() }
        val device = device()
        show(device, title)
        assertEquals(1 to 0, asked)
        advanceTimeBy(9_900)
        assertEquals(1 to 0, asked)
        advanceTimeBy(101)
        runCurrent()
        assertEquals(2 to 0, asked)
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(2 to 1, asked)
        view(device, imdbTitles(2..2))
        assertEquals(2 to 2, asked)

        // The second question can be the one that is answered.
        val other = device()
        server.beforeAnswer = { if (server.questions.size == 3) awaitCancellation() }
        show(other, title)
        advanceTimeBy(10_001)
        runCurrent()
        assertEquals(60, other.score())
        assertEquals(4 to 2, asked)
    }

    @Test
    fun aRefusedKeyLeavesTheServerAloneUntilAddressOrKeyChange() = runTest {
        for (status in listOf(401, 403)) {
            server.questions.clear()
            mdbList.questions.clear()
            val device = device()
            server.status = status
            view(device, listOf(title))
            assertEquals(1 to 1, asked)
            assertEquals(pair, device.serverSource.refused.value)
            now += 3 * MdbListTitleScores.FRESH_MS
            view(device, listOf(title))
            assertEquals(1 to 2, asked)
            server.status = 200
            device.ownServer = MdbListServer.of("https://scores.example", "better-key")
            view(device, imdbTitles(5..5))
            assertEquals(2 to 2, asked)
            assertEquals("better-key", server.questions.last().key)
        }
    }

    // "Who may ask".

    @Test
    fun oneDecisionSaysWhoMayBeAsked() {
        val key = MdbListRatingsCredential.ApiKey("key-one")
        val off = MdbListSettings(enabled = false, apiKey = "key-one", server = pair)
        assertNull(off.scoresAccess())
        assertFalse(off.isActive)
        val on = off.copy(enabled = true)
        assertEquals(MdbListScoresAccess(pair, key), on.scoresAccess())
        assertEquals(MdbListScoresAccess(pair, null), on.copy(apiKey = "").scoresAccess())
        assertTrue(on.copy(apiKey = "").isActive)
        assertEquals(MdbListScoresAccess(null, key), on.copy(server = null).scoresAccess())
        assertNull(on.copy(apiKey = "", server = null).scoresAccess())
        assertFalse(on.copy(apiKey = "", server = null).isActive)
    }

    @Test
    fun everyPlaceAsksWhomTheTableNames() = runTest {
        val places = mapOf<String, suspend (MdbListTestDevice) -> Unit>(
            "poster" to { view(it, listOf(title)) },
            "filter bar" to { it.store.request(listOf(title)) },
            "hero" to { it.store.answer(title, opened = false) },
            "title page" to { it.store.answer(title, opened = true) },
        )
        server.status = 503
        for ((place, ask) in places) {
            for ((hasServer, hasKey) in listOf(true to true, true to false, false to true, false to false)) {
                server.questions.clear()
                mdbList.questions.clear()
                val device = device()
                if (!hasServer) device.ownServer = null
                if (!hasKey) device.key = null
                ask(device)
                settle()
                val expected = (if (hasServer) 1 else 0) to (if (hasKey) 1 else 0)
                assertEquals(expected, asked, "$place, server=$hasServer, key=$hasKey")
                assertTrue(server.questions.all { it.opened == (place == "title page") }, place)
            }
        }
    }

    @Test
    fun retryOfTheFilterBarAsksInTheSameOrder() = runTest {
        server.status = 503
        mdbList.status = 500
        val device = device()
        device.store.request(listOf(title))
        settle()
        assertTrue(device.store.state.value.failed)
        assertEquals(1 to 1, asked)
        now += MdbListServerSource.NO_CONNECTION_MS
        server.status = 200
        device.store.retry()
        device.store.request(listOf(title))
        settle()
        assertEquals(2 to 1, asked)
        assertFalse(device.store.state.value.failed)
    }

    // Titles, sessions and keys.

    @Test
    fun oneQuestionTakesTitlesOfAllKindsAndMdbListGetsOneForEach() = runTest {
        val device = device()
        val mixed = imdbTitles(1..2) + tmdbTitles(3..4, "show") + tmdbTitles(5..6)
        view(device, mixed)
        assertEquals(mixed.map { "${it.idProvider}:${it.mediaType}:${it.id}" }, server.questions.single().titles)
        view(device, imdbTitles(1_000..1_404))
        assertEquals(listOf(6, 200, 200, 5), server.questions.map { it.titles.size })

        val offline = device()
        server.status = 503
        view(offline, mixed)
        assertEquals(listOf("imdb/movie", "tmdb/show", "tmdb/movie"), mdbList.questions.map { it.kind })
        assertTrue(mixed.all { it in offline.store.scores.value })
        // With the server left alone, questions are filled up by kind again.
        view(offline, imdbTitles(11..11), imdbTitles(11..15) + tmdbTitles(11..15))
        assertEquals("imdb/movie" to 5, mdbList.questions.last().let { it.kind to it.ids.size })
    }

    @Test
    fun anOlderAnswerOfTheServerNeverReplacesANewerDirectOne() = runTest {
        val device = device()
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { if (it.opened) throw IOException("down") else gate.await() }
        server.entry = { ok(it, 30, age = 3_600) }
        view(device, listOf(title))
        mdbList.score = { 90 }
        assertEquals(90, device.store.answer(title, opened = true)?.scores?.get("trakt"))
        gate.complete(Unit)
        settle()
        assertEquals(90, device.score())
        assertEquals(2 to 1, asked)
    }

    @Test
    fun aPendingAgeRatingHidesTheTitleFromAChildInsteadOfPassingIt() = runTest {
        val device = device()
        backgroundScope.launch { device.store.showFilterBar() }
        server.entry = { if (it.endsWith("tt1")) ok(it, 60, certification = "G") else without(it, "pending") }
        val films = (1..2).map { MetaPreview(id = "tt$it", type = "movie", name = "Film $it") }
        val filter = CatalogFilter(age = CatalogAgeFilter.entries.first { 0 in it.ages && 18 !in it.ages })
        fun filtered() = applyCatalogFilter(
            films, filter, CatalogSortedFacts().of(films, device.store.state.value, now), canLoadFacts = { true },
        )
        device.store.request(imdbTitles(1..2))
        settle()
        assertEquals(listOf("tt1"), filtered().items.map { it.id })
        assertEquals(listOf("tt2"), filtered().pending.map { it.id })
        assertTrue(device.store.state.value.isLoading)
        // The list asks again by itself while it is open.
        server.entry = { ok(it, 60, certification = "R") }
        advanceTimeBy(3_001)
        runCurrent()
        assertEquals(listOf("imdb:movie:tt2"), server.questions.last().titles)
        assertEquals(listOf("tt1"), filtered().items.map { it.id })
        assertTrue(filtered().pending.isEmpty())
        assertFalse(device.store.state.value.isLoading || device.store.state.value.failed)
        assertEquals(2 to 0, asked)
    }

    @Test
    fun theFilterBarGivesUpAfterTheRepeatsAndAsksNothingOnceItsListWasLeft() = runTest {
        val device = device()
        val bar = backgroundScope.launch { device.store.showFilterBar() }
        server.entry = { without(it, "pending") }
        device.store.request(listOf(title))
        settle()
        advanceTimeBy(43_100)
        runCurrent()
        assertEquals(4 to 0, asked)
        assertTrue(device.store.state.value.failed)

        device.store.retry()
        device.store.request(listOf(title))
        settle()
        assertEquals(5 to 0, asked)
        bar.cancel()
        runCurrent()
        assertFalse(device.store.state.value.isLoading || device.store.state.value.failed)
        advanceTimeBy(600_000)
        assertEquals(5 to 0, asked)
    }

    @Test
    fun aChangeOfProfileAddressOrKeyDropsTheOpenQuestionAndItsAnswer() = runTest {
        val changes = listOf<(MdbListTestDevice) -> Unit>(
            { it.ownServer = MdbListServer.of("https://new.example", "server-key") },
            { it.ownServer = MdbListServer.of("https://scores.example", "other-key") },
            { it.ownServer = null },
            { it.key = "key-two" },
        )
        for ((index, change) in changes.withIndex()) {
            val gate = CompletableDeferred<Unit>()
            server.beforeAnswer = { gate.await() }
            val device = device()
            show(device, title)
            change(device)
            device.store.sync()
            gate.complete(Unit)
            settle()
            assertTrue(device.store.scores.value.isEmpty(), "change $index")
            assertTrue(device.storage.files[MdbListScoresStorage.TITLES].isNullOrEmpty(), "change $index")
        }
    }

    @Test
    fun scoresOfOneServerAreNotShownForAnotherAndNoKeyIsStoredWithThem() = runTest {
        val device = device()
        view(device, listOf(title))
        device.key = null
        device.store.sync()
        settle()
        assertNull(device.score())
        view(device, listOf(title))
        assertEquals(60, device.score())
        assertEquals(2 to 0, asked)
        val files = device.storage.files.values.joinToString()
        for (secret in listOf("server-key", "scores.example", "key-one")) assertFalse(secret in files, secret)
        for (shown in listOf(pair, MdbListScoresAccess(pair, MdbListRatingsCredential.ApiKey("key-one")),
            MdbListSettings(server = pair))) {
            assertFalse("server-key" in "$shown" || "scores.example" in "$shown" || "key-one" in "$shown")
        }
    }

    @Test
    fun eachKeyGoesOnlyToItsOwnAddress() = runTest {
        val device = device()
        server.status = 503
        view(device, listOf(title))
        val question = server.questions.single()
        assertEquals("https://scores.example/films/scores", question.url)
        assertEquals("server-key", question.key)
        assertEquals("""{"titles":["imdb:movie:tt1"],"opened":false}""", question.body)
        assertEquals("key-one", mdbList.questions.single().key)
    }

    @Test
    fun theSettingsSayWhatTheServerAnswered() = runTest {
        val source = MdbListServerSource(server) { now }
        suspend fun check(prepare: () -> Unit): MdbListServerCheck {
            server.status = 200
            server.upstream = "ok"
            server.beforeAnswer = {}
            prepare()
            return source.check(pair)
        }
        assertEquals(MdbListServerCheck.CONNECTED, check {})
        assertEquals(MdbListServerCheck.CONNECTED, check { server.upstream = "limit" })
        assertEquals(MdbListServerCheck.WRONG_KEY, check { server.status = 401 })
        assertEquals(pair, source.refused.value)
        assertEquals(MdbListServerCheck.NO_MDBLIST_KEY, check { server.status = 404 })
        assertEquals(MdbListServerCheck.NO_MDBLIST_KEY, check { server.upstream = "key_refused" })
        assertEquals(MdbListServerCheck.NOT_REACHABLE, check { server.status = 502 })
        assertEquals(MdbListServerCheck.NOT_REACHABLE, check { server.beforeAnswer = { throw IOException("down") } })
        assertEquals(MdbListServerCheck.NOT_REACHABLE, check { server.beforeAnswer = { awaitCancellation() } })

        // A check that finds the server working ends the wait for it.
        val question = MdbListScoresQuestion(listOf(title), MdbListScoresAccess(pair))
        server.beforeAnswer = {}
        server.status = 503
        source.ask(question)
        val before = server.questions.size
        source.ask(question)
        assertEquals(before, server.questions.size)
        assertEquals(MdbListServerCheck.CONNECTED, check {})
        source.ask(question)
        assertEquals(before + 2, server.questions.size)
        assertNull(source.refused.value)
    }

    @Test
    fun onlyHttpsAddressesWithoutAnythingHiddenAreTaken() {
        for ((typed, used) in mapOf(
            " https://Scores.Example/ " to "https://scores.example",
            "scores.example" to "https://scores.example",
            "scores.example:8443/films/" to "https://scores.example:8443/films",
            "HTTPS://scores.example:443" to "https://scores.example",
            "http://scores.example" to null,
            "ftp://scores.example" to null,
            "https://user:word@scores.example" to null,
            "https://scores.example?x=1" to null,
            "https://scores.example/#a" to null,
            "https://scores example" to null,
            "https://" to null,
            "" to null,
        )) assertEquals(used, MdbListServer.normalizeAddress(typed), typed)
        assertNull(MdbListServer.of("https://scores.example", " "))
        assertNull(MdbListServer.of("https://scores.example", "two\nlines"))
    }

    private fun MdbListTestDevice.score() = store.scores.value[title]?.scores?.get("trakt")

    private fun TestScope.device() =
        MdbListTestDevice(backgroundScope, mdbList, { now }, ownServer = pair, ownServerHttp = server)

    private fun TestScope.show(device: MdbListTestDevice, title: MdbListTitleRef) =
        backgroundScope.launch { device.store.show(listOf(title), emptyList()) }.also { settle() }

    private fun TestScope.view(
        device: MdbListTestDevice,
        titles: List<MdbListTitleRef>,
        around: List<MdbListTitleRef> = emptyList(),
    ) {
        device.store.want(titles, around)
        settle()
    }

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(MdbListScoresStore.JOIN_MS)
        runCurrent()
    }
}
