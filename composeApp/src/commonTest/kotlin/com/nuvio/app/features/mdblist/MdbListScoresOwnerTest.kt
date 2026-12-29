package com.nuvio.app.features.mdblist

import com.nuvio.app.features.mdblist.MdbListTestScoresServer.Companion.ok
import com.nuvio.app.features.mdblist.MdbListTestScoresServer.Companion.without
import io.ktor.utils.io.errors.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "One owner per title" in docs/POSTER_SCORES_SPEC.md: answers, views and changes that cross each other. */
@OptIn(ExperimentalCoroutinesApi::class)
class MdbListScoresOwnerTest {
    /** One device with a server and MDBList on the clock of the test, which [skip] moves without waking anybody. */
    private class World(private val test: TestScope) {
        private var skipped = 1_800_000_000_000L
        val now get() = skipped + test.currentTime
        val server = MdbListTestScoresServer()
        val mdbList = MdbListTestServer { now }
        val pair = requireNotNull(MdbListServer.of("https://scores.example", "server-key"))
        val device = MdbListTestDevice(test.backgroundScope, mdbList, { now }, ownServer = pair, ownServerHttp = server)

        val asked get() = server.questions.size to mdbList.questions.size
        val openedOnes get() = server.questions.map { it.opened }
        fun asked(id: Int) = server.questions.count { "imdb:movie:tt$id" in it.titles }
        fun score(id: Int = 1) = device.store.scores.value[title(id)]?.scores?.get("trakt")

        fun skip(ms: Long) { skipped += ms }
        fun pass(ms: Long) { test.advanceTimeBy(ms); test.runCurrent() }
        fun show(vararg ids: Int) = test.showPosters(device.store, ids.map(::title)).also { pass(MdbListScoresStore.JOIN_MS) }
        fun open(id: Int = 1) = test.backgroundScope.async { device.store.answer(title(id), opened = true) }.also { test.runCurrent() }
        fun backgroundLaunch(block: suspend () -> Unit) =
            test.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { block() }
        fun title(id: Int) = MdbListTitleRef("imdb", "movie", "tt$id")
    }

    private fun world(block: suspend World.() -> Unit) = runTest { World(this).block() }

    // A title that the server accepted stays with it.

    @Test
    fun anAcceptedTitleDoesNotGoToMdbListWhenTheServerFailsLater() {
        val failures = listOf<MdbListTestScoresServer.() -> Unit>(
            { status = 503 }, { status = 404 }, { status = 401 }, { beforeAnswer = { throw IOException("down") } },
            { beforeAnswer = { awaitCancellation() } }, { answer = { "?" } },
        )
        for ((index, fail) in failures.withIndex()) world {
            server.entry = { without(it, "pending") }
            val shown = show(1)
            server.fail()
            pass(120_000)
            assertEquals(0, mdbList.questions.size, "failure $index")
            assertTrue(server.questions.size > 1, "failure $index")
            // A new view wants it anew.
            shown.cancel()
            pass(1)
            show(1)
            pass(20_000)
            assertEquals(1, mdbList.questions.size, "failure $index")
        }
    }

    @Test
    fun aPageThatTakesOverAnAcceptedTitleAsksOnlyTheServer() = world {
        server.entry = { without(it, "pending") }
        show(1)
        server.upstream = "unreachable"
        server.entry = { without(it, "unavailable") }
        val page = open()
        assertEquals(listOf(false, true), openedOnes)
        pass(60_000)
        assertNull(page.await())
        assertEquals(2 to 0, asked)
    }

    // What counts as opened recently.

    @Test
    fun onlyAFinalAnswerCountsAsOpenedRecently() = world {
        server.entry = { ok(it, 40, age = 7_200) }
        show(1).cancel()
        server.entry = { without(it, "pending") }
        val page = open()
        pass(MdbListScoresStore.ANSWER_WAIT_MS)
        assertEquals(40, page.await()?.scores?.get("trakt"))
        val before = server.questions.size
        pass(60_000)
        server.entry = { ok(it, 91, age = 7_200) }
        assertEquals(91, open().await()?.scores?.get("trakt"))
        assertEquals(before + 1, server.questions.size)
        // This one was final, though the scores are older.
        pass(60_000)
        open().await()
        assertEquals(before + 1, server.questions.size)
    }

