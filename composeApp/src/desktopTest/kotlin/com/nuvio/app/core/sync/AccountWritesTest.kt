package com.nuvio.app.core.sync

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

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

    @Test
    fun savesOfDifferentStoresDoNotWaitForEachOther() {
        val saving = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val slow = thread { AccountWrites.write { saving.countDown(); finish.await(30, TimeUnit.SECONDS) } }
        assertTrue(saving.await(30, TimeUnit.SECONDS))
        val saved = CountDownLatch(1)
        val tick = thread { AccountWrites.write { saved.countDown() } }
        assertTrue(saved.await(5, TimeUnit.SECONDS), "a player's save waited for another store")
        val wiped = CountDownLatch(1)
        val cleanUp = thread { AccountWrites.cleanUp(wiped::countDown) }
        assertFalse(wiped.await(200, TimeUnit.MILLISECONDS), "the clean-up did not wait for the slow save")
        finish.countDown()
        assertTrue(wiped.await(30, TimeUnit.SECONDS))
        listOf(slow, tick, cleanUp).forEach(Thread::join)
    }

    @Test
    fun aSaveThatHasBegunEndsWhileANewOneIsRefusedAtOnce() {
        val saving = CountDownLatch(1)
        val finish = CountDownLatch(1)
        var nested: String? = null
        val ticket = AccountWrites.ticket()
        val save = thread {
            AccountWrites.write(ticket) {
                saving.countDown()
                finish.await(30, TimeUnit.SECONDS)
                nested = AccountWrites.write { AccountWrites.write(ticket) { "saved" } }
            }
        }
        assertTrue(saving.await(30, TimeUnit.SECONDS))
        val wiped = CountDownLatch(1)
        val cleanUp = thread { AccountWrites.cleanUp(wiped::countDown) }
        while (AccountWrites.write(ticket) { "saved" } != null) Thread.sleep(5)
        assertEquals(1, wiped.count, "refused while the clean-up still waits")
        finish.countDown()
        assertTrue(wiped.await(30, TimeUnit.SECONDS), "the nested save and the clean-up wait for each other")
        listOf(save, cleanUp).forEach(Thread::join)
        assertEquals("saved", nested)
    }

    @Test
    fun aSaveCanRunTheCleanUpItself() {
        val done = CountDownLatch(1)
        val order = mutableListOf<String>()
        val save = thread {
            AccountWrites.write {
                AccountWrites.cleanUp { order += "wiped" }
                AccountWrites.write { order += "saved" }
            }
            done.countDown()
        }
        assertTrue(done.await(30, TimeUnit.SECONDS), "the clean-up waits for the save that runs it")
        save.join()
        assertEquals(listOf("wiped"), order)
        assertEquals("saved", AccountWrites.write { "saved" })
    }

    @Test
    fun anAccountIsEndedOnceAndOnlyWhileItIsThere() = runBlocking {
        val account = AccountWrites.ticket()
        val ended = AccountWrites.endAccount(account) {
            assertFalse(AccountWrites.isCurrent(account))
            assertNull(AccountWrites.write(account) { "saved" })
            assertNull(AccountWrites.endAccount(account) { "ended twice" })
            AccountWrites.cleanUp { }
            assertNull(AccountWrites.write { "saved" }, "the end of the clean-up is not the end of the sign-out")
            "ended"
        }
        assertEquals("ended", ended)
        assertNull(AccountWrites.endAccount(account) { "ended late" })
        assertEquals("saved", AccountWrites.write(AccountWrites.awaitTicket()) { "saved" })
    }
}
