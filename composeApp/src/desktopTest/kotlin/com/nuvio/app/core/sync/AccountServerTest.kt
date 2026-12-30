package com.nuvio.app.core.sync

import com.nuvio.app.core.storage.LocalAccountDataCleaner
import com.nuvio.app.features.calendar.CALENDAR_PUSH_BATCH_SIZE
import com.nuvio.app.features.calendar.CalendarSeries
import com.nuvio.app.features.calendar.CalendarSync
import com.nuvio.app.features.collection.CollectionSyncService
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.sync.SupabaseLibrarySyncAdapter
import com.nuvio.app.features.library.sync.libraryMutationBatchSize
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.simkl.SimklApiClient
import com.nuvio.app.features.simkl.SimklApiRequest
import com.nuvio.app.features.simkl.SimklHttpEngine
import com.nuvio.app.features.simkl.SimklHttpMethod
import com.nuvio.app.features.addons.RawHttpResponse
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** What still waits to be sent for an account is not sent with the session of the next one. */
class AccountServerTest {
    @Test
    fun theSecondHalfOfACalendarIsNotSentAfterASignOut() = FakeAccountServer.run { server ->
        val rows = List(CALENDAR_PUSH_BATCH_SIZE + 1) {
            CalendarSeries(contentId = "tt$it", contentType = "series", fetchedAt = 1, nextRefreshAt = 1)
        }
        CalendarSync.push(AccountWrites.ticket(), 1, rows)
        assertEquals(2, server.named(CALENDAR).size, "without a sign-out")

        server.requests.clear()
        server.signOutBeforeAnswering()
        assertFailsWith<AccountGoneException> { CalendarSync.push(AccountWrites.ticket(), 1, rows) }
        assertEquals(1, server.named(CALENDAR).size)
    }

    @Test
    fun theSecondHalfOfALibraryIsNotSentAfterASignOut() = FakeAccountServer.run { server ->
        val items = List(libraryMutationBatchSize + 1) { LibraryItem(id = "tt$it", type = "movie", name = "T", savedAtEpochMs = 1) }
        SupabaseLibrarySyncAdapter.pushItems(AccountWrites.ticket(), 1, items)
        assertEquals(2, server.named(LIBRARY).size, "without a sign-out")

        server.requests.clear()
        server.signOutBeforeAnswering()
        assertFailsWith<AccountGoneException> { SupabaseLibrarySyncAdapter.pushItems(AccountWrites.ticket(), 1, items) }
        assertEquals(1, server.named(LIBRARY).size)
    }

    @Test
    fun aPushThatWaitsForMoreChangesBelongsToWhoMadeThem() = FakeAccountServer.run { server ->
        CollectionSyncService.triggerPush()
        waitUntil { server.named(COLLECTIONS).isNotEmpty() }
        server.requests.clear()

        CollectionSyncService.triggerPush()
        LocalAccountDataCleaner.wipe()
        delay(1_500)
        assertEquals(0, server.named(COLLECTIONS).size)
    }

    @Test
    fun afterASignOutAnEditedProfileAsksForNothingMore() = FakeAccountServer.run { server ->
        ProfileRepository.updateProfile(1, "A", "#000000")
        assertEquals(listOf("sync_push_profiles", "sync_pull_profiles"), server.requests.map { it.name }, "without a sign-out")

        server.requests.clear()
        server.signOutBeforeAnswering()
        ProfileRepository.updateProfile(1, "A", "#000000")
        assertEquals(listOf("sync_push_profiles"), server.requests.map { it.name })
    }

    @Test
    fun whatWaitsForItsTurnAtATrackerIsNotSentForTheNextAccount() = runBlocking {
        val sent = CopyOnWriteArrayList<String>()
        val asked = CompletableDeferred<Unit>()
        val answered = CompletableDeferred<Unit>()
        val client = SimklApiClient(
            engine = SimklHttpEngine { _, url, headers, _ ->
                sent += url
                asked.complete(Unit)
                answered.await()
                RawHttpResponse(status = 200, statusText = "OK", url = url, body = "{}", headers = headers)
            },
            accessToken = { "token-of-now" },
            onUnauthorized = {},
        )
        val first = launch { client.execute(SimklApiRequest(SimklHttpMethod.GET, "/first")) }
        asked.await()
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { client.execute(SimklApiRequest(SimklHttpMethod.GET, "/waiting")) }
        LocalAccountDataCleaner.wipe()
        answered.complete(Unit)
        first.join()
        waiting.join()
        assertEquals(1, sent.size, "sent: $sent")
        client.execute(SimklApiRequest(SimklHttpMethod.GET, "/next"))
        assertEquals(2, sent.size)
    }

    @Test
    fun aTrackerIsNotReachedByWhatTheAccountBeforeLeft() = runBlocking {
        val ticket = AccountWrites.ticket()
        var reached = 0
        sendToTracker(ticket) { reached++ }
        val late = sendToTrackerResult(ticket) {
            LocalAccountDataCleaner.wipe()
            // As before every read of a tracker's token.
            checkAccountOfJob()
            reached++
        }
        assertTrue(late.exceptionOrNull() is AccountGoneException)
        assertTrue(sendToTrackerResult(ticket) { reached++ }.exceptionOrNull() is AccountGoneException)
        assertEquals(1, reached)
    }

    @Test
    fun everyRequestToTheAccountServerNamesItsAccount() {
        // The session itself, the sign-in with a code and the socket of a party, which checks its account itself.
        val own = setOf("AccountServer.kt", "SupabaseProvider.kt", "AuthRepository.kt", "DeviceLinkAuthRepository.kt", "PartyChannel.kt")
        val others = File("src").listFiles().orEmpty().filter { it.name.endsWith("Main") }.flatMap { it.walk() }
            .filter { it.extension == "kt" && it.name !in own && "SupabaseProvider.client" in it.readText() }
        assertEquals(emptyList(), others.map { it.path })
        assertTrue(File("src/commonMain").isDirectory)
    }

    private suspend fun sendToTrackerResult(ticket: Long, send: suspend () -> Unit) = runCatching { sendToTracker(ticket, send) }

    private fun FakeAccountServer.signOutBeforeAnswering() {
        answer = {
            LocalAccountDataCleaner.wipe()
            FakeAccountServer.Answer("[]")
        }
    }

    private suspend fun waitUntil(met: () -> Boolean) {
        repeat(300) {
            if (met()) return
            delay(100)
        }
        error("Not in time")
    }

    private companion object {
        const val CALENDAR = "sync_push_calendar_series"
        const val LIBRARY = "sync_push_library_items"
        const val COLLECTIONS = "sync_push_collections"
    }
}