    @Test
    fun theFinalAnswerOfARepeatCountsAsOpenedRecently() = world {
        server.entry = { without(it, "pending") }
        open()
        // The page stays open.
        backgroundShow(listOf(title(1)))
        server.entry = { ok(it, 72, age = 7_200) }
        pass(3_000)
        assertEquals(72, score())
        assertEquals(2 to 0, asked)
        pass(60_000)
        assertEquals(72, open().await()?.scores?.get("trakt"))
        assertEquals(2 to 0, asked)
    }

    // A page joins the question that runs for its title.

    @Test
    fun aPageJoinsTheQuestionOfItsPoster() {
        for (hasServer in listOf(true, false)) world {
            val gate = CompletableDeferred<Unit>()
            if (!hasServer) device.ownServer = null
            server.beforeAnswer = { gate.await() }
            mdbList.beforeAnswer = { gate.await() }
            show(1, 2)
            val page = open()
            pass(1_000)
            assertEquals(1, server.questions.size + mdbList.questions.size)
            gate.complete(Unit)
            pass(0)
            assertEquals(if (hasServer) 60 else 80, page.await()?.scores?.get("trakt"))
            pass(60_000)
            assertEquals(1, server.questions.size + mdbList.questions.size)
        }
    }

    @Test
    fun aPageAsksAsOpenedAfterAnAnswerThatIsTooOldForItOrARefusal() {
        val answers = listOf<(String) -> String>({ ok(it, 40, age = 7_200) }, { without(it, "unavailable") })
        for (entry in answers) world {
            val gate = CompletableDeferred<Unit>()
            server.beforeAnswer = { gate.await() }
            server.entry = entry
            server.retryAfter = 7_200
            show(1)
            val page = open()
            pass(1_000)
            assertEquals(listOf(false), openedOnes)
            server.beforeAnswer = { server.entry = { ok(it, 91) } }
            gate.complete(Unit)
            pass(0)
            assertEquals(91, page.await()?.scores?.get("trakt"))
            assertEquals(listOf(false, true), openedOnes)
        }
    }

    @Test
    fun aPageDoesNotWaitForUnrelatedPosters() = world {
        server.beforeAnswer = { if (!it.opened) awaitCancellation() }
        show(2, 3)
        val page = open(1)
        assertEquals(60, page.await()?.scores?.get("trakt"))
        assertEquals(listOf(false, true), openedOnes)
    }

    @Test
    fun aPageOpenedDuringTheLastRepeatIsStillAnswered() = world {
        server.entry = { without(it, "pending") }
        show(1)
        pass(13_000)
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { gate.await() }
        pass(30_000)
        assertEquals(4, server.questions.size)
        val page = open()
        server.beforeAnswer = { server.entry = { ok(it, 91) } }
        gate.complete(Unit)
        pass(3_000)
        assertEquals(91, page.await()?.scores?.get("trakt"))
        assertEquals(listOf(false, false, false, false, true), openedOnes)
        assertEquals(0, mdbList.questions.size)
    }

    // A limit that another question learned.

    @Test
    fun aFailureAfterALimitNeitherEndsItNorSendsTheTitlesToMdbList() = world {
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = {
            if (it.opened) {
                server.status = 200
            } else {
                gate.await()
                server.status = 503
            }
        }
        server.upstream = "limit"
        server.retryAfter = 1_800
        server.entry = { without(it, "unavailable") }
        show(1)
        open(2)
        gate.complete(Unit)
        pass(0)
        assertEquals(2 to 0, asked)
        // Longer than a failure keeps the server alone, shorter than the limit does.
        pass(MdbListServerSource.NO_CONNECTION_MS + 60_000)
        show(3)
        open(3).await()
        assertEquals(2 to 0, asked)
    }

