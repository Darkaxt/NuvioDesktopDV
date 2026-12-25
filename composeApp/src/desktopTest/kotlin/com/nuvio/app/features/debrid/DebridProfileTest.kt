package com.nuvio.app.features.debrid

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.cloud.CloudLibraryRepository
import com.nuvio.app.features.profiles.ProfileRepository
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class DebridProfileTest {
    private val store = DesktopStorage.store("nuvio_debrid_settings")
    private val profile = ProfileRepository.activeProfileId
    private val other = profile + 1

    @AfterTest
    fun cleanUp() = runBlocking {
        ProfileRepository.switchToProfile(profile)
        DebridSettingsStorage.removeProfile(profile)
        DebridSettingsStorage.removeProfile(other)
        DebridSettingsRepository.clearLocalState()
        CloudLibraryRepository.clearLocalState()
    }

    @Test
    fun aDeletedProfileLeavesNothingForTheNextOneWithItsNumber() {
        DebridSettingsStorage.saveTorboxApiKey("deleted account")
        DebridSettingsStorage.savePendingDeviceAuthorization(DebridProviders.TORBOX_ID, "pending")
        store.putString("debrid_torbox_api_key_$other", "other account")

        DebridSettingsStorage.removeProfile(profile)

        assertNull(DebridSettingsStorage.loadTorboxApiKey())
        assertNull(DebridSettingsStorage.loadPendingDeviceAuthorization(DebridProviders.TORBOX_ID))
        assertEquals("other account", store.getString("debrid_torbox_api_key_$other"))
    }

    @Test
    fun switchingProfileSwitchesTheDebridAccount() = runBlocking {
        DebridSettingsRepository.setTorboxApiKey("first")

        ProfileRepository.switchToProfile(other)

        assertEquals("", DebridSettingsRepository.snapshot().torboxApiKey)
        assertTrue(CloudLibraryRepository.uiState.value.items.isEmpty())
        ProfileRepository.switchToProfile(profile)
        assertEquals("first", DebridSettingsRepository.snapshot().torboxApiKey)
    }
}
