package com.nuvio.app.core.storage

import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlin.test.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DesktopStorageTest {
    @Test
    fun unchanged_operations_do_not_rewrite_the_store() {
        val directory = Files.createTempDirectory("desktop-storage-test")
        val file = directory.resolve("preferences.properties")
        try {
            val store = DesktopStorage.Store(file)
            store.putString("key", "value")
            val sentinel = FileTime.fromMillis(1_000L)
            Files.setLastModifiedTime(file, sentinel)

            store.putString("key", "value")
            store.remove("missing")
            store.removeAll(listOf("also-missing"))

            assertEquals(sentinel, Files.getLastModifiedTime(file))

            store.putString("key", "updated")

            assertNotEquals(sentinel, Files.getLastModifiedTime(file))
        } finally {
            Files.deleteIfExists(file)
            Files.deleteIfExists(directory)
        }
    }

    // A directory in the file's place makes every write fail until it is removed.
    private fun withBlockedStore(test: (DesktopStorage.Store, unblock: () -> Unit, java.nio.file.Path) -> Unit) {
        val directory = Files.createTempDirectory("desktop-storage-test")
        val file = directory.resolve("preferences.properties")
        val blocker = Files.createDirectories(file).resolve("blocker")
        Files.writeString(blocker, "x")
        try {
            test(DesktopStorage.Store(file), { Files.delete(blocker); Files.delete(file) }, file)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun a_failed_write_is_retried_by_saving_the_same_value_again() = withBlockedStore { store, unblock, file ->
        store.putString("key", "value")
        assertFalse(store.isDurable)
        unblock()
        store.putString("key", "value")
        assertTrue(store.isDurable)
        assertTrue(Files.readString(file).contains("key=value"))
    }

    @Test
    fun a_failed_commit_throws_and_keeps_the_saved_value() = withBlockedStore { store, unblock, file ->
        assertFailsWith<IOException> { store.commitString("key", "secret") }
        assertEquals(null, store.getString("key"))
        unblock()
        store.commitString("key", "secret")
        assertEquals("secret", store.getString("key"))
        assertTrue(Files.readString(file).contains("key=secret"))
    }

    private fun onDisk(name: String) = DesktopStorage.Store(DesktopStorage.rootDir.resolve("$name.properties")).getString("key")

    @Test
    fun every_wipe_reaches_a_store_that_is_held_as_a_field() {
        val held = DesktopStorage.store("wipe_test")
        repeat(3) { round ->
            held.putString("key", "account $round")
            assertEquals("account $round", onDisk("wipe_test"))
            DesktopStorage.wipe()
            assertEquals(null, held.getString("key"))
            assertEquals(null, onDisk("wipe_test"))
            assertSame(held, DesktopStorage.store("wipe_test"))
        }
    }

    @Test
    fun a_wipe_ends_the_failure_of_a_write() {
        val store = DesktopStorage.store("wipe_failure_test")
        val file = DesktopStorage.rootDir.resolve("wipe_failure_test.properties")
        Files.writeString(Files.createDirectories(file).resolve("blocker"), "x")
        store.putString("key", "old account")
        assertFalse(store.isDurable)
        DesktopStorage.wipe()
        assertTrue(store.isDurable)
        assertEquals(null, store.getString("key"))
        // A change that changes nothing would write after a failure.
        store.remove("missing")
        assertFalse(Files.exists(file))
    }

    @Test
    fun a_write_during_a_wipe_is_kept_or_dropped_in_memory_and_on_disk_alike() {
        val store = DesktopStorage.store("wipe_race_test")
        repeat(150) { round ->
            val start = CountDownLatch(1)
            val writer = thread {
                start.await()
                store.putString("key", "$round")
            }
            // Some files to delete, so that the wipe takes a moment.
            repeat(20) { Files.writeString(DesktopStorage.rootDir.resolve("wipe_race_$it.txt"), "x") }
            start.countDown()
            DesktopStorage.wipe()
            writer.join()
            assertEquals(store.getString("key"), onDisk("wipe_race_test"), "round $round")
        }
        DesktopStorage.wipe()
    }
}