    @Test
    fun aLimitLearnedMeanwhileEndsTheSecondAttempt() = world {
        server.beforeAnswer = { if (!it.opened) awaitCancellation() }
        show(1)
        pass(2_000)
        server.upstream = "limit"
        server.retryAfter = 1_800
        server.entry = { without(it, "unavailable") }
        open(2)
        pass(60_000)
        assertEquals(listOf(false, true), openedOnes)
        assertEquals(0, mdbList.questions.size)
    }

    @Test
    fun aLimitLearnedMeanwhileEndsTheQuestionsToMdbList() = world {
        val gates = List(3) { CompletableDeferred<Unit>() }
        server.beforeAnswer = {
            gates[if (it.opened) 0 else 1].await()
            server.status = if (it.opened) 200 else 503
        }
        mdbList.beforeAnswer = { gates[2].await() }
        server.upstream = "limit"
        server.retryAfter = 1_800
        server.entry = { without(it, "unavailable") }
        backgroundShow(imdbTitles(1..2) + tmdbTitles(3..4))
        open(9)
        gates[1].complete(Unit)
        pass(100)
        assertEquals(listOf("imdb/movie"), mdbList.questions.map { it.kind })
        gates[0].complete(Unit)
        pass(100)
        gates[2].complete(Unit)
        pass(60_000)
        assertEquals(listOf("imdb/movie"), mdbList.questions.map { it.kind })
    }

    // A check of the settings.

    @Test
    fun aCheckSaysNothingAboutAnotherPairOrALaterLimit() = world {
        val source = device.serverSource
        val other = requireNotNull(MdbListServer.of("https://other.example", "other-key"))
        fun question(server: MdbListServer) =
            MdbListScoresQuestion(listOf(title(1)), MdbListScoresAccess(server), opened = true)
        var gate = CompletableDeferred<Unit>()
        server.beforeAnswer = {
            val isCheck = "imdb:movie:tt0111161" in it.titles
            if (isCheck) gate.await()
            server.status = if (isCheck || it.key == pair.key) 200 else 401
            server.upstream = if (isCheck) "ok" else "limit"
            server.retryAfter = 1_800
        }
        val first = CompletableDeferred<MdbListServerCheck>()
        val check = launchCheck(first)
        source.ask(question(other))
        assertTrue(device.isRefused(other))
        gate.complete(Unit)
        pass(0)
        assertEquals(MdbListServerCheck.CONNECTED, first.await())
        assertTrue(check.isCompleted)
        assertTrue(device.isRefused(other))
        val before = server.questions.size
        source.ask(question(other))
        assertEquals(before, server.questions.size)

        gate = CompletableDeferred()
        launchCheck(CompletableDeferred())
        source.ask(question(pair))
        gate.complete(Unit)
        pass(0)
        val now = server.questions.size
        assertEquals(MdbListNextSource.NEVER, source.ask(question(pair)).next)
        assertEquals(now, server.questions.size)
    }

    @Test
    fun whatACheckLearnsCountsForTheTitlesToo() {
        class Case(val status: Int, val upstream: String, val check: MdbListServerCheck, val mdbListQuestions: Int)
        val cases = listOf(
            Case(200, "limit", MdbListServerCheck.CONNECTED, 0),
            Case(200, "unreachable", MdbListServerCheck.CONNECTED, 1),
            Case(200, "key_refused", MdbListServerCheck.NO_MDBLIST_KEY, 1),
            Case(401, "ok", MdbListServerCheck.WRONG_KEY, 1),
            Case(404, "ok", MdbListServerCheck.NO_MDBLIST_KEY, 1),
            Case(503, "ok", MdbListServerCheck.NOT_REACHABLE, 1),
        )
        for (case in cases) for (hadFailed in listOf(false, true)) world {
            val name = "${case.status} ${case.upstream} $hadFailed"
            if (hadFailed) {
                server.status = 503
                device.serverSource.ask(MdbListScoresQuestion(listOf(title(9)), MdbListScoresAccess(pair)))
            }
            server.status = case.status
            server.upstream = case.upstream
            server.retryAfter = 3_600
            assertEquals(case.check, device.serverSource.check(pair), name)
            val before = server.questions.size
            server.status = 503
            open(1).await()
            assertEquals(before to case.mdbListQuestions, asked, name)
            // A check that finds the server well again ends all of it.
            server.status = 200
            server.upstream = "ok"
            assertEquals(MdbListServerCheck.CONNECTED, device.serverSource.check(pair), name)
            open(2).await()
            assertEquals(before + 2 to case.mdbListQuestions, asked, name)
            assertFalse(device.isRefused(pair), name)
        }
    }

