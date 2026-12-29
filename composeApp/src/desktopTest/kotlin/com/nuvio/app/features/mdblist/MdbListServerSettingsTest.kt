package com.nuvio.app.features.mdblist

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.nuvio.app.core.sync.ProfileSettingsSync
import com.nuvio.app.core.sync.ProviderCredentialSync
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.debrid.DebridSettings
import com.nuvio.app.features.player.PlayerSettingsUiState
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.settings.SettingsScreen
import com.nuvio.app.features.settings.mdbListServerSettings
import com.nuvio.app.features.tmdb.TmdbSettings
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.settings_scores_server_address
import nuvio.composeapp.generated.resources.settings_scores_server_address_invalid
import nuvio.composeapp.generated.resources.settings_scores_server_check
import nuvio.composeapp.generated.resources.settings_scores_server_key
import nuvio.composeapp.generated.resources.settings_scores_server_key_missing
import nuvio.composeapp.generated.resources.settings_scores_server_not_reachable
import nuvio.composeapp.generated.resources.settings_scores_server_title
import nuvio.composeapp.generated.resources.action_save
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** The address and key of the scores server in the real storage, the synchronised data, the settings and a real connection. */
class MdbListServerSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private val profile = ProfileRepository.activeProfileId
    private val other = profile + 1
    private val address = "https://scores.example"
    private val key = "made-up-server-key"
    private val stored get() = MdbListServerStorage.loadAddress() to MdbListServerStorage.loadKey()
    private val used get() = MdbListSettingsRepository.snapshot().server

    @BeforeTest
    fun freshProfiles() {
        listOf(profile, other).forEach {
            MdbListServerStorage.removeProfile(it)
            MdbListSettingsStorage.removeProfile(it)
        }
        MdbListSettingsRepository.onProfileChanged()
    }

    @AfterTest
    fun cleanUp() {
        runBlocking { if (ProfileRepository.activeProfileId != profile) ProfileRepository.switchToProfile(profile) }
        freshProfiles()
    }

    @Test
    fun everyProfileHasItsOwnPairAndLosesItWhenItIsRemoved() = runBlocking {
        MdbListSettingsRepository.setServer(" $address/ ", " $key ")
        assertEquals(MdbListServer.of(address, key), used)
        assertEquals(address to key, stored)
        ProfileRepository.switchToProfile(other)
        assertNull(used)
        MdbListSettingsRepository.setServer("https://other.example", "other")
        ProfileRepository.switchToProfile(profile)
        assertEquals(MdbListServer.of(address, key), used)
        MdbListServerStorage.removeProfile(other)
        assertEquals(address to key, stored)
        ProfileRepository.switchToProfile(other)
        assertEquals(null to null, stored)
    }

    @Test
    fun settingsAndKeysAreSynchronisedThereAndBackWithoutThePair() {
        MdbListSettingsRepository.setEnabled(true)
        MdbListSettingsRepository.setServer(address, key)
        val blob = ProfileSettingsSync.exportSettingsBlob()
        val keys = ProviderCredentialSync.buildSnapshot(
            profile, DebridSettings(), TmdbSettings(), MdbListSettingsRepository.snapshot(), PlayerSettingsUiState(),
        )
        for (sent in listOf("$blob", keys.values.joinToString { "${it.provider} ${it.value}" }, "${MdbListSettingsRepository.snapshot()}")) {
            assertFalse("scores.example" in sent || key in sent || "scores_server" in sent)
        }
        ProfileSettingsSync.applyRemoteBlob(blob)
        assertEquals(address to key, stored)
        assertEquals(MdbListServer.of(address, key), used)
    }

    @Test
    fun theSettingsAreFoundSavedAndClearTheKeyWithANewAddress() = runBlocking {
        val title = getString(Res.string.settings_scores_server_title)
        val addressField = hasText(getString(Res.string.settings_scores_server_address)) and hasSetTextAction()
        val keyField = hasText(getString(Res.string.settings_scores_server_key)) and hasSetTextAction()
        val invalid = getString(Res.string.settings_scores_server_address_invalid)
        val missing = getString(Res.string.settings_scores_server_key_missing)
        val check = getString(Res.string.settings_scores_server_check)
        val save = getString(Res.string.action_save)
        compose.setContent { NuvioTheme { Column { SettingsScreen() } } }
        compose.onNode(hasSetTextAction()).performTextInput(title)
        compose.onAllNodes(hasText(title) and !hasSetTextAction()).fetchSemanticsNodes().let { assertFalse(it.isEmpty()) }
        compose.onAllNodes(hasText(title) and !hasSetTextAction())[0].performClick()

        fun saveServer() = compose.onAllNodes(hasText(save)).let { nodes ->
            nodes[nodes.fetchSemanticsNodes().lastIndex].performScrollTo().performClick()
        }
        compose.onNode(addressField).performScrollTo().performTextReplacement("http://scores.example")
        compose.onNodeWithText(invalid).assertExists()
        compose.onNode(addressField).performTextReplacement(address)
        saveServer()
        compose.onNodeWithText(missing).performScrollTo().assertExists()
        compose.onNodeWithText(check).assertIsNotEnabled()
        compose.onNode(keyField).performTextReplacement(key)
        // The field hides what was typed.
        val field = compose.onNode(keyField).fetchSemanticsNode().config
        assertEquals("\u2022".repeat(key.length), field[SemanticsProperties.EditableText].text)
        saveServer()
        compose.waitUntil(5_000) { stored == address to key }

        compose.onNode(addressField).performTextReplacement("https://new.example")
        saveServer()
        compose.waitUntil(5_000) { stored.first == "https://new.example" }
        assertNull(MdbListServerStorage.loadKey())
        assertNull(used)
    }

    /** The form alone, with a check that answers when it is told to. */
    private fun form(check: suspend (MdbListServer) -> MdbListServerCheck = { MdbListServerCheck.CONNECTED }) = compose.setContent {
        val settings by MdbListSettingsRepository.uiState.collectAsState()
        NuvioTheme { LazyColumn { mdbListServerSettings(isTablet = true, settings = settings, check = check) } }
    }

    /** Also one that is not enabled, which has no action to type. */
    private fun field(label: StringResource) =
        compose.onNode(hasText(runBlocking { getString(label) }) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))

    private val typedKey
        get() = field(Res.string.settings_scores_server_key).fetchSemanticsNode().config[SemanticsProperties.EditableText].text.length

    @Test
    fun aKeyIsForgottenWithTheAddressItWasTypedForAlsoUnsaved() {
        form()
        val addressField = field(Res.string.settings_scores_server_address)
        val keyField = field(Res.string.settings_scores_server_key)
        // There is no key without an address.
        keyField.assertIsNotEnabled()
        addressField.performTextReplacement("http://scores.example")
        keyField.assertIsNotEnabled()
        addressField.performTextReplacement(address)
        keyField.assertIsEnabled().performTextReplacement(key)
        // The first address is replaced by another one, without a second edit of the key.
        addressField.performTextReplacement("https://new.example")
        assertEquals(0, typedKey)
        addressField.performTextReplacement(address)
        assertEquals(0, typedKey)
        // Typed for an address, it does not go to another one, saved or not.
        keyField.performTextReplacement("$key-2")
        addressField.performTextReplacement(" HTTPS://Scores.Example:443/ ")
        assertEquals(key.length + 2, typedKey)
        addressField.performTextReplacement("https://new.example")
        assertEquals(0, typedKey)

        // The same for a saved pair and a key that was edited since.
        compose.runOnIdle { MdbListSettingsRepository.setServer(address, key) }
        compose.waitUntil(5_000) { typedKey == key.length }
        keyField.performTextReplacement("$key-3")
        addressField.performTextReplacement("$address/")
        assertEquals(key.length + 2, typedKey)
        addressField.performTextReplacement("$address/films")
        assertEquals(0, typedKey)
        assertEquals(address to key, stored)
        // Without an address there is nothing to type or save.
        keyField.performTextReplacement(key)
        addressField.performTextReplacement("")
        keyField.assertIsNotEnabled()
        assertEquals(0, typedKey)
        MdbListSettingsRepository.setServer(" ", key)
        assertNull(MdbListServerStorage.loadKey()?.takeIf(String::isNotEmpty))
    }

    @Test
    fun anAccountCleanUpForgetsThePairInMemoryToo() {
        MdbListSettingsRepository.setEnabled(true)
        MdbListSettingsRepository.setServer(address, key)
        MdbListServerStorage.removeProfile(profile)
        MdbListSettingsStorage.removeProfile(profile)
        MdbListTracker.clearLocalState()
        assertNull(MdbListSettingsRepository.snapshot().scoresAccess())
    }

    @Test
    fun aCheckEndsWithItsPairAndShowsNothingForTheNextOne() {
        MdbListSettingsRepository.setServer(address, key)
        val checked = mutableListOf<MdbListServer>()
        var cancelled = 0
        val gate = CompletableDeferred<Unit>()
        form { server ->
            checked += server
            try {
                gate.await()
            } catch (error: CancellationException) {
                cancelled++
                throw error
            }
            MdbListServerCheck.NOT_REACHABLE
        }
        val label = runBlocking { getString(Res.string.settings_scores_server_check) }
        val failed = runBlocking { getString(Res.string.settings_scores_server_not_reachable) }
        compose.onNodeWithText(label).performClick()
        compose.waitUntil(5_000) { checked.size == 1 }
        compose.onNodeWithText(label).assertIsNotEnabled()
        compose.runOnIdle { MdbListSettingsRepository.setServer(address, "$key-2") }
        compose.waitUntil(5_000) { cancelled == 1 }
        gate.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithText(failed).assertDoesNotExist()
        // The next pair is checked for itself.
        compose.onNodeWithText(label).assertIsEnabled().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(failed)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(key, "$key-2"), checked.map { it.key })
    }

    @Test
    fun theKeyGoesInItsHeaderAndARedirectIsNotFollowed() = runBlocking {
        val asked = mutableListOf<Triple<String, String?, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.readBytes().decodeToString()
            asked += Triple(exchange.requestURI.path, exchange.requestHeaders.getFirst("X-Api-Key"), body)
            exchange.responseHeaders.add("Location", "http://127.0.0.1:${server.address.port}/elsewhere")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.start()
        try {
            val response = MdbListServerNetwork()
                .post("http://127.0.0.1:${server.address.port}/films/scores", key, """{"titles":[]}""")
            assertEquals(302, response.status)
            assertEquals(listOf(Triple("/films/scores", key, """{"titles":[]}""")), asked.toList())
        } finally {
            server.stop(0)
        }
    }
}
