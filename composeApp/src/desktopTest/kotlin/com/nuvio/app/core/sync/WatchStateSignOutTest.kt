package com.nuvio.app.core.sync

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.storage.LocalAccountDataCleaner
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watched.WatchedStorage
import com.nuvio.app.features.watching.sync.ProgressSyncAdapter
import com.nuvio.app.features.watching.sync.ProgressSyncRecord
import com.nuvio.app.features.watching.sync.WatchedSyncAdapter
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressPlaybackSession
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Watch progress and watched items: an old account's must not reach the next one's memory or files. */
class WatchStateSignOutTest {
    @Test
    fun whatWasReadAheadForAProfileGoesWithItsAccount() = signedIn {
        WatchProgressRepository.applyExternalProgress(listOf(entry()))
        WatchedRepository.markWatchedLocally(listOf(watchedItem()))
        waitFor("the progress is saved") { MARK in WatchProgressStorage.loadPayload(1).orEmpty() }
        assertTrue(MARK in WatchedStorage.loadPayload(1).orEmpty())

        WatchProgressRepository.preload(1)
        WatchedRepository.preload(1)
        LocalAccountDataCleaner.wipe()
        WatchProgressRepository.onProfileChanged(1)
        WatchedRepository.onProfileChanged(1)

        assertNothingLeft()
    }

    @Test
    fun aSaveInTheBackgroundDoesNotOutliveTheCleanUp() = signedIn {
        // Large, so that writing it has begun but is not over when the clean-up runs.
        WatchProgressRepository.applyExternalProgress(listOf(entry(title = MARK.repeat(400_000))))
        LocalAccountDataCleaner.wipe()
        WatchProgressRepository.ensureLoaded()

        assertNothingLeft()
        repeat(30) {
            delay(100)
            assertTrue(MARK !in WatchProgressStorage.loadPayload(1).orEmpty(), "saved after the clean-up")
        }
    }

    @Test
    fun aSignOutCannotComeBetweenTheCheckAndTheSave() = signedIn {
        val checked = CountDownLatch(1)
        val wiped = CountDownLatch(1)
        val answer = object : AbstractList<ProgressSyncRecord>() {
            override val size = 1

            // The first look at the answer comes after the check whether the pull still counts.
            override fun get(index: Int): ProgressSyncRecord {
                checked.countDown()
                wiped.await(2, TimeUnit.SECONDS)
                return record()
            }
        }
        progressAdapter = object : ProgressSyncAdapter by NoProgress {
            override suspend fun pull(account: Long, profileId: Int, sinceLastWatched: Long?, limit: Int?) = answer
        }
        val pull = launch(Dispatchers.Default) { WatchProgressRepository.forceSnapshotRefreshFromServer(1) }
        assertTrue(checked.await(30, TimeUnit.SECONDS), "the pull brought nothing")
        LocalAccountDataCleaner.wipe()
        wiped.countDown()
        withTimeout(30_000) { pull.join() }

        assertNothingLeft()
    }

    @Test
    fun watchedItemsThatComeAfterTheCleanUpAreNotSaved() = signedIn {
        val asked = CountDownLatch(1)
        val answered = CompletableDeferred<Unit>()
        watchedAdapter = object : WatchedSyncAdapter by NoWatched {
            override suspend fun pull(account: Long, profileId: Int, pageSize: Int): List<WatchedItem> {
                asked.countDown()
                answered.await()
                return listOf(watchedItem())
            }
        }
        val pull = launch(Dispatchers.Default) { WatchedRepository.forceSnapshotRefreshFromServer(1) }
        assertTrue(asked.await(30, TimeUnit.SECONDS), "the pull did not ask")
        LocalAccountDataCleaner.wipe()
        answered.complete(Unit)
        withTimeout(30_000) { pull.join() }

        assertNothingLeft()
    }