    @Test
    fun aCheckLearnsThatOnlyTheReserveIsLeft() = world {
        server.entry = { without(it, "unavailable") }
        server.retryAfter = 3_600
        assertEquals(MdbListServerCheck.CONNECTED, device.serverSource.check(pair))
        show(1)
        assertEquals(1 to 0, asked)
        open(1).await()
        assertEquals(2 to 0, asked)
    }

    @Test
    fun savingAPairEndsItsOwnFailuresAndNothingElse() = world {
        val source = device.serverSource
        val other = requireNotNull(MdbListServer.of("https://other.example", "other-key"))
        suspend fun next(server: MdbListServer) =
            source.ask(MdbListScoresQuestion(listOf(title(1)), MdbListScoresAccess(server), opened = true)).next
        server.beforeAnswer = { server.status = if (it.key == other.key) 401 else 200 }
        server.upstream = "limit"
        server.retryAfter = 3_600
        next(pair)
        next(other)
        val before = server.questions.size
        // Another profile saves its own server.
        source.release(requireNotNull(MdbListServer.of("https://third.example", "third-key")))
        assertEquals(MdbListNextSource.NEVER to MdbListNextSource.ALWAYS, next(pair) to next(other))
        assertEquals(before, server.questions.size)
        source.release(other)
        assertFalse(device.isRefused(other))
        next(other)
        assertEquals(before + 1, server.questions.size)
        // The limit is one of the account, not of the address: only an answer or its time ends it.
        source.release(pair)
        assertEquals(MdbListNextSource.NEVER, next(pair))
        assertEquals(before + 1, server.questions.size)
    }

    // What is not shown any more is not sent.

    @Test
    fun aTitleHiddenWhileItsRepeatWaitedIsNotSent() = world {
        val gate = CompletableDeferred<Unit>()
        server.entry = { without(it, "pending") }
        server.beforeAnswer = { if ("imdb:movie:tt2" in it.titles) gate.await() }
        val shown = show(1)
        pass(2_000)
        show(2)
        // The repeat of the first is due and waits for the question about the second.
        pass(1_500)
        shown.cancel()
        pass(0)
        gate.complete(Unit)
        pass(120_000)
        assertEquals(1, asked(1))
        assertEquals(4, asked(2))
    }

    @Test
    fun anUnseenTitleIsNotAskedASecondTime() = world {
        server.beforeAnswer = { awaitCancellation() }
        val shown = show(1)
        pass(6_000)
        shown.cancel()
        pass(60_000)
        assertEquals(1 to 0, asked)
    }

    @Test
    fun aFilterBarCountsOnlyForItsOwnTitles() = world {
        server.entry = { without(it, "pending") }
        val (first, second) = List(2) { device.newBar() }
        val firstShown = backgroundLaunch { device.showFilterBar(first) }
        backgroundLaunch { device.showFilterBar(second) }
        device.request(listOf(title(1), title(3)), first)
        pass(MdbListScoresStore.JOIN_MS)
        firstShown.cancel()
        pass(0)
        assertFalse(device.store.state.value.isLoading)
        device.request(listOf(title(2), title(3)), second)
        pass(120_000)
        assertEquals(1, asked(1))
        assertEquals(4, asked(2))
        assertTrue(asked(3) >= 4)
        assertTrue(device.store.state.value.failed)
    }

