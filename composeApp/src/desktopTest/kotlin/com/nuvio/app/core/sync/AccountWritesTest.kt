package com.nuvio.app.core.sync

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountWritesTest {
    @Test
    fun theCleanUpWaitsForASaveThatHasBegun() {
        val saving = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val order = mutableListOf<String>()
        val ticket = AccountWrites.ticket()
        val save = thread {
            AccountWrites.write(ticket) {
                saving.countDown()
                finish.await(30, TimeUnit.SECONDS)
                order += "saved"
            }
        }
        assertTrue(saving.await(30, TimeUnit.SECONDS))
        val wiped = CountDownLatch(1)
        val cleanUp = thread {
            AccountWrites.cleanUp { order += "wiped" }
            wiped.countDown()
        }
        assertFalse(wiped.await(200, TimeUnit.MILLISECONDS))
        finish.countDown()
        assertTrue(wiped.await(30, TimeUnit.SECONDS))
        save.join()
        cleanUp.join()
        assertEquals(listOf("saved", "wiped"), order)
    }

    @Test
    fun noTicketFromBeforeTheEndOfACleanUpCounts() {
        val before = AccountWrites.ticket()
        var during = before
        runCatching {
            AccountWrites.cleanUp {
                during = AccountWrites.ticket()
                assertNull(AccountWrites.write(before) { "saved" })
                assertNull(AccountWrites.write(during) { "saved" })
                assertNull(AccountWrites.write { "saved" })
                error("a step of the clean-up fails")
            }
        }
        assertNull(AccountWrites.write(before) { "saved" })
        assertNull(AccountWrites.write(during) { "saved" })
        assertEquals("saved", AccountWrites.write(AccountWrites.ticket()) { "saved" })
    }
}
