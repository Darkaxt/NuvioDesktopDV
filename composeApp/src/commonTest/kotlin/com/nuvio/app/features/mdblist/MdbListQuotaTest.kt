package com.nuvio.app.features.mdblist

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

@OptIn(ExperimentalCoroutinesApi::class)
class MdbListQuotaTest {
    private var now = 1_800_000_000_000L
    private val server = MdbListTestServer { now }

    @Test
    fun threeDevicesScrollingAThousandTitlesLeaveFourHundredForTheRest() = runTest {
        val devices = List(3) { MdbListTestDevice(backgroundScope, server, { now }) }
        suspend fun scroll(device: MdbListTestDevice, first: Int) {
            val last = first + 249
            val list = imdbTitles(first..last).zip(tmdbTitles(first..last, "show")).flatMap { (a, b) -> listOf(a, b) } +
                imdbTitles(first..last, "show").zip(tmdbTitles(first..last)).flatMap { (a, b) -> listOf(a, b) }
            list.chunked(20).forEach { visible ->
                val shown = showPosters(device.store, visible, list)
                settle()
                shown.cancel()
            }
        }
        devices.forEach { scroll(it, 1) }
        // 250 titles of each of four kinds: two questions a kind and device.
        assertEquals(24, server.questions.size)
        assertTrue(devices.all { it.store.scores.value.size == 1_000 })

        var first = 1_000
        do {
            val before = server.remaining
            devices.forEach { scroll(it, first) }
            first += 250
        } while (server.remaining < before)
        assertTrue(server.remaining in 398..400, "left: ${server.remaining}")

        // The filter bar may still ask.
        devices[0].request(imdbTitles(900_000..900_001))
        settle()
        assertEquals(2, devices[0].store.scores.value.keys.count { it.id.startsWith("tt90000") })
    }

    @Test
    fun theLimitHoldsOverARestartAndForEveryProfileWithTheKeyUntilMidnight() = runTest {
        server.remaining = 401
        val device = MdbListTestDevice(backgroundScope, server, { now })
        ask(device, 1)
        assertEquals(400, server.remaining)
        ask(device, 2)
        val otherProfile = device.restarted()
        ask(otherProfile, 3)
        assertEquals(1, server.questions.size)

        otherProfile.key = "key-two"
        ask(otherProfile, 3)
        assertEquals(2, server.questions.size)
        otherProfile.key = "key-one"
        now = server.resetSeconds() * 1_000
        server.remaining = 1_000
        ask(otherProfile, 4)
        assertEquals(3, server.questions.size)
    }

    @Test
    fun answersWithoutANumberCountUpToTwoHundredADay() = runTest {
        server.sendsHeaders = false
        var device = MdbListTestDevice(backgroundScope, server, { now })
        repeat(150) { ask(device, it) }
        device = device.restarted()
        repeat(100) { ask(device, 1_000 + it) }
        assertEquals(200, server.questions.size)
        now += MdbListTestServer.DAY
        ask(device, 5_000)
        assertEquals(201, server.questions.size)
    }

    @Test
    fun afterTooManyRequestsNothingIsAskedUntilTheNamedEnd() = runTest {
        val storage = MdbListTestScoresStorage()
        val quota = MdbListQuota(storage) { now }
        val account = listOf("a")
        val start = now
        quota.observe("a", 429, quota.generation) { null }
        assertEquals(start + MdbListQuota.STOP_MS, quota.stoppedUntil(account))
        assertNull(quota.stoppedUntil(listOf("b")))

        fun end(vararg headers: Pair<String, String>): Long? {
            val other = MdbListQuota(MdbListTestScoresStorage()) { now }
            other.observe("a", 429, other.generation) { headers.toMap()[it] }
            return other.stoppedUntil(account)
        }
        val reset = server.resetSeconds()
        assertEquals(start + 30_000, end("retry-after" to "30", "x-ratelimit-reset" to "$reset", "x-ratelimit-remaining" to "500"))
        assertEquals(reset * 1_000, end("x-ratelimit-reset" to "$reset"))
        assertEquals(reset * 1_000, end("retry-after" to "30", "x-ratelimit-reset" to "$reset", "x-ratelimit-remaining" to "0"))
        // An end in the past or far away is no end.
        assertEquals(start + MdbListQuota.STOP_MS, end("x-ratelimit-reset" to "5"))
        assertEquals(start + MdbListQuota.STOP_MS, end("retry-after" to "99999999"))

        val restarted = MdbListQuota(storage) { now }
        now = start + MdbListQuota.STOP_MS - 1
        assertFalse(restarted.allowsPosters(account))
        now += 1
        assertTrue(restarted.allowsPosters(account))
    }