    @Test
    fun aListThatNeedsNoScoresAnyMoreIsNotAskedAbout() = world {
        server.entry = { without(it, "pending") }
        backgroundLaunch { device.showFilterBar() }
        device.request(listOf(title(1)))
        pass(MdbListScoresStore.JOIN_MS)
        assertTrue(device.store.state.value.isLoading)
        device.request(emptyList())
        assertFalse(device.store.state.value.isLoading)
        pass(120_000)
        assertEquals(1 to 0, asked)
        assertFalse(device.store.state.value.failed)
        // Sorted again, it asks anew, up to its failure, which shows only while the list needs those titles.
        device.request(listOf(title(1)))
        pass(120_000)
        assertEquals(5 to 0, asked)
        assertTrue(device.store.state.value.failed)
        device.request(emptyList())
        assertFalse(device.store.state.value.failed)
        device.request(listOf(title(1)))
        assertTrue(device.store.state.value.failed)
        pass(120_000)
        assertEquals(5 to 0, asked)
    }

    @Test
    fun aFailureHoldsForItsTitlesUntilRetryAndForNoOthers() = world {
        server.entry = { if (it.endsWith("tt1")) without(it, "pending") else ok(it, 60) }
        backgroundLaunch { device.showFilterBar() }
        fun list() = device.store.state.value.lists[device.bar]
        val (a, b, both) = listOf(listOf(title(1)), listOf(title(2)), listOf(title(1), title(3)))
        device.request(a)
        pass(120_000)
        assertEquals(4, asked(1))
        assertEquals(true, list()?.hasFailed(a))
        // Another genre with other titles, before and after it is asked about.
        assertEquals(false, list()?.hasFailed(b))
        device.request(b)
        assertEquals(MdbListListState(isLoading = true, failed = emptySet()), list())
        pass(MdbListScoresStore.JOIN_MS)
        assertEquals(60, score(2))
        assertNull(list())
        device.request(emptyList())
        // Back again.
        device.request(a)
        assertEquals(true, list()?.hasFailed(a))
        // Of a genre with some of the same titles only the others are asked about, and then Retry is left.
        device.request(both)
        assertEquals(false, list()?.hasFailed(both))
        assertEquals(true, list()?.isLoading)
        pass(120_000)
        assertEquals(60, score(3))
        assertEquals(true, list()?.hasFailed(a))
        assertEquals(listOf(4, 1, 1), (1..3).map(::asked))
        device.store.retry(device.bar)
        assertNull(list())
        device.request(a)
        pass(120_000)
        assertEquals(listOf(8, 1, 1), (1..3).map(::asked))
        assertEquals(true, list()?.hasFailed(a))
    }

    @Test
    fun twoListsWaitAndFailEachForItself() = world {
        server.entry = { without(it, if (it.endsWith("tt1")) "pending" else "unavailable") }
        val (first, second) = List(2) { device.newBar() }
        listOf(first, second).forEach { bar -> backgroundLaunch { device.showFilterBar(bar) } }
        fun states() = listOf(first, second).map { device.store.state.value.lists[it]?.isLoading }
        device.request(listOf(title(1)), first)
        device.request(listOf(title(2)), second)
        assertEquals(listOf<Boolean?>(true, true), states())
        pass(MdbListScoresStore.JOIN_MS)
        assertEquals(listOf<Boolean?>(true, false), states())
        // The Retry of one is not that of the other.
        device.store.retry(second)
        device.request(listOf(title(2)), second)
        assertEquals(listOf<Boolean?>(true, true), states())
        pass(120_000)
        assertEquals(listOf<Boolean?>(false, false), states())
        assertEquals(listOf(4, 2), (1..2).map(::asked))
        device.store.retry(first)
        assertEquals(listOf(null, false), states())
    }

