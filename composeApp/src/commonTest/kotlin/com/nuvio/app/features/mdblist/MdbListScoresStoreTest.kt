package com.nuvio.app.features.mdblist

import io.ktor.utils.io.errors.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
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
        device.store.want(row.take(6), row)
        runCurrent()
        advanceTimeBy(200)
        device.store.want(imdbTitles(501..506), imdbTitles(501..700))
        device.store.want(tmdbTitles(1..3, "show"), tmdbTitles(1..40, "show") + imdbTitles(900..910, "show"))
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
        device.store.want(list.subList(500, 510), list)
        settle()
        assertEquals((501..700).map { "tt$it" }, server.questions.single().ids)
    }

    @Test
    fun aTitleOfAnOpenQuestionIsNotAskedAgainByPostersOrFilterBar() = runTest {
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { gate.await() }
        val device = device()
        val row = imdbTitles(1..10)
        device.store.want(row, row)
        settle()
        device.store.want(row, row)
        device.store.request(row)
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
        first.store.want(row, row)
        settle()
        assertEquals(mapOf("imdb" to 87), first.store.scores.value[row[0]]?.scores)
        assertEquals(emptyMap(), first.store.scores.value[row[1]]?.scores)

        now += MdbListTitleScores.FRESH_MS - 1
        val second = first.restarted()
        second.store.want(row, row)
        settle()
        assertEquals(mapOf("imdb" to 87), second.store.scores.value[row[0]]?.scores)
        assertEquals(1, server.questions.size)

        now += 1
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { gate.await() }
        second.store.want(row, row)
        settle()
        assertEquals(2, server.questions.size)
        // The old answer shows until the new one is there.
        assertEquals(mapOf("imdb" to 87), second.store.scores.value[row[0]]?.scores)
        gate.complete(Unit)
        settle()
        assertEquals(now, second.store.scores.value[row[0]]?.askedAtEpochMs)
    }

    @Test
    fun withoutAConnectionOldAnswersShowAndPostersAskLessAndLess() = runTest {
        val device = device()
        val row = imdbTitles(1..5)
        device.store.want(row, row)
        settle()
        now += 2 * MdbListTitleScores.FRESH_MS
        server.beforeAnswer = { throw IOException("offline") }
        val offline = device.restarted()
        fun asked(): Int = server.questions.size
        offline.store.want(row, row); settle()
        assertEquals(2, asked())
        assertEquals(80, offline.store.scores.value[row[0]]?.scores?.get("trakt"))
        assertFalse(offline.store.state.value.failed)
        now += MdbListScoresStore.FIRST_PAUSE_MS - 1
        offline.store.want(row, row); settle()
        assertEquals(2, asked())
        now += 1
        offline.store.want(row, row); settle()
        assertEquals(3, asked())
        now += MdbListScoresStore.FIRST_PAUSE_MS
        offline.store.want(row, row); settle()
        assertEquals(3, asked())
        server.beforeAnswer = {}
        now += MdbListScoresStore.FIRST_PAUSE_MS
        offline.store.want(row, row); settle()
        assertEquals(now, offline.store.scores.value[row[0]]?.askedAtEpochMs)
    }

    @Test
    fun anAnswerNeverReachesAnotherAccount() = runTest {
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { if (it.key == "key-one") gate.await() }
        server.score = { 70 }
        val device = device()
        val row = imdbTitles(1..5)
        device.store.want(row, row)
        settle()
        device.key = "key-two"
        gate.complete(Unit)
        settle()
        assertTrue(device.store.scores.value.isEmpty())
        assertNull(device.storage.files[MdbListScoresStorage.TITLES])

        server.score = { 90 }
        device.store.want(row, row)
        settle()
        assertEquals(90, device.store.scores.value[row[0]]?.scores?.get("trakt"))
        device.key = null
        device.store.sync()
        settle()
        assertTrue(device.store.scores.value.isEmpty())
        device.store.want(row, row)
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
        device.store.want(byTmdb, byTmdb)
        settle()
        server.beforeAnswer = { gate.await() }
        device.store.want(byImdb, byImdb)
        settle()
        now += 1_000
        val answer = MdbListTitleAnswer(mapOf("imdb" to "tt1", "tmdb" to "7"), mapOf("trakt" to 91), null)
        device.store.accept(MdbListRatingsCredential.ApiKey("key-one"), byImdb, listOf(answer), now)
        device.store.accept(MdbListRatingsCredential.ApiKey("other"), byImdb, listOf(answer.copy(scores = emptyMap())), now)
        gate.complete(Unit)
        settle()

        val scores = device.store.scores.value
        assertEquals(91, scores[byImdb[0]]?.scores?.get("trakt"))
        // The same title under its other number follows, and its age rating stays.
        assertEquals(91, scores[byTmdb[0]]?.scores?.get("trakt"))
        assertEquals("PG-13", scores[byTmdb[0]]?.ageRating)
        val restarted = device.restarted().apply { store.sync() }
        settle()
        assertEquals(scores, restarted.store.scores.value)
    }

    @Test
    fun aFailureOfTheFilterBarIsReportedAndNothingIsAskedUntilRetry() = runTest {
        val device = device()
        server.status = 500
        device.store.request(imdbTitles(1..1))
        assertTrue(device.store.state.value.isLoading)
        settle()
        assertTrue(device.store.state.value.failed)
        device.store.request(imdbTitles(1..1))
        settle()
        assertEquals(1, server.questions.size)
        server.status = 200
        device.store.retry()
        device.store.request(imdbTitles(1..405))
        settle()
        assertFalse(device.store.state.value.failed || device.store.state.value.isLoading)
        assertEquals(listOf(200, 200, 5), server.questions.drop(1).map { it.ids.size })
    }

    @Test
    fun clearingDropsTheQuestionOfTheFilterBar() = runTest {
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { gate.await() }
        val device = device()
        device.store.request(imdbTitles(1..1))
        settle()
        device.store.clear()
        gate.complete(Unit)
        settle()
        assertEquals(MdbListScoresState(session = 1), device.store.state.value)
    }

    @Test
    fun theDiskCopyIsBoundedAndADamagedOneCountsAsEmpty() = runTest {
        val device = MdbListTestDevice(backgroundScope, server, { now }, maxTitles = 100)
        device.store.want(imdbTitles(1..80), emptyList())
        settle()
        now += 1_000
        device.store.want(imdbTitles(201..280), emptyList())
        settle()
        assertEquals(160, device.store.scores.value.size)
        val restarted = device.restarted().apply { store.sync() }
        settle()
        assertEquals(100, restarted.store.scores.value.size)
        assertTrue(restarted.store.scores.value.keys.containsAll(imdbTitles(201..280)))

        MdbListScoresStorage.names.forEach { device.storage.files[it] = "{\"a\":[{\"ref\"" }
        val damaged = device.restarted()
        damaged.store.want(imdbTitles(1..3), emptyList())
        settle()
        assertEquals(3, damaged.store.scores.value.size)
        damaged.store.wipe()
        assertTrue(device.storage.files.isEmpty())
    }

    @Test
    fun theNextSourceIsAskedWhenTheFirstFailsOrIsSlow() = runTest {
        val asked = mutableListOf<String>()
        var first: suspend () -> MdbListHttpResponse = { answer(60) }
        var second: suspend () -> MdbListHttpResponse = { answer(70) }
        val store = device().store(
            listOf(
                MdbListScoresSource { asked += "first"; first() },
                MdbListScoresSource { asked += "second"; second() },
            ),
        )
        suspend fun ask(id: Int): Int? {
            val title = imdbTitles(id..id)
            store.want(title, title)
            settle()
            return store.scores.value[title[0]]?.scores?.get("trakt")
        }
        assertEquals(60, ask(1))
        assertEquals(listOf("first"), asked)

        first = { throw IOException("down") }
        assertEquals(70, ask(2))
        first = { MdbListHttpResponse(200, "no json") }
        assertEquals(70, ask(3))
        first = { throw MdbListSourceClosedException() }
        assertEquals(70, ask(4))
        assertEquals(listOf("first", "second", "first", "second", "first", "second"), asked.drop(1))

        first = { awaitCancellation() }
        assertNull(ask(5))
        advanceTimeBy(MdbListScoresStore.SOURCE_WAIT_MS)
        runCurrent()
        assertEquals(70, store.scores.value[imdbTitles(5..5)[0]]?.scores?.get("trakt"))

        // Only a real failure makes posters pause.
        first = { throw MdbListSourceClosedException() }
        second = { throw MdbListSourceClosedException() }
        assertNull(ask(6))
        second = { answer(75) }
        assertEquals(75, ask(6))
    }

    private fun answer(score: Int) = MdbListHttpResponse(
        200,
        (1..9).joinToString(",", "[", "]") {
            """{"ids":{"imdb":"tt$it"},"ratings":[{"source":"trakt","value":$score}]}"""
        },
    )

    private fun TestScope.device() = MdbListTestDevice(backgroundScope, server, { now })

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(MdbListScoresStore.JOIN_MS)
        runCurrent()
    }
}