    @Test
    fun aStopHoldsForPostersFilterBarAndTitlePage() = runTest {
        server.status = 429
        server.extraHeaders = mapOf("Retry-After" to "600")
        val device = MdbListTestDevice(backgroundScope, server, { now })
        ask(device, 1)
        now += 599_000
        ask(device, 2)
        device.request(imdbTitles(3..3))
        settle()
        assertTrue(device.store.state.value.failed)
        assertEquals(1, server.questions.size)
        val http = MdbListKeyHttp(device.quota) { _, _ -> error("must not ask") }
        val refused = expectMdbListFailure<MdbListApiException> { http.post("https://api.mdblist.com/imdb/movie/?apikey=key-one", "{}") }
        assertEquals(429, refused.status)

        now += 1_000
        server.status = 200
        device.store.retry(device.bar)
        device.request(imdbTitles(3..3))
        settle()
        assertFalse(device.store.state.value.failed)
    }

    @Test
    fun aLateAnswerOfTheDayBeforeDoesNotCount() {
        val quota = MdbListQuota(MdbListTestScoresStorage()) { now }
        val yesterday = mapOf("x-ratelimit-remaining" to "3", "x-ratelimit-reset" to "${now / 1_000 - 1}")
        quota.observe("a", 200, quota.generation) { yesterday[it] }
        assertTrue(quota.allowsPosters(listOf("a")))
        val today = yesterday + ("x-ratelimit-reset" to "${server.resetSeconds()}")
        quota.observe("a", 200, quota.generation) { today[it] }
        assertFalse(quota.allowsPosters(listOf("a")))
    }

    @Test
    fun everyAnswerOfAnAccountCountsBeforeAndAfterItsUserIsKnown() = runTest {
        val harness = MdbListTestHarness()
        now = harness.now
        val storage = MdbListTestScoresStorage()
        val quota = MdbListQuota(storage) { harness.now }
        val api = MdbListApiClient(MdbListHttpClient(MdbListQuotaEngine(harness.engine, quota), { harness.now }), harness.auth, harness.store)
        val source = MdbListDirectSource(MdbListRatingsClient(api, harness.store) { _, _ -> error("asked with a key") }, quota, harness.store::quotaAccounts)
        harness.connected()
        val credential = MdbListRatingsCredential.Account(harness.store.scope())
        val question = MdbListScoresQuestion(imdbTitles(1..1), MdbListScoresAccess(null, credential), isForPosters = true)

        // A call of the library names what is left; the user is not known yet.
        harness.reply(headers = limits(300))
        api.get("/lists/user")
        assertFalse(quota.allowsPosters(harness.store.quotaAccounts(credential)))
        assertEquals(MdbListTitleState.UNAVAILABLE, source.ask(question).titles.values.single().state)
        assertEquals(1, harness.engine.requests.size)

        harness.reply(body = """{"user_id":42}""", headers = limits(299))
        api.refreshUser()
        val accounts = harness.store.quotaAccounts(credential)
        assertEquals(MdbListQuota.userAccount(42), accounts.first())
        assertFalse(quota.allowsPosters(accounts))
        harness.reply(body = "[]", headers = limits(298))
        assertEquals(MdbListTitleState.NONE, source.ask(question.copy(isForPosters = false)).titles.values.single().state)
        harness.reply(headers = limits(900))
        api.get("/lists/user")
        assertTrue(quota.allowsPosters(accounts))

        harness.reply(status = 429)
        expectMdbListFailure<MdbListApiException> { source.ask(question) }
        assertFalse(MdbListQuota(storage) { harness.now }.allowsPosters(accounts))
        assertFalse(storage.files.values.any { "access-one" in it })
    }

    @Test
    fun aRequestThatEndsAfterAWipeWritesNothing() = runTest {
        val gate = CompletableDeferred<Unit>()
        server.beforeAnswer = { gate.await() }
        val storage = MdbListTestScoresStorage()
        val quota = MdbListQuota(storage) { now }
        val library = MdbListKeyHttp(quota) { url, body -> server.answer(url, body) }
        val late = backgroundScope.launch { library.post("https://api.mdblist.com/imdb/movie/?apikey=key-one", """{"ids":["tt9"]}""") }
        // A question of posters counts itself even when it is cancelled.
        val device = MdbListTestDevice(backgroundScope, server, { now })
        ask(device, 1)
        assertEquals(2, server.questions.size)
        device.store.wipe()
        device.quota.wipe()
        quota.wipe()
        gate.complete(Unit)
        settle()
        assertTrue(late.isCompleted)
        assertEquals(emptyMap(), storage.files + device.storage.files)
        // The next ones count again.
        library.post("https://api.mdblist.com/imdb/movie/?apikey=key-one", """{"ids":["tt9"]}""")
        assertEquals(setOf(MdbListScoresStorage.QUOTA), storage.files.keys)
    }

    private fun limits(remaining: Int) = mapOf(
        "X-RateLimit-Limit" to "1000",
        "X-RateLimit-Remaining" to "$remaining",
        "X-RateLimit-Reset" to "${server.resetSeconds()}",
    )

    private fun TestScope.ask(device: MdbListTestDevice, id: Int) {
        showPosters(device.store, imdbTitles(id..id))
        settle()
    }

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(MdbListScoresStore.JOIN_MS)
        runCurrent()
    }
}
