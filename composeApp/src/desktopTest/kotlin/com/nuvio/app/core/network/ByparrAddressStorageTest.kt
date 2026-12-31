package com.nuvio.app.core.network

import com.nuvio.app.core.storage.DesktopStorage
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class ByparrAddressStorageTest {
    @Test
    fun failedRemovalOrReplacementKeepsOldAddressOnDiskAndRetryPersists() {
        for (replacement in listOf(null, "https://new-relay.example")) {
            val root = Files.createTempDirectory("byparr-address")
            try {
                val directory = Files.createDirectory(root.resolve("prefs"))
                val file = directory.resolve("byparr.properties")
                val store = DesktopStorage.Store(file)
                val old = "https://old-relay.example"
                commitByparrAddress(store, old)
                val backup = root.resolve("backup")
                Files.move(directory, backup)
                Files.writeString(directory, "block writes")
                assertFailsWith<IOException> { commitByparrAddress(store, replacement) }
                assertFalse(store.isDurable)
                assertEquals(old, store.getString("address"))
                Files.delete(directory)
                Files.move(backup, directory)
                assertEquals(old, DesktopStorage.Store(file).getString("address"))
                commitByparrAddress(store, replacement)
                assertEquals(replacement.orEmpty(), DesktopStorage.Store(file).getString("address"))
            } finally {
                root.toFile().deleteRecursively()
            }
        }
    }
}
