package com.nuvio.app.features.trakt

import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibraryProfileToken
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.profiles.ProfileRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class TraktLibraryPersistenceTest {
    private class MemoryLibraryStore(var payload: String? = null) : TraktLibraryPayloadStore {
        val saves = mutableListOf<String>()

        override fun load(): String? = payload

        override fun save(payload: String) {
            saves += payload
            this.payload = payload
        }

        override fun remove(profileId: Int) = save("")
    }

    private lateinit var store: MemoryLibraryStore
    private val defaultHttp = TraktLibraryRepository.http
    private val defaultHeaders = TraktLibraryRepository.headers

    @BeforeTest
    fun setUp() {
        store = MemoryLibraryStore()
        TraktLibraryRepository.storage = store
    }

    @AfterTest
    fun tearDown() {
        store.payload = null
        TraktLibraryRepository.onProfileChanged()
        TraktLibraryRepository.http = defaultHttp
        TraktLibraryRepository.headers = defaultHeaders
    }

    private suspend fun change(id: String, vararg lists: Pair<String, Boolean>) = TraktLibraryRepository.applyMembershipChanges(
        item = LibraryItem(id = id, type = "series", name = id, savedAtEpochMs = 1L),
        changes = TraktMembershipChanges(lists.toMap()),
    )

    private fun lists(id: String) = TraktLibraryRepository.uiState.value.membershipByContent["series:$id"].orEmpty()

    /** Trakt accepts everything except a change at [failedPath]. */
    private fun answer(failedPath: String, beforeFailing: suspend () -> Unit = {}) {
        TraktLibraryRepository.headers = { emptyMap() }
        TraktLibraryRepository.http = TraktWriteHttp { _, url, _, _ ->
            val fails = url.endsWith(failedPath)
            if (fails) beforeFailing()
            RawHttpResponse(if (fails) 500 else 200, "", url, if (fails) "" else """{"added":{"shows":1},"deleted":{"shows":1}}""", emptyMap())
        }
        store.payload = payload(version = 1)
        TraktLibraryRepository.onProfileChanged()
    }

    @Test
    fun aFailedSaveKeepsWhatAnotherOneSaved() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        answer("/users/me/lists/7/items") {
            entered.complete(Unit)
            release.await()
        }
        val failing = async(Dispatchers.Default) { runCatching { change("tt0000008", "trakt:list:7" to true) } }
        withTimeout(5_000L) { entered.await() }
        val saving = async(Dispatchers.Default) { change("tt0000009", "trakt:watchlist" to true) }
        withTimeout(5_000L) { while (lists("tt0000009").isEmpty()) delay(10L) }
        assertEquals(emptyList(), store.saves)

        release.complete(Unit)

        assertTrue(failing.await().isFailure)
        saving.await()
        TraktLibraryRepository.onProfileChanged()
        assertEquals(emptySet(), lists("tt0000008"))
        assertEquals(setOf("trakt:watchlist"), lists("tt0000009"))
        assertEquals(setOf("trakt:watchlist", "trakt:list:7"), lists("tt0903747"))
    }

    @Test
    fun aSecondSaveOfTheSameTitleSendsWhatTheFailedOneDidNot() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        answer("/nothing")
        TraktLibraryRepository.http = TraktWriteHttp { _, url, _, _ ->
            val fails = url.endsWith("/users/me/lists/7/items") && entered.complete(Unit)
            if (fails) release.await()
            RawHttpResponse(if (fails) 500 else 200, "", url, if (fails) "" else """{"added":{"shows":1}}""", emptyMap())
        }
        val failing = async(Dispatchers.Default) { runCatching { change("tt0000009", "trakt:list:7" to true) } }
        withTimeout(5_000L) { entered.await() }
        val saving = async(Dispatchers.Default) { change("tt0000009", "trakt:list:7" to true, "trakt:watchlist" to true) }
        withTimeout(5_000L) { while ("trakt:watchlist" !in lists("tt0000009")) delay(10L) }
        release.complete(Unit)

        assertTrue(failing.await().isFailure)
        saving.await()

        assertEquals(setOf("trakt:watchlist", "trakt:list:7"), lists("tt0000009"))
    }

    @Test
    fun anAddAndARemovalThatFollowsAFailedAddLeaveNothingBehind() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        answer("/users/me/lists/7/items") {
            entered.complete(Unit)
            release.await()
        }
        val adding = async(Dispatchers.Default) { runCatching { change("tt0000009", "trakt:list:7" to true) } }
        withTimeout(5_000L) { entered.await() }
        val removing = async(Dispatchers.Default) { change("tt0000009", "trakt:list:7" to false) }
        withTimeout(5_000L) { while (lists("tt0000009").isNotEmpty()) delay(10L) }
        release.complete(Unit)

        assertTrue(adding.await().isFailure)
        removing.await()

        assertEquals(emptySet(), lists("tt0000009"))
    }

    @Test
    fun aRefreshKeepsATitleAddedMeanwhile() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var added = false
        answer("/nothing")
        TraktLibraryRepository.http = TraktWriteHttp { method, url, _, _ ->
            val body = when {
                method == "POST" -> """{"added":{"shows":1}}""".also { added = true }
                "/watchlist/shows/" in url -> {
                    val shows = if (added) """[{"type":"show","show":{"title":"New","ids":{"imdb":"tt0000009"}}}]""" else "[]"
                    entered.complete(Unit)
                    release.await()
                    shows
                }
                else -> "[]"
            }
            RawHttpResponse(200, "", url, body, emptyMap())
        }
        val refresh = async(Dispatchers.Default) { TraktLibraryRepository.refreshNow() }
        withTimeout(5_000L) { entered.await() }

        // What the refresh is about to get was read before this change.
        change("tt0000009", "trakt:watchlist" to true)
        release.complete(Unit)
        withTimeout(5_000L) { refresh.await() }

        assertEquals(setOf("trakt:watchlist"), lists("tt0000009"))
        assertFalse(TraktLibraryRepository.uiState.value.isLoading)
    }

    /** Trakt has [id] on the watchlist and on list 7, whose titles [listSeven] answers for. */
    private fun remote(id: String, sent: MutableList<String> = mutableListOf(), deleted: Int = 1, listSeven: suspend () -> Int = { 200 }) {
        val shows = """[{"type":"show","show":{"title":"Show","ids":{"imdb":"$id"}}}]"""
        TraktLibraryRepository.headers = { emptyMap() }
        TraktLibraryRepository.http = TraktWriteHttp { method, url, _, _ ->
            if (method == "POST") sent += url.substringAfter("trakt.tv")
            val status = if ("/lists/7/items/show?" in url) listSeven() else 200
            val body = when {
                method == "POST" -> """{"added":{"shows":1},"deleted":{"shows":$deleted}}"""
                url.endsWith("/users/me/lists") -> """[{"name":"Favourites","type":"personal","ids":{"trakt":7}}]"""
                "/watchlist/shows/" in url || "/lists/7/items/show?" in url -> shows
                else -> "[]"
            }
            RawHttpResponse(status, "", url, if (status == 200) body else "", emptyMap())
        }
    }

    @Test
    fun aListNotReadYetIsNotTakenForAnEmptyOne() = runBlocking {
        val sent = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        remote("tt0000001", sent) { release.await(); 200 }
        store.payload = null
        TraktLibraryRepository.onProfileChanged()
        val refresh = async(Dispatchers.Default) { TraktLibraryRepository.refreshNow() }
        withTimeout(5_000L) { while (lists("tt0000001").isEmpty()) delay(10L) }

        change("tt0000001", "trakt:list:7" to false)

        assertEquals(listOf("/users/me/lists/7/items/remove"), sent)
        assertEquals(emptyList(), store.saves)
        release.complete(Unit)
        withTimeout(5_000L) { refresh.await() }
    }

    @Test
    fun leavingTheWatchlistKeepsTheListsNotReadYet() = runBlocking {
        val sent = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        remote("tt0000001", sent) { release.await(); 200 }
        store.payload = null
        TraktLibraryRepository.onProfileChanged()
        val refresh = async(Dispatchers.Default) { TraktLibraryRepository.refreshNow() }
        withTimeout(5_000L) { while (lists("tt0000001").isEmpty()) delay(10L) }

        val item = LibraryItem(id = "tt0000001", type = "series", name = "Show", savedAtEpochMs = 1L)
        val membership = TraktTrackingLibraryProvider.membership(item)
        TraktTrackingLibraryProvider.applyMembership(
            ProfileRepository.activeProfileId,
            item,
            TraktTrackingLibraryProvider.toggledDefaultMembership(membership),
            false,
        )

        assertEquals(listOf("/sync/watchlist/remove"), sent)
        release.complete(Unit)
        withTimeout(5_000L) { refresh.await() }
    }

    @Test
    fun aRefreshThatFailsHalfwayKeepsTheOtherLists() = runBlocking {
        remote("tt0903747") { 500 }
        store.payload = payload(version = 1)
        TraktLibraryRepository.onProfileChanged()

        TraktLibraryRepository.refreshNow()
        assertEquals(setOf("trakt:watchlist", "trakt:list:7"), lists("tt0903747"))
        change("tt0000009", "trakt:watchlist" to true)

        TraktLibraryRepository.onProfileChanged()
        assertEquals(setOf("trakt:watchlist", "trakt:list:7"), lists("tt0903747"))
        assertEquals(setOf("trakt:watchlist"), lists("tt0000009"))
    }

    @Test
    fun aRemovalThatDeletedNothingOnlyCountsWhenTheTitleIsGone() = runBlocking {
        for (isStillThere in listOf(true, false)) {
            remote(if (isStillThere) "tt0903747" else "tt0000001", deleted = 0)
            store.payload = payload(version = 1)
            TraktLibraryRepository.onProfileChanged()

            val result = runCatching { change("tt0903747", "trakt:list:7" to false) }

            assertEquals(isStillThere, result.isFailure)
            assertEquals(isStillThere, "trakt:list:7" in lists("tt0903747"))
        }
    }

    @Test
    fun theNextProfilesRefreshDoesNotJoinTheOldOne() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        remote("tt0000001") { if (entered.complete(Unit)) CompletableDeferred<Unit>().await(); 200 }
        store.payload = null
        TraktLibraryRepository.onProfileChanged()
        val oldRefresh = async(Dispatchers.Default) { TraktLibraryRepository.refreshNow() }
        withTimeout(5_000L) { entered.await() }

        TraktLibraryRepository.onProfileChanged()
        withTimeout(5_000L) { TraktLibraryRepository.refreshNow() }

        assertEquals(setOf("trakt:watchlist", "trakt:list:7"), lists("tt0000001"))
        withTimeout(5_000L) { oldRefresh.await() }
    }

    @Test
    fun aChangeForAnotherProfileIsNotSent() = runBlocking {
        val sent = mutableListOf<String>()
        remote("tt0000001", sent)
        val item = LibraryItem(id = "tt0000001", type = "series", name = "Show", savedAtEpochMs = 1L)

        TraktTrackingLibraryProvider.applyMembership(99, item, mapOf("trakt:watchlist" to true), false)

        assertEquals(emptyList(), sent)
        assertTrue(runCatching { LibraryRepository.toggleSaved(item, token = LibraryProfileToken(99, 0L)) }.isFailure)
    }

    @Test
    fun onlyTheListThatFailedIsTakenBack() = runBlocking {
        answer("/users/me/lists/7/items/remove")
        val before = TraktLibraryRepository.uiState.value

        assertTrue(runCatching { change("tt0903747", "trakt:watchlist" to false, "trakt:list:7" to false) }.isFailure)

        assertEquals(setOf("trakt:list:7"), lists("tt0903747"))
        assertEquals(1, before.entriesByList["trakt:watchlist"]?.size)
    }

    @Test
    fun `a stored library is restored with its memberships`() {
        store.payload = payload(version = 1)

        TraktLibraryRepository.onProfileChanged()

        val state = TraktLibraryRepository.uiState.value
        assertTrue(state.hasLoaded)
        assertEquals(listOf("trakt:watchlist", "trakt:list:7"), state.listTabs.map { it.key })
        assertEquals(setOf("trakt:watchlist", "trakt:list:7"), state.membershipByContent["series:tt0903747"])
        assertTrue(TraktLibraryRepository.isInAnyList("tt0903747", "series"))
    }

    @Test
    fun `a library stored without the current version is ignored`() {
        store.payload = payload(version = null)

        TraktLibraryRepository.onProfileChanged()

        assertFalse(TraktLibraryRepository.uiState.value.hasLoaded)
        assertTrue(TraktLibraryRepository.uiState.value.listTabs.isEmpty())
    }

    @Test
    fun `a broken payload is ignored`() {
        store.payload = "{not json"

        TraktLibraryRepository.onProfileChanged()

        assertFalse(TraktLibraryRepository.uiState.value.hasLoaded)
    }

    @Test
    fun `disconnecting Trakt removes the stored library`() {
        store.payload = payload(version = 1)
        TraktLibraryRepository.onProfileChanged()

        TraktLibraryRepository.clearProfile(ProfileRepository.activeProfileId)

        assertEquals("", store.payload)
        assertTrue(TraktLibraryRepository.uiState.value.listTabs.isEmpty())
        assertFalse(TraktLibraryRepository.isInAnyList("tt0903747", "series"))
    }

    private fun payload(version: Int?): String {
        val item = """{"id":"tt0903747","type":"series","name":"Breaking Bad","savedAtEpochMs":1}"""
        val versionField = version?.let { "\"version\":$it," }.orEmpty()
        return """{$versionField"listTabs":[""" +
            """{"key":"trakt:watchlist","title":"Watchlist","type":"WATCHLIST"},""" +
            """{"key":"trakt:list:7","title":"Favourites","type":"PERSONAL","traktListId":7}],""" +
            """"entriesByList":{"trakt:watchlist":[$item],"trakt:list:7":[$item]}}"""
    }
}
