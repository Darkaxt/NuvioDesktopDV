package com.nuvio.app.features.mdblist

import com.nuvio.app.features.mdblist.MdbListTestScoresServer.Companion.ok
import com.nuvio.app.features.mdblist.MdbListTestScoresServer.Companion.without
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.tracking.TrackingExternalIds
import io.ktor.utils.io.errors.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Random orders of views, answers and changes, against a server and an MDBList that give every kind of answer after
 * any time. What must hold then is in "One owner per title" of docs/POSTER_SCORES_SPEC.md.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MdbListScoresRandomTest {
    @Test
    fun whateverTheOrderEveryTitleHasOneOwnerAndEveryViewAnEnd() = runTest {
        val broken = (1..ORDERS).mapNotNull { seed ->
            // A calm world has no failures, so there every visible title gets its answer.
            val run = Run(this, seed, isCalm = seed % 4 == 0)
            run.play()
            run.faults.firstOrNull()?.let { "seed $seed: $it\n  ${run.steps.takeLast(12).joinToString("\n  ")}" }
        }
        assertEquals("", broken.take(3).joinToString("\n"), "${broken.size} of $ORDERS orders")
    }

    private enum class Kind { ROW, HERO, PAGE, FILTER_BAR }

    private class View(val kind: Kind, var titles: List<MdbListTitleRef>, val around: List<MdbListTitleRef>, val name: Int) {
        var jobs = emptyList<Job>()
        var bar = MdbListScoresStore.FilterBar()
    }

    private class Run(private val test: TestScope, seed: Int, private val isCalm: Boolean) {
        val faults = mutableListOf<String>()
        val steps = mutableListOf<String>()
        private val random = Random(seed)
        private val scope = CoroutineScope(test.backgroundScope.coroutineContext + SupervisorJob(test.backgroundScope.coroutineContext[Job]))
        private val now get() = 1_800_000_000_000L + test.currentTime
        private val pool = imdbTitles(1..4) + tmdbTitles(5..6) + tmdbTitles(5..6, "show")
        private val servers = listOf("one", "two").map { requireNotNull(MdbListServer.of("https://$it.example", "key-$it")) }

        /** After the last step both sides are well and answer at once. */
        private var isHealed = false

        private val views = mutableListOf<View>()
        private var names = 0

        // What the two sides saw in the session of this moment.
        private val open = mutableMapOf<MdbListTitleRef, String>()
        private val untilSecondAttempt = mutableMapOf<MdbListTitleRef, Long>()
        private val accepted = mutableSetOf<MdbListTitleRef>()
        private val pendingAnswers = mutableMapOf<MdbListTitleRef, Int>()

        /** From and until when a limit counts, by server. */
        private val limits = mutableMapOf<MdbListServer, Pair<Long, Long>>()

        private val mdbList = MdbListTestServer { now }.also { it.beforeAnswer = ::answerOfMdbList }
        private val device = MdbListTestDevice(
            scope, mdbList, { now }, ownServer = servers[0], ownServerHttp = MdbListServerHttp(::answerOfTheServer),
        )
        private val numbers = ServerTitleNumbers(device.storage, scope)

        private fun fault(text: String) {
            faults += "${test.currentTime}: $text"
        }

        // The two sides.

        private suspend fun answerOfTheServer(url: String, key: String, body: String): MdbListHttpResponse {
            val names = Regex("\"((?:imdb|tmdb):[a-z]+:[a-z0-9]+)\"").findAll(body).map { it.groupValues[1] }.toList()
            if (names == listOf("imdb:movie:tt0111161")) {
                val server = servers.first { url.startsWith(it.address) }
                val before = limits[server]
                pause()
                val isLimited = !isHealed && !isCalm && random.nextInt(3) == 0
                // It ends the limit it found, and none that was learned meanwhile.
                if (isLimited) limit(server, 1_800) else if (limits[server] === before) limits -= server
                val upstream = if (isLimited) "limit" else "ok"
                return MdbListHttpResponse(200, """{"titles":[${ok(names[0], 60)}],"upstream":"$upstream","retry_after":1800}""")
            }
            val titles = names.map { name -> name.split(":").let { MdbListTitleRef(it[0], it[1], it[2]) } }
            val server = servers.first { url.startsWith(it.address) }
            if (server != device.ownServer || key != server.key) fault("asked ${server.address} of an old session")
            limits[server]?.let { (from, until) -> if (now in from + 1 until until) fault("asked the server under its limit") }
            titles.filter { (untilSecondAttempt[it] ?: 0) > now }
                .forEach { fault("$it is in a second question before its first one ended") }
            untilSecondAttempt -= titles.toSet()
            return asking(titles, body) { answerFor(server, titles) }
        }

        private suspend fun answerFor(server: MdbListServer, titles: List<MdbListTitleRef>): MdbListHttpResponse {
            pause()
            val kind = if (isHealed || isCalm) 0 else random.nextInt(16)
            when (kind) {
                1 -> return MdbListHttpResponse(503, "")
                2 -> return MdbListHttpResponse(404, "")
                3 -> if (random.nextInt(3) == 0) return MdbListHttpResponse(401, "")
                4 -> throw IOException("down")
                5 -> awaitCancellation()
            }
            val upstream = when (kind) {
                6, 7, 8 -> "limit"
                9 -> "unreachable"
                10 -> "key_refused"
                else -> "ok"
            }
            val retryAfter = listOf(0, 20, 1_800).random(random)
            if (upstream == "limit") limit(server, retryAfter)
            val entries = titles.joinToString { title ->
                val name = "${title.idProvider}:${title.mediaType}:${title.id}"
                val state = if (isHealed) 0 else random.nextInt(if (isCalm) 6 else 10)
                when {
                    state in 4..5 -> {
                        accepted += title
                        pendingAnswers[title] = (pendingAnswers[title] ?: 0) + 1
                        without(name, "pending")
                    }
                    state > 5 || upstream != "ok" && state > 1 -> without(name, "unavailable")
                    state == 3 -> """{"title":"$name","state":"none","age":0}"""
                    else -> ok(name, 60, age = if (state == 2) 5 * 3_600 else 0)
                }
            }
            return MdbListHttpResponse(200, """{"titles":[$entries],"upstream":"$upstream","retry_after":$retryAfter}""")
        }

        private fun limit(server: MdbListServer, retryAfter: Int) {
            val waitMs = if (retryAfter == 0) MdbListServerSource.NO_TIME_NAMED_MS
            else (retryAfter * 1_000L).coerceAtMost(MdbListServerSource.LIMIT_WAIT_MS)
            val old = limits[server]?.takeIf { now < it.second }
            if (old == null || old.second <= now + waitMs) limits[server] = (old?.first ?: now) to now + waitMs
        }

        private suspend fun answerOfMdbList(question: MdbListTestServer.Question) {
            val (provider, type) = question.kind.split("/")
            val titles = question.ids.map { MdbListTitleRef(provider, type, it) }
            if (question.key != device.key) fault("asked MDBList for an old session")
            titles.filter { it in accepted }.forEach { fault("$it was accepted by the server and went to MDBList") }
            limits[device.ownServer]?.let { (from, until) -> if (now in from + 1 until until) fault("asked MDBList under the limit") }
            titles.filter { (untilSecondAttempt[it] ?: 0) > now }.forEach { fault("$it went to MDBList too early") }
            untilSecondAttempt -= titles.toSet()
            asking(titles, body = null) {
                pause()
                mdbList.status = if (isHealed || isCalm || random.nextInt(4) > 0) 200 else 500
            }
        }

        private suspend fun pause() {
            if (!isHealed) delay(listOf(0L, 0L, 200L, 1_000L, 4_000L, if (isCalm) 0L else 6_000L).random(random))
        }

        /** [body] is null at MDBList, which gets the rest of a question that was right when it was sent. */
        private suspend fun <T> asking(titles: List<MdbListTitleRef>, body: String?, answer: suspend () -> T): T {
            val isFirst = body != null && !unanswered.remove(body)
            titles.filter { it in open }.forEach { fault("$it is in two questions at once") }
            val shown = views.flatMap { it.titles }
            val onPage = views.flatMap { it.titles + it.around }
            if (isFirst) titles.filter { it !in onPage }.forEach { fault("$it was sent though nobody shows it") }
            if (titles.none { it in shown }) fault("none of $titles is shown and they were sent")
            val name = "${names++}"
            val session = sessions
            titles.forEach { open[it] = name }
            var isAnswered = false
            try {
                return answer().also { isAnswered = true }
            } catch (error: IOException) {
                isAnswered = true
                throw error
            } finally {
                val mine = titles.filter { open[it] == name }
                open -= mine.toSet()
                // Without an answer in time the same question follows once more.
                if (!isAnswered && isFirst && session == sessions) {
                    unanswered += requireNotNull(body)
                    mine.forEach { untilSecondAttempt[it] = now + MdbListServerSource.ASK_AGAIN_MS }
                }
            }
        }

        /** The bodies of the questions that had no answer the first time. */
        private val unanswered = mutableSetOf<String>()

        // The steps.

        fun play() {
            repeat(STEPS) {
                step()
                if (faults.isNotEmpty()) return finish()
            }
            settle(150_000)
            checkEnd()
            if (faults.isNotEmpty()) return finish()
            // Everything works again and all waits are over: each visible title is answered on its next view.
            isHealed = true
            steps += "healed"
            settle(3 * MdbListScoresStore.MAX_PAUSE_MS)
            if (device.ownServer == null && device.key == null) change { device.ownServer = servers[0] }
            change { servers.forEach(device.serverSource::release) }
            views.toList().forEach(::restart)
            settle(5_000)
            views.filter { it.kind != Kind.FILTER_BAR }.flatMap { it.titles }.distinct().filter { !isFresh(it) }
                .forEach { fault("$it has no answer though everything works") }
            finish()
        }

        private fun finish() = scope.cancel()

        private fun step() {
            when (random.nextInt(24)) {
                in 0..5 -> show(Kind.ROW, pool.shuffled(random).take(random.nextInt(1, 4)), pool.shuffled(random).take(5))
                in 6..7 -> show(Kind.PAGE, listOf(pool.random(random)))
                8 -> show(Kind.HERO, listOf(pool.random(random)))
                9 -> show(Kind.FILTER_BAR, pool.shuffled(random).take(4))
                in 10..14 -> views.randomOrNull(random)?.let(::leave)
                15 -> changeAccount()
                16 -> check()
                in 17..19 -> views.filter { it.kind == Kind.FILTER_BAR }.randomOrNull(random)?.let(::filter)
                20 -> if (random.nextInt(3) == 0) wipe()
                21 -> views.filter { it.kind == Kind.FILTER_BAR }.randomOrNull(random)?.let { device.store.retry(it.bar) }
                else -> Unit
            }
            settle(listOf(0L, 50L, 300L, 1_000L, 3_000L, 10_000L, if (random.nextInt(4) == 0) 400_000L else 0L).random(random))
            views.filter { it.kind == Kind.FILTER_BAR }.forEach(::checkList)
            if (views.size > 7) leave(views.first())
        }

        private fun show(kind: Kind, titles: List<MdbListTitleRef>, around: List<MdbListTitleRef> = emptyList()) {
            val view = View(kind, titles, around, names++)
            views += view
            steps += "${test.currentTime}: $kind ${view.name} shows ${titles.map { "${it.mediaType}:${it.id}" }}"
            start(view)
        }

        private fun start(view: View) {
            accepted -= (view.titles + view.around).toSet()
            view.jobs = when (view.kind) {
                Kind.ROW -> listOf(scope.launch { device.store.show(view.titles, view.around) })
                Kind.HERO, Kind.PAGE -> listOf(
                    scope.launch { device.store.show(view.titles, emptyList()) },
                    scope.launch { device.store.answer(view.titles[0], opened = view.kind == Kind.PAGE) },
                )
                Kind.FILTER_BAR -> {
                    view.bar = device.newBar()
                    listOf(
                        scope.launch { device.showFilterBar(view.bar) },
                        scope.launch { device.store.state.collect { ask(view) } },
                    )
                }
            }
        }

        /** As the list does it: with what is still missing, at each change of the filter, the scores or the session. */
        private fun ask(view: View) {
            val missing = view.titles.filter { !isFresh(it) }
            accepted -= missing.toSet()
            device.request(missing, view.bar)
        }

        /** A list waits, or it shows Retry for exactly the titles that failed. */
        private fun checkList(view: View) {
            if (device.ownServer == null && device.key == null) return
            val missing = view.titles.filter { !isFresh(it) }
            val state = device.store.state.value.lists[view.bar]
            if (missing.isEmpty() && state != null) fault("${view.name} needs nothing and is $state")
            if (missing.isEmpty() || state?.isLoading == true) return
            if (state?.hasFailed(missing) != true) fault("${view.name} neither waits for $missing nor did they fail: $state")
        }

        /** The user sorts or filters differently, or by nothing that needs scores. */
        private fun filter(view: View) {
            view.titles = if (random.nextBoolean()) emptyList() else pool.shuffled(random).take(random.nextInt(1, 5))
            steps += "${test.currentTime}: ${view.kind} ${view.name} needs ${view.titles.map { "${it.mediaType}:${it.id}" }}"
            ask(view)
            val demanded = views.filter { it.kind == Kind.FILTER_BAR }.flatMap { it.titles }
            if (demanded.isEmpty() && device.store.state.value.isLoading) fault("nothing is needed and a filter bar waits")
        }

        /** The account is removed from the device while questions are open and titles are still to be written. */
        private fun wipe() {
            steps += "${test.currentTime}: a wipe"
            change(isWipe = true) {
                numbers.keep(ServerItemRef("c", "1").encode(), TrackingExternalIds(tmdb = 1))
                device.store.wipe()
                numbers.wipe()
                device.quota.wipe()
            }
        }

        private fun leave(view: View) {
            steps += "${test.currentTime}: ${view.kind} ${view.name} is left"
            views -= view
            view.jobs.forEach { it.cancel() }
        }

        private fun restart(view: View) {
            view.jobs.forEach { it.cancel() }
            test.runCurrent()
            start(view)
        }

        private fun changeAccount() {
            change {
                val before = device.ownServer
                device.ownServer = if (isCalm) servers.random(random) else (servers + null).random(random)
                device.key = listOf("key-one", "key-two", null).random(random)
                steps += "${test.currentTime}: the account changes to server ${device.ownServer?.address} and ${device.key}"
                device.ownServer?.takeIf { it != before }?.let(device.serverSource::release)
            }
        }

        private fun change(isWipe: Boolean = false, change: () -> Unit) {
            val before = device.store.state.value.session
            change.invoke()
            device.store.sync()
            // What is open belongs to the old session, if this is a new one.
            val isNew = isWipe || device.key != sessionKey || device.ownServer != sessionServer
            if (isNew) {
                sessionKey = device.key
                sessionServer = device.ownServer
                untilSecondAttempt.clear()
                unanswered.clear()
                sessions++
                accepted.clear()
                pendingAnswers.clear()
            }
            test.runCurrent()
            if (isWipe && device.storage.files.isNotEmpty()) fault("${device.storage.files.keys} came back after a wipe")
            if (device.store.state.value.session != before) views.toList().forEach(::restart)
        }

        private var sessions = 0
        private var sessionKey: String? = "key-one"
        private var sessionServer: MdbListServer? = servers[0]

        private fun check() {
            val server = device.ownServer ?: return
            steps += "${test.currentTime}: a check"
            scope.launch { device.serverSource.check(server) }
        }

        private fun settle(ms: Long) {
            test.runCurrent()
            test.advanceTimeBy(ms)
            test.runCurrent()
        }

        // The end.

        private fun isFresh(title: MdbListTitleRef) = device.store.state.value.scores[title]?.isFresh(now) == true

        private fun checkEnd() {
            if (device.store.state.value.isLoading) fault("a filter bar still waits")
            if (open.isNotEmpty()) fault("$open are still open")
            if (!isCalm) return
            views.filter { it.kind != Kind.FILTER_BAR }.flatMap { it.titles }.distinct()
                .filter { !isFresh(it) && (pendingAnswers[it] ?: 0) <= MdbListScoresStore.REPEAT_MS.size }
                .forEach { fault("$it has neither an answer nor a reason") }
        }
    }

    private companion object {
        const val ORDERS = 200
        const val STEPS = 40
    }
}
