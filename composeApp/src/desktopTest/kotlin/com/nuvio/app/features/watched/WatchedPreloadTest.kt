package com.nuvio.app.features.watched

import com.nuvio.app.core.storage.LocalAccountDataCleaner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

class WatchedPreloadTest {
    private val tooLarge = " ".repeat(10) + "x".repeat(4 * 1024 * 1024 + 1)

    @BeforeTest
    fun setUp() = LocalAccountDataCleaner.wipe()

    @AfterTest
    fun tearDown() = LocalAccountDataCleaner.wipe()

    @Test
    fun readingAheadWritesNothing() = runBlocking {
        WatchedStorage.savePayload(2, tooLarge)
        WatchedRepository.preload(2)
        assertEquals(tooLarge.length, WatchedStorage.loadPayload(2)?.length, "emptied by a preload")
    }

    @Test
    fun aListTooLargeToReadIsEmptiedWhenItsProfileIsOpened() {
        WatchedStorage.savePayload(2, tooLarge)
        runBlocking { WatchedRepository.preload(2) }
        WatchedRepository.onProfileChanged(2)
        assertEquals("", WatchedStorage.loadPayload(2).orEmpty())
        assertEquals(emptyList(), WatchedRepository.uiState.value.items)
    }
}