    @Test
    fun aPlayerThatReportsLateBelongsToTheAccountThatStartedIt() = signedIn {
        val session = session()
        WatchProgressRepository.upsertPlaybackProgress(session, halfway, syncRemote = false)
        assertEquals(listOf(MARK), WatchProgressRepository.uiState.value.entries.map { it.title })
        LocalAccountDataCleaner.wipe()
        WatchProgressRepository.upsertPlaybackProgress(session, halfway, syncRemote = false)

        assertNothingLeft()
    }

    private fun assertNothingLeft() {
        WatchProgressRepository.ensureLoaded()
        WatchedRepository.ensureLoaded()
        assertEquals(0, WatchProgressRepository.uiState.value.entries.size, "progress in memory")
        assertEquals(0, WatchedRepository.uiState.value.items.size, "watched items in memory")
        assertTrue(MARK !in WatchProgressStorage.loadPayload(1).orEmpty(), "progress in the file")
        assertTrue(MARK !in WatchedStorage.loadPayload(1).orEmpty(), "watched items in the file")
    }

    private suspend fun waitFor(what: String, met: () -> Boolean) {
        repeat(300) {
            if (met()) return
            delay(100)
        }
        error("Not in time: $what")
    }

    private var progressAdapter by WatchProgressRepository::syncAdapter
    private var watchedAdapter by WatchedRepository::syncAdapter

    private fun signedIn(test: suspend CoroutineScope.() -> Unit) {
        val authState = authState()
        val before = Triple(authState.value, progressAdapter, watchedAdapter)
        LocalAccountDataCleaner.wipe()
        progressAdapter = NoProgress
        watchedAdapter = NoWatched
        authState.value = AuthState.Authenticated(userId = "old-account", email = null, isAnonymous = false)
        try {
            runBlocking { test() }
        } finally {
            authState.value = before.first
            progressAdapter = before.second
            watchedAdapter = before.third
            LocalAccountDataCleaner.wipe()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun authState(): MutableStateFlow<AuthState> = AuthRepository.javaClass.getDeclaredField("_state")
        .apply { isAccessible = true }.get(AuthRepository) as MutableStateFlow<AuthState>

    private object NoProgress : ProgressSyncAdapter {
        override suspend fun pull(account: Long, profileId: Int, sinceLastWatched: Long?, limit: Int?) = emptyList<ProgressSyncRecord>()

        override suspend fun push(account: Long, profileId: Int, entries: Collection<WatchProgressEntry>) = Unit

        override suspend fun delete(account: Long, profileId: Int, entries: Collection<WatchProgressEntry>) = Unit
    }

    private object NoWatched : WatchedSyncAdapter {
        override suspend fun pull(account: Long, profileId: Int, pageSize: Int) = emptyList<WatchedItem>()

        override suspend fun push(account: Long, profileId: Int, items: Collection<WatchedItem>) = Unit

        override suspend fun delete(account: Long, profileId: Int, items: Collection<WatchedItem>) = Unit
    }

    private companion object {
        const val MARK = "mark-of-the-old-account"

        val halfway = PlayerPlaybackSnapshot(isLoading = false, positionMs = 3_000_000L, durationMs = 6_000_000L)

        fun session() = WatchProgressPlaybackSession(
            profileId = 1,
            contentType = "movie",
            parentMetaId = "tt0000001",
            parentMetaType = "movie",
            videoId = "tt0000001",
            title = MARK,
        )

        fun entry(title: String = MARK) = WatchProgressEntry(
            contentType = "movie",
            parentMetaId = "tt0000001",
            parentMetaType = "movie",
            videoId = "tt0000001",
            title = title,
            lastPositionMs = 3_000_000L,
            durationMs = 6_000_000L,
            lastUpdatedEpochMs = 1_700_000_000_000L,
        )

        fun record() = ProgressSyncRecord(
            contentId = MARK,
            contentType = "movie",
            videoId = MARK,
            position = 3_000_000L,
            duration = 6_000_000L,
            lastWatched = 1_700_000_000_000L,
        )

        fun watchedItem() = WatchedItem(id = "tt0000001", type = "movie", name = MARK, markedAtEpochMs = 1_700_000_000_000L)
    }
}