    @Test
    fun aReplacedRequestNeitherHoldsUpNorFailsTheNextOne() = world {
        server.entry = { if (it.endsWith("tt1")) without(it, "pending") else ok(it, 60) }
        backgroundLaunch { device.showFilterBar() }
        device.request(listOf(title(1)))
        pass(MdbListScoresStore.JOIN_MS)
        device.request(listOf(title(2)))
        assertTrue(device.store.state.value.isLoading)
        pass(MdbListScoresStore.JOIN_MS)
        assertEquals(60, score(2))
        assertFalse(device.store.state.value.isLoading)
        pass(120_000)
        assertEquals(1, asked(1))
        assertFalse(device.store.state.value.failed)
    }

    @Test
    fun aRequestThatOnlyLosesOrGainsTitlesDoesNotAskAboutTheOthersAgain() = world {
        server.entry = {
            when {
                it.endsWith("tt1") -> without(it, "unavailable")
                it.endsWith("tt2") -> without(it, "pending")
                else -> ok(it, 60)
            }
        }
        backgroundLaunch { device.showFilterBar() }
        device.request(listOf(title(1), title(2), title(3)))
        pass(MdbListScoresStore.JOIN_MS)
        device.request(listOf(title(1), title(2)))
        pass(1_000)
        device.request(listOf(title(1), title(2), title(4)))
        pass(1_000)
        assertEquals(listOf(1, 1, 1, 1), (1..4).map(::asked))
        assertTrue(device.store.state.value.isLoading)
        pass(120_000)
        assertEquals(listOf(1, 4, 1, 1), (1..4).map(::asked))
        assertTrue(device.store.state.value.failed)
    }

    // A wish belongs to the session it was made in.

    @Test
    fun aWishOfAnEndedSessionIsNotAskedInTheNextOne() {
        val changes = listOf<(MdbListTestDevice) -> Unit>(
            { it.ownServer = MdbListServer.of("https://new.example", "server-key") },
            { it.ownServer = MdbListServer.of("https://scores.example", "other-key") },
            { it.ownServer = null },
            { it.key = "key-two" },
        )
        for ((index, change) in changes.withIndex()) world {
            backgroundLaunch { device.store.show(listOf(title(1)), emptyList()) }
            change(device)
            device.store.sync()
            pass(60_000)
            assertEquals(0 to 0, asked, "change $index")
            // Its poster asks anew, as every view does after a change.
            show(1)
            assertEquals(1, asked.first + asked.second, "change $index")
        }
    }

    @Test
    fun aViewThatCameWithoutAnAccountIsAskedAboutWhenThereIsOne() = world {
        device.ownServer = null
        device.key = null
        fun eachSession(view: suspend () -> Unit) = backgroundLaunch {
            device.store.state.map { it.session }.distinctUntilChanged().collectLatest { view() }
        }
        eachSession { device.store.show(listOf(title(1)), emptyList()) }
        eachSession { device.request(listOf(title(2))) }
        eachSession { device.store.answer(title(3), opened = true) }
        pass(1_000)
        assertNull(device.store.state.value.lists[device.bar])
        device.ownServer = pair
        device.store.sync()
        pass(0)
        assertEquals(true, device.store.state.value.lists[device.bar]?.isLoading)
        pass(1_000)
        assertEquals(listOf(1, 1, 1), (1..3).map(::asked))
        // A session that nobody waited for says nothing.
        val before = device.store.state.value.session
        device.store.clear()
        device.store.sync()
        pass(1_000)
        assertEquals(before + 1, device.store.state.value.session)
    }

    private fun World.backgroundShow(titles: List<MdbListTitleRef>) {
        backgroundLaunch { device.store.show(titles, emptyList()) }
        pass(MdbListScoresStore.JOIN_MS)
    }

    private fun World.launchCheck(result: CompletableDeferred<MdbListServerCheck>) =
        backgroundLaunch { result.complete(device.serverSource.check(pair)) }
}
