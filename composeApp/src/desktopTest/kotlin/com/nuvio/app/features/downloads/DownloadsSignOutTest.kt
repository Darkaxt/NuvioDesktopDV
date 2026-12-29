package com.nuvio.app.features.downloads

import com.nuvio.app.core.storage.LocalAccountDataCleaner
import com.nuvio.app.features.debrid.DebridSettingsRepository
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Transfers that report whenever the test wants, also after they were stopped. */
class DownloadsSignOutTest {
    private class Transfer(
        val item: DownloadItem,
        val onProgress: (Long, Long?) -> Unit,
        val onSuccess: (String, Long?) -> Unit,
        val onFailure: (String) -> Unit,
        val onPaused: () -> Unit,
    ) {
        @Volatile
        var cancelled = false

        fun reportEverything() {
            onProgress(7, 10)
            onFailure("lost")
            onSuccess("file:///made-up", 10)
            onPaused()
        }
    }

    private val transfers = CopyOnWriteArrayList<Transfer>()
    private val realStarter = DownloadsRepository.starter

    @BeforeTest
    fun setUp() {
        LocalAccountDataCleaner.wipe()
        DownloadsRepository.starter = DownloadStarter { request, onProgress, onSuccess, onFailure, onPaused ->
            val transfer = Transfer(request.item, onProgress, onSuccess, onFailure, onPaused).also(transfers::add)
            object : DownloadsTaskHandle {
                override fun cancel() {
                    transfer.cancelled = true
                    // As the real one on Desktop: it says so before cancel returns.
                    transfer.onPaused()
                }
            }
        }
    }

    @AfterTest
    fun tearDown() {
        LocalAccountDataCleaner.wipe()
        DownloadsRepository.starter = realStarter
    }

    @Test
    fun whatATransferReportsDuringTheWipeIsNotSaved() {
        start("a")
        // The account storage is empty and the rest of the clean-up is still to come when the keys are cleared.
        DebridSettingsRepository.setProviderApiKey("torbox", "made-up")
        val listener = CoroutineScope(Job() + Dispatchers.Unconfined)
        var reports = 0
        listener.launch {
            DebridSettingsRepository.uiState.drop(1).collect {
                reports++
                transfers.first().reportEverything()
            }
        }
        LocalAccountDataCleaner.wipe()
        listener.cancel()
        assertTrue(reports > 0, "nothing was reported during the wipe")
        transfers.first().reportEverything()

        assertTrue(transfers.first().cancelled)
        assertEquals(1, transfers.size, "a transfer was started again")
        assertEquals(emptyList(), DownloadsRepository.uiState.value.items)
        assertNull(DownloadsStorage.loadPayload())
        DownloadsRepository.onProfileChanged()
        assertEquals(emptyList(), DownloadsRepository.uiState.value.items)
    }

    @Test
    fun aStoppedTransferHasNoSayAboutTheNextOne() {
        start("a")
        DownloadsRepository.pauseDownload("a")
        assertTrue(transfers.single().cancelled)
        DownloadsRepository.resumeDownload("a")
        assertEquals(2, transfers.size)

        transfers.first().reportEverything()
        assertEquals(2, transfers.size, "the old transfer was started again")
        val item = DownloadsRepository.uiState.value.items.single()
        assertEquals(DownloadStatus.Downloading, item.status)
        assertEquals(0, item.downloadedBytes)

        transfers.last().onProgress(5, 10)
        assertEquals(5, DownloadsRepository.uiState.value.items.single().downloadedBytes)
        transfers.last().onSuccess("file:///made-up", 10)
        assertEquals(DownloadStatus.Completed, DownloadsRepository.uiState.value.items.single().status)
    }

    @Test
    fun aLostTransferIsStartedAgainTwiceAndThenFails() {
        start("a")
        repeat(3) { transfers.last().onFailure("lost") }
        assertEquals(3, transfers.size)
        val item = DownloadsRepository.uiState.value.items.single()
        assertEquals(DownloadStatus.Failed, item.status)
        assertEquals("lost", item.errorMessage)
    }

    @Test
    fun transfersThatReportTogetherDoNotLoseEachOther() {
        repeat(40) { round ->
            transfers.clear()
            val ids = List(8) { "r$round-$it" }
            start(*ids.toTypedArray())
            val together = CyclicBarrier(ids.size)
            transfers.toList().map { transfer ->
                thread {
                    together.await()
                    transfer.onProgress(5, 10)
                    transfer.onSuccess("file:///made-up", 10)
                }
            }.forEach(Thread::join)
            val done = DownloadsRepository.uiState.value.items.count { it.status == DownloadStatus.Completed }
            assertEquals(ids.size, done, "round $round")
            val shown = DownloadsRepository.uiState.value.items
            DownloadsRepository.onProfileChanged()
            assertEquals(shown, DownloadsRepository.uiState.value.items, "what was saved in round $round")
        }
    }

    private fun start(vararg ids: String) {
        DownloadsStorage.savePayload(
            ids.joinToString(",", """{"items":[""", "]}") { id ->
                """{"id":"$id","contentType":"movie","parentMetaId":"tt$id","parentMetaType":"movie","videoId":"tt$id",
                "title":"T","streamTitle":"S","providerName":"P","sourceUrl":"https://one.example/a.mkv",
                "fileName":"$id.mkv","status":"Paused","createdAtEpochMs":1,"updatedAtEpochMs":1}"""
            },
        )
        DownloadsRepository.onProfileChanged()
        ids.forEach(DownloadsRepository::resumeDownload)
        assertEquals(ids.size, transfers.size)
    }
}
