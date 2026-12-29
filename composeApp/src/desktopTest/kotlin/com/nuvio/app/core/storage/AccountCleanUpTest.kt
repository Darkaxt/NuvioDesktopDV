package com.nuvio.app.core.storage

import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.core.poster.CustomPosterUrlStorage
import com.nuvio.app.features.autosync.AutoSyncPreferencesRepository
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.downloads.DownloadsStorage
import com.nuvio.app.features.mdblist.MdbListServer
import com.nuvio.app.features.mdblist.MdbListServerStorage
import com.nuvio.app.features.mdblist.MdbListSettingsRepository
import com.nuvio.app.features.mdblist.MdbListSettingsStorage
import com.nuvio.app.features.mdblist.scoresAccess
import com.nuvio.app.features.rpdb.RpdbSettingsRepository
import com.nuvio.app.features.rpdb.RpdbSettingsStorage
import com.nuvio.app.features.search.SearchHistoryRepository
import com.nuvio.app.features.search.SearchHistoryStorage
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.TmdbSettingsStorage
import com.nuvio.app.features.trakt.TraktCommentsSettings
import com.nuvio.app.features.trakt.TraktCommentsStorage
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

    @Test
    fun everySignOutForgetsKeysPosterAddressAndSearches() {
        for (account in listOf("one", "two")) {
            TmdbSettingsRepository.setApiKey("made-up-tmdb-$account")
            RpdbSettingsRepository.setApiKey("made-up-rpdb-$account")
            CustomPosterUrlRepository.setPattern("https://$account.example/{imdb_id}.jpg")
            SearchHistoryRepository.recordSearch("search of $account")
            TraktCommentsSettings.setEnabled(false)
            AutoSyncPreferencesRepository.setAggressiveMode(false)
            assertNotNull(TmdbSettingsStorage.loadApiKey())
            assertNotNull(RpdbSettingsStorage.loadApiKey())
            assertNotNull(CustomPosterUrlStorage.loadPattern())
            assertNotNull(SearchHistoryStorage.loadPayload())

            LocalAccountDataCleaner.wipe()
            // What is in memory, then what the next use finds.
            repeat(2) {
                assertEquals("", TmdbSettingsRepository.uiState.value.apiKey, account)
                assertEquals("", RpdbSettingsRepository.uiState.value.apiKey, account)
                assertEquals("", CustomPosterUrlRepository.pattern.value, account)
                assertEquals("", CustomPosterUrlRepository.usedPattern.value, account)
                assertEquals(emptyList(), SearchHistoryRepository.uiState.value, account)
                assertEquals(true, TraktCommentsSettings.enabled.value, account)
                assertEquals(true, AutoSyncPreferencesRepository.aggressiveMode.value, account)
                TmdbSettingsRepository.ensureLoaded()
                CustomPosterUrlRepository.ensureLoaded()
                RpdbSettingsRepository.ensureLoaded()
                SearchHistoryRepository.ensureLoaded()
                TraktCommentsSettings.ensureLoaded()
                AutoSyncPreferencesRepository.ensureLoaded()
            }
            assertNull(TmdbSettingsStorage.loadApiKey(), account)
            assertNull(RpdbSettingsStorage.loadApiKey(), account)
            assertNull(CustomPosterUrlStorage.loadPattern(), account)
            assertNull(SearchHistoryStorage.loadPayload(), account)
            assertNull(TraktCommentsStorage.loadEnabled(), account)

            // The next search doesn't bring the old ones back.
            SearchHistoryRepository.recordSearch("a new search")
            assertEquals(listOf("a new search"), SearchHistoryRepository.uiState.value, account)
        }
    }

    @Test
    fun theListOfDownloadsDoesNotComeBack() {
        DownloadsStorage.savePayload(DOWNLOADS)
        DownloadsRepository.onProfileChanged()
        assertEquals(1, DownloadsRepository.uiState.value.items.size)
        LocalAccountDataCleaner.wipe()
        assertEquals(emptyList(), DownloadsRepository.uiState.value.items)
        assertNull(DownloadsStorage.loadPayload())
    }

    private companion object {
        const val DOWNLOADS = """{"items":[{"id":"a","contentType":"movie","parentMetaId":"tt1","parentMetaType":"movie",
            "videoId":"tt1","title":"T","streamTitle":"S","providerName":"P","sourceUrl":"https://one.example/a.mkv",
            "fileName":"a.mkv","status":"Paused","createdAtEpochMs":1,"updatedAtEpochMs":1}]}"""
    }
}
