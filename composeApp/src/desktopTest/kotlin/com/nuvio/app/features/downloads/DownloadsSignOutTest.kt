package com.nuvio.app.features.downloads

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.LocalAccountDataCleaner
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.streams.StreamItem
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test
    fun aDownloadThatWasPreparedForTheOldAccountIsNotStarted() {
        val account = DownloadsRepository.ticket()
        LocalAccountDataCleaner.wipe()
        assertNull(enqueue(account), "accepted")
        assertEquals(emptyList(), transfers)
        assertEquals(emptyList(), DownloadsRepository.uiState.value.items)
        assertNull(DownloadsStorage.loadPayload())

        // Nor does it take the place of the next account's.
        assertEquals(DownloadEnqueueResult.Started, enqueue(DownloadsRepository.ticket()))
        assertNull(enqueue(account), "accepted")
        assertEquals(listOf(false), transfers.map { it.cancelled })
        assertEquals(1, DownloadsRepository.uiState.value.items.size)
    }

    @Test
    fun aDownloadRemovedWhileItIsResumedIsNotStarted() {
        start("a")
        DownloadsRepository.pauseDownload("a")
        val lock = DownloadsRepository.javaClass.getDeclaredField("lock").apply { isAccessible = true }.get(DownloadsRepository)
        val resume = thread(start = false) { DownloadsRepository.resumeDownload("a") }
        synchronized(lock) {
            resume.start()
            // It has found the item and waits to put it back on the list.
            while (resume.state != Thread.State.BLOCKED) Thread.sleep(5)
            DownloadsRepository.cancelDownload("a")
        }
        resume.join()
        assertEquals(1, transfers.size, "started again")
        assertEquals(emptyList(), DownloadsRepository.uiState.value.items)
    }

    @Test
    fun theCleanUpWaitsForATransferThatIsJustStarted() {
        save(listOf("a"), "https://one.example/a.mkv")
        assertStoppedByTheCleanUp { DownloadsRepository.resumeDownload("a") }
    }

    @Test
    fun theCleanUpWaitsForATransferThatIsStartedAgain() {
        start("a")
        val lost = transfers.single()
        assertStoppedByTheCleanUp { lost.onFailure("lost") }
    }

    /** [begin] starts a transfer, during which the sign-out comes. */
    private fun assertStoppedByTheCleanUp(begin: () -> Unit) {
        val before = transfers.size
        val starting = CountDownLatch(1)
        val go = CountDownLatch(1)
        val starter = DownloadsRepository.starter
        DownloadsRepository.starter = DownloadStarter { request, onProgress, onSuccess, onFailure, onPaused ->
            starting.countDown()
            go.await(30, TimeUnit.SECONDS)
            starter.start(request, onProgress, onSuccess, onFailure, onPaused)
        }
        val beginning = thread { begin() }
        assertTrue(starting.await(30, TimeUnit.SECONDS), "nothing was started")
        val wiped = CountDownLatch(1)
        val runningAfterwards = CopyOnWriteArrayList<Transfer>()
        val signOut = thread {
            LocalAccountDataCleaner.wipe()
            runningAfterwards += transfers.drop(before).filterNot { it.cancelled }
            wiped.countDown()
        }
        assertFalse(wiped.await(300, TimeUnit.MILLISECONDS), "the clean-up ended while a transfer was being started")
        go.countDown()
        listOf(beginning, signOut).forEach(Thread::join)
        assertEquals(before + 1, transfers.size)
        assertEquals(emptyList(), runningAfterwards.toList(), "still running after the clean-up")
        assertEquals(emptyList(), DownloadsRepository.uiState.value.items)
    }

    @Test
    fun aDownloadThatIsOnlyRegisteredIsNotStartedAfterTheCleanUp() {
        save(listOf("a"), "https://one.example/a.mkv")
        val liveStatus = DownloadsRepository.javaClass.getDeclaredField("liveStatusLock").apply { isAccessible = true }.get(DownloadsRepository)
        val resume = thread(start = false) { DownloadsRepository.resumeDownload("a") }
        val signOut = thread(start = false) { LocalAccountDataCleaner.wipe() }
        synchronized(liveStatus) {
            resume.start()
            // It is on the list and tells the platform about it before it starts.
            while (resume.state != Thread.State.BLOCKED) Thread.sleep(5)
            signOut.start()
            while (signOut.state != Thread.State.BLOCKED) Thread.sleep(5)
        }
        listOf(resume, signOut).forEach(Thread::join)
        assertEquals(0, transfers.size, "started")
        assertEquals(emptyList(), DownloadsRepository.uiState.value.items)
    }

    @Test
    fun aRunningTransferLeavesNoFile() {
        DownloadsRepository.starter = realStarter
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/a.mkv") { exchange ->
            exchange.sendResponseHeaders(200, 1_000_000_000L)
            runCatching {
                val part = ByteArray(16_384)
                while (true) {
                    exchange.responseBody.write(part)
                    exchange.responseBody.flush()
                    Thread.sleep(1)
                }
            }
            exchange.close()
        }
        server.start()
        try {
            save(listOf("a"), "http://127.0.0.1:${server.address.port}/a.mkv")
            DownloadsRepository.resumeDownload("a")
            val folder = DesktopStorage.rootDir.resolve("downloads").toFile()
            val ends = System.nanoTime() + 30_000_000_000L
            while (folder.listFiles().orEmpty().none { it.length() > 0 } && System.nanoTime() < ends) Thread.sleep(10)
            assertEquals(1, folder.listFiles().orEmpty().size, "nothing was downloaded")
            LocalAccountDataCleaner.wipe()
            assertEquals(emptyList(), folder.listFiles().orEmpty().map { it.name })
            Thread.sleep(500)
            assertEquals(emptyList(), folder.listFiles().orEmpty().map { it.name })
        } finally {
            server.stop(0)
        }
    }

    private fun enqueue(account: Long) = DownloadsRepository.enqueueFromStream(
        contentType = "movie",
        videoId = "tt1",
        parentMetaId = "tt1",
        parentMetaType = "movie",
        title = "T",
        logo = null,
        poster = null,
        background = null,
        seasonNumber = null,
        episodeNumber = null,
        episodeTitle = null,
        episodeThumbnail = null,
        stream = StreamItem(url = "https://one.example/a.mkv", addonName = "A", addonId = "a"),
        account = account,
    )

    private fun start(vararg ids: String) {
        save(ids.toList(), "https://one.example/a.mkv")
        ids.forEach(DownloadsRepository::resumeDownload)
        assertEquals(ids.size, transfers.size)
    }

    private fun save(ids: List<String>, url: String) {
        DownloadsStorage.savePayload(
            ids.joinToString(",", """{"items":[""", "]}") { id ->
                """{"id":"$id","contentType":"movie","parentMetaId":"tt$id","parentMetaType":"movie","videoId":"tt$id",
                "title":"T","streamTitle":"S","providerName":"P","sourceUrl":"$url",
                "fileName":"$id.mkv","status":"Paused","createdAtEpochMs":1,"updatedAtEpochMs":1}"""
            },
        )
        DownloadsRepository.onProfileChanged()
    }
}
