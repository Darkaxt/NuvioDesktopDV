package com.nuvio.app.core.storage

import com.nuvio.app.features.mdblist.MdbListServer
import com.nuvio.app.features.mdblist.MdbListServerStorage
import com.nuvio.app.features.mdblist.MdbListSettingsRepository
import com.nuvio.app.features.mdblist.MdbListSettingsStorage
import com.nuvio.app.features.mdblist.scoresAccess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The clean-up of a sign-out as the app runs it, more than once in one run of the app. */
class AccountCleanUpTest {
    @Test
    fun everySignOutForgetsTheScoresSettingsAndServer() {
        for (account in listOf("one", "two", "three")) {
            MdbListSettingsRepository.setEnabled(true)
            MdbListSettingsRepository.setServer("https://$account.example", "made-up-key-$account")
            assertEquals(
                MdbListServer.of("https://$account.example", "made-up-key-$account"),
                assertNotNull(MdbListSettingsRepository.snapshot().scoresAccess()).server,
            )
            LocalAccountDataCleaner.wipe()
            assertNull(MdbListSettingsRepository.snapshot().scoresAccess(), account)
            assertNull(MdbListSettingsRepository.snapshot().server, account)
            assertEquals("", MdbListSettingsRepository.serverAddress.value, account)
            assertNull(MdbListServerStorage.loadKey(), account)
            assertNull(MdbListSettingsStorage.loadEnabled(), account)
        }
    }
}
