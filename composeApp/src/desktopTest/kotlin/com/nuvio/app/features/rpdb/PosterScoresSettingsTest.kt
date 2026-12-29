package com.nuvio.app.features.rpdb

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.nuvio.app.core.poster.CustomPosterScreen
import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.core.poster.CustomPosterUrlStorage
import com.nuvio.app.core.sync.encodeSyncBoolean
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.downloads.DownloadStatus
import com.nuvio.app.features.downloads.customPosterUrl
import com.nuvio.app.features.downloads.rememberLibraryPosterPattern
import com.nuvio.app.features.mdblist.MdbListSettingsRepository
import com.nuvio.app.features.mdblist.MdbListSettingsStorage
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.rpdb.PosterScoresChoice.OFF
import com.nuvio.app.features.rpdb.PosterScoresChoice.OWN_LABELS
import com.nuvio.app.features.rpdb.PosterScoresChoice.RATING_SERVICE
import com.nuvio.app.features.settings.SettingsScreen
import com.nuvio.app.features.settings.title
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.settings_poster_scores_own_connect
import nuvio.composeapp.generated.resources.settings_poster_scores_own_description
import nuvio.composeapp.generated.resources.settings_rpdb_section_title
import org.jetbrains.compose.resources.stringResource
import org.junit.Rule
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The table of L3a against the real storage of a profile, as left behind by the version before it. */
class PosterScoresSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private val profile = ProfileRepository.activeProfileId
    private val other = profile + 1
    private val ratingAddress = "https://aioratings.com/made-up/{imdb_id}.jpg"
    private val choice get() = RpdbSettingsRepository.snapshot().choice

    @BeforeTest
    fun freshProfile() {
        listOf(profile, other).forEach {
            RpdbSettingsStorage.removeProfile(it)
            CustomPosterUrlStorage.removeProfile(it)
            MdbListSettingsStorage.removeProfile(it)
        }
        load()
    }

    @AfterTest
    fun cleanUp() {
        runBlocking { if (ProfileRepository.activeProfileId != profile) ProfileRepository.switchToProfile(profile) }
        freshProfile()
    }

    /** As a start of the app or a change of profile does it. */
    private fun load() {
        CustomPosterUrlRepository.onProfileChanged()
        MdbListSettingsRepository.onProfileChanged()
        RpdbSettingsRepository.onProfileChanged()
    }

    private fun mdbList(active: Boolean) {
        MdbListSettingsStorage.saveEnabled(active)
        MdbListSettingsStorage.saveApiKey(if (active) "made-up" else "")
    }

    /** What an older app with the same account sends: the switch, and no choice. */
    private fun restoreFromOlderApp(switch: Boolean?) {
        RpdbSettingsStorage.replaceFromSyncPayload(olderPayload(switch))
        RpdbSettingsRepository.onProfileChanged()
    }

    private fun olderPayload(switch: Boolean?): JsonObject = buildJsonObject {
        switch?.let { put("rpdb_enabled", encodeSyncBoolean(it)) }
    }

    private fun assertRow(expected: PosterScoresChoice, switch: Boolean?, key: String?, mdbList: Boolean, address: Boolean) {
        val row = "switch=$switch key=$key mdbList=$mdbList address=$address"
        freshProfile()
        mdbList(mdbList)
        key?.let(RpdbSettingsStorage::saveApiKey)
        switch?.let(RpdbSettingsStorage::saveEnabled)
        if (address) CustomPosterUrlStorage.savePattern(ratingAddress)
        load()
        assertEquals(expected, choice, row)
        load()
        assertEquals(expected, choice, "$row, after a restart")

        // The same settings restored into an empty profile by an older app, which knows no choice.
        freshProfile()
        mdbList(mdbList)
        if (address) CustomPosterUrlStorage.savePattern(ratingAddress)
        load()
        restoreFromOlderApp(switch)
        assertEquals(expected, choice, "$row, restored from an older app")
    }

    @Test
    fun everyRowOfTheTable() {
        for (mdbList in listOf(true, false)) for (switch in listOf(true, false, null)) {
            assertRow(RATING_SERVICE, switch, key = null, mdbList = mdbList, address = true)
        }
        for (key in listOf(null, "made-up-key")) {
            assertRow(OWN_LABELS, true, key, mdbList = true, address = false)
            assertRow(RATING_SERVICE, true, key, mdbList = false, address = false)
            assertRow(OFF, false, key, mdbList = true, address = false)
            assertRow(OFF, false, key, mdbList = false, address = false)
            assertRow(OWN_LABELS, null, key, mdbList = true, address = false)
            assertRow(OFF, null, key, mdbList = false, address = false)
        }
    }

    /** A fresh device gets an older app's settings first and MDBList's key after them. */
    @Test
    fun aKeyThatArrivesAfterTheRestoredSettingsStillCounts() {
        MdbListSettingsStorage.saveEnabled(true)
        load()
        restoreFromOlderApp(true)
        assertEquals(RATING_SERVICE, choice)
        assertNull(RpdbSettingsStorage.loadChoice())
        MdbListSettingsRepository.setApiKey("made-up")
        RpdbSettingsRepository.onKeysSynchronized()
        assertEquals(OWN_LABELS, choice)
        assertEquals(OWN_LABELS, RpdbSettingsStorage.loadChoice())

        // No key came with the keys: MDBList is not active, and the choice is made.
        freshProfile()
        MdbListSettingsStorage.saveEnabled(true)
        load()
        restoreFromOlderApp(true)
        RpdbSettingsRepository.onKeysSynchronized()
        assertEquals(RATING_SERVICE, RpdbSettingsStorage.loadChoice())
        MdbListSettingsRepository.setApiKey("made-up")
        load()
        assertEquals(RATING_SERVICE, choice)
    }

    @Test
    fun anOffFromBeforeTheUpdateStaysWhenSettingsWithoutItAreRestored() {
        RpdbSettingsStorage.saveEnabled(false)
        mdbList(true)
        load()
        assertEquals(OFF, choice)
        restoreFromOlderApp(null)
        assertEquals(OFF, choice)
        load()
        assertEquals(OFF, choice)
        // A switch that was never used stays open.
        freshProfile()
        mdbList(true)
        load()
        assertEquals(OWN_LABELS, choice)
        assertNull(RpdbSettingsStorage.loadChoice())
    }

    @Test
    fun aSwitchNeverUsedFollowsMdbListAndAStoredOffDoesNot() {
        assertEquals(OFF, choice)
        MdbListSettingsRepository.setEnabled(true)
        MdbListSettingsRepository.setApiKey("made-up")
        compose.waitUntil(5_000) { RpdbSettingsRepository.uiState.value.choice == OWN_LABELS }
        // Following is not choosing.
        assertNull(RpdbSettingsStorage.loadChoice())

        freshProfile()
        RpdbSettingsStorage.saveEnabled(false)
        load()
        MdbListSettingsRepository.setEnabled(true)
        MdbListSettingsRepository.setApiKey("made-up")
        compose.waitUntil(5_000) { MdbListSettingsRepository.uiState.value.isActive }
        Thread.sleep(300)
        assertEquals(OFF, RpdbSettingsRepository.uiState.value.choice)
    }

    @Test
    fun theResultOfTheUpdateStaysWhenMdbListChangesLater() {
        RpdbSettingsStorage.saveEnabled(true)
        mdbList(true)
        load()
        assertEquals(OWN_LABELS, choice)
        mdbList(false)
        load()
        // Never back to a rating service by itself.
        assertEquals(OWN_LABELS, choice)
        assertTrue(!RpdbSettingsRepository.snapshot().enabled)
    }

    @Test
    fun aChoiceSurvivesAnOlderAppAndTravelsWithTheKeyLeftBehind() {
        RpdbSettingsRepository.setApiKey("made-up-key")
        for (chosen in PosterScoresChoice.entries) {
            RpdbSettingsRepository.setChoice(chosen)
            for (switch in listOf(true, false, null)) {
                restoreFromOlderApp(switch)
                assertEquals(chosen, choice, "older app with switch=$switch")
                assertEquals(chosen == RATING_SERVICE, RpdbSettingsRepository.snapshot().enabled)
            }
            assertEquals("made-up-key", RpdbSettingsRepository.snapshot().apiKey)
        }

        RpdbSettingsRepository.setChoice(RATING_SERVICE)
        val payload = RpdbSettingsStorage.exportToSyncPayload()
        assertTrue("rpdb_api_key" !in payload)
        freshProfile()
        RpdbSettingsStorage.replaceFromSyncPayload(payload)
        RpdbSettingsRepository.onProfileChanged()
        val restored = RpdbSettingsRepository.snapshot()
        assertEquals(RATING_SERVICE, restored.choice)
        assertTrue(restored.enabled && restored.effectiveApiKey == RPDB_PUBLIC_API_KEY)
    }

    @Test
    fun aRestoreFromAnotherDeviceReplacesTheChoice() {
        RpdbSettingsRepository.setChoice(OWN_LABELS)
        val payload = RpdbSettingsStorage.exportToSyncPayload()
        RpdbSettingsRepository.setChoice(OFF)
        RpdbSettingsStorage.replaceFromSyncPayload(payload)
        RpdbSettingsRepository.onProfileChanged()
        assertEquals(OWN_LABELS, choice)
    }

    @Test
    fun aProfileWithoutMdbListNextToOneWithIt() = runBlocking {
        RpdbSettingsStorage.saveEnabled(true)
        mdbList(true)
        load()
        assertEquals(OWN_LABELS, choice)

        ProfileRepository.switchToProfile(other)
        assertEquals(OFF, choice)
        RpdbSettingsStorage.saveEnabled(true)
        load()
        assertEquals(RATING_SERVICE, choice)

        ProfileRepository.switchToProfile(profile)
        assertEquals(OWN_LABELS, choice)
        assertEquals("rating_service", RpdbSettingsStorage.run {
            ProfileRepository.switchToProfile(other)
            loadChoice()?.key
        })
    }

    /** The row of the downloads list and its menu show the same [DownloadPoster]. */
    @Test
    fun downloadsUseARatingServicesAddressOnlyWithItsChoice() {
        CustomPosterUrlRepository.setPattern(ratingAddress)
        assertEquals(RATING_SERVICE, choice)
        val download = DownloadItem(
            id = "1", contentType = "movie", parentMetaId = "tt1", parentMetaType = "movie", videoId = "tt1",
            title = "Film", poster = "plain.jpg", streamTitle = "", providerName = "", sourceUrl = "", fileName = "",
            status = DownloadStatus.Completed, createdAtEpochMs = 0, updatedAtEpochMs = 0,
        )
        var shown: String? = null
        compose.setContent { shown = download.customPosterUrl(rememberLibraryPosterPattern()) }
        compose.runOnIdle { assertEquals("https://aioratings.com/made-up/tt1.jpg", shown) }
        for (chosen in listOf(OWN_LABELS, OFF)) {
            compose.runOnIdle { RpdbSettingsRepository.setChoice(chosen) }
            compose.runOnIdle { assertNull(shown) }
            CustomPosterScreen.entries.forEach { assertEquals("", CustomPosterUrlRepository.patternForScreen(it)) }
        }
        // Kept with every choice.
        assertEquals(ratingAddress, CustomPosterUrlRepository.pattern.value)
        compose.runOnIdle { RpdbSettingsRepository.setChoice(RATING_SERVICE) }
        compose.runOnIdle { assertEquals("https://aioratings.com/made-up/tt1.jpg", shown) }
    }

    @Test
    fun theSettingIsFoundBySearchAndItsRowNamesWhatIsMissing() {
        lateinit var page: String
        lateinit var titles: Map<PosterScoresChoice, String>
        lateinit var connect: String
        lateinit var connected: String
        compose.setContent {
            NuvioTheme {
                page = stringResource(Res.string.settings_rpdb_section_title)
                titles = PosterScoresChoice.entries.associateWith { it.title() }
                connect = stringResource(Res.string.settings_poster_scores_own_connect)
                connected = stringResource(Res.string.settings_poster_scores_own_description)
                Column { SettingsScreen() }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput(titles.getValue(OWN_LABELS))
        compose.onNode(hasText(page) and hasText(titles.values.joinToString())).performClick()
        compose.onNodeWithText(connect).performScrollTo().assertExists()

        compose.onNode(hasText(titles.getValue(OWN_LABELS))).performClick()
        compose.runOnIdle { assertEquals(OWN_LABELS, RpdbSettingsStorage.loadChoice()) }
        MdbListSettingsRepository.setEnabled(true)
        MdbListSettingsRepository.setApiKey("made-up")
        compose.waitUntil(5_000) { MdbListSettingsRepository.uiState.value.isActive }
        compose.onNodeWithText(connected).assertExists()
        compose.onNode(hasText(titles.getValue(OFF))).performClick()
        compose.runOnIdle { assertEquals(OFF, RpdbSettingsStorage.loadChoice()) }
    }
}
