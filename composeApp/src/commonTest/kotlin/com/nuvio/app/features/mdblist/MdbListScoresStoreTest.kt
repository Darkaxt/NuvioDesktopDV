package com.nuvio.app.features.mdblist

import io.ktor.utils.io.errors.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MdbListScoresStoreTest {
    private var now = 1_800_000_000_000L
    private val server = MdbListTestServer { now }

    @Test
    fun severalRowsShareOneQuestionPerKindFilledWithTheTitlesAround() = runTest {
        val device = device()
        val row = imdbTitles(1..150)
        showPosters(device.store, row.take(6), row)
        runCurrent()
        advanceTimeBy(200)
        showPosters(device.store, imdbTitles(501..506), imdbTitles(501..700))
        showPosters(device.store, tmdbTitles(1..3, "show"), tmdbTitles(1..40, "show") + imdbTitles(900..910, "show"))
        advanceTimeBy(99)
        assertTrue(server.questions.isEmpty())
        settle()

        assertEquals(listOf("imdb/movie" to 200, "tmdb/show" to 40), server.questions.map { it.kind to it.ids.size })
        assertTrue(server.questions.first().ids.containsAll((1..6).map { "tt$it" } + (501..506).map { "tt$it" }))
        assertEquals(mapOf("trakt" to 80), device.store.scores.value[row.first()]?.scores)
        assertEquals("PG-13", device.store.scores.value[row.first()]?.ageRating)
    }

    @Test
    fun theTitlesThatFollowOnTheScreenComeFirst() = runTest {
        val device = device()
        val list = imdbTitles(1..1_000)
        showPosters(device.store, list.subList(500, 510), list)
        settle()
        assertEquals((501..700).map { "tt$it" }, server.questions.single().ids)
    }

    @Test
    fun aTitleOfAnOpenQuestionIsNotAskedAgainByPostersOrFilterBar() = runTest {
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { gate.await() }
        val device = device()
        val row = imdbTitles(1..10)
        showPosters(device.store, row, row)
        settle()
        showPosters(device.store, row, row)
        device.request(row)
        settle()
        assertTrue(device.store.state.value.isLoading)
        assertEquals(1, server.questions.size)
        gate.complete(Unit)
        settle()
        assertEquals(1, server.questions.size)
        assertFalse(device.store.state.value.isLoading)
    }

    @Test
    fun answersAndUnknownTitlesAreRememberedForADayAndOverARestart() = runTest {
        server.body = { """[{"ids":{"imdb":"tt1"},"ratings":[{"source":"imdb","value":8.7}]}]""" }
        val first = device()
        val row = imdbTitles(1..2)
        showPosters(first.store, row, row)
        settle()
        assertEquals(mapOf("imdb" to 87), first.store.scores.value[row[0]]?.scores)
        assertEquals(emptyMap(), first.store.scores.value[row[1]]?.scores)

        now += MdbListTitleScores.FRESH_MS - 1
        val second = first.restarted()
        showPosters(second.store, row, row)
        settle()
        assertEquals(mapOf("imdb" to 87), second.store.scores.value[row[0]]?.scores)
        assertEquals(1, server.questions.size)

        now += 1
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { gate.await() }
        showPosters(second.store, row, row)
        settle()
        assertEquals(2, server.questions.size)
        // The old answer shows until the new one is there.
        assertEquals(mapOf("imdb" to 87), second.store.scores.value[row[0]]?.scores)
        gate.complete(Unit)
        settle()
        assertEquals(now, second.store.scores.value[row[0]]?.givenAtEpochMs)
    }

    @Test
    fun withoutAConnectionOldAnswersShowAndPostersAskLessAndLess() = runTest {
        val device = device()
        val row = imdbTitles(1..5)
        showPosters(device.store, row, row)
        settle()
        now += 2 * MdbListTitleScores.FRESH_MS
        server.beforeAnswer = { throw IOException("offline") }
        val offline = device.restarted()
        fun asked(): Int = server.questions.size
        showPosters(offline.store, row, row); settle()
        assertEquals(2, asked())
        assertEquals(80, offline.store.scores.value[row[0]]?.scores?.get("trakt"))
        assertFalse(offline.store.state.value.failed)
        now += MdbListScoresStore.FIRST_PAUSE_MS - 1
        showPosters(offline.store, row, row); settle()
        assertEquals(2, asked())
        now += 1
        showPosters(offline.store, row, row); settle()
        assertEquals(3, asked())
        now += MdbListScoresStore.FIRST_PAUSE_MS
        showPosters(offline.store, row, row); settle()
        assertEquals(3, asked())
        server.beforeAnswer = {}
        now += MdbListScoresStore.FIRST_PAUSE_MS
        showPosters(offline.store, row, row); settle()
        assertEquals(now, offline.store.scores.value[row[0]]?.givenAtEpochMs)
    }

    @Test
    fun anAnswerNeverReachesAnotherAccount() = runTest {
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { if (it.key == "key-one") gate.await() }
        server.score = { 70 }
        val device = device()
        val row = imdbTitles(1..5)
        showPosters(device.store, row, row)
        settle()
        device.key = "key-two"
        gate.complete(Unit)
        settle()
        assertTrue(device.store.scores.value.isEmpty())
        assertNull(device.storage.files[MdbListScoresStorage.TITLES])

        server.score = { 90 }
        showPosters(device.store, row, row)
        settle()
        assertEquals(90, device.store.scores.value[row[0]]?.scores?.get("trakt"))
        device.key = null
        device.store.sync()
        settle()
        assertTrue(device.store.scores.value.isEmpty())
        showPosters(device.store, row, row)
        settle()
        assertEquals(2, server.questions.size)
        device.key = "key-two"
        device.store.sync()
        settle()
        assertEquals(90, device.store.scores.value[row[0]]?.scores?.get("trakt"))
        assertFalse(device.storage.files.values.any { "key-two" in it })
    }

    @Test
    fun aNewerAnswerOfATitlePageIsKeptAndALateOlderOneIgnored() = runTest {
        val gate = CompletableDeferred<Unit>()
        val device = device()
        val byImdb = imdbTitles(1..1)
        val byTmdb = tmdbTitles(7..7)
        showPosters(device.store, byImdb)
        settle()
        now += MdbListTitleScores.FRESH_MS
        server.beforeAnswer = { gate.await() }
        showPosters(device.store, byImdb)
        settle()
        now += 1_000
        // The page of the title under its other number does not wait for the question of the posters.
        server.beforeAnswer = {}
        server.body = { """[{"ids":{"imdb":"tt1","tmdb":7},"certification":"R","ratings":[{"source":"trakt","value":91}]}]""" }
        assertEquals(91, device.store.answer(byTmdb[0], opened = true)?.scores?.get("trakt"))
        server.body = null
        gate.complete(Unit)
        settle()

        val scores = device.store.scores.value
        assertEquals(91, scores[byImdb[0]]?.scores?.get("trakt"))
        // The same title under its other number followed, and the late answer changed neither.
        assertEquals(91, scores[byTmdb[0]]?.scores?.get("trakt"))
        assertEquals("R", scores[byImdb[0]]?.ageRating)
        val restarted = device.restarted().apply { store.sync() }
        settle()
        assertEquals(scores, restarted.store.scores.value)
    }

    @Test
    fun aFailureOfTheFilterBarIsReportedAndNothingIsAskedUntilRetry() = runTest {
        val device = device()
        server.status = 500
        device.request(imdbTitles(1..1))
        assertTrue(device.store.state.value.isLoading)
        settle()
        assertTrue(device.store.state.value.failed)
        device.request(imdbTitles(1..1))
        settle()
        assertEquals(1, server.questions.size)
        server.status = 200
        device.store.retry(device.bar)
        device.request(imdbTitles(1..405))
        settle()
        assertFalse(device.store.state.value.failed || device.store.state.value.isLoading)
        assertEquals(listOf(200, 200, 5), server.questions.drop(1).map { it.ids.size })
    }

    @Test
    fun clearingDropsTheQuestionOfTheFilterBar() = runTest {
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { gate.await() }
        val device = device()
        device.request(imdbTitles(1..1))
        settle()
        device.store.clear()
        gate.complete(Unit)
        settle()
        assertEquals(MdbListScoresState(session = 1), device.store.state.value)
    }

    @Test
    fun aViewThatComesDuringAWipeDoesNotBringTheOldScoresBack() = runTest(UnconfinedTestDispatcher()) {
        val storage = MdbListTestScoresStorage()
        val device = MdbListTestDevice(backgroundScope, server, { now }, storage)
        showPosters(device.store, imdbTitles(1..1))
        settle()
        assertEquals(1, device.store.scores.value.size)
        storage.beforeClear = { showPosters(device.store, imdbTitles(1..1)) }
        device.store.wipe()
        assertEquals(emptyMap(), device.store.scores.value)
        assertNull(storage.files[MdbListScoresStorage.TITLES])
        settle()
        assertEquals(1, server.questions.size)
    }

    @Test
    fun theDiskCopyIsBoundedAndADamagedOneCountsAsEmpty() = runTest {
        val device = MdbListTestDevice(backgroundScope, server, { now }, maxTitles = 100)
        showPosters(device.store, imdbTitles(1..80), emptyList())
        settle()
        now += 1_000
        showPosters(device.store, imdbTitles(201..280), emptyList())
        settle()
        assertEquals(160, device.store.scores.value.size)
        val restarted = device.restarted().apply { store.sync() }
        settle()
        assertEquals(100, restarted.store.scores.value.size)
        assertTrue(restarted.store.scores.value.keys.containsAll(imdbTitles(201..280)))

        listOf(MdbListScoresStorage.TITLES, MdbListScoresStorage.QUOTA).forEach { device.storage.files[it] = "{\"a\":[{\"ref\"" }
        val damaged = device.restarted()
        showPosters(damaged.store, imdbTitles(1..3), emptyList())
        settle()
        assertEquals(3, damaged.store.scores.value.size)
        damaged.store.wipe()
        // Each owner clears its own file.
        assertEquals(setOf(MdbListScoresStorage.QUOTA), device.storage.files.keys)
        damaged.quota.wipe()
        assertTrue(device.storage.files.isEmpty())
    }

    @Test
    fun theFirstSourceDecidesWhetherTheNextOneIsAsked() = runTest {
        val sources = TwoSources(this)
        assertEquals(60, sources.show(1))
        assertEquals(listOf("first"), sources.asked)

        sources.first = { throw IOException("down") }
        assertEquals(70, sources.show(2))
        // Posters leave a source that failed alone for a while, but not the others.
        assertEquals(70, sources.show(3))
        assertEquals(listOf("first", "first", "second", "second"), sources.asked)
        sources.asked.clear()
        now += MdbListScoresStore.FIRST_PAUSE_MS
        for ((next, expected) in listOf(
            MdbListNextSource.ALWAYS to 70, MdbListNextSource.NEVER to null, MdbListNextSource.OPENED_ONLY to null,
        )) {
            sources.first = { reply(it, MdbListTitleState.UNAVAILABLE, null, next) }
            assertEquals(expected, sources.show(10 + next.ordinal), "$next")
        }
        assertEquals(listOf("first", "second", "first", "first"), sources.asked)
    }

    @Test
    fun onlyTheTitlesLeftOpenGoToTheNextSourceAndPendingOnesNever() = runTest {
        val sources = TwoSources(this)
        sources.first = { question ->
            val (known, open) = question.titles.partition { it.id == "tt1" }
            MdbListScoresReply(
                known.associateWith { MdbListTitleReply(MdbListTitleState.OK, scores(60)) } +
                    open.take(1).associateWith { MdbListTitleReply(MdbListTitleState.PENDING) },
                MdbListNextSource.ALWAYS,
            )
        }
        val row = imdbTitles(1..4)
        showPosters(sources.store, row, row)
        settle()
        assertEquals(listOf(row, row.drop(2)), sources.questions)
        assertEquals(listOf(60, null, 70, 70), row.map { sources.store.scores.value[it]?.scores?.get("trakt") })
    }

    @Test
    fun pendingAndUnavailableAreNeverKeptAsNoScores() = runTest {
        val sources = TwoSources(this)
        val row = imdbTitles(1..1)
        val old = scores(50, now - 2 * MdbListTitleScores.FRESH_MS)
        for (state in listOf(MdbListTitleState.PENDING, MdbListTitleState.UNAVAILABLE)) {
            sources.first = { reply(it, state, null, MdbListNextSource.NEVER) }
            assertNull(sources.show(1))
            assertTrue(sources.store.scores.value.isEmpty())
        }
        // The filter bar offers its retry instead of asking in a loop.
        val bar = MdbListScoresStore.FilterBar()
        val list = backgroundScope.launch { sources.store.showFilterBar(bar) }
        sources.store.request(row, bar)
        settle()
        assertTrue(sources.store.state.value.failed)
        list.cancel()
        sources.store.retry(bar)

        sources.first = { reply(it, MdbListTitleState.PENDING, old, MdbListNextSource.NEVER) }
        assertEquals(50, sources.show(1))
        assertEquals(old, sources.store.scores.value[row[0]])
        val asked = sources.asked.size
        sources.first = { reply(it, MdbListTitleState.PENDING, null, MdbListNextSource.NEVER) }
        assertEquals(50, sources.show(1))
        assertEquals(asked + 1, sources.asked.size)

        sources.first = { reply(it, MdbListTitleState.NONE, MdbListTitleScores(givenAtEpochMs = now), MdbListNextSource.NEVER) }
        assertNull(sources.show(1))
        // The newest answer replaces the whole older one, also its age rating.
        assertEquals(MdbListTitleScores(givenAtEpochMs = now), sources.store.scores.value[row[0]])
    }

    @Test
    fun theTimeMdbListGaveTheScoresDecidesNotTheTimeTheyArrived() = runTest {
        val sources = TwoSources(this)
        val hour = 60 * 60_000L
        sources.first = { reply(it, MdbListTitleState.OK, scores(60, now - 23 * hour), MdbListNextSource.NEVER) }
        assertEquals(60, sources.show(1))
        now += hour
        // A day old by now, so it is asked again; an even older answer changes nothing.
        sources.first = { reply(it, MdbListTitleState.OK, scores(40, now - 25 * hour), MdbListNextSource.NEVER) }
        assertEquals(60, sources.show(1))
        sources.first = { reply(it, MdbListTitleState.OK, scores(80, now - hour), MdbListNextSource.NEVER) }
        assertEquals(80, sources.show(1))
        assertEquals(3, sources.asked.size)
    }

    private inner class TwoSources(private val test: TestScope) {
        val asked = mutableListOf<String>()
        val questions = mutableListOf<List<MdbListTitleRef>>()
        var first: suspend (MdbListScoresQuestion) -> MdbListScoresReply =
            { reply(it, MdbListTitleState.OK, scores(60), MdbListNextSource.NEVER) }
        val store = test.device().store(
            listOf(
                MdbListScoresSource { asked += "first"; questions += it.titles; first(it) },
                MdbListScoresSource {
                    asked += "second"
                    questions += it.titles
                    reply(it, MdbListTitleState.OK, scores(70), MdbListNextSource.ALWAYS)
                },
            ),
        )

        fun show(id: Int): Int? {
            val title = imdbTitles(id..id)
            val shown = test.showPosters(store, title, title)
            test.settle()
            // Out of sight before a pending title would be asked again, so the next view is a new one.
            shown.cancel()
            test.advanceTimeBy(MdbListScoresStore.REPEAT_MS.first() + 1)
            return store.scores.value[title[0]]?.scores?.get("trakt")
        }
    }

    private fun scores(score: Int, givenAt: Long = now) = MdbListTitleScores(mapOf("trakt" to score), "PG-13", givenAt)

    private fun reply(
        question: MdbListScoresQuestion,
        state: MdbListTitleState,
        scores: MdbListTitleScores?,
        next: MdbListNextSource,
    ) = MdbListScoresReply(question.titles.associateWith { MdbListTitleReply(state, scores) }, next)

    private fun TestScope.device() = MdbListTestDevice(backgroundScope, server, { now })

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(MdbListScoresStore.JOIN_MS)
        runCurrent()
    }
}
