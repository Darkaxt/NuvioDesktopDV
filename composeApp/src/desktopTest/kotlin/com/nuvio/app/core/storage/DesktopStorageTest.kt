package com.nuvio.app.core.storage

import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlin.test.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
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
}
