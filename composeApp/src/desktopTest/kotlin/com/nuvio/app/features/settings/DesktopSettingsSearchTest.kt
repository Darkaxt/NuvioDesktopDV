package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.controller.controllerInputEnabled
import com.nuvio.app.core.network.ByparrAddressStorage
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.ui.DesktopEscapeShortcut
import com.nuvio.app.core.ui.NuvioTheme
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.byparr_address
import nuvio.composeapp.generated.resources.byparr_title
import nuvio.composeapp.generated.resources.settings_search_empty
import nuvio.composeapp.generated.resources.settings_advanced_controller_input
import nuvio.composeapp.generated.resources.settings_playback_decoder_priority
import org.jetbrains.compose.resources.stringResource
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DesktopSettingsSearchTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun searchFindsTheControllerSwitchAndSavesChanges() {
        val original = controllerInputEnabled
        lateinit var title: String
        compose.setContent {
            NuvioTheme {
                title = stringResource(Res.string.settings_advanced_controller_input)
                SettingsScreen()
            }
        }
        try {
            compose.onNode(hasSetTextAction()).performTextInput(title)
            val row = hasText(title) and !hasSetTextAction()
            compose.onNode(row).performClick()
            compose.waitForIdle()
            val lists = compose.onAllNodes(hasScrollToNodeAction())
            repeat(lists.fetchSemanticsNodes().size) { runCatching { lists[it].performScrollToNode(row) } }
            compose.onNode(row).performClick()
            compose.runOnIdle {
                assertEquals(!original, controllerInputEnabled)
                assertEquals(!original, DesktopStorage.store("nuvio_controller_input").getBoolean("enabled"))
            }
        } finally {
            controllerInputEnabled = original
        }
    }

    @Test
    fun searchFindsByparrInCompactSettings() = verifyByparrSearch(650.dp)

    @Test
    fun searchFindsByparrInExpandedSettings() = verifyByparrSearch(1000.dp)

    private fun verifyByparrSearch(width: Dp) {
        val original = ByparrAddressStorage.load()
        val address = "https://private-relay.example"
        ByparrAddressStorage.save(address)
        lateinit var title: String
        lateinit var fieldLabel: String
        lateinit var empty: String
        try {
            compose.setContent {
                NuvioTheme {
                    title = stringResource(Res.string.byparr_title)
                    fieldLabel = stringResource(Res.string.byparr_address)
                    empty = stringResource(Res.string.settings_search_empty)
                    Box(Modifier.width(width)) { SettingsScreen() }
                }
            }
            compose.onNode(hasSetTextAction()).performTextInput(address)
            compose.onNodeWithText(empty).assertExists()
            compose.onNode(hasSetTextAction()).performTextReplacement(title)
            compose.onNode(hasText(title) and !hasSetTextAction()).performClick()
            compose.onNode(hasText(fieldLabel) and hasSetTextAction()).assertTextContains(address)
        } finally {
            ByparrAddressStorage.save(original)
        }
    }

    @Test
    fun searchSurvivesResizeAndBackReturnsToResultsBeforeClearingThem() {
        var width by mutableStateOf(650.dp)
        lateinit var query: String
        compose.setContent {
            NuvioTheme {
                query = stringResource(Res.string.settings_playback_decoder_priority)
                Box(Modifier.width(width)) {
                    SettingsScreen()
                }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput(query)
        compose.runOnIdle { width = 1000.dp }
        field.assertTextContains(query)
        compose.onNode(hasText(query) and !hasSetTextAction()).performClick()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.runOnIdle { assertNotNull(DesktopEscapeShortcut.onBack).invoke() }
        field.assertTextContains(query)
        compose.runOnIdle { assertNotNull(DesktopEscapeShortcut.onBack).invoke() }
        field.assertTextContains("")
        compose.runOnIdle { assertNull(DesktopEscapeShortcut.onBack) }
    }
}
